package com.ivy.autocapture.data

import com.ivy.base.model.TransactionType
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

class PurchaseGuessTest {

    private val now = Instant.parse("2027-01-15T10:00:00Z")
    private val homeCard = UUID.randomUUID()
    private val shopCard = UUID.randomUUID()
    private val newCard = UUID.randomUUID()

    private val car = UUID.randomUUID()
    private val groceries = UUID.randomUUID()
    private val dining = UUID.randomUUID()
    private val business = UUID.randomUUID()
    private val bills = UUID.randomUUID()
    private val categories = mapOf(
        car to "Car",
        groceries to "Groceries",
        dining to "Dining out",
        business to "Business",
        bills to "Bills",
    )

    @Suppress("LongParameterList")
    private fun past(
        shop: String?,
        amount: Double,
        category: UUID,
        title: String? = null,
        card: UUID = homeCard,
        daysAgo: Long = 20,
        type: TransactionType = TransactionType.EXPENSE,
    ) = PastPurchase(
        id = UUID.randomUUID(),
        type = type,
        accountId = card,
        categoryId = category,
        amount = amount,
        at = now.minus(Duration.ofDays(daysAgo)),
        merchant = shop,
        title = title,
    )

    private fun purchase(
        shop: String?,
        amount: Double,
        card: UUID? = homeCard,
        type: TransactionType = TransactionType.EXPENSE,
    ) = NewPurchase(type = type, accountId = card, amount = amount, at = now, merchant = shop)

    // the shop of one petrol station, and the pumps of others of the same chain
    private val station = listOf(7.0, 9.0, 12.0, 8.0, 14.0, 11.0)
        .map { past("OASIS STATION AL WAHA", it, groceries, "Snacks") } +
        listOf(120.0, 90.0, 140.0, 110.0).map { past("OASIS STATION MARINA", it, car, "Fuel") }

    @Test
    fun `a snack at the petrol station is groceries, the tank is the car`() {
        PurchaseGuess.category(purchase("OASIS STATION AL WAHA", 10.0), station, categories)!!.let {
            it.categoryId shouldBe groceries
            it.sure shouldBe true
        }
        PurchaseGuess.category(purchase("OASIS STATION MARINA", 130.0), station, categories)!!.let {
            it.categoryId shouldBe car
            it.sure shouldBe true
        }
    }

    @Test
    fun `the name goes by the category`() {
        val snackOrFuel = purchase("OASIS STATION LAKESIDE", 60.0)

        PurchaseGuess.title(snackOrFuel, groceries, station) shouldBe "Snacks"
        PurchaseGuess.title(snackOrFuel, car, station) shouldBe "Fuel"
    }

    // one supermarket: the family's shopping on one card, a small shop's stock on the other
    private val supermarket = (1L..5L).flatMap { week ->
        listOf(
            past("ORYX CENTER LLC", 40.0 + week, groceries, "Weekly shopping", card = homeCard, daysAgo = 7 * week),
            past("ORYX CENTER LLC", 40.0 + week, business, "Stock", card = shopCard, daysAgo = 7 * week),
        )
    }

    @Test
    fun `the card decides first`() {
        val onHomeCard = PurchaseGuess.category(purchase("ORYX CENTER LLC", 43.0, homeCard), supermarket, categories)!!
        onHomeCard.categoryId shouldBe groceries
        onHomeCard.sure shouldBe true

        val onShopCard = PurchaseGuess.category(purchase("ORYX CENTER LLC", 43.0, shopCard), supermarket, categories)!!
        onShopCard.categoryId shouldBe business
        onShopCard.sure shouldBe true
    }

    @Test
    fun `on a card without a history it asks between the two, then follows what you picked`() {
        val first = PurchaseGuess.category(purchase("ORYX CENTER LLC", 43.0, newCard), supermarket, categories)!!
        first.sure shouldBe false
        setOf(first.categoryId, first.runnerUp) shouldBe setOf(groceries, business)

        val learned = supermarket + past("ORYX CENTER LLC", 43.0, business, "Stock", card = newCard, daysAgo = 1)
        PurchaseGuess.category(purchase("ORYX CENTER LLC", 45.0, newCard), learned, categories)!!
            .categoryId shouldBe business
    }

