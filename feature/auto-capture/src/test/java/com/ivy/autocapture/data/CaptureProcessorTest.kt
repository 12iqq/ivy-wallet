package com.ivy.autocapture.data

import com.ivy.autocapture.notification.CaptureNotifications
import com.ivy.autocapture.notification.CategoryChoice
import com.ivy.base.TestDispatchersProvider
import com.ivy.base.legacy.SharedPrefs
import com.ivy.base.legacy.Theme
import com.ivy.base.model.TransactionType
import com.ivy.data.db.dao.fake.FakeAccountDao
import com.ivy.data.db.dao.fake.FakeCapturedTransactionDao
import com.ivy.data.db.dao.fake.FakeCategoryDao
import com.ivy.data.db.dao.fake.FakePlannedPaymentDao
import com.ivy.data.db.dao.fake.FakeSettingsDao
import com.ivy.data.db.dao.fake.FakeTransactionDao
import com.ivy.data.db.entity.AccountEntity
import com.ivy.data.db.entity.CapturedTransactionEntity
import com.ivy.data.db.entity.CategoryEntity
import com.ivy.data.db.entity.SettingsEntity
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.repository.AccountRepository
import com.ivy.data.repository.CurrencyRepository
import com.ivy.data.repository.TransactionRepository
import com.ivy.data.repository.fake.fakeRepositoryMemoFactory
import com.ivy.data.repository.mapper.AccountMapper
import com.ivy.data.repository.mapper.TransactionMapper
import com.ivy.domain.cards.CardBillTermsStore
import com.ivy.domain.cards.CardCostsSource
import com.ivy.domain.cards.CardStatements
import com.ivy.domain.utilities.UtilityBillPlanner
import com.ivy.domain.utilities.UtilityBillReader
import com.ivy.wallet.domain.deprecated.logic.currency.ExchangeRatesLogic
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** From a bank's text to the transaction: the card first, then the category, then the name. */
class CaptureProcessorTest {

