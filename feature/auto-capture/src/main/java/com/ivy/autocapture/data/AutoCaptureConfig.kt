package com.ivy.autocapture.data

import com.ivy.autocapture.parser.UaeBanks
import com.ivy.base.model.TransactionType
import com.ivy.data.db.entity.CapturedTransactionEntity
import kotlinx.serialization.Serializable
import java.time.Duration
import java.util.UUID
import kotlin.math.abs

@Serializable
enum class AutoCaptureMode {
    Off,
    Sms,
    Statement,
    Both;

    val readsSms: Boolean get() = this == Sms || this == Both
    val importsStatements: Boolean get() = this == Statement || this == Both
}

/** How new bank SMS are picked up. */
@Serializable
enum class SmsCheck(val hours: Int) {
    /** Android wakes the app briefly for each incoming SMS. */
    OnArrival(hours = 0),
    Hourly(hours = 1),
    Every3Hours(hours = 3),
    Every6Hours(hours = 6),
    Every12Hours(hours = 12),
    Daily(hours = 24);

    /** The app stays closed and reads new SMS from the inbox every [hours]. */
    val scheduled: Boolean get() = this != OnArrival
}

/**
 * Links messages of a bank (optionally a specific card/account by its last 4 digits)
 * to an Ivy Wallet account. Several cards can go to one account: a supplementary card
 * shares the main card's limit and statement.
 */
@Serializable
data class CardLink(
    val bankId: String,
    val last4: String?,
    val accountId: String,
)

@Suppress("DataClassDefaultValues")
@Serializable
data class AutoCaptureConfig(
    val mode: AutoCaptureMode = AutoCaptureMode.Off,
    val enabledBankIds: Set<String> = emptySet(),
    /** User-added SMS sender names per bank id. */
    val extraSenders: Map<String, List<String>> = emptyMap(),
    val links: List<CardLink> = emptyList(),
    val addWithoutReview: Boolean = false,
    /** A card's billing alert becomes a planned payment into the card (see CardBillPlanner). */
    val planCardBills: Boolean = true,
    /** Also read Google Wallet tap-to-pay notifications (needs notification access). */
    val readWalletNotifications: Boolean = false,
    /** Card endings once typed on accounts were copied into [links]. */
    val accountEndingsMoved: Boolean = false,
    /** Bank names auto-add used to write into descriptions were moved out (see CaptureProcessor). */
    val bankDetailsMoved: Boolean = false,
    val smsCheck: SmsCheck = SmsCheck.OnArrival,
    /** When the inbox was last read by a scheduled check. */
    val lastSmsCheckMillis: Long? = null,
    /** The version of the card statement wordings the inbox's recent statements were read with. */
    val cardStatementWordings: Int = 0,
)

@Suppress("TooManyFunctions")
object CaptureLogic {
    private const val AmountTolerance = 0.01

    /** Fewer digits than this could be any card. */
    private const val MinDigits = 3

    /** A card payment can be confirmed by the card a day after the bank sent it. */
    private val TransferWindow: Duration = Duration.ofDays(3)

    /** A plain card charge only joins a transfer it's close to (a top-up's charge comes within the hour). */
    private val ChargeWindow: Duration = Duration.ofHours(6)

    private val Numbers = Regex("""\d[\d.,]*""")

    private val PairableStatuses = setOf(
        CapturedTransactionEntity.STATUS_PENDING,
        CapturedTransactionEntity.STATUS_ADDED,
    )

    /** The SMS receiver only exists while new messages are picked up as they arrive. */
    fun receivesSms(config: AutoCaptureConfig): Boolean = config.mode.readsSms && !config.smsCheck.scheduled

    /** The inbox is read every few hours instead. */
    fun checksSmsOnSchedule(config: AutoCaptureConfig): Boolean = config.mode.readsSms && config.smsCheck.scheduled

    /**
     * The Google Wallet listener only exists while it's needed. Wallet notifications can
     * only be caught as they arrive, so they pause while SMS are checked on a schedule.
     */
    fun listensToWallet(config: AutoCaptureConfig): Boolean =
        config.mode.readsSms && config.readWalletNotifications && !config.smsCheck.scheduled

