package com.ivy.autocapture.data

import com.ivy.base.model.TransactionType
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/** A shop's name, or a title of yours, read once so it's quick to compare with many others. */
class ShopName(name: String?) {
    val key: String? by lazy { MerchantNames.key(name) }
    val accountNumber: String? by lazy { MerchantNames.accountNumber(name) }
    val kinds: Set<ShopKind> by lazy { ShopKind.of(name) }
}

/** A purchase (or money that came in) to find a category and a name for. */
class NewPurchase(
    val type: TransactionType,
    /** The card or account it's on, when it's known. */
    val accountId: UUID?,
    val amount: Double,
    val at: Instant,
    /** What the bank calls the shop. */
    val merchant: String?,
) {
    val shop = ShopName(merchant)
}

/** One of your transactions, as [PurchaseGuess] reads it. */
@Suppress("LongParameterList")
class PastPurchase(
    val id: UUID,
    val type: TransactionType,
    val accountId: UUID,
    val categoryId: UUID?,
    val amount: Double,
    val at: Instant,
    /** What the bank called the shop; null when you typed the transaction in. */
    merchant: String?,
    val title: String?,
) {
    val shop = ShopName(merchant)
    val titled = ShopName(title)
}

/**
 * What a purchase is, learned from your own transactions: the card comes first, then the
 * category, then the name.
 *
 * Every past purchase at the shop votes for its category. A vote counts more when the purchase
 * was on the same card (the same supermarket can be the family's shopping on one card and the
 * business's on another), for about as much (fuel or a snack at a petrol station) and recent.
 * What you use the card for tips the balance, and for a shop you haven't been to, what its name
 * says it sells (see [ShopKind]).
 */
object PurchaseGuess {
    @Suppress("DataClassTypedIDs")
    data class Guess(
        val categoryId: UUID,
        /** The votes point clearly to [categoryId]. */
        val sure: Boolean,
        /** The next most likely category: worth asking about when not [sure]. */
        val runnerUp: UUID?,
    )

    /** What a past purchase has to do with this one: 1 is the very same shop. */
    private const val SAME_SHOP = 1.0

    /** One of your titles names the shop, for so much of the shop's name as it covers. */
    private const val TITLED = 0.6

    /** Elsewhere in the same chain. */
    private const val SAME_CHAIN = 0.1

    /** Another shop that sells the same kind of thing. */
    private const val SAME_KIND = 0.01

    /** A category of yours that's meant for what the shop sells, by its name. */
    private const val FITTING_CATEGORY = 0.05

    /** A bill for the same account ("SEWA No.-…"), or for another one. */
    private const val SAME_ACCOUNT_NUMBER = 4.0
    private const val OTHER_ACCOUNT_NUMBER = 0.3

    /** Bought on the same card. */
    private const val SAME_CARD = 4.0

    /** The very same amount: the same rent cheque, the same subscription. */
    private const val SAME_AMOUNT = 3.0

    /** Amounts this far apart count half: about ±50%. */
    private const val SPREAD = 0.4

    /** A purchase this many days old counts half; an old one still says something. */
    private const val HALF_LIFE = 120.0
    private const val LEAST_RECENT = 0.05

    /** For the name, what you call it lately counts. */
    private const val NAME_HALF_LIFE = 60.0

    /** What a card is used for shows in its last half year. */
    private val HabitTime: Duration = Duration.ofDays(180)

    /** So many purchases on a card before its habit outweighs what your cards do together. */
    private const val HABIT_START = 10.0
    private const val LEAST_HABIT = 0.05

    /** The share of the votes a category needs to be [Guess.sure]. */
    private const val SURE_SHARE = 0.8

    private const val CENT = 0.01
    private const val HOURS_IN_DAY = 24.0

    /**
     * @param history your transactions, in any order
     * @param categories your categories and their names
     * @return null when there's nothing to go by
     */
    fun category(purchase: NewPurchase, history: List<PastPurchase>, categories: Map<UUID, String>): Guess? {
        val known = history.filter { it.categoryId in categories }
        val votes = mutableMapOf<UUID, Double>()
        fun vote(categoryId: UUID?, weight: Double) {
            if (categoryId != null) votes.merge(categoryId, weight, Double::plus)
        }
        evidence(purchase, known).forEach { vote(it.past.categoryId, it.likeness * weight(purchase, it.past)) }

        val kinds = purchase.shop.kinds
        if (kinds.isNotEmpty()) {
            known.filter { it.type == purchase.type && it.sells(kinds) }
                .forEach { vote(it.categoryId, SAME_KIND * weight(purchase, it)) }
            val fitting = categories.filterValues { name -> kinds.any { it.fits(name) } }.keys
            fitting.forEach { vote(it, FITTING_CATEGORY / fitting.size) }
        }
        if (votes.isEmpty()) return null

        val habit = habit(purchase, known)
        val ranked = votes.mapValues { (categoryId, votes) -> votes * habit(categoryId) }
            .entries.sortedByDescending { it.value }
        val winner = ranked.first()
        return Guess(
            categoryId = winner.key,
            sure = winner.value >= ranked.sumOf { it.value } * SURE_SHARE,
            runnerUp = ranked.getOrNull(1)?.key,
        )
    }

