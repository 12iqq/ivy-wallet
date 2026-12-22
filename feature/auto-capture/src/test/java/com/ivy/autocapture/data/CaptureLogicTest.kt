package com.ivy.autocapture.data

import com.ivy.base.model.TransactionType
import com.ivy.data.db.entity.CapturedTransactionEntity
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

class CaptureLogicTest {

    private val links = listOf(
        CardLink(bankId = "adcb", last4 = "1234", accountId = "adcb-card"),
        CardLink(bankId = "dib", last4 = null, accountId = "dib-main"),
        CardLink(bankId = "dib", last4 = "9999", accountId = "dib-savings"),
        CardLink(bankId = "eib", last4 = "5555", accountId = "eib-amazon"),
    )

    @Test
    fun `exact card match wins`() {
        CaptureLogic.linkedAccountId(links, "dib", "9999") shouldBe "dib-savings"
    }

    @Test
    fun `falls back to the bank's catch-all link`() {
        CaptureLogic.linkedAccountId(links, "dib", "0000") shouldBe "dib-main"
        CaptureLogic.linkedAccountId(links, "dib", null) shouldBe "dib-main"
    }

    @Test
    fun `single link is used when the message has no card number`() {
        CaptureLogic.linkedAccountId(links, "eib", null) shouldBe "eib-amazon"
    }

    @Test
    fun `a card text without the last 4 digits is the bank's only credit card`() {
        val eib = listOf(
            CardLink(bankId = "eib", last4 = null, accountId = "eib-current"),
            CardLink(bankId = "eib", last4 = "8765", accountId = "eib-amazon"),
        )
        val cards = setOf("eib-amazon", "adcb-card")

        // "Credit Card Mini Statement Card Starting: 512345"
        CaptureLogic.linkedCardId(eib, "eib", null, cards) shouldBe "eib-amazon"
        CaptureLogic.linkedCardId(eib, "eib", "8765", cards) shouldBe "eib-amazon"
        // not a card: as before
        CaptureLogic.linkedCardId(eib, "eib", "7777", cards) shouldBe "eib-current"
    }

    @Test
    fun `with two credit cards at the bank, the last 4 digits decide`() {
        val adcb = links + CardLink(bankId = "adcb", last4 = "6543", accountId = "adcb-other")
        val cards = setOf("adcb-card", "adcb-other")

        CaptureLogic.linkedCardId(adcb, "adcb", "6543", cards) shouldBe "adcb-other"
        CaptureLogic.linkedCardId(adcb, "adcb", null, cards) shouldBe null
    }

    @Test
    fun `a text that shows three digits finds the card, and the other way round`() {
        CaptureLogic.linkedAccountId(links, "adcb", "234") shouldBe "adcb-card"
        CaptureLogic.linkedAccountId(links, "dib", "999") shouldBe "dib-savings"
        CaptureLogic.linkedAccountId(listOf(CardLink("adib", "234", "adib-card")), "adib", "1234") shouldBe "adib-card"
        // two digits could be any card
        CaptureLogic.sameCard("34", "1234") shouldBe false
        CaptureLogic.sameCard("1234", "5678") shouldBe false
    }

    @Test
    fun `cards that end alike are asked about, unless the text shows enough digits`() {
        val twoCards = listOf(CardLink("adib", "1234", "main"), CardLink("adib", "7234", "other"))

        CaptureLogic.linkedAccountId(twoCards, "adib", "234") shouldBe null
        CaptureLogic.linkedAccountId(twoCards, "adib", "7234") shouldBe "other"
        // not even with a link for everything else: it's one of the two
        CaptureLogic.linkedAccountId(twoCards + CardLink("adib", null, "main"), "adib", "234") shouldBe null
    }

    @Test
    fun `a supplementary card goes to the main card's account`() {
        val family = listOf(CardLink("adib", "1234", "adib-card"), CardLink("adib", "5678", "adib-card"))

        CaptureLogic.linkedAccountId(family, "adib", "5678") shouldBe "adib-card"
        // both are the same account, so a text without digits is clear too
        CaptureLogic.linkedAccountId(family, "adib", null) shouldBe "adib-card"
        CaptureLogic.linkedCardId(family, "adib", null, setOf("adib-card")) shouldBe "adib-card"
    }

