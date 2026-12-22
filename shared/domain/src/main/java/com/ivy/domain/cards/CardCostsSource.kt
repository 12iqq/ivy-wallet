package com.ivy.domain.cards

import com.ivy.data.model.CardCosts
import java.util.UUID

/** What a missed payment costs on a card, when its bank is known: auto-add knows it from the card's link. */
interface CardCostsSource {
    fun of(cardId: UUID): CardCosts?
}