    /**
     * Whether two card endings can be the same card: some texts show fewer digits than the card's
     * last 4 ("*234" is a card ending 1234).
     */
    fun sameCard(a: String?, b: String?): Boolean = !a.isNullOrBlank() && !b.isNullOrBlank() &&
        minOf(a.length, b.length) >= MinDigits && (a.endsWith(b) || b.endsWith(a))

    /**
     * The accounts linked with the card ending [last4]. More than one when the text shows too few
     * digits to tell two cards apart (or, for Google Wallet, when two banks' cards end alike).
     */
    fun accountsOfCard(links: List<CardLink>, last4: String?): List<String> =
        links.filter { last4 != null && it.last4 == last4 }
            .ifEmpty { links.filter { sameCard(it.last4, last4) } }
            .map { it.accountId }
            .distinct()

    /**
     * Best account for a message: the one linked with its card, then the bank's catch-all link,
     * then, for a text without a card number, the only account linked to the bank. null when it's
     * better to ask.
     */
    fun linkedAccountId(links: List<CardLink>, bankId: String, last4: String?): String? {
        val bankLinks = links.filter { it.bankId == bankId }
        val card = accountsOfCard(bankLinks, last4)
        return if (card.isNotEmpty()) {
            card.singleOrNull()
        } else {
            bankLinks.firstOrNull { it.last4.isNullOrBlank() }?.accountId
                ?: bankLinks.map { it.accountId }.distinct().singleOrNull()?.takeIf { last4 == null }
        }
    }

    /** Your credit cards at the bank ([creditCards]: ids of your credit card accounts). */
    fun creditCardsAt(links: List<CardLink>, bankId: String, creditCards: Set<String>): List<String> =
        links.filter { it.bankId == bankId && it.accountId in creditCards }.map { it.accountId }.distinct()

    /**
     * The credit card a text from the bank is about: the one linked with [last4], else the bank's
     * only credit card, for texts that name the card by its first digits ("Credit Card starting
     * with 512345") or not at all; else as [linkedAccountId]. null when the bank has several and
     * the text doesn't say which: then the amount can tell (see [CardBillPlanner]), else [otherCard].
     */
    fun linkedCardId(links: List<CardLink>, bankId: String, last4: String?, creditCards: Set<String>): String? {
        val cards = if (last4 == null) creditCardsAt(links, bankId, creditCards) else emptyList()
        return if (cards.isEmpty()) linkedAccountId(links, bankId, last4) else cards.singleOrNull()
    }

    /** The one of the bank's [cards] that gets everything not linked by its digits, if you chose one. */
    fun otherCard(links: List<CardLink>, bankId: String, cards: List<String>): String? =
        links.firstOrNull { it.bankId == bankId && it.last4.isNullOrBlank() }?.accountId?.takeIf { it in cards }

    /**
     * Account for a Google Wallet payment: Wallet doesn't name the bank,
     * so match the card's last 4 digits against links of any bank.
     */
    fun linkedAccountIdByLast4(links: List<CardLink>, last4: String?): String? =
        accountsOfCard(links, last4).singleOrNull()

    /**
     * [config] with a card you just chose an account for in review, so its next texts go there:
     * a new supplementary card, a second card, or the number a replaced card got. Unchanged when
     * the text has no card number or the card is linked already, to one of your [accounts].
     */
    fun withCard(
        config: AutoCaptureConfig,
        bankId: String,
        last4: String?,
        accountId: String,
        accounts: Set<String>,
    ): AutoCaptureConfig {
        val links = config.links.filter { it.accountId in accounts }
        // Wallet doesn't name the bank: it's the one the account is linked to
        val fromWallet = bankId == UaeBanks.GOOGLE_WALLET.id
        val bank = if (fromWallet) {
            links.filter { it.accountId == accountId }.map { it.bankId }.distinct().singleOrNull()
        } else {
            bankId
        }
        val linked = accountsOfCard(if (fromWallet) links else links.filter { it.bankId == bankId }, last4)
        return if (bank == null || last4.isNullOrBlank() || linked.isNotEmpty()) {
            config
        } else {
            config.copy(
                // instead of a link left from an account that's gone
                links = config.links.filterNot { it.bankId == bank && it.last4 == last4 } +
                    CardLink(bank, last4, accountId)
            )
        }
    }

