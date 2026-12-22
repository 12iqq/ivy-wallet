package com.ivy.autocapture.data

import com.ivy.autocapture.notification.CaptureNotifications
import com.ivy.autocapture.notification.CategoryChoice
import com.ivy.autocapture.parser.BankMessageRouter
import com.ivy.autocapture.parser.Direction
import com.ivy.autocapture.parser.GenericMessageParser
import com.ivy.autocapture.parser.ParsedMessage
import com.ivy.autocapture.parser.GoogleWalletPackage
import com.ivy.autocapture.parser.UaeBanks
import com.ivy.autocapture.parser.WalletNotifications
import com.ivy.base.legacy.Transaction
import com.ivy.base.model.TransactionType
import com.ivy.base.threading.DispatchersProvider
import com.ivy.data.db.dao.read.AccountDao
import com.ivy.data.db.dao.read.CategoryDao
import com.ivy.data.db.dao.read.SettingsDao
import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.dao.write.CapturedTransactionDao
import com.ivy.data.db.dao.write.WriteTransactionDao
import com.ivy.data.db.entity.AccountEntity
import com.ivy.data.db.entity.CapturedTransactionEntity
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.CardEndings
import com.ivy.data.repository.TransactionRepository
import com.ivy.data.repository.mapper.TransactionMapper
import com.ivy.domain.utilities.UtilityBillPlanner
import com.ivy.domain.utilities.UtilityBillReader
import com.ivy.legacy.datamodel.temp.toDomain
import com.ivy.legacy.utils.format
import com.ivy.wallet.domain.deprecated.logic.currency.ExchangeRatesLogic
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** What auto-add makes of a message: the card's account first, then the category, then the name. */
data class CapturePreview(
    val parsed: ParsedMessage,
    val account: String?,
    val category: String?,
    val title: String?,
)

/**
 * Turns bank messages into captured transactions waiting for review
 * (or adds them right away when "Add without review" is on).
 */