    /**
     * What you'd call the purchase: what you call such purchases of that category there ("Fuel"
     * or "Snacks" at a petrol station), else your name for the shop ("Oryx" for ORYX CENTER
     * LLC), else the bank's name made readable.
     */
    fun title(purchase: NewPurchase, categoryId: UUID?, history: List<PastPurchase>): String? {
        val titled = evidence(purchase, history).filter { !it.past.title.isNullOrBlank() }
        val key = purchase.shop.key.orEmpty()
        return favourite(purchase, titled.filter { it.past.categoryId == categoryId })
            ?: favourite(
                purchase,
                titled.filter { it.past.titled.key?.let { title -> MerchantNames.keyMatch(title, key) > 0 } == true }
            )
            ?: purchase.merchant?.let(MerchantNames::tidy)
    }

    /** The amount and the account a bill is for say more about the name than about the category. */
    private fun favourite(purchase: NewPurchase, titled: List<Evidence>): String? = titled
        .groupBy { it.past.title?.trim() }
        .maxByOrNull { (_, same) ->
            same.sumOf {
                it.likeness * sameAccountNumber(purchase, it.past) * sameAmount(purchase, it.past).pow(2) *
                    sameCard(purchase, it.past) * recency(purchase, it.past, NAME_HALF_LIFE)
            }
        }?.key

    private class Evidence(val past: PastPurchase, val likeness: Double)

    /** The past purchases that say something about this one, and how much. */
    private fun evidence(purchase: NewPurchase, history: List<PastPurchase>): List<Evidence> {
        val key = purchase.shop.key ?: return emptyList()
        val (there, elsewhere) = history.filter { it.amount > 0.0 }
            .partition { past -> past.shop.key?.let { MerchantNames.sameShop(it, key) } == true }
        val sameShop = there.map { Evidence(it, SAME_SHOP * sameAccountNumber(purchase, it)) }
        val alike = elsewhere.mapNotNull { past ->
            // once the bank's name for the shop is known, titles only count where there's no bank name
            val named = past.titled.key
                ?.takeIf { past.shop.key == null || there.isEmpty() }
                ?.let { MerchantNames.keyMatch(it, key) } ?: 0
            val name = past.shop.key ?: past.titled.key
            when {
                named > 0 -> Evidence(past, TITLED * named / key.count { it.isLetter() })
                name != null && MerchantNames.sameChain(name, key) ->
                    Evidence(past, SAME_CHAIN * sameAccountNumber(purchase, past))
                else -> null
            }
        }
        // a refund is like the purchases there, when nothing came in from there before
        val evidence = sameShop + alike
        return evidence.filter { it.past.type == purchase.type }.ifEmpty { evidence }
    }

    private fun PastPurchase.sells(kinds: Set<ShopKind>): Boolean =
        kinds.any { it in shop.kinds || it in titled.kinds }

    private fun weight(purchase: NewPurchase, past: PastPurchase): Double =
        sameCard(purchase, past) * sameAmount(purchase, past) * recency(purchase, past, HALF_LIFE)

    private fun sameCard(purchase: NewPurchase, past: PastPurchase): Double =
        if (past.accountId == purchase.accountId) SAME_CARD else 1.0

    private fun sameAmount(purchase: NewPurchase, past: PastPurchase): Double {
        if (abs(past.amount - purchase.amount) < CENT) return SAME_AMOUNT
        val apart = ln(past.amount / purchase.amount) / SPREAD
        return 1 / (1 + apart * apart)
    }

    private fun sameAccountNumber(purchase: NewPurchase, past: PastPurchase): Double {
        val number = purchase.shop.accountNumber
        val other = past.shop.accountNumber
        return when {
            number == null || other == null -> 1.0
            number == other -> SAME_ACCOUNT_NUMBER
            else -> OTHER_ACCOUNT_NUMBER
        }
    }

    private fun recency(purchase: NewPurchase, past: PastPurchase, halfLife: Double): Double {
        val days = Duration.between(past.at, purchase.at).abs().toHours() / HOURS_IN_DAY
        return max(0.5.pow(days / halfLife), LEAST_RECENT)
    }

    /**
     * How much more this card is used for a category than your cards are together: above 1 for
     * what the card is for, below for what it rarely pays. 1 when the card has no history yet.
     */
    private fun habit(purchase: NewPurchase, history: List<PastPurchase>): (UUID) -> Double {
        val recent = history.filter {
            it.type == purchase.type && Duration.between(it.at, purchase.at).abs() < HabitTime
        }
        val onCard = recent.filter { it.accountId == purchase.accountId }
        val byCategory = recent.groupingBy { it.categoryId }.eachCount()
        val byCategoryOnCard = onCard.groupingBy { it.categoryId }.eachCount()
        return { categoryId ->
            val usual = ((byCategory[categoryId] ?: 0) + 1.0) / (recent.size + 1.0)
            val here = ((byCategoryOnCard[categoryId] ?: 0) + HABIT_START * usual) / (onCard.size + HABIT_START)
            max(here / usual, LEAST_HABIT)
        }
    }
}
