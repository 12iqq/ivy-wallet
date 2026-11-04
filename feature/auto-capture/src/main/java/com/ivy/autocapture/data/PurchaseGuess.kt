package com.ivy.autocapture.data

import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * What a new purchase is, from your past ones at the same place: the same shop can sell
 * different things at different prices (fuel or a snack at a petrol station), so the category
 * whose amounts come closest to this one wins.
 */
object PurchaseGuess {
    /** A past purchase there: [weight] is higher at the very same shop than elsewhere in the chain. */
    @Suppress("DataClassTypedIDs")
    data class Past<T>(val item: T, val categoryId: UUID, val amount: Double, val weight: Double)

    @Suppress("DataClassTypedIDs")
    data class Guess<T>(
        /** The past purchase most like this one: its title is the guess too. */
        val like: T,
        val categoryId: UUID,
        /** The amounts point clearly to [categoryId]. */
        val sure: Boolean,
        /** The next most likely category: worth asking about when not [sure]. */
        val runnerUp: UUID?,
    )

    /** How far apart amounts can be and still look alike: about ±40%. */
    private const val SPREAD = 0.4

    /** Below this, the amount is far from every past one and only the nearest says anything. */
    private const val NO_SIGNAL = 1e-6

    /** The share of the votes a category needs to be [Guess.sure]. */
    private const val SURE_SHARE = 0.8

    /** [past] newest first; null when there's nothing to go by. */
    fun <T> guess(past: List<Past<T>>, amount: Double): Guess<T>? {
        val known = past.filter { it.amount > 0.0 }
        if (known.isEmpty() || amount <= 0.0) return null
        fun distance(p: Past<T>): Double = abs(ln(p.amount / amount))
        // the most alike first: closest amount, then the very same shop, then the newest
        val alike = known.withIndex()
            .sortedWith(compareBy({ distance(it.value) }, { -it.value.weight }, { it.index }))
            .map { it.value }
        val votes = known.groupBy { it.categoryId }.mapValues { (_, purchases) ->
            purchases.sumOf { it.weight * exp(-distance(it).let { d -> d * d } / (2 * SPREAD * SPREAD)) }
        }
        val total = votes.values.sum()
        val ranked = if (total < NO_SIGNAL) {
            // far from everything: categories by their nearest purchase
            alike.map { it.categoryId }.distinct()
        } else {
            votes.entries.sortedByDescending { it.value }.map { it.key }
        }
        val winner = ranked.first()
        val sure = ranked.size == 1 || total >= NO_SIGNAL && votes.getValue(winner) / total >= SURE_SHARE
        // of the winner, the newest for about as much (it has the name you use now), else the closest
        val like = known.firstOrNull { it.categoryId == winner && distance(it) <= SPREAD }
            ?: alike.first { it.categoryId == winner }
        return Guess(
            like = like.item,
            categoryId = winner,
            sure = sure,
            runnerUp = ranked.getOrNull(1),
        )
    }
}
