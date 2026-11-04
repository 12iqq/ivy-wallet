package com.ivy.autocapture.data

import io.kotest.matchers.shouldBe
import org.junit.Test
import java.util.UUID

class PurchaseGuessTest {

    private val car = UUID.randomUUID()
    private val groceries = UUID.randomUUID()
    private val dining = UUID.randomUUID()
    private val delivery = UUID.randomUUID()

    private fun past(category: UUID, amount: Double, sameShop: Boolean = true, name: String = "$amount") =
        PurchaseGuess.Past(item = name, categoryId = category, amount = amount, weight = if (sameShop) 2.0 else 1.0)

    // Emarat: the shop at one station (and one snack once called dining), fuel at others
    private val emarat = listOf(4.5, 5.25, 9.0, 9.5, 10.25, 3.5, 8.75, 11.5, 9.75, 11.25, 6.25, 16.5)
        .map { past(groceries, it) } +
        past(dining, 5.5) +
        listOf(150.0, 100.0, 50.0).map { past(car, it, sameShop = false) }

    @Test
    fun `a snack at the petrol station is groceries, the tank is the car`() {
        PurchaseGuess.guess(emarat, 6.25)!!.let {
            it.categoryId shouldBe groceries
            it.sure shouldBe true
        }
        PurchaseGuess.guess(emarat, 130.03)!!.let {
            it.categoryId shouldBe car
            it.sure shouldBe true
            // the newest fuel stop for about as much gives its title too
            it.like shouldBe "150.0"
        }
    }

    @Test
    fun `an amount between the two isn't sure, and the other one is offered`() {
        val guess = PurchaseGuess.guess(emarat, 30.0)!!

        guess.sure shouldBe false
        setOf(guess.categoryId, guess.runnerUp) shouldBe setOf(car, groceries)
    }

    @Test
    fun `one category there is always sure`() {
        val eatRoute = listOf(past(dining, 15.0), past(dining, 64.0), past(dining, 28.0))

        PurchaseGuess.guess(eatRoute, 300.0) shouldBe
            PurchaseGuess.Guess(like = "64.0", categoryId = dining, sure = true, runnerUp = null)
    }

    @Test
    fun `dining in or delivery at the same price can't be told apart, so it asks`() {
        val eatRoute = listOf(past(dining, 42.0), past(delivery, 45.0), past(dining, 35.0), past(delivery, 56.0))

        PurchaseGuess.guess(eatRoute, 40.0)!!.sure shouldBe false
    }

    @Test
    fun `of purchases for about as much, the newest gives the name you use now`() {
        val renamed = listOf(past(groceries, 60.0, name = "Nesto"), past(groceries, 52.0, name = "Nesto Center"))

        PurchaseGuess.guess(renamed, 53.0)!!.like shouldBe "Nesto"
    }

    @Test
    fun `nothing to go by`() {
        PurchaseGuess.guess(emptyList<PurchaseGuess.Past<String>>(), 10.0) shouldBe null
        PurchaseGuess.guess(emarat, 0.0) shouldBe null
    }
}