    @Test
    fun `of several cards, a text without digits is for the one with everything else`() {
        val cards = listOf("eib-one", "eib-two")
        val twoCards = listOf(CardLink("eib", "1111", "eib-one"), CardLink("eib", null, "eib-two"))

        CaptureLogic.creditCardsAt(twoCards, "eib", cards.toSet()) shouldBe cards
        CaptureLogic.otherCard(twoCards, "eib", cards) shouldBe "eib-two"
        CaptureLogic.otherCard(listOf(CardLink("eib", "1111", "eib-one")), "eib", cards) shouldBe null
        // that link is for a current account, not a card
        CaptureLogic.otherCard(listOf(CardLink("eib", null, "eib-current")), "eib", cards) shouldBe null
    }

    @Test
    fun `Google Wallet doesn't name the bank, so cards that end alike at two banks are asked about`() {
        CaptureLogic.linkedAccountIdByLast4(links, "1234") shouldBe "adcb-card"
        CaptureLogic.linkedAccountIdByLast4(links + CardLink("adib", "234", "adib-card"), "1234") shouldBe "adcb-card"
        CaptureLogic.linkedAccountIdByLast4(links + CardLink("adib", "1234", "adib-card"), "1234") shouldBe null
        CaptureLogic.linkedAccountIdByLast4(links, "7777") shouldBe null
        CaptureLogic.linkedAccountIdByLast4(links, null) shouldBe null
    }

    private val accounts = links.map { it.accountId }.toSet() + "adib-card"

    @Test
    fun `a card you chose an account for is remembered`() {
        val config = AutoCaptureConfig(links = links)

        CaptureLogic.withCard(config, "adib", "234", "adib-card", accounts).links shouldBe
            links + CardLink("adib", "234", "adib-card")
        // out of a bank's "everything else"
        CaptureLogic.withCard(config, "dib", "8888", "dib-savings", accounts).links shouldBe
            links + CardLink("dib", "8888", "dib-savings")
    }

    @Test
    fun `a card that's linked, or a text without digits, changes nothing`() {
        val config = AutoCaptureConfig(links = links)

        CaptureLogic.withCard(config, "adcb", "234", "dib-main", accounts) shouldBe config
        CaptureLogic.withCard(config, "adib", null, "adib-card", accounts) shouldBe config
    }

    @Test
    fun `a card linked to an account that's gone is linked again`() {
        val config = AutoCaptureConfig(links = links + CardLink("adib", "1234", "deleted"))

        CaptureLogic.withCard(config, "adib", "1234", "adib-card", accounts).links shouldBe
            links + CardLink("adib", "1234", "adib-card")
    }

    @Test
    fun `a card known from Google Wallet belongs to the bank its account is linked to`() {
        val config = AutoCaptureConfig(links = links + CardLink("adib", "1234", "adib-card"))

        CaptureLogic.withCard(config, "google_wallet", "5678", "adib-card", accounts).links.last() shouldBe
            CardLink("adib", "5678", "adib-card")
        // an account no bank is linked to: which bank it is isn't known
        CaptureLogic.withCard(config, "google_wallet", "5678", "cash", accounts + "cash") shouldBe config
    }

    @Test
    fun `different card of a bank without catch-all is not guessed`() {
        CaptureLogic.linkedAccountId(links, "adcb", "4321") shouldBe null
    }

    @Test
    fun `unknown bank has no account`() {
        CaptureLogic.linkedAccountId(links, "enbd", "1234") shouldBe null
    }

    @Test
    fun `sms are received as they arrive by default`() {
        val config = AutoCaptureConfig(mode = AutoCaptureMode.Sms)

        CaptureLogic.receivesSms(config) shouldBe true
        CaptureLogic.checksSmsOnSchedule(config) shouldBe false
    }

    @Test
    fun `checking on a schedule switches the sms receiver and wallet listener off`() {
        val config = AutoCaptureConfig(
            mode = AutoCaptureMode.Both,
            smsCheck = SmsCheck.Every6Hours,
            readWalletNotifications = true,
        )

        CaptureLogic.receivesSms(config) shouldBe false
        CaptureLogic.checksSmsOnSchedule(config) shouldBe true
        CaptureLogic.listensToWallet(config) shouldBe false
    }