    private val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)

    private val adibCard = creditCard("ADIB card")
    private val adcbCard = creditCard("ADCB card")
    private val firstEibCard = creditCard("First EIB card")
    private val secondEibCard = creditCard("Second EIB card")
    private val current = AccountEntity(name = "Current account", color = 0, currency = "AED", orderNum = 0.0)

    private val groceries = CategoryEntity(name = "Groceries", color = 0, orderNum = 0.0)
    private val dining = CategoryEntity(name = "Dining out", color = 0, orderNum = 1.0)
    private val business = CategoryEntity(name = "Business", color = 0, orderNum = 2.0)

    private var captureConfig = AutoCaptureConfig(
        mode = AutoCaptureMode.Sms,
        enabledBankIds = setOf("adib", "eib", "dib"),
        readWalletNotifications = true,
        accountEndingsMoved = true,
    )
    private val settingsStore = mockk<AutoCaptureSettingsStore> {
        every { current() } answers { captureConfig }
        every { update(any()) } answers {
            val change = firstArg<(AutoCaptureConfig) -> AutoCaptureConfig>()
            captureConfig = change(captureConfig)
        }
    }

    private val savedPrefs = mutableMapOf<String, String>()
    private val prefs = mockk<SharedPrefs> {
        every { getString(any(), any()) } answers { savedPrefs[firstArg()] }
        every { putString(any(), any()) } answers { savedPrefs[firstArg()] = secondArg() }
    }

    private val captured = FakeCapturedTransactionDao()
    private val transactions = FakeTransactionDao()
    private val accounts = FakeAccountDao()
    private val categories = FakeCategoryDao()
    private val settings = FakeSettingsDao()
    private val rules = FakePlannedPaymentDao()
    private val notifications = mockk<CaptureNotifications>(relaxed = true)

    private val mapper = TransactionMapper(
        AccountRepository(
            mapper = AccountMapper(CurrencyRepository(settings, settings, TestDispatchersProvider)),
            accountDao = accounts,
            writeAccountDao = accounts,
            dispatchersProvider = TestDispatchersProvider,
            memoFactory = fakeRepositoryMemoFactory(),
        )
    )
    private val processor = CaptureProcessor(
        settingsStore = settingsStore,
        capturedDao = captured,
        transactionDao = transactions,
        transactionWriter = transactions,
        accountDao = accounts,
        categoryDao = categories,
        settingsDao = settings,
        transactionRepository = TransactionRepository(
            mapper = mapper,
            transactionDao = transactions,
            writeTransactionDao = transactions,
            dispatchersProvider = TestDispatchersProvider,
            tagRepository = mockk(relaxed = true),
        ),
        transactionMapper = mapper,
        exchangeRatesLogic = mockk<ExchangeRatesLogic> { coEvery { canConvert(any(), any(), any()) } returns true },
        notifications = notifications,
        utilityBills = mockk<UtilityBillReader> { coEvery { onMessage(any(), any(), any()) } returns false },
        utilityPlanner = mockk<UtilityBillPlanner> {
            coEvery { recordedPayment(any(), any(), any()) } returns null
        },
        cardBills = CardBillPlanner(
            settingsStore = settingsStore,
            sharedPrefs = prefs,
            transactionDao = transactions,
            transactionWriter = transactions,
            ruleDao = rules,
            ruleWriter = rules,
            accountDao = accounts,
            settingsDao = settings,
            termsStore = CardBillTermsStore(prefs),
            cardStatements = CardStatements(
                transactionDao = transactions,
                termsStore = CardBillTermsStore(prefs),
                costsSource = mockk<CardCostsSource> { every { of(any()) } returns null },
            ),
        ),
        dispatchers = TestDispatchersProvider,
    )

    private fun creditCard(name: String) = AccountEntity(
        name = name,
        color = 0,
        currency = "AED",
        orderNum = 1.0,
        accountType = AccountEntity.TYPE_CREDIT_CARD,
    )

    private suspend fun setUp(vararg links: CardLink) {
        settings.save(SettingsEntity(theme = Theme.AUTO, currency = "AED", bufferAmount = 0.0, name = ""))
        accounts.saveMany(listOf(current, adibCard, adcbCard, firstEibCard, secondEibCard))
        categories.saveMany(listOf(groceries, dining, business))
        captureConfig = captureConfig.copy(links = links.toList())
    }

    private fun link(bankId: String, last4: String?, account: AccountEntity) =
        CardLink(bankId, last4, account.id.toString())

    /** What you bought before: [shop] is what the bank called it, [title] what you did. */
    private suspend fun bought(
        shop: String,
        amount: Double,
        category: CategoryEntity,
        title: String,
        on: AccountEntity,
        daysAgo: Long = 14,
    ) = transactions.save(
        TransactionEntity(
            accountId = on.id,
            type = TransactionType.EXPENSE,
            amount = amount,
            title = title,
            bankDetails = shop,
            categoryId = category.id,
            dateTime = now.minus(Duration.ofDays(daysAgo)),
        )
    )

    private suspend fun adibText(
        amount: String,
        shop: String,
        card: String = "234",
        at: Instant = now,
    ): CapturedTransactionEntity? = processor.onMessage(
        sender = "ADIB",
        body = "Trx. of AED$amount on your card ending *$card at $shop, UAE is Approved. " +
            "Avl. card bal is 4000.00. Trx Date: 14/01/27 13:05",
        receivedAt = at,
    )

    private suspend fun waiting(id: UUID): CapturedTransactionEntity = captured.findById(id)!!

    private suspend fun added(id: UUID?): TransactionEntity = transactions.findById(id!!)!!

    @Test
    fun `the card says the account, the account and the shop the category, and that the name`() = runTest {
        setUp(link("adib", "1234", adibCard), link("dib", null, current))
        captureConfig = captureConfig.copy(addWithoutReview = true)
        // the same supermarket: the family's on one card, a small shop's stock on the other
        bought("ORYX CENTER LLC", 60.0, groceries, "Weekly shopping", on = adibCard)
        bought("ORYX CENTER LLC", 60.0, business, "Stock", on = current)

        val item = adibText("62.50", "ORYX CENTER LLC")!!

        added(waiting(item.id).transactionId).let {
            it.accountId shouldBe adibCard.id
            it.categoryId shouldBe groceries.id
            it.title shouldBe "Weekly shopping"
            it.amount shouldBe 62.5
            it.bankDetails shouldBe "ORYX CENTER LLC"
        }
    }

    @Test
    fun `a card that isn't linked yet is asked about once`() = runTest {
        setUp(link("eib", "1111", firstEibCard))
        val first = adibText("45.00", "PALM GRILL")!!
        first.accountId shouldBe null

        processor.remembersCard(first, adibCard.id) shouldBe true
        processor.add(first, adibCard.id, categoryId = dining.id, title = "Lunch")

        captureConfig.links.last() shouldBe link("adib", "234", adibCard)
        val next = adibText("30.00", "PALM GRILL", at = now.plusSeconds(600))!!
        next.accountId shouldBe adibCard.id
        processor.remembersCard(next, adibCard.id) shouldBe false
        // and it learned what that shop is
        processor.suggestedCategory(next, next.accountId) shouldBe dining.id
        processor.suggestedTitle(next.copy(categoryId = dining.id)) shouldBe "Lunch"
    }

    @Test
    fun `its other purchases waiting for review go to the same account`() = runTest {
        setUp()
        val first = adibText("45.00", "PALM GRILL")!!
        val sameCard = adibText("30.00", "SEA SPICE", at = now.plusSeconds(60))!!
        val otherCard = adibText("20.00", "SEA SPICE", card = "678", at = now.plusSeconds(120))!!

        processor.add(first, adibCard.id, categoryId = null, title = null)

        waiting(sameCard.id).accountId shouldBe adibCard.id
        waiting(otherCard.id).accountId shouldBe null
    }

    @Test
    fun `a supplementary card is linked to the main card's account the first time`() = runTest {
        setUp(link("adib", "1234", adibCard))

        val supplementary = adibText("45.00", "PALM GRILL", card = "678")!!
        // it could be another card with a limit of its own: that's yours to say
        supplementary.accountId shouldBe null
        processor.add(supplementary, adibCard.id, categoryId = null, title = null)

        captureConfig.links shouldBe listOf(link("adib", "1234", adibCard), link("adib", "678", adibCard))
        adibText("30.00", "PALM GRILL", card = "678", at = now.plusSeconds(600))!!.accountId shouldBe adibCard.id
    }

    @Test
    fun `a card's payment links the card it reached, not the account it came from`() = runTest {
        setUp(link("dib", null, current))
        captureConfig = captureConfig.copy(enabledBankIds = captureConfig.enabledBankIds + "adcb")

        val payment = processor.onMessage(
            "ADCBAlert",
            "Your payment of AED 500.00 against Credit Card no. XXX5678 was received at 11:20 AM on 12/03/2026.",
            now,
        )!!
        processor.add(payment, current.id, categoryId = null, title = null, toAccountId = adcbCard.id)

        captureConfig.links.last() shouldBe link("adcb", "5678", adcbCard)
        added(waiting(payment.id).transactionId).let {
            it.type shouldBe TransactionType.TRANSFER
            it.accountId shouldBe current.id
            it.toAccountId shouldBe adcbCard.id
        }
    }

    @Test
    fun `linking a card in settings sorts out what waits for review`() = runTest {
        setUp()
        val item = adibText("45.00", "PALM GRILL")!!

        captureConfig = captureConfig.copy(links = listOf(link("adib", "1234", adibCard)))
        processor.onCardsLinked()

        waiting(item.id).accountId shouldBe adibCard.id
    }

    @Test
    fun `Google Wallet and the bank's text about one purchase count once`() = runTest {
        setUp(link("adib", "1234", adibCard))

        // Wallet shows four digits, the bank three
        processor.onWalletNotification("Palm Grill", "AED 45.00 with Visa ••1234", now)!!
            .accountId shouldBe adibCard.id
        adibText("45.00", "PALM GRILL", at = now.plusSeconds(20)) shouldBe null

        // the other way round, another purchase
        adibText("80.00", "SEA SPICE", at = now.plusSeconds(3_600))!!.accountId shouldBe adibCard.id
        processor.onWalletNotification("Sea Spice", "AED 80.00 with Visa ••1234", now.plusSeconds(3_620)) shouldBe null
    }

    @Test
    fun `when two categories fit, the notification asks, and your pick stays`() = runTest {
        setUp(link("adib", "1234", adibCard))
        // never on this card before
        bought("ORYX CENTER LLC", 60.0, groceries, "Weekly shopping", on = current)
        bought("ORYX CENTER LLC", 60.0, business, "Stock", on = current)

        val item = adibText("60.00", "ORYX CENTER LLC")!!
        verify {
            notifications.waiting(
                item,
                null,
                match { choices ->
                    choices.toSet() == setOf(
                        CategoryChoice(groceries.id, groceries.name),
                        CategoryChoice(business.id, business.name),
                    )
                }
            )
        }

        processor.chooseCategory(item.id, business.id)

        val chosen = waiting(item.id)
        processor.suggestedCategory(chosen, adibCard.id) shouldBe business.id
        processor.suggestedTitle(chosen) shouldBe "Stock"
        // and on another card too: it's what you said
        processor.suggestedCategory(chosen, secondEibCard.id) shouldBe business.id
    }

    @Test
    fun `picking another category renames it too, unless you named it yourself`() = runTest {
        setUp(link("adib", "1234", adibCard))
        captureConfig = captureConfig.copy(addWithoutReview = true)
        bought("OASIS STATION", 60.0, groceries, "Snacks", on = adibCard, daysAgo = 5)
        bought("OASIS STATION", 150.0, business, "Fuel", on = adibCard, daysAgo = 6)
        val snack = adibText("58.00", "OASIS STATION")!!
        added(waiting(snack.id).transactionId).title shouldBe "Snacks"

        processor.chooseCategory(snack.id, business.id)

        val fuel = added(waiting(snack.id).transactionId)
        fuel.categoryId shouldBe business.id
        fuel.title shouldBe "Fuel"

        transactions.save(fuel.copy(title = "Fuel for the trip"))
        processor.chooseCategory(snack.id, groceries.id)
        added(fuel.id).let {
            it.categoryId shouldBe groceries.id
            it.title shouldBe "Fuel for the trip"
        }
    }

    @Test
    fun `two cards of a bank whose texts don't say which card was paid`() = runTest {
        setUp(link("eib", "1111", firstEibCard), link("eib", "2222", secondEibCard), link("dib", null, current))
        bought("PALM GRILL", 300.0, dining, "Dinner", on = firstEibCard)
        bought("SEA SPICE", 700.0, dining, "Dinner", on = secondEibCard)

        // the statement names the card by its first digits; the second card owes that much
        processor.onMessage(
            "EI SMS",
            "Credit Card Mini Statement\nCard Starting: 512345\nStatement Date: 30/10/2026\n" +
                "Minimum Amount Due: AED 100.00\nAmount to be paid to avoid charges:  AED 700.00\n" +
                "Due Date: 25/11/2099\nPlease pay on or before due date to avoid commitment to donate amount.",
            now,
        ) shouldBe null
        transactions.findAllTransfersToAccount(secondEibCard.id).single().toAmount shouldBe 700.0

        fun paid(amount: String) = "This is to confirm receipt of your payment of AED $amount towards your " +
            "Credit Card starting with 512345  on 12/03/2026. Available limit is   AED 9,400.00."
        processor.onMessage("EI SMS", paid("700.00"), now.plusSeconds(60))!!.accountId shouldBe secondEibCard.id
        // could be either card: it asks
        processor.onMessage("EI SMS", paid("150.00"), now.plusSeconds(120))!!.accountId shouldBe null
    }

    /** Your bank's text about paying a card: it doesn't say which. */
    private fun bankPaidCard(amount: String, balance: String = "4,000.00") = "AED $amount has been debited from " +
        "A/C No. 012-345-678XXXX-01 for Card Payment. Available balance is AED $balance"

    /** Emirates Islamic's, about a day later: nor does this. */
    private fun eibReceived(amount: String) = "This is to confirm receipt of your payment of AED $amount towards " +
        "your Credit Card starting with 512345  on 12/03/2026. Available limit is   AED 9,400.00."

    private suspend fun transfers(): List<TransactionEntity> =
        listOf(adibCard, adcbCard, firstEibCard, secondEibCard)
            .flatMap { transactions.findAllTransfersToAccount(it.id) }
            .filter { it.dateTime != null }

    @Test
    fun `your bank's card payment pays the card that owes that much, without waiting for the card's text`() = runTest {
        setUp(link("dib", null, current), link("eib", "1111", firstEibCard), link("adib", "1234", adibCard))
        captureConfig = captureConfig.copy(addWithoutReview = true)
        bought("PALM GRILL", 212.35, dining, "Dinner", on = firstEibCard)
        bought("SEA SPICE", 480.10, dining, "Dinner", on = adibCard)

        val payment = processor.onMessage("DIB-SMS", bankPaidCard("212.35"), now)!!

        val paid = added(waiting(payment.id).transactionId)
        paid.type shouldBe TransactionType.TRANSFER
        paid.accountId shouldBe current.id
        paid.toAccountId shouldBe firstEibCard.id
        paid.toAmount shouldBe 212.35
        verify { notifications.added(any(), "Current account → First EIB card", emptyList()) }

        // the card's own text is that same payment
        processor.onMessage("EI SMS", eibReceived("212.35"), now.plus(Duration.ofHours(26)))
        transfers() shouldBe listOf(paid)
        captured.findPending() shouldBe emptyList()
    }

    @Test
    fun `with review on, it waits with both accounts filled in`() = runTest {
        setUp(link("dib", null, current), link("eib", "1111", firstEibCard))
        bought("PALM GRILL", 212.35, dining, "Dinner", on = firstEibCard)

        val payment = processor.onMessage("DIB-SMS", bankPaidCard("212.35"), now)!!

        captured.findPending() shouldBe listOf(payment)
        payment.type shouldBe TransactionType.TRANSFER
        payment.accountId shouldBe current.id
        payment.toAccountId shouldBe firstEibCard.id
        verify { notifications.waiting(payment, "Current account → First EIB card", emptyList()) }
    }

    @Test
    fun `a card payment that fits no card, or two, waits for you or for the card's text`() = runTest {
        setUp(link("dib", null, current), link("eib", "1111", firstEibCard))
        captureConfig = captureConfig.copy(addWithoutReview = true)
        bought("PALM GRILL", 212.35, dining, "Dinner", on = firstEibCard)
        bought("SEA SPICE", 90.0, dining, "Dinner", on = adibCard)
        bought("SEA SPICE", 90.0, dining, "Dinner", on = adcbCard)

        // paid in part: the card's text says which one it was
        val part = processor.onMessage("DIB-SMS", bankPaidCard("100.00"), now)!!
        part.type shouldBe TransactionType.EXPENSE
        processor.onMessage("EI SMS", eibReceived("100.00"), now.plus(Duration.ofHours(26)))
        transfers().single().toAccountId shouldBe firstEibCard.id

        // either of two
        processor.onMessage("DIB-SMS", bankPaidCard("90.00"), now)!!.toAccountId shouldBe null
        // and these aren't about paying a card
        bought("PALM GRILL", 1_250.0, dining, "Party", on = adibCard)
        processor.onMessage(
            "DIB-SMS",
            "AED 1,340.00 has been drawn from A/C No. 012-345-678XXXX-01 as OWN ACCOUNT TRNSFER.",
            now,
        )!!.toAccountId shouldBe null
        processor.onMessage(
            "DIB-SMS",
            "Online Purchase of AED 1,340.00 from a/c no. 012-345-6789***-01 on 11-MAR-2026 15:30 from " +
                "HAPPY CARD SHOP. Available balance is AED 2,660.00",
            now,
        )!!.let {
            it.merchant shouldBe "HAPPY CARD SHOP"
            it.type shouldBe TransactionType.EXPENSE
        }
        transfers().size shouldBe 1
    }

    @Test
    fun `a top-up is a transfer from the card it names`() = runTest {
        setUp(link("tabby", null, current), link("adib", "1234", adibCard))
        captureConfig = captureConfig.copy(enabledBankIds = captureConfig.enabledBankIds + "tabby")

        processor.onMessage(
            "Tabby",
            "AED 500 was added to your account using card ending 1234. Your new balance is AED 836.10.",
            now,
        )!!.let {
            it.type shouldBe TransactionType.TRANSFER
            it.accountId shouldBe adibCard.id
            it.toAccountId shouldBe current.id
        }
    }

    @Test
    fun `a card doesn't pay itself`() = runTest {
        // the bank's other texts go to its credit card, for want of its current account
        setUp(link("dib", null, adibCard))
        bought("PALM GRILL", 212.35, dining, "Dinner", on = adibCard)

        processor.onMessage("DIB-SMS", bankPaidCard("212.35"), now)!!.let {
            it.type shouldBe TransactionType.EXPENSE
            it.toAccountId shouldBe null
        }
    }

    @Test
    fun `two cards of a bank, paid from another bank whose text came first`() = runTest {
        setUp(link("eib", "1111", firstEibCard), link("eib", "2222", secondEibCard), link("dib", null, current))
        captureConfig = captureConfig.copy(addWithoutReview = true)
        bought("PALM GRILL", 300.0, dining, "Dinner", on = firstEibCard)
        bought("SEA SPICE", 700.0, dining, "Dinner", on = secondEibCard)
        processor.onMessage("DIB-SMS", bankPaidCard("700.00"), now)

        // the card doesn't owe it any more, and this text doesn't say which card it was
        processor.onMessage("EI SMS", eibReceived("700.00"), now.plus(Duration.ofHours(26)))

        transfers().single().toAccountId shouldBe secondEibCard.id
        captured.findPending() shouldBe emptyList()

        // paid in part, neither text says which card: it asks
        processor.onMessage("DIB-SMS", bankPaidCard("150.00"), now)
        processor.onMessage("EI SMS", eibReceived("150.00"), now.plusSeconds(60))!!.accountId shouldBe null
        // a purchase isn't a payment, even of what a card owes
        processor.onMessage("EI SMS", "Your Credit Card was charged AED 300.00 at PALM GRILL.", now)!!.let {
            it.type shouldBe TransactionType.EXPENSE
            it.accountId shouldBe null
        }
    }

    @Test
    fun `the same amount to two cards is two payments`() = runTest {
        setUp(link("dib", null, current), link("eib", "1111", firstEibCard))
        bought("PALM GRILL", 500.0, dining, "Dinner", on = firstEibCard)
        val first = processor.onMessage("DIB-SMS", bankPaidCard("500.00", balance = "1,400.00"), now)!!
        processor.add(first, current.id, categoryId = null, title = null, toAccountId = firstEibCard.id)
        bought("SEA SPICE", 500.0, dining, "Dinner", on = adibCard)

        val second = processor.onMessage("DIB-SMS", bankPaidCard("500.00", balance = "900.00"), now.plusSeconds(60))!!

        second.toAccountId shouldBe adibCard.id
        captured.findPending() shouldBe listOf(second)
    }

    @Test
    fun `a card payment you typed in yourself is pointed out in review`() = runTest {
        setUp(link("dib", null, current), link("eib", "1111", firstEibCard))
        captureConfig = captureConfig.copy(addWithoutReview = true)
        bought("PALM GRILL", 212.35, dining, "Dinner", on = firstEibCard)
        val typed = TransactionEntity(
            accountId = current.id,
            type = TransactionType.TRANSFER,
            amount = 212.35,
            toAccountId = firstEibCard.id,
            toAmount = 212.35,
            dateTime = now.minusSeconds(600),
        )
        transactions.save(typed)

        val fromBank = processor.onMessage("DIB-SMS", bankPaidCard("212.35"), now)!!
        processor.isPossibleDuplicate(fromBank) shouldBe true
        processor.dismiss(fromBank.id)
        val atCard = processor.onMessage("EI SMS", eibReceived("212.35"), now.plus(Duration.ofHours(26)))!!
        processor.isPossibleDuplicate(atCard) shouldBe true

        transfers() shouldBe listOf(typed)
        // another amount isn't
        processor.isPossibleDuplicate(atCard.copy(amount = 212.0)) shouldBe false
        processor.isPossibleDuplicate(fromBank.copy(amount = 212.0)) shouldBe false
        // sent from an account in another currency: what reached the card counts
        transactions.save(typed.copy(amount = 57.82))
        processor.isPossibleDuplicate(atCard) shouldBe true
        transactions.save(typed)
        // nor is one from another account, or an ordinary purchase
        processor.isPossibleDuplicate(fromBank.copy(accountId = adibCard.id)) shouldBe false
        processor.isPossibleDuplicate(fromBank.copy(isTransfer = false)) shouldBe false
    }

    @Test
    fun `testing a message shows where it would go, without saving anything`() = runTest {
        setUp(link("adib", "1234", adibCard))
        bought("ORYX CENTER LLC", 60.0, groceries, "Weekly shopping", on = adibCard)
        val text = "Trx. of AED62.50 on your card ending *234 at ORYX CENTER LLC, UAE is Approved. " +
            "Avl. card bal is 4000.00. Trx Date: 14/01/27 13:05"

        // with its sender, and pasted without
        listOf("ADIB", "").forEach { sender ->
            processor.preview(sender, text)!!.let {
                it.account shouldBe adibCard.name
                it.category shouldBe groceries.name
                it.title shouldBe "Weekly shopping"
            }
        }

        captureConfig = captureConfig.copy(links = captureConfig.links + link("dib", null, current))
        processor.preview("DIB-SMS", bankPaidCard("60.00"))!!.account shouldBe "Current account → ADIB card"
        captured.findPending() shouldBe emptyList()
    }
}
