package com.ivy.autocapture.data

import io.kotest.matchers.shouldBe
import org.junit.Test

class ShopKindTest {

    @Test
    fun `what a shop sells, by its name`() {
        ShopKind.of("SEA SPICE RESTAURANT") shouldBe setOf(ShopKind.Food)
        ShopKind.of("Al Waha Pharmacy, Dubai") shouldBe setOf(ShopKind.Health)
        ShopKind.of("HILL FARMS HPMKT LLC") shouldBe setOf(ShopKind.Groceries)
        ShopKind.of("ENOC SITE 1234") shouldBe setOf(ShopKind.Fuel)
        ShopKind.of("QUARTZ LLC") shouldBe emptySet()
        ShopKind.of(null) shouldBe emptySet()
    }

    @Test
    fun `names the bank cut short`() {
        // cut in the middle of the last word
        ShopKind.of("PALM VIEW LAKE RESTAU") shouldBe setOf(ShopKind.Food)
        ShopKind.of("AL WAHA SUPERMAR") shouldBe setOf(ShopKind.Groceries)
        // a short name isn't cut: "REST" could be anything, "PHAR" too
        ShopKind.of("PHAR") shouldBe emptySet()
    }

    @Test
    fun `the category you keep such purchases in`() {
        ShopKind.Food.fits("Food & Drinks") shouldBe true
        ShopKind.Food.fits("Dining") shouldBe true
        ShopKind.Food.fits("Groceries") shouldBe false
        ShopKind.Fuel.fits("Car") shouldBe true
        ShopKind.Health.fits("Health") shouldBe true
    }
}