    @Test
    fun `nothing runs in the background when auto-add doesn't read sms`() {
        listOf(AutoCaptureMode.Off, AutoCaptureMode.Statement).forEach { mode ->
            val config = AutoCaptureConfig(
                mode = mode,
                smsCheck = SmsCheck.Daily,
                readWalletNotifications = true,
            )

            CaptureLogic.receivesSms(config) shouldBe false
            CaptureLogic.checksSmsOnSchedule(config) shouldBe false
            CaptureLogic.listensToWallet(config) shouldBe false
        }
    }

    @Test
    fun `wallet listener only runs while wallet capture is on`() {
        val config = AutoCaptureConfig(mode = AutoCaptureMode.Sms)

        CaptureLogic.listensToWallet(config) shouldBe false
        CaptureLogic.listensToWallet(config.copy(readWalletNotifications = true)) shouldBe true
    }

    @Test
    fun `account endings move to the bank already linked to that account`() {
        val config = AutoCaptureConfig(
            enabledBankIds = setOf("dib", "adcb"),
            links = listOf(CardLink("dib", null, "dib-main")),
        )

        val moved = CaptureLogic.withAccountEndings(config, mapOf("dib-main" to listOf("4321")))

        moved.links shouldBe listOf(CardLink("dib", null, "dib-main"), CardLink("dib", "4321", "dib-main"))
        moved.accountEndingsMoved shouldBe true
    }

    @Test
    fun `account endings of an unlinked account go to every enabled bank`() {
        val config = AutoCaptureConfig(enabledBankIds = setOf("dib", "adcb"))

        val moved = CaptureLogic.withAccountEndings(config, mapOf("liv" to listOf("1111")))

        moved.links shouldBe listOf(CardLink("adcb", "1111", "liv"), CardLink("dib", "1111", "liv"))
    }

    @Test
    fun `existing links are kept when moving account endings`() {
        val config = AutoCaptureConfig(
            enabledBankIds = setOf("adcb"),
            links = listOf(CardLink("adcb", "1234", "adcb-card")),
        )

        val moved = CaptureLogic.withAccountEndings(config, mapOf("other" to listOf("1234")))

        moved.links shouldBe config.links
        moved.accountEndingsMoved shouldBe true
    }

    @Test
    fun `account endings wait until a bank is enabled`() {
        val config = AutoCaptureConfig()

        CaptureLogic.withAccountEndings(config, mapOf("liv" to listOf("1111"))) shouldBe config
        CaptureLogic.withAccountEndings(config, emptyMap()).accountEndingsMoved shouldBe true
    }

    @Test
    fun `same message gives the same fingerprint`() {
        CaptureLogic.fingerprint("ADCB", "text ") shouldBe CaptureLogic.fingerprint("adcb", "text")
    }

    private val bank = UUID.randomUUID()
    private val card = UUID.randomUUID()
    private val wallet = UUID.randomUUID()
    private val noon = Instant.parse("2026-09-08T08:00:00Z")

    @Suppress("LongParameterList")
    private fun captured(
        type: TransactionType,
        account: UUID?,
        amount: Double,
        at: Instant,
        isTransfer: Boolean = false,
        status: String = CapturedTransactionEntity.STATUS_PENDING,
        toAccount: UUID? = null,
    ) = CapturedTransactionEntity(
        source = CapturedTransactionEntity.SOURCE_SMS,
        sender = "bank",
        rawText = type.name,
        bankId = "bank",
        type = type,
        amount = amount,
        currency = "AED",
        merchant = null,
        last4 = null,
        isCreditCard = null,
        receivedAt = at,
        accountId = account,
        categoryId = null,
        status = status,
        transactionId = null,
        fingerprint = UUID.randomUUID().toString(),
        toAccountId = toAccount,
        isTransfer = isTransfer,
    )

    @Test
    fun `card payment joins the card's payment received`() {
        val fromBank = captured(TransactionType.EXPENSE, bank, 1234.56, noon, isTransfer = true)
        val atCard = captured(TransactionType.INCOME, card, 1234.56, noon.plusSeconds(360), isTransfer = true)

        CaptureLogic.otherHalf(atCard, listOf(fromBank)) shouldBe fromBank
        CaptureLogic.transferAccounts(atCard, fromBank) shouldBe (bank to card)
        // either order
        CaptureLogic.transferAccounts(fromBank, atCard) shouldBe (bank to card)
    }

