package com.liteiptv.tv

/**
 * Arabic sports channels go first, in the order people look for them: beIN, then Thmanyah,
 * then SSC, Abu Dhabi, Dubai, Alkass, the other Gulf and Arab sports channels. The same order
 * puts their categories at the top of the category list.
 */
object Sports {
    private val brands: List<Regex> = listOf(
        "bein|بي ?ان|بي إن",
        "thmanyah|thamanyah|thmanya|ثمانية|ثمانيه",
        "\\bssc\\b|saudi sports company|الرياضية السعودية",
        "abu ?dhabi sports?|\\bad sports?|ابوظبي الرياض|أبوظبي الرياض|أبو ظبي الرياض",
        "dubai sports?|دبي الرياض",
        "al ?kass|الكأس",
        "\\bksa sports?|saudi sports?|sharjah sports?|oman sports?|bahrain sports?|kuwait sports?|qatar sports?|" +
            "on ?time sports?|\\bon sports?|nile sports?|jordan sports?|iraq sports?|alwan sports?|arryadia|الرياضية|" +
            "الشارقة الرياض|عمان الرياض|البحرين الرياض|الكويت الرياض|أون تايم|اون تايم|starzplay sports?|shahid sports?|yas sports?",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    /** A country tag in front of the name that is not Arab: "FR: beIN SPORTS 1" is not for this list. */
    private val foreign = Regex("^\\W*(fr|tr|uk|gb|en|es|de|it|us|pt|nl|be|pl|ru|in|id|my|th|ca|au|ir|pk|af|asia|latino|br)\\b\\W",
        RegexOption.IGNORE_CASE)
    private val number = Regex("(\\d{1,2})(?!\\d)")
    private val sports = Regex("sport|رياض|bein|بي ?ان|ثماني|thmanyah|ssc|kass|الكأس", RegexOption.IGNORE_CASE)

    /** 0 for beIN, 1 for Thmanyah, … ; -1 when the channel is not an Arabic sports channel. */
    fun rank(name: String, cat: String = ""): Int {
        if (foreign.containsMatchIn(name) || foreign.containsMatchIn(cat)) return -1
        val i = brands.indexOfFirst { it.containsMatchIn(name) }
        return i
    }

    /** Inside a brand: the numbered channels in order (1, 2, 3 …), then MAX, then the rest. */
    private fun within(name: String): Int {
        val n = number.find(name.replace(Regex("(?i)\\b(hd|fhd|uhd|4k|8k|sd|hevc|h265|720p?|1080p?|2160p?)\\b"), ""))
            ?.groupValues?.get(1)?.toIntOrNull()
        val max = Regex("(?i)\\bmax\\b|ماكس").containsMatchIn(name)
        val extra = Regex("(?i)xtra|extra|premium|news|إخبار|اخبار").containsMatchIn(name)
        return (if (max) 100 else if (extra) 200 else if (n == null) 300 else 0) + (n ?: 99)
    }

    fun sortItems(items: List<Item>): List<Item> {
        val keyed = items.mapIndexed { i, it ->
            val r = rank(it.name, it.cat)
            Triple(it, if (r < 0) Int.MAX_VALUE else r * 1000 + within(it.title), i)
        }
        return keyed.sortedWith(compareBy({ it.second }, { it.third })).map { it.first }
    }

    /**
     * Categories that are sports and mostly hold Arabic sports channels go first, ordered by their
     * best channel (a beIN category before a Thmanyah one); the rest keep the provider's order.
     */
    fun sortCats(cats: List<String>, items: List<Item>): List<String> {
        val best = HashMap<String, Int>(); val count = HashMap<String, Int>(); val ar = HashMap<String, Int>()
        for (it in items) {
            count[it.cat] = (count[it.cat] ?: 0) + 1
            val r = rank(it.name, it.cat)
            if (r >= 0) { ar[it.cat] = (ar[it.cat] ?: 0) + 1; best[it.cat] = minOf(best[it.cat] ?: r, r) }
        }
        fun score(c: String): Int {
            val n = count[c] ?: return Int.MAX_VALUE
            val a = ar[c] ?: 0
            val looksSports = sports.containsMatchIn(c)
            if (a == 0 || foreign.containsMatchIn(c)) return Int.MAX_VALUE
            if (!looksSports && a * 2 < n) return Int.MAX_VALUE        // a general category with a few sports channels
            return best[c]!!
        }
        return cats.withIndex().sortedWith(compareBy({ score(it.value) }, { it.index })).map { it.value }
    }
}
