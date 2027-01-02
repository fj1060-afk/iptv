package com.liteiptv.tv

import java.text.Normalizer

/** Same rules as the Windows player (iptv_core.py): one channel, however many copies the provider lists. */
object Merge {
    private const val B = "(?<![a-z0-9])"
    private const val E = "(?![a-z0-9])"
    private val Q = listOf(
        2160 to Regex("$B(?:4k|uhd|2160p?|8k)$E|ᵁᴴᴰ|ᴬᴷ", RegexOption.IGNORE_CASE),
        1080 to Regex("$B(?:fhd|full\\s*hd|1080[pi]?)$E|ᶠᴴᴰ|ᶠᵘˡˡᴴᴰ", RegexOption.IGNORE_CASE),
        720 to Regex("$B(?:hd|720p?|hq)$E|ᴴᴰ", RegexOption.IGNORE_CASE),
        480 to Regex("$B(?:sd|480p?|576p?|lq)$E|ˢᴰ", RegexOption.IGNORE_CASE),
    )
    private val NOISE = Regex("$B(?:hevc|h\\.?265|h\\.?264|x265|\\d{2,3}\\s*fps|fps|raw|ᴿᴬᵂ|vip|backup|bk|multi[\\s-]*audio)$E", RegexOption.IGNORE_CASE)
    private val PUNCT = Regex("[|:()\\[\\]{}\\-_.•◉●★☆✦⭐#*/\\\\+]+")
    private val SPACES = Regex("\\s+")
    private val ARROWS = Regex("(?<=[▸►▶•])|(?=[▸►▶•])")
    private val EMPTY_BR = Regex("[\\(\\[]\\s*[\\)\\]]")
    private val END = Regex("\\s*[|\\-•◉&+:]+\\s*$")
    private val COUNTRY = Regex("^[A-Za-z]{2,3}\\s*[:|\\-]\\s*(?=\\S)")
    private val TAG_SPLIT = Regex("[\\s&+]+")
    private val CAT_END = Regex("\\s*[&+|\\-]+\\s*$")
    private val TRAIL = setOf(
        "f", "fhd", "hd", "sd", "uhd", "4k", "8k", "raw", "be", "vip", "nm", "tk", "m", "backup", "bk",
        "hevc", "h265", "h.265", "h264", "hq", "lq", "&", "+", "and", "-", "|",
    )

    fun claimed(name: String): Int = Q.firstOrNull { it.second.containsMatchIn(name) }?.first ?: 0

    fun label(h: Int): String = when {
        h <= 0 -> ""
        h >= 2000 -> "4K"
        h >= 1000 -> "FHD"
        h >= 700 -> "HD"
        else -> "SD"
    }

