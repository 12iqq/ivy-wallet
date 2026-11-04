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
import timber.log.Timber
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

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
) {
    private val router = BankMessageRouter()
    private val captureLock = Mutex()

    /**
     * Parses without saving anything - used by "Test a message" in settings.
     * Tries every known bank so it works before any bank is selected.
     */
    fun preview(sender: String, body: String): ParsedMessage? {
        val config = settingsStore.current()
        val allBanks = (UaeBanks.all + UaeBanks.OTHER).map { it.id }.toSet()
        return router.parse(sender, body, allBanks, config.extraSenders)
            ?: GenericMessageParser.parse(UaeBanks.OTHER, body)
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
        val links = settingsStore.current().links
        val linkedAccountId = if (parsed.isCreditCard == true) {
            CaptureLogic.linkedCardId(links, parsed.bankId, parsed.last4, creditCardIds())
        } else {
            CaptureLogic.linkedAccountId(links, parsed.bankId, parsed.last4)
        }

        // SMS and Wallet notifications arrive on different threads: check-and-save one at a time
        return captureLock.withLock {
            // already captured from Google Wallet's notification
            if (reportedBy(CapturedTransactionEntity.SOURCE_NOTIFICATION, parsed, receivedAt)) {
                null
            } else {
                capture(
                    sender = sender,
                    body = body,
                    receivedAt = receivedAt,
                    source = source,
                    notify = notify,
                    parsed = parsed,
                    linkedAccountId = linkedAccountId,
                )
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
        val links = settingsStore.current().links

        return captureLock.withLock {
            if (reportedBy(CapturedTransactionEntity.SOURCE_SMS, parsed, postedAt)) {
                null
            } else {
                capture(
                    sender = GoogleWalletPackage,
                    body = body,
                    receivedAt = postedAt,
                    source = CapturedTransactionEntity.SOURCE_NOTIFICATION,
                    notify = true,
                    parsed = parsed,
                    linkedAccountId = CaptureLogic.linkedAccountIdByLast4(links, parsed.last4),
                )
            }
        }
    }

    private suspend fun creditCardIds(): Set<String> = accountDao.findAll()
        .filter { it.accountType == AccountEntity.TYPE_CREDIT_CARD }
        .map { it.id.toString() }
        .toSet()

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

    @Suppress("LongParameterList", "LongMethod")
    private suspend fun capture(
        sender: String,
        body: String,
        receivedAt: Instant,
        source: String,
        notify: Boolean,
        parsed: ParsedMessage,
        linkedAccountId: String?,
    ): CapturedTransactionEntity? {
        val config = settingsStore.current()
        val fingerprint = CaptureLogic.fingerprint(sender, body)
        // Wallet texts have no date or balance, so an identical one later is a new purchase;
        // bank SMS are only re-delivered / re-scanned within a short time
        val window = if (source == CapturedTransactionEntity.SOURCE_NOTIFICATION) {
            SAME_NOTIFICATION_WINDOW
        } else {
            SAME_MESSAGE_WINDOW
        }
        if (capturedDao.countByFingerprintBetween(fingerprint, receivedAt.minus(window), receivedAt.plus(window)) > 0) {
            return null
        }

        val accountId = linkedAccountId.toExistingAccountId()
        val type = if (parsed.direction == Direction.Debit) TransactionType.EXPENSE else TransactionType.INCOME
        // what you bought there for about as much before, else the category you gave the shop last
        // time, else the one of a transaction titled like it
        val guess = PurchaseGuess.guess(pastPurchases(parsed.merchant, type), parsed.amount)
        val categoryId = guess?.categoryId ?: (
            lastTransactionAt(parsed.merchant, parsed.amount)
                ?: lastTransactionTitledLike(parsed.merchant)
            )?.categoryId

        val captured = CapturedTransactionEntity(
            source = source,
            sender = sender,
            rawText = body,
            bankId = parsed.bankId,
            type = type,
            amount = parsed.amount,
            currency = parsed.currency,
            merchant = parsed.merchant,
            last4 = parsed.last4,
            isCreditCard = parsed.isCreditCard,
            receivedAt = receivedAt,
            accountId = accountId,
            categoryId = categoryId,
            status = CapturedTransactionEntity.STATUS_PENDING,
            transactionId = null,
            fingerprint = fingerprint,
            isTransfer = parsed.isTransfer,
        )

        // the utility's confirmation already marked its bill paid: this text is that same payment
        if (captured.type == TransactionType.EXPENSE) {
            utilityPlanner.recordedPayment(parsed.merchant, parsed.amount, receivedAt)?.let { payment ->
                utilityPlanner.paidFrom(payment, accountId)
                capturedDao.save(
                    captured.copy(status = CapturedTransactionEntity.STATUS_MERGED, transactionId = payment.id)
                )
                return null
            }
        }

        // the other message about the same money between your accounts came in already
        val recent = capturedDao.findReceivedBetween(receivedAt.minus(PAIRING_WINDOW), receivedAt.plus(PAIRING_WINDOW))
        CaptureLogic.otherHalf(captured, recent)?.let { other ->
            CaptureLogic.transferAccounts(captured, other)?.let { (from, to) ->
                return joinTransfer(captured, other, from, to, notify)
            }
        }

        val fromCard = CaptureLogic.linkedAccountIdByLast4(config.links, parsed.otherLast4).toExistingAccountId()
        val item = topUpFrom(captured, fromCard) ?: captured
        capturedDao.save(item)

        val addedId = if (config.addWithoutReview && item.readyToAdd() && !isPossibleDuplicate(item)) {
            addAsCaptured(item)
        } else {
            null
        }
        if (notify) {
            // not sure what it was: the notification asks
            val choices = if (item.isTransfer) emptyList() else categoryChoices(guess)
            if (addedId != null) {
                notifications.added(item, transactionDao.findById(addedId)?.title, choices)
            } else {
                notifications.waiting(item, choices)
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
        if (!added && notify) notifications.waiting(transfer)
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

    private suspend fun addAsCaptured(item: CapturedTransactionEntity): UUID? {
        val accountId = item.accountId ?: return null
        return add(
            captured = item,
            accountId = accountId,
            categoryId = item.categoryId,
            title = null,
            toAccountId = item.toAccountId,
        )
    }

    /** A top-up names the card it came from ("using card ending 1234"): a transfer from that card's account. */
    private fun topUpFrom(captured: CapturedTransactionEntity, cardAccountId: UUID?): CapturedTransactionEntity? {
        val accountId = captured.accountId ?: return null
        if (captured.type != TransactionType.INCOME || cardAccountId == null || cardAccountId == accountId) return null
        return captured.asTransfer(from = cardAccountId, to = accountId)
    }

    private suspend fun String?.toExistingAccountId(): UUID? = this
        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        ?.takeIf { accountDao.findById(it) != null }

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
            ?: suggestedTitle(captured.copy(categoryId = categoryId)).takeIf { toAccount == null }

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
                status = CapturedTransactionEntity.STATUS_ADDED,
                transactionId = transactionId,
                note = note,
            )
        )
        notifications.dismiss(captured.id)
        // paying a card can pay its planned bill
        cardBills.onAdded(transactionId)
        return transactionId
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
     * What you called a purchase like this there - learned from your own transactions, so
     * renaming one anywhere in the app teaches it: of the same category, for about as much
     * ("Fuel" or "Snacks" at a petrol station). Else what you called the shop last time, else
     * your title that names the shop ("Nesto" for NESTO CENTER LLC), else the bank's name made
     * readable.
     */
    suspend fun suggestedTitle(captured: CapturedTransactionEntity): String? {
        val past = pastPurchases(captured.merchant, captured.type, exclude = captured.transactionId)
        val sameCategory = captured.categoryId?.let { id -> past.filter { it.categoryId == id } }.orEmpty()
        val like = PurchaseGuess.guess(sameCategory.ifEmpty { past }, captured.amount)?.like
        return like?.title?.takeIf { it.isNotBlank() }
            ?: lastTransactionAt(captured.merchant, captured.amount)?.title?.takeIf { it.isNotBlank() }
            ?: lastTransactionTitledLike(captured.merchant)?.title
            ?: captured.merchant?.let(MerchantNames::tidy)
    }

    /**
     * Your past purchases of [type] at the shop the bank calls [merchant], newest first: at the
     * very same shop, or elsewhere in its chain ("EMARAT 7225 AL TERHAB" for "Emarat - Atrium C-Stor").
     */
    private suspend fun pastPurchases(
        merchant: String?,
        type: TransactionType,
        exclude: UUID? = null,
    ): List<PurchaseGuess.Past<TransactionEntity>> {
        val key = MerchantNames.key(merchant) ?: return emptyList()
        return transactionDao.findAllByBankDetailsMatchingPattern("%${key.substringBefore(' ')}%")
            .asSequence()
            .filter { it.type == type && it.id != exclude }
            .mapNotNull { trn ->
                val categoryId = trn.categoryId ?: return@mapNotNull null
                val known = MerchantNames.key(trn.bankDetails?.substringBefore(DETAILS_SEPARATOR))
                    ?: return@mapNotNull null
                val weight = when {
                    MerchantNames.sameShop(known, key) -> SAME_SHOP_WEIGHT
                    MerchantNames.sameChain(known, key) -> SAME_CHAIN_WEIGHT
                    else -> return@mapNotNull null
                }
                PurchaseGuess.Past(trn, categoryId, trn.amount, weight)
            }
            .take(HISTORY)
            .toList()
    }

    /** When the guess isn't sure: it and the next most likely, to pick on the notification. */
    private suspend fun categoryChoices(guess: PurchaseGuess.Guess<TransactionEntity>?): List<CategoryChoice> {
        val runnerUp = guess?.runnerUp?.takeUnless { guess.sure } ?: return emptyList()
        return listOf(guess.categoryId, runnerUp).mapNotNull { id ->
            categoryDao.findById(id)?.let { CategoryChoice(id, it.name) }
        }
    }

    private suspend fun choicesFor(item: CapturedTransactionEntity): List<CategoryChoice> =
        if (item.isTransfer || item.type == TransactionType.TRANSFER) {
            emptyList()
        } else {
            val past = pastPurchases(item.merchant, item.type, exclude = item.transactionId)
            categoryChoices(PurchaseGuess.guess(past, item.amount))
        }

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
        notifications.categoryChosen(chosen, categoryDao.findById(categoryId)?.name.orEmpty())
    }

    /**
     * Your most recent transaction at the shop the bank calls [merchant]. The same wording can
     * mean different things ("Inward Clearing Debit" is any cheque), so one for the same
     * [amount] comes first: the same rent cheque, the same salary.
     */
    private suspend fun lastTransactionAt(merchant: String?, amount: Double): TransactionEntity? {
        val key = MerchantNames.key(merchant) ?: return null
        val atShop = transactionDao.findAllByBankDetailsMatchingPattern("%${key.substringBefore(' ')}%")
            .filter { trn ->
                val known = MerchantNames.key(trn.bankDetails?.substringBefore(DETAILS_SEPARATOR))
                known != null && MerchantNames.sameShop(known, key)
            }
        return atShop.firstOrNull { abs(it.amount - amount) < SAME_AMOUNT } ?: atShop.firstOrNull()
    }

    /** Your most recent transaction titled like the shop: "Nesto" for NESTO CENTER LLC. */
    private suspend fun lastTransactionTitledLike(merchant: String?): TransactionEntity? {
        val key = MerchantNames.key(merchant) ?: return null
        val start = key.substringBefore(' ').takeIf { it.length >= TITLE_START }?.take(TITLE_START) ?: return null
        val matches = transactionDao.findAllByTitleMatchingPattern("%$start%").mapNotNull { trn ->
            val score = trn.title?.let { MerchantNames.titleMatch(it, key) } ?: 0
            if (score > 0) trn to score else null
        }
        // the title that names the most of the shop, then the most recent
        val best = compareBy<Pair<TransactionEntity, Int>> { it.second }.thenBy { it.first.dateTime ?: Instant.EPOCH }
        return matches.maxWithOrNull(best)?.first
    }

    /** "GALADARI ICE CREAM CO LLC", plus the original amount when it was in another currency. */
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
            trn.type == captured.type &&
                abs(trn.amount - captured.amount) < 0.01 &&
                (captured.accountId == null || trn.accountId == captured.accountId)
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
            waiting.size == 1 -> waiting.first().let { item -> notifications.waiting(item, choicesFor(item)) }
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
        private const val SAME_AMOUNT = 0.01

        /** Letters of a shop's name to look titles up by ("bay" finds "Baybites" and "Bay Bites"). */
        private const val TITLE_START = 3

        /** A purchase at the very same shop says more about a new one than one elsewhere in the chain. */
        private const val SAME_SHOP_WEIGHT = 2.0
        private const val SAME_CHAIN_WEIGHT = 1.0

        /** How many past purchases at a shop are looked at, newest first. */
        private const val HISTORY = 60

        /** How far apart the two messages about one transfer can be (see [CaptureLogic.otherHalf]). */
        private val PAIRING_WINDOW: Duration = Duration.ofDays(3)
    }
}