@Suppress("LongParameterList", "TooManyFunctions", "ReturnCount", "MagicNumber")
@Singleton
class CaptureProcessor @Inject constructor(
    private val settingsStore: AutoCaptureSettingsStore,
    private val capturedDao: CapturedTransactionDao,
    private val transactionDao: TransactionDao,
    private val transactionWriter: WriteTransactionDao,
    private val accountDao: AccountDao,
    private val categoryDao: CategoryDao,
    private val settingsDao: SettingsDao,
    private val transactionRepository: TransactionRepository,
    private val transactionMapper: TransactionMapper,
    private val exchangeRatesLogic: ExchangeRatesLogic,
    private val notifications: CaptureNotifications,
    private val utilityBills: UtilityBillReader,
    private val utilityPlanner: UtilityBillPlanner,
    private val cardBills: CardBillPlanner,
    private val dispatchers: DispatchersProvider,
) {
    private val router = BankMessageRouter()
    private val captureLock = Mutex()

    @Volatile
    private var history: History? = null

    /**
     * Reads a message without saving anything - used by "Test a message" in settings.
     * Tries every known bank so it works before any bank is selected.
     */
    suspend fun preview(sender: String, body: String): CapturePreview? {
        val config = settingsStore.current()
        val allBanks = (UaeBanks.all + UaeBanks.OTHER).map { it.id }.toSet()
        val parsed = router.parse(sender, body, allBanks, config.extraSenders)
            ?: GenericMessageParser.parse(UaeBanks.OTHER, body)
            ?: return null
        val captured = parsed.toCaptured(sender, body, Instant.now(), CapturedTransactionEntity.SOURCE_SMS)
        // pasted without its sender, the card's digits still say where it goes
        val accountId = captured.accountId
            ?: CaptureLogic.linkedAccountIdByLast4(config.links, parsed.last4).toExistingAccountId()
        val item = captured.copy(accountId = accountId).let { knownTransfer(it, parsed) ?: it }
        val categoryId = if (item.isTransfer) null else guess(item)?.categoryId
        return CapturePreview(
            parsed = parsed,
            account = transferAccounts(item) ?: accountId?.let { accountDao.findById(it) }?.name,
            category = categoryId?.let { categoryDao.findById(it) }?.name,
            title = if (item.isTransfer) null else suggestedTitle(item.copy(categoryId = categoryId)),
        )
    }

    /**
     * @return the captured item, or null if the message isn't a (new) transaction.
     */
    suspend fun onMessage(
        sender: String,
        body: String,
        receivedAt: Instant,
        source: String = CapturedTransactionEntity.SOURCE_SMS,
        notify: Boolean = true,
    ): CapturedTransactionEntity? {
        // utility bills and the utility's payment confirmations (SEWA) aren't bank transactions
        if (utilityBills.onMessage(sender, body, receivedAt)) return null
        val config = settingsStore.current()
        if (config.mode == AutoCaptureMode.Off) return null

        val bank = router.bankFor(sender, config.enabledBankIds, config.extraSenders) ?: return null
        moveAccountEndingsToLinks()
        // a card's statement isn't a transaction: it can become the card's planned payment
        if (cardBills.onMessage(bank.id, body, receivedAt)) return null
        val parsed = GenericMessageParser.parse(bank, body) ?: return null

        // SMS and Wallet notifications arrive on different threads: check-and-save one at a time
        return captureLock.withLock {
            // already captured from Google Wallet's notification
            if (reportedBy(CapturedTransactionEntity.SOURCE_NOTIFICATION, parsed, receivedAt)) {
                null
            } else {
                capture(parsed.toCaptured(sender, body, receivedAt, source), parsed, notify)
            }
        }
    }

    /**
     * A Google Wallet tap-to-pay notification. Skipped when the bank's SMS
     * for the same purchase was already captured.
     */
    suspend fun onWalletNotification(
        title: String?,
        text: String?,
        postedAt: Instant,
    ): CapturedTransactionEntity? {
        val config = settingsStore.current()
        if (config.mode == AutoCaptureMode.Off || !config.readWalletNotifications) return null
        val body = WalletNotifications.toMessage(title, text) ?: return null
        val parsed = WalletNotifications.parse(title, text) ?: return null
        moveAccountEndingsToLinks()

        return captureLock.withLock {
            if (reportedBy(CapturedTransactionEntity.SOURCE_SMS, parsed, postedAt)) {
                null
            } else {
                val source = CapturedTransactionEntity.SOURCE_NOTIFICATION
                capture(
                    parsed.toCaptured(GoogleWalletPackage, body, postedAt, source),
                    parsed,
                    notify = true,
                )
            }
        }
    }

    /** The account a text is about: its card says which (see [CaptureLogic]), else the amount can (see [cardPaid]). */
    private suspend fun accountFor(captured: CapturedTransactionEntity): UUID? {
        val links = settingsStore.current().links
        val bankId = captured.bankId
        val last4 = captured.last4
        val linked = when {
            bankId == UaeBanks.GOOGLE_WALLET.id -> CaptureLogic.linkedAccountIdByLast4(links, last4)
            captured.isCreditCard != true -> CaptureLogic.linkedAccountId(links, bankId, last4)
            else -> {
                val creditCards = creditCards()
                val cards = CaptureLogic.creditCardsAt(links, bankId, creditCards)
                if (last4 == null && cards.size > 1) {
                    captured.takeIf { it.isTransfer }?.let { cardPaid(cards, it) }
                        ?: CaptureLogic.otherCard(links, bankId, cards)
                } else {
                    CaptureLogic.linkedCardId(links, bankId, last4, creditCards)
                }
            }
        }
        return linked.toExistingAccountId()
    }

    /**
     * Which of a bank's [cards] a "payment received" that doesn't say so is about: the one your other
     * bank's text already sent it to, else the only one with that much to pay.
     */
    private suspend fun cardPaid(cards: List<String>, received: CapturedTransactionEntity): String? {
        val transfers = recent(received).filter { it.type == TransactionType.TRANSFER }
        return cards.firstOrNull { card ->
            CaptureLogic.otherHalf(received.copy(accountId = UUID.fromString(card)), transfers) != null
        } ?: cardBills.cardPaid(cards, received)
    }

    /** The texts that came in around the same time as [captured]. */
    private suspend fun recent(captured: CapturedTransactionEntity): List<CapturedTransactionEntity> =
        capturedDao.findReceivedBetween(
            captured.receivedAt.minus(PAIRING_WINDOW),
            captured.receivedAt.plus(PAIRING_WINDOW),
        )

    private suspend fun creditCards(): Set<String> = accountDao.findAll()
        .filter { it.accountType == AccountEntity.TYPE_CREDIT_CARD }
        .map { it.id.toString() }
        .toSet()

    private suspend fun String?.toExistingAccountId(): UUID? = this
        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        ?.takeIf { accountDao.findById(it) != null }

    /** Reads [body] only as a card's statement: for statements already in the inbox (see SmsInboxScanner). */
    suspend fun onCardStatement(sender: String, body: String, receivedAt: Instant) {
        val config = settingsStore.current()
        if (config.mode == AutoCaptureMode.Off) return
        val bank = router.bankFor(sender, config.enabledBankIds, config.extraSenders) ?: return
        cardBills.onMessage(bank.id, body, receivedAt)
    }

    /** Card endings used to be typed on the account too; now they live only in the bank links. */
    suspend fun moveAccountEndingsToLinks() {
        if (settingsStore.current().accountEndingsMoved) return
        val endings = accountDao.findAll()
            .associate { it.id.toString() to CardEndings.parse(it.cardEndings) }
            .filterValues { it.isNotEmpty() }
        settingsStore.update { config -> CaptureLogic.withAccountEndings(config, endings) }
    }

    /** The same purchase (amount, currency and card when known) already came in from [source]. */
    private suspend fun reportedBy(source: String, parsed: ParsedMessage, at: Instant): Boolean =
        capturedDao.countFromSourceBetween(
            source = source,
            amount = parsed.amount,
            currency = parsed.currency,
            last4 = parsed.last4,
            from = at.minus(SAME_PURCHASE_WINDOW),
            to = at.plus(SAME_PURCHASE_WINDOW),
        ) > 0

    private suspend fun ParsedMessage.toCaptured(
        sender: String,
        body: String,
        receivedAt: Instant,
        source: String,
    ): CapturedTransactionEntity = CapturedTransactionEntity(
        source = source,
        sender = sender,
        rawText = body,
        bankId = bankId,
        type = if (direction == Direction.Debit) TransactionType.EXPENSE else TransactionType.INCOME,
        amount = amount,
        currency = currency,
        merchant = merchant,
        last4 = last4,
        isCreditCard = isCreditCard,
        receivedAt = receivedAt,
        accountId = null,
        categoryId = null,
        status = CapturedTransactionEntity.STATUS_PENDING,
        transactionId = null,
        fingerprint = CaptureLogic.fingerprint(sender, body),
        isTransfer = isTransfer,
    ).let { it.copy(accountId = accountFor(it)) }

    @Suppress("LongMethod")
    private suspend fun capture(
        captured: CapturedTransactionEntity,
        parsed: ParsedMessage,
        notify: Boolean,
    ): CapturedTransactionEntity? {
        val config = settingsStore.current()
        val receivedAt = captured.receivedAt
        // Wallet texts have no date or balance, so an identical one later is a new purchase;
        // bank SMS are only re-delivered / re-scanned within a short time
        val window = if (captured.source == CapturedTransactionEntity.SOURCE_NOTIFICATION) {
            SAME_NOTIFICATION_WINDOW
        } else {
            SAME_MESSAGE_WINDOW
        }
        val seen = capturedDao.countByFingerprintBetween(
            fingerprint = captured.fingerprint,
            from = receivedAt.minus(window),
            to = receivedAt.plus(window),
        )
        if (seen > 0) return null

        // the utility's confirmation already marked its bill paid: this text is that same payment
        if (captured.type == TransactionType.EXPENSE) {
            utilityPlanner.recordedPayment(parsed.merchant, parsed.amount, receivedAt)?.let { payment ->
                utilityPlanner.paidFrom(payment, captured.accountId)
                capturedDao.save(
                    captured.copy(status = CapturedTransactionEntity.STATUS_MERGED, transactionId = payment.id)
                )
                return null
            }
        }

        // the other message about the same money between your accounts came in already
        CaptureLogic.otherHalf(captured, recent(captured))?.let { other ->
            CaptureLogic.transferAccounts(captured, other)?.let { (from, to) ->
                return joinTransfer(captured, other, from, to, notify)
            }
        }

        val item = knownTransfer(captured, parsed) ?: captured
        capturedDao.save(item)

        // the card is known: next what you use it for there
        val guess = if (item.isTransfer) null else guess(item)
        val addedId = if (config.addWithoutReview && item.readyToAdd() && !isPossibleDuplicate(item)) {
            addAsCaptured(item, guess?.categoryId)
        } else {
            null
        }
        if (notify) {
            // not sure what it was: the notification asks
            val choices = categoryChoices(guess)
            if (addedId != null) {
                val title = transactionDao.findById(addedId)?.title ?: transferAccounts(item)
                notifications.added(item, title, choices)
            } else {
                notifyWaiting(item, choices)
            }
        }
        return item
    }

    /**
     * [new] and [other] are the two messages about the same money moving [from] one of your
     * accounts [to] another (the bank's card payment and the card's "payment received", a
     * top-up and its card charge). Keeps one transfer; the second message is only marked seen.
     */
    @Suppress("LongParameterList")
    private suspend fun joinTransfer(
        new: CapturedTransactionEntity,
        other: CapturedTransactionEntity,
        from: UUID,
        to: UUID,
        notify: Boolean,
    ): CapturedTransactionEntity {
        capturedDao.save(
            new.copy(status = CapturedTransactionEntity.STATUS_MERGED, transactionId = other.transactionId)
        )
        if (other.type == TransactionType.TRANSFER) return other

        val transfer = other.asTransfer(from, to).copy(merchant = other.merchant ?: new.merchant)
        val addedId = other.transactionId
        if (other.status == CapturedTransactionEntity.STATUS_ADDED && addedId != null) {
            // it was added on its own as a spend or an income: that transaction becomes the transfer
            turnIntoTransfer(addedId, other, from, to)
            capturedDao.save(transfer)
            return transfer
        }

        capturedDao.save(transfer)
        val added = settingsStore.current().addWithoutReview && !isPossibleDuplicate(transfer) &&
            addAsCaptured(transfer) != null
        if (!added && notify) notifyWaiting(transfer)
        return transfer
    }

    /** Makes the transaction added from one message the transfer [from] -> [to] it turned out to be. */
    private suspend fun turnIntoTransfer(transactionId: UUID, added: CapturedTransactionEntity, from: UUID, to: UUID) {
        val transaction = transactionDao.findById(transactionId) ?: return
        val baseCurrency = settingsDao.findFirst().currency
        val fromCurrency = accountDao.findById(from)?.currency ?: baseCurrency
        val toCurrency = accountDao.findById(to)?.currency ?: baseCurrency
        // the amount is in the currency of the account it was added to
        val (amount, toAmount) = if (transaction.accountId == from) {
            transaction.amount to convert(transaction.amount, fromCurrency, toCurrency, baseCurrency)
        } else {
            convert(transaction.amount, toCurrency, fromCurrency, baseCurrency) to transaction.amount
        }
        val transfer = transaction.copy(
            type = TransactionType.TRANSFER,
            accountId = from,
            amount = amount,
            toAccountId = to,
            toAmount = toAmount,
            categoryId = null,
            // transfers don't need a name: drop the one auto-add gave it
            title = transaction.title.takeUnless { it == suggestedTitle(added) },
        )
        transactionWriter.save(transfer)
        cardBills.onPayment(transfer)
    }

    private suspend fun addAsCaptured(item: CapturedTransactionEntity, categoryId: UUID? = null): UUID? {
        val accountId = item.accountId ?: return null
        return add(
            captured = item,
            accountId = accountId,
            categoryId = categoryId,
            title = null,
            toAccountId = item.toAccountId,
        )
    }

    /**
     * [captured] as a transfer between your accounts, when one text is enough to know both:
     * - a top-up names the card it came from ("using card ending 1234");
     * - your bank's "card payment" is for the only card with exactly that much to pay. The card's own
     *   text can take a day, and joins the transfer when it comes.
     */
    private suspend fun knownTransfer(
        captured: CapturedTransactionEntity,
        parsed: ParsedMessage,
    ): CapturedTransactionEntity? {
        val accountId = captured.accountId ?: return null
        val moneyIn = captured.type == TransactionType.INCOME
        val otherId = if (moneyIn) {
            CaptureLogic.linkedAccountIdByLast4(settingsStore.current().links, parsed.otherLast4)
        } else {
            captured.takeIf(CaptureLogic::paysCard)?.let { cardBills.cardPaid(creditCards(), it) }
        }.toExistingAccountId()?.takeIf { it != accountId } ?: return null
        val (from, to) = if (moneyIn) otherId to accountId else accountId to otherId
        return captured.asTransfer(from, to)
    }

    /** "Current account → ADIB card" for a transfer. */
    private suspend fun transferAccounts(item: CapturedTransactionEntity): String? =
        listOf(item.accountId, item.toAccountId)
            .mapNotNull { id -> id?.let { accountDao.findById(it) }?.name }
            .takeIf { item.type == TransactionType.TRANSFER }
            ?.joinToString(" → ")

    private suspend fun notifyWaiting(
        item: CapturedTransactionEntity,
        choices: List<CategoryChoice> = emptyList(),
    ) = notifications.waiting(item, transferAccounts(item), choices)

    private fun CapturedTransactionEntity.asTransfer(from: UUID, to: UUID): CapturedTransactionEntity = copy(
        type = TransactionType.TRANSFER,
        accountId = from,
        toAccountId = to,
        categoryId = null,
        isTransfer = true,
    )

    /** A transfer needs both accounts; a lone card payment waits in review for its other half. */
    private fun CapturedTransactionEntity.readyToAdd(): Boolean = accountId != null &&
        if (type == TransactionType.TRANSFER) toAccountId != null else !isTransfer

    /**
     * Creates the real transaction from a captured item and remembers the
     * user's choices for next time.
     */
    @Suppress("LongMethod")
    suspend fun add(
        captured: CapturedTransactionEntity,
        accountId: UUID,
        categoryId: UUID?,
        title: String?,
        /** Makes it a transfer from [accountId] to this account. */
        toAccountId: UUID? = null,
        /** Your own words about it, e.g. typed in reply to its notification. */
        note: String? = captured.note,
    ): UUID? {
        val account = accountDao.findById(accountId) ?: return null
        val toAccount = toAccountId?.let { accountDao.findById(it) ?: return null }
        val baseCurrency = settingsDao.findFirst().currency
        val accountCurrency = account.currency ?: baseCurrency
        val toCurrency = toAccount?.let { it.currency ?: baseCurrency }
        // without a rate the amount would be copied 1:1 (USD 100 -> AED 100): keep it for review
        val currencies = listOfNotNull(accountCurrency, toCurrency)
        if (currencies.any { !exchangeRatesLogic.canConvert(baseCurrency, captured.currency, it) }) return null
        // a double tap or "Add all" twice must not create two transactions
        if (capturedDao.claimPending(captured.id, CapturedTransactionEntity.STATUS_ADDING) == 0) return null
        val amount = convert(captured.amount, captured.currency, accountCurrency, baseCurrency)
        val type = when {
            toAccount != null -> TransactionType.TRANSFER
            // a joined transfer you said isn't one: money left the account
            captured.type == TransactionType.TRANSFER -> TransactionType.EXPENSE
            else -> captured.type
        }
        // a transfer doesn't need a name; anything else gets the one you used last time
        val finalTitle = title?.takeIf { it.isNotBlank() }
            ?: suggestedTitle(captured.copy(accountId = accountId, categoryId = categoryId))
                .takeIf { toAccount == null }

        val transactionId = UUID.randomUUID()
        // the item is claimed now: whatever happens, don't leave it stuck as "adding"
        val saved = runCatching {
            Transaction(
                accountId = accountId,
                type = type,
                amount = amount.toBigDecimal(),
                toAccountId = toAccountId,
                toAmount = (toCurrency?.let { convert(captured.amount, captured.currency, it, baseCurrency) } ?: amount)
                    .toBigDecimal(),
                title = finalTitle,
                // the description is the user's own note; the bank's wording goes in bank details
                description = note?.trim()?.takeIf { it.isNotEmpty() },
                bankDetails = bankDetails(captured, accountCurrency),
                dateTime = captured.receivedAt,
                categoryId = categoryId.takeIf { toAccount == null },
                isSynced = false,
                id = transactionId,
            ).toDomain(transactionMapper)?.let {
                transactionRepository.save(it)
                true
            } ?: false
        }.getOrElse {
            Timber.e(it, "Saving captured ${captured.id} failed")
            false
        }
        if (!saved) {
            Timber.e("Couldn't create transaction from captured ${captured.id}")
            capturedDao.updateStatus(captured.id, CapturedTransactionEntity.STATUS_PENDING, null)
            return null
        }

        // remembered as added the way it was (a transfer's other message can still join it)
        capturedDao.save(
            captured.copy(
                type = type,
                accountId = accountId,
                toAccountId = toAccountId,
                categoryId = categoryId,
                status = CapturedTransactionEntity.STATUS_ADDED,
                transactionId = transactionId,
                note = note,
            )
        )
        history = null
        notifications.dismiss(captured.id)
        rememberCard(captured, accountId, toAccountId)
        // paying a card can pay its planned bill
        cardBills.onAdded(transactionId)
        return transactionId
    }

    /**
     * Whether choosing [accountId] for [captured] links its card to that account: a card that isn't
     * linked yet (a new supplementary card, a second card, a replaced one) is only asked about once.
     */
    suspend fun remembersCard(captured: CapturedTransactionEntity, accountId: UUID): Boolean {
        // a joined transfer is two texts, about two of your accounts
        if (accountId == captured.accountId || captured.type == TransactionType.TRANSFER) return false
        val config = settingsStore.current()
        return withCard(config, captured, accountId, accountIds()) != config
    }

    /** [captured] was added to [accountId], or as a transfer from it [to] another account. */
    private suspend fun rememberCard(captured: CapturedTransactionEntity, accountId: UUID, to: UUID?) {
        // a card's "payment received" is about the account the money reached
        val cardAccountId = to?.takeIf { captured.type == TransactionType.INCOME } ?: accountId
        if (!remembersCard(captured, cardAccountId)) return
        val accounts = accountIds()
        settingsStore.update { config -> withCard(config, captured, cardAccountId, accounts) }
        onCardsLinked()
    }

    private fun withCard(
        config: AutoCaptureConfig,
        captured: CapturedTransactionEntity,
        accountId: UUID,
        accounts: Set<String>,
    ): AutoCaptureConfig =
        CaptureLogic.withCard(config, captured.bankId, captured.last4, accountId.toString(), accounts)

    private suspend fun accountIds(): Set<String> = accountDao.findAll().map { it.id.toString() }.toSet()

    /** Cards were linked: the transactions of those cards that wait for review go to their account. */
    suspend fun onCardsLinked() {
        capturedDao.findPending()
            .filter { it.type != TransactionType.TRANSFER && (it.accountId == null || it.last4 != null) }
            .forEach { waiting ->
                val accountId = accountFor(waiting)
                if (accountId != null && accountId != waiting.accountId) {
                    capturedDao.updatePendingAccount(waiting.id, accountId)
                }
            }
    }

    /**
     * A note typed in reply to a transaction's notification: its description once it's added,
     * or right away when it already was.
     */
    suspend fun addNote(capturedId: UUID, note: String) {
        val captured = capturedDao.findById(capturedId) ?: return
        val transaction = captured.transactionId?.let { transactionDao.findById(it) }
        if (transaction != null) {
            transactionWriter.save(transaction.copy(description = withNote(transaction.description, note)))
        } else {
            capturedDao.save(captured.copy(note = withNote(captured.note, note)))
        }
        notifications.noteSaved(captured, note)
    }

    private fun withNote(existing: String?, note: String): String =
        listOfNotNull(existing?.takeIf { it.isNotBlank() }, note).joinToString("\n")

    private suspend fun convert(amount: Double, from: String, to: String, baseCurrency: String): Double =
        if (from.equals(to, ignoreCase = true)) {
            amount
        } else {
            exchangeRatesLogic.convertAmount(
                baseCurrency = baseCurrency,
                amount = amount,
                fromCurrency = from,
                toCurrency = to
            ).toBigDecimal().setScale(2, RoundingMode.HALF_UP).toDouble()
        }

    /**
     * The category for [captured] when it's on [accountId]: the one you picked on its notification,
     * else what that card is used for there (see [PurchaseGuess.category]).
     */
    suspend fun suggestedCategory(captured: CapturedTransactionEntity, accountId: UUID?): UUID? =
        captured.categoryId ?: guess(captured.copy(accountId = accountId))?.categoryId

    /** What you'd call this purchase, going by its category: see [PurchaseGuess.title]. */
    suspend fun suggestedTitle(captured: CapturedTransactionEntity): String? {
        val purchase = purchase(captured)
        val history = history(except = captured.transactionId)
        return withContext(dispatchers.default) { PurchaseGuess.title(purchase, captured.categoryId, history) }
    }

    private suspend fun guess(captured: CapturedTransactionEntity): PurchaseGuess.Guess? {
        val purchase = purchase(captured)
        val history = history(except = captured.transactionId)
        val categories = categoryDao.findAll().associate { it.id to it.name }
        return withContext(dispatchers.default) { PurchaseGuess.category(purchase, history, categories) }
    }

    /** [captured] as the guess reads it: the amount in the account's currency, like your past ones. */
    private suspend fun purchase(captured: CapturedTransactionEntity): NewPurchase {
        val baseCurrency = settingsDao.findFirst().currency
        val currency = captured.accountId?.let { accountDao.findById(it) }?.currency ?: baseCurrency
        val hasRate = exchangeRatesLogic.canConvert(baseCurrency, captured.currency, currency)
        return NewPurchase(
            type = captured.type,
            accountId = captured.accountId,
            amount = if (hasRate) {
                convert(captured.amount, captured.currency, currency, baseCurrency)
            } else {
                captured.amount
            },
            at = captured.receivedAt,
            merchant = captured.merchant,
        )
    }

    /**
     * Your spending and income of the last years, [except] the transaction in question. Read once
     * for the many messages of an inbox scan or the review list.
     */
    private suspend fun history(except: UUID?): List<PastPurchase> {
        val now = Instant.now()
        val known = history?.takeIf { it.readAt.plus(HISTORY_KEPT).isAfter(now) }
            ?: History(
                readAt = now,
                purchases = transactionDao.findAllBetween(now.minus(HISTORY), now.plus(PAIRING_WINDOW))
                    .filter { it.type != TransactionType.TRANSFER }
                    .mapNotNull { it.toPastPurchase() },
            ).also { history = it }
        return known.purchases.filter { it.id != except }
    }

    private class History(val readAt: Instant, val purchases: List<PastPurchase>)

    private fun TransactionEntity.toPastPurchase(): PastPurchase? = dateTime?.let { at ->
        PastPurchase(
            id = id,
            type = type,
            accountId = accountId,
            categoryId = categoryId,
            amount = amount,
            at = at,
            merchant = bankDetails?.substringBefore(DETAILS_SEPARATOR),
            title = title,
        )
    }

    /** When the guess isn't sure: it and the next most likely, to pick on the notification. */
    private suspend fun categoryChoices(guess: PurchaseGuess.Guess?): List<CategoryChoice> {
        val runnerUp = guess?.runnerUp?.takeUnless { guess.sure } ?: return emptyList()
        return listOf(guess.categoryId, runnerUp).mapNotNull { id ->
            categoryDao.findById(id)?.let { CategoryChoice(id, it.name) }
        }
    }

    private suspend fun choicesFor(item: CapturedTransactionEntity): List<CategoryChoice> =
        if (item.isTransfer || item.type == TransactionType.TRANSFER) emptyList() else categoryChoices(guess(item))

    /**
     * A category picked on the notification: the transaction gets it (or the one waiting for
     * review), with the name you gave such a purchase there unless you renamed it.
     */
    suspend fun chooseCategory(capturedId: UUID, categoryId: UUID) {
        val captured = capturedDao.findById(capturedId) ?: return
        val chosen = captured.copy(categoryId = categoryId)
        captured.transactionId?.let { transactionDao.findById(it) }?.let { transaction ->
            val renamed = transaction.title != suggestedTitle(captured)
            transactionWriter.save(
                transaction.copy(
                    categoryId = categoryId,
                    title = if (renamed) transaction.title else suggestedTitle(chosen) ?: transaction.title,
                )
            )
        }
        capturedDao.save(chosen)
        history = null
        notifications.categoryChosen(chosen, categoryDao.findById(categoryId)?.name.orEmpty())
    }

    /** "SNOWFLAKE ICE CREAM CO LLC", plus the original amount when it was in another currency. */
    private fun bankDetails(captured: CapturedTransactionEntity, accountCurrency: String): String? {
        val foreignAmount = "${captured.currency} ${captured.amount.format(captured.currency)}"
            .takeUnless { captured.currency.equals(accountCurrency, ignoreCase = true) }
        return listOfNotNull(captured.merchant, foreignAmount).joinToString(DETAILS_SEPARATOR).ifEmpty { null }
    }

    /**
     * Before v1.0.3 auto-add wrote the bank into the description ("Emirates Islamic ··1234").
     * Moves that out, unless the user changed it, so the description is theirs again, and keeps
     * the shop's name in bank details. Runs once.
     */
    suspend fun moveBankNamesOutOfDescriptions() {
        if (settingsStore.current().bankDetailsMoved) return
        capturedDao.findAdded().forEach { captured ->
            val transaction = captured.transactionId?.let { transactionDao.findById(it) } ?: return@forEach
            val accountCurrency = accountDao.findById(transaction.accountId)?.currency
                ?: settingsDao.findFirst().currency
            val moved = transaction.copy(
                description = transaction.description
                    .takeUnless { it == oldGeneratedDescription(captured, accountCurrency) },
                bankDetails = transaction.bankDetails ?: bankDetails(captured, accountCurrency),
            )
            if (moved != transaction) transactionWriter.save(moved)
        }
        settingsStore.update { it.copy(bankDetailsMoved = true) }
    }

    private fun oldGeneratedDescription(captured: CapturedTransactionEntity, accountCurrency: String): String =
        buildString {
            append(UaeBanks.byId(captured.bankId)?.displayName ?: captured.bankId)
            captured.last4?.let { append(" ··").append(it) }
            if (!captured.currency.equals(accountCurrency, ignoreCase = true)) {
                append(DETAILS_SEPARATOR).append(captured.currency).append(' ')
                    .append(captured.amount.format(captured.currency))
            }
        }

    /** true when the item is in a foreign currency and there's no exchange rate to convert it yet. */
    suspend fun missingRate(captured: CapturedTransactionEntity, accountId: UUID?): Boolean {
        val account = accountId?.let { accountDao.findById(it) } ?: return false
        val baseCurrency = settingsDao.findFirst().currency
        return !exchangeRatesLogic.canConvert(baseCurrency, captured.currency, account.currency ?: baseCurrency)
    }

    suspend fun dismiss(capturedId: UUID) {
        capturedDao.updateStatus(capturedId, CapturedTransactionEntity.STATUS_DISMISSED, null)
        notifications.dismiss(capturedId)
    }

    /** Same amount within a day of an existing transaction = likely already entered manually. */
    suspend fun isPossibleDuplicate(captured: CapturedTransactionEntity): Boolean {
        val window = Duration.ofHours(36)
        return transactionDao.findAllBetween(
            startDate = captured.receivedAt.minus(window),
            endDate = captured.receivedAt.plus(window)
        ).any { trn ->
            val isTransfer = trn.type == TransactionType.TRANSFER
            val sameAccount = captured.accountId == null || trn.accountId == captured.accountId
            when {
                // a "payment received" can be a transfer you have, even one to another card by mistake
                isTransfer && captured.isTransfer && captured.type == TransactionType.INCOME ->
                    abs((trn.toAmount ?: trn.amount) - captured.amount) < 0.01

                trn.type == captured.type || isTransfer && captured.isTransfer ->
                    sameAccount && abs(trn.amount - captured.amount) < 0.01

                else -> false
            }
        }
    }

    /**
     * After a scheduled check: one notification per transaction when there's one (with "Add note"),
     * a summary when several wait for review.
     */
    suspend fun notifyFound(found: List<CapturedTransactionEntity>) {
        val current = found.mapNotNull { capturedDao.findById(it.id) }
        val waiting = current.filter { it.status == CapturedTransactionEntity.STATUS_PENDING }
        val added = current.filter {
            it.status == CapturedTransactionEntity.STATUS_ADDED && it.type != TransactionType.TRANSFER
        }
        when {
            waiting.size > 1 -> notifications.waitingCount(waiting.size)
            waiting.size == 1 -> waiting.first().let { item -> notifyWaiting(item, choicesFor(item)) }
            added.size == 1 -> added.first().let { item ->
                val title = item.transactionId?.let { transactionDao.findById(it)?.title }
                notifications.added(item, title, choicesFor(item))
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_REVIEW = "open_auto_capture_review"
        private val SAME_PURCHASE_WINDOW: Duration = Duration.ofMinutes(15)
        private val SAME_NOTIFICATION_WINDOW: Duration = Duration.ofMinutes(2)
        private val SAME_MESSAGE_WINDOW: Duration = Duration.ofDays(1)
        private const val DETAILS_SEPARATOR = " · "

        /** How far back past purchases are looked at. */
        private val HISTORY: Duration = Duration.ofDays(3 * 365)

        /** What you change elsewhere in the app counts after this long at the latest. */
        private val HISTORY_KEPT: Duration = Duration.ofSeconds(30)

        /** How far apart the two messages about one transfer can be (see [CaptureLogic.otherHalf]). */
        private val PAIRING_WINDOW: Duration = Duration.ofDays(3)
    }
}