    private fun nfkc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC)

    private fun isTagChar(cp: Int): Boolean {
        if (cp < 0xB2 || cp in 0x600..0x6FF) return false
        val t = Character.getType(cp)
        if (t != Character.MODIFIER_LETTER.toInt() && t != Character.OTHER_NUMBER.toInt()) return false
        val s = String(Character.toChars(cp))
        return nfkc(s) != s
    }

    /** "THMANYAH ᴮᴱ ⱽᴵᴾ" -> ("THMANYAH  ", ["BE", "VIP"]) */
    fun splitTags(name: String): Pair<String, List<String>> {
        if (name.none { it.code >= 0xB2 && it.code !in 0x600..0x6FF }) return name to emptyList()
        val out = StringBuilder(); val tags = ArrayList<String>(); var cur = StringBuilder()
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i); i += Character.charCount(cp)
            if (isTagChar(cp)) {
                cur.append(nfkc(String(Character.toChars(cp)))); continue
            }
            if (cur.isNotEmpty()) {
                tags.add(cur.toString()); cur = StringBuilder()
            }
            out.appendCodePoint(cp)
        }
        if (cur.isNotEmpty()) tags.add(cur.toString())
        return out.toString() to tags.map { it.uppercase() }
    }

    private fun stripTrailing(text: String): Pair<String, List<String>> {
        val parts = ArrayList<String>(); val dropped = ArrayList<String>()
        for (part in text.split(ARROWS)) {
            if (part.length == 1 && part in "▸►▶•") {
                parts.add(part); continue
            }
            val words = part.split(SPACES).filter { it.isNotEmpty() }.toMutableList()
            while (words.size > 1 && words.last().lowercase().trim('(', ')', '[', ']') in TRAIL) {
                dropped.add(0, words.removeAt(words.size - 1).trim('(', ')', '[', ']'))
            }
            parts.add(words.joinToString(" "))
        }
        return parts.filter { it.isNotEmpty() }.joinToString(" ").trim() to
            dropped.filter { it !in listOf("&", "+", "-", "|") && it.lowercase() != "and" }.map { it.uppercase() }
    }

    private fun noSymbols(text: String): String {
        val sb = StringBuilder(); var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i); i += Character.charCount(cp)
            val t = Character.getType(cp)
            if (t == Character.OTHER_SYMBOL.toInt() || t == Character.MODIFIER_SYMBOL.toInt() || t == Character.SURROGATE.toInt() ||
                cp == '▸'.code || cp == '►'.code || cp == '▶'.code
            ) sb.append(' ') else sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    /** Channel name without quality/codec/source tags, for display. */
    fun clean(name: String): String {
        var out = splitTags(name).first
        for ((_, rx) in Q) out = rx.replace(out, " ")
        out = NOISE.replace(out, " ")
        out = out.replace(EMPTY_BR, " ")
        out = stripTrailing(out.replace(SPACES, " ")).first
        out = out.replace(END, "").trim(' ', '|', '-', '•', '&', '+', ':')
        return out.ifEmpty { name.trim() }
    }

    fun baseKey(name: String): String = keyOf(clean(name))

    /** [baseKey] from a name that is clean already. */
    private fun keyOf(cleaned: String): String {
        var k = noSymbols(cleaned).trim()
        k = k.replace(COUNTRY, "")
        return PUNCT.replace(k.lowercase(), " ").replace(SPACES, " ").trim()
    }

    fun sourceTags(name: String): List<String> {
        val (rest, tags) = splitTags(name)
        val dropped = stripTrailing(rest).second
        val seen = ArrayList<String>()
        for (t in tags + dropped) for (x in t.split(TAG_SPLIT)) if (x.isNotEmpty() && x !in seen) seen.add(x)
        return seen
    }

    fun categoryDisplay(name: String): String {
        val rest = stripTrailing(splitTags(name).first.replace(SPACES, " ")).first
        return rest.replace(CAT_END, "").trim().ifEmpty { name.trim() }
    }

    fun categoryKey(name: String): String {
        val rest = stripTrailing(noSymbols(splitTags(name).first).replace(SPACES, " ")).first
        return PUNCT.replace(rest.lowercase(), " ").replace(SPACES, " ").trim().ifEmpty { name }
    }

    /** -> (new category order, original name -> shown name). Only categories with siblings get renamed. */
    fun categories(order: List<String>): Pair<List<String>, Map<String, String>> {
        val groups = LinkedHashMap<String, MutableList<String>>()
        for (c in order) groups.getOrPut(categoryKey(c)) { ArrayList() }.add(c)
        val out = ArrayList<String>(); val map = HashMap<String, String>()
        for ((_, cs) in groups) {
            if (cs.size == 1) {
                out.add(cs[0]); continue
            }
            var shown = cs.map { categoryDisplay(it) }.minWith(compareBy<String>({ d ->
                d.count { Character.getType(it) == Character.OTHER_SYMBOL.toInt() }
            }, { it.length }))
            if (shown in out) shown += " "
            out.add(shown)
            for (c in cs) map[c] = shown
        }
        return out to map
    }

    fun claimedOf(it: Item): Int {
        val q = claimed(it.name)
        return if (q > 0) q else claimed((sourceTags(it.name) + sourceTags(it.cat)).joinToString(" "))
    }

    /** Short label for one copy in the quality menu: its tags, else its category. */
    fun variantLabel(it: Item): String {
        val tags = LinkedHashSet<String>()
        tags.addAll(sourceTags(it.name)); tags.addAll(sourceTags(it.cat))
        return tags.joinToString(" · ").ifEmpty { it.cat }
    }

    fun sortVariants(vs: List<Item>, measured: Map<String, Pair<Int, Int>>): List<Item> =
        vs.sortedWith(compareByDescending<Item> { v -> measured[v.key]?.first?.takeIf { it > 0 } ?: claimedOf(v) }
            .thenByDescending { v -> measured[v.key]?.second ?: 0 }
            .thenByDescending { v -> claimedOf(v) })

    /** Copies of one channel (by category family and name) become one item with `variants`, best first. */
    fun variants(items: List<Item>, measured: Map<String, Pair<Int, Int>>): List<Item> {
        // the names are cleaned once, by all the cores: it is most of the work of opening the app
        val base = java.util.concurrent.ConcurrentHashMap<Item, String>(items.size * 2)
        items.spread { it.knownTitle(clean(it.name)); base[it] = keyOf(it.title) }
        val catKeys = HashMap<String, String>()
        val groups = LinkedHashMap<String, MutableList<Item>>()
        for (it in items) {
            val b = base[it]!!
            val k = if (b.isNotEmpty()) catKeys.getOrPut(it.cat) { categoryKey(it.cat) } + "/" + b else it.key
            groups.getOrPut(k) { ArrayList(1) }.add(it)
        }
        val out = ArrayList<Item>(groups.size)
        for ((k, vs0) in groups) {
            if (vs0.size == 1) {
                out.add(vs0[0]); continue
            }
            val vs = sortVariants(vs0, measured)
            val best = vs[0]
            val g = Item("live", "grp:" + sha(k).take(16), clean(best.name), "", best.cat,
                vs.firstOrNull { it.logo.isNotBlank() }?.logo ?: "",
                vs.map { it.num }.filter { it > 0 }.minOrNull() ?: 0, epg = vs.firstOrNull { it.epg.isNotEmpty() }?.epg ?: "")
            g.variants = vs
            out.add(g)
        }
        return out
    }
}
