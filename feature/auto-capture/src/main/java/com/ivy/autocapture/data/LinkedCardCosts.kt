package com.ivy.autocapture.data

import com.ivy.autocapture.parser.UaeBanks
import com.ivy.data.model.CardCosts
import com.ivy.domain.cards.CardCostsSource
import java.util.UUID
import javax.inject.Inject

/** The costs of the bank a card is linked with ([CardLink]). */
class LinkedCardCosts @Inject constructor(
    private val settingsStore: AutoCaptureSettingsStore,
) : CardCostsSource {
    override fun of(cardId: UUID): CardCosts? = settingsStore.current().links
        .filter { it.accountId == cardId.toString() }
        .firstNotNullOfOrNull { link -> UaeBanks.all.firstOrNull { it.id == link.bankId }?.cardCosts }
}
