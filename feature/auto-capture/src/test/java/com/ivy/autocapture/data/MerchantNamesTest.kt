package com.ivy.autocapture.data

import io.kotest.matchers.shouldBe
import org.junit.Test

class MerchantNamesTest {

    @Test
    fun `shops of a chain share a distinctive first word`() {
        val waha = MerchantNames.key("EMARAT 1234 AL WAHA, SHARJAH")!!
        val lakeside = MerchantNames.key("Emarat - Lakeside C-Stor, Dubai")!!

        MerchantNames.sameChain(waha, lakeside) shouldBe true
        MerchantNames.sameShop(waha, lakeside) shouldBe false
        // unrelated shops that only start alike
        val post = MerchantNames.key("EMIRATES POST")!!
        val transport = MerchantNames.key("EMIRATES TRANSPORT")!!
        MerchantNames.sameChain(post, transport) shouldBe false
        MerchantNames.sameChain(MerchantNames.key("AL MAYA")!!, MerchantNames.key("AL MADINA")!!) shouldBe false
    }

    @Test
    fun `key recognises the same shop despite location and company type`() {
        MerchantNames.key("SNOWFLAKE ICE CREAM CO LLC") shouldBe "snowflake ice cream"
        MerchantNames.key("Snowflake Ice Cream - Dubai") shouldBe "snowflake ice cream"
        MerchantNames.key("CARREFOUR MOE DUBAI AE") shouldBe "carrefour moe"
        MerchantNames.key("CARREFOUR MOE ABU DHABI") shouldBe "carrefour moe"
    }

    @Test
    fun `key ignores punctuation and store numbers`() {
        MerchantNames.key("ENOC 1023") shouldBe "enoc"
        MerchantNames.key("AMAZON.AE") shouldBe "amazon"
        MerchantNames.key("AMAZON NOW,DUBAI,AE") shouldBe "amazon now"
    }

    @Test
    fun `different shops of the same brand keep different keys`() {
        (MerchantNames.key("AMAZON NOW") == MerchantNames.key("AMAZON.AE")) shouldBe false
    }

    @Test
    fun `key ignores the payment processor in front of the shop`() {
        MerchantNames.key("TAP*Keeta") shouldBe "keeta"
        MerchantNames.key("MYF*KEETA") shouldBe "keeta"
        MerchantNames.key("WL *STEAM PURCHASE") shouldBe "steam purchase"
        MerchantNames.key("Paymob**PALM GRILL") shouldBe "palm grill"
        // paid in the bank's own app
        MerchantNames.key("MOBN-ETISALAT-1.23456789") shouldBe "etisalat"
        // a short name ending in * is the shop itself
        MerchantNames.key("TABB*") shouldBe "tabb"
    }

    @Test
    fun `key keeps initials`() {
        MerchantNames.key("H&M MARINA") shouldBe "hm marina"
        MerchantNames.key("H & M") shouldBe "hm"
    }

    @Test
    fun `the account a bill is for`() {
        MerchantNames.accountNumber("MOBN-ETISALAT-1.23456789") shouldBe "23456789"
        MerchantNames.accountNumber("ETISALAT-***654321") shouldBe "654321"
        // a branch, not an account
        MerchantNames.accountNumber("ENOC 1023") shouldBe null
        MerchantNames.accountNumber(null) shouldBe null
    }

    @Test
    fun `same shop when one name is cut shorter`() {
        MerchantNames.sameShop("emarat lakeside", "emarat lakeside stor") shouldBe true
        MerchantNames.sameShop("emarat lakeside stor", "emarat lakeside") shouldBe true
        MerchantNames.sameShop("keeta", "keeta") shouldBe true
        MerchantNames.sameShop("amazon", "amazon now") shouldBe false
        MerchantNames.sameShop("oryx center", "oryx hyper market") shouldBe false
    }

    @Test
    fun `your own title names the shop`() {
        MerchantNames.titleMatch("Oryx", MerchantNames.key("ORYX CENTER LLC")!!) shouldBe 4
        (MerchantNames.titleMatch("Seaspice", MerchantNames.key("SEA SPICE RESTAURANT")!!) > 0) shouldBe true
        MerchantNames.titleMatch("Keeta", MerchantNames.key("TAP*Keeta")!!) shouldBe 5
        val amazonNow = MerchantNames.key("AMAZON NOW,DUBAI")!!
        val amazonNowScore = MerchantNames.titleMatch("Amazon Now", amazonNow)
        (amazonNowScore > MerchantNames.titleMatch("Amazon", amazonNow)) shouldBe true
        MerchantNames.titleMatch("Hill Center", MerchantNames.key("HILL FARMS HPMKT LLC")!!) shouldBe 0
        MerchantNames.titleMatch("Dad", MerchantNames.key("DADA STORE")!!) shouldBe 0
    }

    @Test
    fun `no key without latin letters`() {
        MerchantNames.key("١٢٣") shouldBe null
        MerchantNames.key(null) shouldBe null
        MerchantNames.key("") shouldBe null
    }

    @Test
    fun `tidy makes a readable title`() {
        MerchantNames.tidy("SNOWFLAKE ICE CREAM CO LLC") shouldBe "Snowflake Ice Cream"
        MerchantNames.tidy("AMAZON NOW,DUBAI,AE") shouldBe "Amazon Now"
        MerchantNames.tidy("BAB AL BAHAR CAFETERIA") shouldBe "Bab Al Bahar Cafeteria"
        MerchantNames.tidy("BASKIN-ROBBINS DUBAI MALL") shouldBe "Baskin-Robbins Dubai Mall"
        MerchantNames.tidy("ENOC 1023") shouldBe "Enoc"
    }

    @Test
    fun `tidy drops the payment processor`() {
        MerchantNames.tidy("TAP*Keeta") shouldBe "Keeta"
        MerchantNames.tidy("MYF*KEETA") shouldBe "Keeta"
        MerchantNames.tidy("Paymob**PALM GRILL") shouldBe "Palm Grill"
    }

    @Test
    fun `tidy drops the till's code and the account a bill is for`() {
        MerchantNames.tidy("D123-PALM GRILL") shouldBe "Palm Grill"
        MerchantNames.tidy("MOBN-ETISALAT-1.23456789") shouldBe "Etisalat"
        MerchantNames.tidy("ETISALAT-***654321") shouldBe "Etisalat"
    }

    @Test
    fun `tidy keeps a short brand on its own in capitals`() {
        MerchantNames.tidy("KFC DUBAI") shouldBe "KFC"
        MerchantNames.tidy("CARREFOUR MOE DUBAI AE") shouldBe "Carrefour Moe"
    }

    @Test
    fun `tidy keeps names the bank already wrote in mixed case`() {
        MerchantNames.tidy("Amazon.ae") shouldBe "Amazon.ae"
        MerchantNames.tidy("Talabat, Dubai") shouldBe "Talabat"
    }

    @Test
    fun `tidy never returns an empty title`() {
        MerchantNames.tidy("7ELEVEN") shouldBe "7Eleven"
        MerchantNames.tidy("1234") shouldBe "1234"
    }
}