    /**
     * Card endings that used to be typed on accounts ([endings]: account id -> last 4 digits),
     * turned into links for the banks already linked to that account, else every enabled bank.
     * Waits (returns [config] unchanged) while there's no bank to link them to.
     */
    fun withAccountEndings(config: AutoCaptureConfig, endings: Map<String, List<String>>): AutoCaptureConfig {
        if (endings.isNotEmpty() && config.enabledBankIds.isEmpty() && config.links.isEmpty()) return config
        val newLinks = endings.flatMap { (accountId, digits) ->
            val banks = config.links.filter { it.accountId == accountId }.map { it.bankId }.distinct()
                .ifEmpty { config.enabledBankIds.sorted() }
            digits.flatMap { last4 -> banks.map { bankId -> CardLink(bankId, last4, accountId) } }
        }
            .filterNot { new -> config.links.any { it.bankId == new.bankId && it.last4 == new.last4 } }
            .distinctBy { it.bankId to it.last4 }
        return config.copy(links = config.links + newLinks, accountEndingsMoved = true)
    }

    /**
     * The earlier message about the same money as [new] when it moved between two of your
     * accounts: the bank's "card payment" and the card's "payment received", or a wallet top-up
     * and the card charge for it. Same amount, the other direction, another of your accounts,
     * and one of the two reads as a transfer. The two are worded differently: the same words again
     * are a second payment, of the same amount to another card.
     */
    fun otherHalf(new: CapturedTransactionEntity, recent: List<CapturedTransactionEntity>): CapturedTransactionEntity? {
        val accountId = new.accountId ?: return null
        return recent
            .filter { it.id != new.id && it.status in PairableStatuses && wording(it) != wording(new) }
            .filter { abs(it.amount - new.amount) < AmountTolerance }
            .filter { it.currency.equals(new.currency, ignoreCase = true) }
            .filter { other ->
                if (other.type == TransactionType.TRANSFER) {
                    // already a transfer: this message must be its other end
                    val end = if (new.type == TransactionType.EXPENSE) other.accountId else other.toAccountId
                    end == accountId
                } else {
                    other.type != new.type && other.accountId != null && other.accountId != accountId &&
                        (new.isTransfer || other.isTransfer)
                }
            }
            .filter { other -> apart(other, new) <= pairingWindow(new, other) }
            .minByOrNull { apart(it, new) }
    }

    /** The text without its amounts, dates and card numbers. */
    private fun wording(captured: CapturedTransactionEntity): String = captured.rawText.replace(Numbers, "#")

    private fun pairingWindow(new: CapturedTransactionEntity, other: CapturedTransactionEntity): Duration {
        val readsAsTransfer = new.isTransfer || other.type != TransactionType.TRANSFER && other.isTransfer
        return if (readsAsTransfer) TransferWindow else ChargeWindow
    }

    private fun apart(a: CapturedTransactionEntity, b: CapturedTransactionEntity): Duration =
        Duration.between(a.receivedAt, b.receivedAt).abs()

    /** Your bank's "… debited … for Card Payment": money that left for one of your credit cards. */
    fun paysCard(captured: CapturedTransactionEntity): Boolean = captured.isTransfer &&
        captured.type == TransactionType.EXPENSE && captured.merchant.orEmpty().contains("card", ignoreCase = true)

    /** From the account the money left to the one it reached, for [new] and its [other] half. */
    fun transferAccounts(new: CapturedTransactionEntity, other: CapturedTransactionEntity): Pair<UUID, UUID>? {
        val (from, to) = when {
            other.type == TransactionType.TRANSFER -> other.accountId to other.toAccountId
            new.type == TransactionType.EXPENSE -> new.accountId to other.accountId
            else -> other.accountId to new.accountId
        }
        return if (from != null && to != null && from != to) from to to else null
    }

    /** Identifies the same message (banks sometimes deliver an SMS twice). */
    fun fingerprint(sender: String, body: String): String =
        "${sender.lowercase().filter { it.isLetterOrDigit() }}|${body.trim().hashCode()}"
}
