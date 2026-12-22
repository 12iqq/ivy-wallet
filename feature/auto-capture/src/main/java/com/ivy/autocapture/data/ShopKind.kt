package com.ivy.autocapture.data

/**
 * What a shop sells, read from its name: a first guess for places you haven't been to.
 * [words] are what UAE shops carry in their names, [categories] what people call the category
 * they keep such purchases in.
 */
enum class ShopKind(private val words: Set<String>, private val categories: Set<String>) {
    Food(
        words = setOf(
            "restaurant", "restaurants", "rest", "cafe", "cafeteria", "coffee", "tea", "karak", "bakery", "bakeries",
            "sweets", "chocolate", "dessert", "desserts", "donuts", "juice", "juices", "patisserie", "roastery",
            "pizza", "pizzeria", "burger", "burgers", "shawarma", "broast", "grill", "grills", "kitchen", "mandi",
            "biryani", "kebab", "kabab", "bbq", "sushi", "noodles", "steakhouse", "eatery", "diner", "catering",
        ),
        categories = setOf("food", "dining", "restaurant", "restaurants", "eating", "cafe", "coffee", "takeaway"),
    ),
    Groceries(
        words = setOf(
            "grocery", "groceries", "supermarket", "hypermarket", "hpmkt", "minimart", "mart", "baqala", "foodstuff",
            "butchery", "vegetables", "fruits",
        ),
        categories = setOf("groceries", "grocery", "supermarket"),
    ),
    Health(
        words = setOf(
            "pharmacy", "pharmacies", "clinic", "clinics", "hospital", "medical", "polyclinic", "dental", "optics",
            "optical", "opticians", "laboratory", "diagnostic", "physiotherapy",
        ),
        categories = setOf("health", "healthcare", "medical", "medicine", "pharmacy", "doctor"),
    ),
    Fuel(
        words = setOf("petrol", "fuel", "adnoc", "enoc", "eppco", "emarat"),
        categories = setOf("fuel", "petrol", "car", "transport"),
    ),
    Car(
        words = setOf("parking", "salik", "darb", "garage", "tyre", "tyres", "carwash", "automobile"),
        categories = setOf("car", "parking", "transport"),
    ),
    Rides(
        words = setOf("taxi", "metro", "careem", "uber", "bus"),
        categories = setOf("transport", "transportation", "taxi", "commute"),
    ),
    Bills(
        words = setOf(
            "etisalat", "telecom", "dewa", "sewa", "fewa", "addc", "aadc", "etihadwe", "empower", "tabreed",
            "insurance",
        ),
        categories = setOf("bills", "bill", "utilities"),
    ),
    Fun(
        words = setOf(
            "cinema", "cinemas", "theatre", "theater", "movie", "movies", "games", "gaming", "waterpark", "bowling",
            "arcade",
        ),
        categories = setOf("entertainment", "fun", "leisure", "movies", "cinema"),
    ),
    Travel(
        words = setOf("airline", "airlines", "airways", "hotel", "hotels", "resort", "resorts", "tourism", "travels"),
        categories = setOf("travel", "travelling", "holiday", "holidays", "trips", "vacation"),
    ),
    Shopping(
        words = setOf(
            "fashion", "garments", "clothing", "footwear", "shoes", "boutique", "textiles", "electronics", "furniture",
            "department", "bookshop", "bookstore", "stationery", "perfume", "perfumes", "cosmetics", "jewellery",
            "jewelry", "toys",
        ),
        categories = setOf("shopping", "clothes", "clothing"),
    ),
    Care(
        words = setOf("salon", "saloon", "barber", "barbers", "barbershop", "spa"),
        categories = setOf("beauty", "grooming", "haircut", "personal"),
    ),
    Fitness(
        words = setOf("gym", "fitness"),
        categories = setOf("fitness", "gym", "sport", "sports"),
    ),
    Education(
        words = setOf("school", "nursery", "academy", "university", "college", "institute"),
        categories = setOf("education", "school", "study", "studies"),
    ),
    Charity(
        words = setOf("charity", "charitable", "foundation", "zakat", "sadaqah"),
        categories = setOf("charity", "donations", "donation", "zakat"),
    ),
    ;

    /** Whether you'd keep this kind of purchase in a category with this name ("Food & Drinks"). */
    fun fits(categoryName: String): Boolean = words(categoryName).any { it in categories }

    companion object {
        /** Banks cut names at about this length, in the middle of a word ("PALM VIEW RESTAUR"). */
        private const val CUT_NAME = 20
        private const val CUT_WORD = 4

        /** So much of a word can't be the start of anything else ("SUPERMAR"). */
        private const val CLEAR_START = 6
        private val notLetters = Regex("[^a-z]+")

        fun of(shop: String?): Set<ShopKind> {
            if (shop == null) return emptySet()
            val words = words(shop)
            val cut = words.lastOrNull()?.takeIf { shop.length >= CUT_NAME && it.length >= CUT_WORD }
            return entries.filterTo(mutableSetOf()) { kind ->
                words.any { it in kind.words } || kind.words.any { known ->
                    cut != null && known.startsWith(cut) ||
                        words.any { it.length >= CLEAR_START && known.startsWith(it) }
                }
            }
        }

        private fun words(text: String): List<String> =
            text.lowercase().split(notLetters).filter { it.isNotEmpty() }
    }
}
