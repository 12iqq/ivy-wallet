package com.ivy.autocapture.data

/**
 * Bank SMS name a shop the way the card network knows it ("SNOWFLAKE ICE CREAM CO LLC",
 * "CARREFOUR MOE DUBAI AE"). These helpers recognise the same shop across messages and
 * turn the raw text into something readable for a first-time title.
 */
object MerchantNames {
    private const val KeyWords = 3
    private const val MaxUpperCaseWord = 3
    private const val MinSpacedTitle = 5
    private const val MinBrand = 2

    /** Where the shop is or what kind of company it is - not which shop it is. */
    private val noise = setOf(
        "dubai", "sharjah", "ajman", "fujairah", "ae", "are", "uae",
        "llc", "fze", "fzco", "fzllc", "co", "est", "br",
    )
    private val abuDhabi = Regex("""(?i)\babu\s*dhabi\b""")

    /** First words that unrelated shops share, so they don't make a chain. */
    private val commonFirstWords = setOf(
        "al", "el", "la", "le", "the", "new", "my", "mr", "dr", "st", "abu", "umm", "bin", "bab", "dar", "qasr", "burj",
        "noor", "city", "grand", "royal", "golden", "super", "mini", "emirates", "union", "gulf", "arabian",
        "international", "national", "global", "united", "star", "best", "first", "modern", "smart", "digital",
        "prime", "mega", "hyper", "happy", "dream", "fresh", "home", "house", "tea", "coffee", "pizza", "burger",
        "cafe", "cafeteria", "restaurant", "bakery", "pharmacy", "supermarket", "market", "mart", "trading",
        "general", "services", "center", "centre", "shop", "store", "bait", "beit",
    )

    /**
     * What comes before the shop: a payment processor ("TAP*Keeta", "WL *STEAM PURCHASE",
     * "Paymob**PALM GRILL"), or the bank's app when you pay a bill in it ("MOBN-ETISALAT-1.23456789").
     */
    private val prefix = Regex(
        """(?i)^(?:(?:[A-Z]{1,4}|paymob|paypal|ziina|nomod|geidea|sumup|stripe)\s?\*+\s*|MOBN\s?-\s*)(?=\S)"""
    )

    /** "H&M", "M & S": the letters are the name. */
    private val initials = Regex("""\b([A-Za-z])\s?&\s?([A-Za-z])\b""")
    private val notLetters = Regex("[^a-z]+")

    /** Numbers this long are an account, not a branch. */
    private val account = Regex("""\d{6,}""")

    /** "PALM GRILL" in "D123-PALM GRILL": the till's code in front. */
    private val codeInFront = Regex("""^[A-Za-z]?\d{2,}\s*-\s*(?=[A-Za-z]{2})""")

    /** "ETISALAT" in "ETISALAT-1.23456789" or "ETISALAT-***456789": the account the bill is for. */
    private val accountBehind = Regex("""(?<=[A-Za-z])\s*-\s*[^\s-]*\d{4,}$""")

    /**
     * Identifies the shop: "SNOWFLAKE ICE CREAM CO LLC" and "Snowflake Ice Cream - Dubai"
     * both give "snowflake ice cream". null when there's nothing to recognise it by.
     */
    fun key(merchant: String?): String? = merchant.orEmpty()
        .replace(prefix, "")
        .replace(abuDhabi, " ")
        .replace(initials, "$1$2")
        .lowercase()
        .split(notLetters)
        .filter { it.length > 1 && it !in noise }
        .take(KeyWords)
        .joinToString(" ")
        .takeIf { it.isNotEmpty() }

    /**
     * The account a bill is for, when the bank's text names it ("SEWA No.-1234567890"): the bills
     * of two homes, or of two phones, have the same shop but not the same account.
     */
    fun accountNumber(merchant: String?): String? =
        account.findAll(merchant.orEmpty()).map { it.value }.maxByOrNull { it.length }

    /**
     * Whether two [key]s are the same shop: equal, or one cut shorter ("emarat lakeside" and
     * "emarat lakeside stor"). A one-word key must be equal, so "amazon" isn't "amazon now".
     */
    fun sameShop(a: String, b: String): Boolean {
        if (a == b) return true
        val (shorter, longer) = if (a.length <= b.length) a to b else b to a
        return ' ' in shorter && longer.startsWith(shorter)
    }

    /**
     * Whether two [key]s are shops of the same chain: "emarat al waha" and "emarat lakeside stor"
     * are both Emarat. Only by a distinctive first word, not one many unrelated shops start with.
     */
    fun sameChain(a: String, b: String): Boolean {
        val brand = a.substringBefore(' ')
        return brand == b.substringBefore(' ') && brand.length >= MinBrand && brand !in commonFirstWords
    }

    /**
     * How well one of your titles names the shop with this [key]: the length matched, or 0.
     * "Oryx" names ORYX CENTER LLC, "Seaspice" names SEA SPICE RESTAURANT, and for
     * AMAZON NOW "Amazon Now" beats "Amazon".
     */
    fun titleMatch(title: String, merchantKey: String): Int = key(title)?.let { keyMatch(it, merchantKey) } ?: 0

    /** [titleMatch] for a title's [key]. */
    fun keyMatch(titleKey: String, merchantKey: String): Int {
        if (merchantKey == titleKey || merchantKey.startsWith("$titleKey ")) return titleKey.length
        // written with different spacing ("Seaspice" / "SEA SPICE")
        val titleLetters = titleKey.filter { it.isLetter() }
        val spaced = titleLetters.length >= MinSpacedTitle &&
            merchantKey.filter { it.isLetter() }.startsWith(titleLetters)
        return if (spaced) titleLetters.length else 0
    }

    /**
     * "SNOWFLAKE ICE CREAM CO LLC" -> "Snowflake Ice Cream", "AMAZON NOW,DUBAI,AE" -> "Amazon Now".
     * Drops trailing locations, company types and store codes; text that isn't all
     * capitals is kept as the bank wrote it.
     */
    fun tidy(merchant: String): String {
        val words = merchant.replace(prefix, "").replace(codeInFront, "").replace(abuDhabi, " ")
            .split(Regex("""[\s,]+"""))
            .filter { it.isNotEmpty() }
            .toMutableList()
        while (words.size > 1 && words.last().isTrailingNoise()) words.removeAt(words.lastIndex)
        val name = words.joinToString(" ").replace(accountBehind, "").trim('-', '.', ' ')
        if (name.isEmpty()) return merchant.trim()
        return when {
            name.any { it.isLowerCase() } -> name
            // a short brand on its own ("KFC") reads better in capitals
            ' ' !in name && name.count { it.isLetter() } <= MaxUpperCaseWord -> name
            else -> name.split(" ").joinToString(" ") { it.titleCase() }
        }
    }

    private fun String.isTrailingNoise(): Boolean {
        val letters = lowercase().filter { it.isLetter() }
        return letters.isEmpty() || letters in noise || any { it.isDigit() }
    }

    /** "BASKIN-ROBBINS" -> "Baskin-Robbins", "7ELEVEN" -> "7Eleven". */
    private fun String.titleCase(): String {
        val lower = lowercase()
        val first = lower.indexOfFirst { it.isLetter() }
        return lower.mapIndexed { i, c -> if (i == first || i > 0 && lower[i - 1] == '-') c.uppercaseChar() else c }
            .joinToString("")
    }
}