    @Test
    fun `one odd purchase on a card doesn't outweigh what the card is for`() {
        val history = (1L..12L).map { past("SHOP NUMBER $it", 30.0, business, card = shopCard, daysAgo = it) } +
            past("HILL FARMS HPMKT LLC", 30.0, groceries, card = shopCard, daysAgo = 3) +
            past("HILL FARMS HPMKT LLC", 30.0, business, card = shopCard, daysAgo = 9)

        PurchaseGuess.category(purchase("HILL FARMS HPMKT LLC", 28.0, shopCard), history, categories)!!
            .categoryId shouldBe business
    }

    @Test
    fun `one category there is always sure`() {
        val history = listOf(past("PALM GRILL", 15.0, dining), past("PALM GRILL", 64.0, dining))

        val guess = PurchaseGuess.category(purchase("PALM GRILL", 300.0), history, categories)!!

        guess.categoryId shouldBe dining
        guess.sure shouldBe true
    }

    @Test
    fun `a place you haven't been to goes by what its name says it sells`() {
        val guess = PurchaseGuess.category(purchase("SEA SPICE RESTAURANT", 55.0), emptyList(), categories)!!

        guess.categoryId shouldBe dining
        PurchaseGuess.title(purchase("SEA SPICE RESTAURANT", 55.0), dining, emptyList()) shouldBe
            "Sea Spice Restaurant"
        // nothing in the name, nothing to go by
        PurchaseGuess.category(purchase("QUARTZ LLC", 55.0), emptyList(), categories) shouldBe null
        PurchaseGuess.category(purchase(null, 55.0), station, categories) shouldBe null
    }

    @Test
    fun `once you've been to others that sell the same, it goes by where you keep those`() {
        val restaurants = listOf("PALM VIEW RESTAURANT", "LOTUS CAFE", "HILL KITCHEN", "BAB AL BAHAR GRILL")
            .mapIndexed { i, shop -> past(shop, 50.0 + i, business, card = shopCard, daysAgo = 10L + i) }
        val new = purchase("SEA SPICE RESTAURANT", 55.0, shopCard)

        PurchaseGuess.category(new, emptyList(), categories)!!.categoryId shouldBe dining
        PurchaseGuess.category(new, restaurants, categories)!!.categoryId shouldBe business
    }

    @Test
    fun `your own name for a shop counts before the bank ever named it`() {
        val typedIn = listOf(past(shop = null, amount = 40.0, category = business, title = "Oryx"))

        PurchaseGuess.category(purchase("ORYX CENTER LLC", 45.0), typedIn, categories)!!.categoryId shouldBe business
        PurchaseGuess.title(purchase("ORYX CENTER LLC", 45.0), business, typedIn) shouldBe "Oryx"
    }

    @Test
    fun `two lines of the same phone company keep their names`() {
        val history = listOf(
            past("ETISALAT-1.23456789", 400.0, bills, "Home internet", daysAgo = 30),
            past("ETISALAT-***654321", 250.0, bills, "My phone", daysAgo = 31),
        )

        PurchaseGuess.title(purchase("ETISALAT-1.23456789", 300.0), bills, history) shouldBe "Home internet"
        PurchaseGuess.title(purchase("ETISALAT-***654321", 330.0), bills, history) shouldBe "My phone"
    }

    @Test
    fun `the name you use lately wins, unless the amount is the other one's`() {
        val history = listOf(
            past("CITY PROPERTIES", 3_000.0, bills, "Rent", daysAgo = 90),
            past("CITY PROPERTIES", 3_000.0, bills, "Rent", daysAgo = 180),
            past("CITY PROPERTIES", 150.0, bills, "Parking space", daysAgo = 5),
        )

        PurchaseGuess.title(purchase("CITY PROPERTIES", 3_000.0), bills, history) shouldBe "Rent"
        PurchaseGuess.title(purchase("CITY PROPERTIES", 160.0), bills, history) shouldBe "Parking space"
    }

    @Test
    fun `a refund is like the purchases there`() {
        val bought = listOf(past("PALM GRILL", 80.0, dining, "Dinner"))
        val refund = purchase("PALM GRILL", 80.0, type = TransactionType.INCOME)

        PurchaseGuess.category(refund, bought, categories)!!.categoryId shouldBe dining
    }

    @Test
    fun `a category you deleted isn't suggested`() {
        val history = listOf(past("PALM GRILL", 80.0, UUID.randomUUID()), past("PALM GRILL", 20.0, dining))

        PurchaseGuess.category(purchase("PALM GRILL", 80.0), history, categories)!!.categoryId shouldBe dining
    }
}
