package com.ivy.autocapture.data

import com.ivy.autocapture.parser.UaeBanks
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import java.util.UUID

class LinkedCardCostsTest {

    private val card = UUID.randomUUID()
    private val other = UUID.randomUUID()

    private fun costs(vararg links: CardLink) = LinkedCardCosts(
        mockk { every { current() } returns AutoCaptureConfig(links = links.toList()) }
    )

    @Test
    fun `a card's costs are its bank's, whichever of its cards is linked`() {
        val linked = costs(
            CardLink("dib", null, other.toString()),
            CardLink("adib", "1234", card.toString()),
            CardLink("adib", "5678", card.toString()),
        )

        UaeBanks.ADIB.cardCosts shouldNotBe null
        linked.of(card) shouldBe UaeBanks.ADIB.cardCosts
    }

    @Test
    fun `not known for a bank without published costs, or a card that isn't linked`() {
        UaeBanks.DIB.cardCosts shouldBe null
        costs(CardLink("dib", "1234", card.toString())).of(card) shouldBe null
        costs(CardLink("adib", "1234", other.toString())).of(card) shouldBe null
        costs().of(card) shouldBe null
    }
}