    @Test
    fun `card confirmation a day later still joins`() {
        val fromBank = captured(TransactionType.EXPENSE, bank, 345.67, noon, isTransfer = true)
        val atCard = captured(TransactionType.INCOME, card, 345.67, noon.plus(Duration.ofHours(25)), isTransfer = true)

        CaptureLogic.otherHalf(atCard, listOf(fromBank)) shouldBe fromBank
    }

    @Test
    fun `top-up joins the plain card charge for it`() {
        val charge = captured(
            TransactionType.EXPENSE,
            bank,
            500.0,
            noon,
            status = CapturedTransactionEntity.STATUS_ADDED
        )
        val topUp = captured(TransactionType.INCOME, wallet, 500.0, noon.plusSeconds(4000), isTransfer = true)

        CaptureLogic.otherHalf(topUp, listOf(charge)) shouldBe charge
        CaptureLogic.transferAccounts(topUp, charge) shouldBe (bank to wallet)
    }

    @Test
    fun `charge after a top-up already made a transfer is its other end`() {
        val transfer = captured(TransactionType.TRANSFER, bank, 500.0, noon, isTransfer = true, toAccount = wallet)
        val charge = captured(TransactionType.EXPENSE, bank, 500.0, noon.plusSeconds(4000))

        CaptureLogic.otherHalf(charge, listOf(transfer)) shouldBe transfer
        // but a charge of the same amount days later is a new purchase
        CaptureLogic.otherHalf(charge.copy(receivedAt = noon.plus(Duration.ofDays(2))), listOf(transfer)) shouldBe null
    }

    @Test
    fun `the same words again are a second payment, not the other half of the first`() {
        fun paid(balance: String) = "AED 500.00 has been debited from A/C No. 012-345-678XXXX-01 for " +
            "Card Payment. Available balance is AED $balance"
        // your bank's text was enough to know the card
        val first = captured(TransactionType.TRANSFER, bank, 500.0, noon, isTransfer = true, toAccount = card)
            .copy(rawText = paid("1,400.00"))
        val second = captured(TransactionType.EXPENSE, bank, 500.0, noon.plusSeconds(60), isTransfer = true)
            .copy(rawText = paid("900.00"))
        val atCard = captured(TransactionType.INCOME, card, 500.0, noon.plusSeconds(120), isTransfer = true)

        CaptureLogic.otherHalf(second, listOf(first)) shouldBe null
        CaptureLogic.otherHalf(atCard, listOf(first)) shouldBe first
    }

    @Test
    fun `ordinary spending and income never join`() {
        val spend = captured(TransactionType.EXPENSE, bank, 50.0, noon)
        val income = captured(TransactionType.INCOME, wallet, 50.0, noon.plusSeconds(60))

        CaptureLogic.otherHalf(income, listOf(spend)) shouldBe null
    }

    @Test
    fun `no join on the same account, a different amount or a handled message`() {
        val atCard = captured(TransactionType.INCOME, card, 100.0, noon, isTransfer = true)

        val sameAccount = captured(TransactionType.EXPENSE, card, 100.0, noon, isTransfer = true)
        CaptureLogic.otherHalf(atCard, listOf(sameAccount)) shouldBe null
        val otherAmount = captured(TransactionType.EXPENSE, bank, 99.0, noon, isTransfer = true)
        CaptureLogic.otherHalf(atCard, listOf(otherAmount)) shouldBe null
        val skipped = captured(
            TransactionType.EXPENSE,
            bank,
            100.0,
            noon,
            isTransfer = true,
            status = CapturedTransactionEntity.STATUS_DISMISSED
        )
        CaptureLogic.otherHalf(atCard, listOf(skipped)) shouldBe null
    }

    @Test
    fun `the closest message wins`() {
        val near = captured(TransactionType.EXPENSE, bank, 500.0, noon.minusSeconds(600), isTransfer = true)
        val far = captured(TransactionType.EXPENSE, bank, 500.0, noon.minus(Duration.ofDays(2)), isTransfer = true)
        val atCard = captured(TransactionType.INCOME, card, 500.0, noon, isTransfer = true)

        CaptureLogic.otherHalf(atCard, listOf(far, near)) shouldBe near
    }
}
