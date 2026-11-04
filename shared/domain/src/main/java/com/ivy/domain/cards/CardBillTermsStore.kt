package com.ivy.domain.cards

import com.ivy.base.legacy.SharedPrefs
import com.ivy.data.model.CardBillTerms
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What each planned card bill would cost if missed ([CardBillTerms]), by the bill's planned
 * payment rule: auto-add writes it when it plans a bill, the card's note reads it.
 */
@Singleton
class CardBillTermsStore @Inject constructor(
    private val sharedPrefs: SharedPrefs,
) {
    fun save(ruleId: UUID, dueDate: LocalDate, terms: CardBillTerms, today: LocalDate = LocalDate.now()) {
        val kept = lines().filterNot { it.startsWith("$ruleId$SEPARATOR") }.filter { line ->
            val due = runCatching { LocalDate.parse(line.split(SEPARATOR)[1]) }.getOrNull()
            due != null && !due.isBefore(today.minusDays(KEEP_DAYS))
        }
        val line = listOf(
            ruleId.toString(),
            dueDate.toString(),
            terms.total.toString(),
            terms.minimum?.toString().orEmpty(),
            terms.lateFee?.toString().orEmpty(),
            terms.monthlyRatePercent?.toString().orEmpty(),
        ).joinToString(SEPARATOR)
        sharedPrefs.putString(SharedPrefs.CARD_BILL_TERMS, (kept + line).joinToString("\n"))
    }

    fun find(ruleId: UUID): CardBillTerms? = lines()
        .firstOrNull { it.startsWith("$ruleId$SEPARATOR") }
        ?.split(SEPARATOR)
        ?.takeIf { it.size == FIELDS }
        ?.let { fields ->
            CardBillTerms(
                total = fields[2].toDoubleOrNull() ?: return null,
                minimum = fields[3].toDoubleOrNull(),
                lateFee = fields[4].toDoubleOrNull(),
                monthlyRatePercent = fields[5].toDoubleOrNull(),
            )
        }

    private fun lines(): List<String> = sharedPrefs.getString(SharedPrefs.CARD_BILL_TERMS, null)
        ?.split('\n')
        ?.filter { it.isNotBlank() }
        .orEmpty()

    private companion object {
        const val SEPARATOR = "|"
        const val FIELDS = 6

        /** How long a bill's terms are kept after its due date. */
        const val KEEP_DAYS = 100L
    }
}
