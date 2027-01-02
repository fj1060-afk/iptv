package com.liteiptv.tv

import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStreamReader
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** A match in the public table: who plays, when it really starts, and where it has got to. */
class Fixture(val id: String, val home: List<String>, val away: List<String>, val start: Long, val state: String,
              val clock: String, val homeGoals: String, val awayGoals: String, val league: String)

/**
 * The real kick-off times and what is being played now, from a public scores table (ESPN's): the same
 * as fixtures.py in the Windows app. The provider's guide cannot tell: it writes a match's repeats as if
 * they were the match. The only thing sent is the day asked for; nothing about you or the subscription.
 */
object Fixtures {
    /** The tests put their own table here. */
    @JvmStatic var base = "https://site.api.espn.com/apis/site/v2/sports"
    private val SPORTS = listOf("soccer/all", "basketball/nba")

    /** The table's league numbers -> our leagues; any other number is «مباريات أخرى». */
    private val LEAGUE = mapOf("21231" to "sa", "22057" to "sa_cup", "775" to "ucl", "776" to "uel", "20296" to "uel", "700" to "epl", "740" to "laliga",
        "730" to "seriea", "720" to "bund", "710" to "ligue1", "3902" to "afc", "2391" to "caf", "3908" to "intl", "20219" to "intl",
        "2395" to "intl", "789" to "intl", "606" to "intl", "781" to "intl", "3922" to "intl")

    /** Other names for teams, one line each (the leagues' own lists are added below). */
    private const val ALSO = """الأهلي|الأهلي السعودي|al ahli|ahli
الأهلي|الأهلي المصري|al ahly|ahly
نيوم|neom|neom sc
أبها|abha
الدرعية|diriyah|al diriyah
الفيصلي|faisaly|al faisaly
الهلال|hilal riyadh
paris saint-germain|باريس سان جيرمان|باريس|psg|paris sg
bayern munich|bayern münchen|bayern monachium|bayern m|بايرن|بايرن ميونخ|بايرن ميونيخ
manchester city|man city|مان سيتي|مانشستر سيتي
manchester united|man united|man utd|مان يونايتد|مانشستر يونايتد
ac milan|ميلان|milan|mediolan
internazionale|inter milan|inter mediolan|inter|إنتر|إنتر ميلان
tottenham hotspur|tottenham|spurs|توتنهام
wolverhampton wanderers|wolves|وولفز
brighton & hove albion|brighton|برايتون
afc bournemouth|bournemouth|بورنموث
nottingham forest|nottm forest|nottingham|nottingham f|nottm f|n forest|notts forest|نوتنغهام|نوتنغهام فورست
newcastle united|newcastle|نيوكاسل
leeds united|leeds|ليدز|ليدز يونايتد
coventry city|coventry|كوفنتري
hull city|hull|هال سيتي
atletico madrid|atl madrid|atletico|أتلتيكو مدريد|أتليتكو مدريد
athletic club|athletic bilbao|أتلتيك بلباو
real betis|betis|ريال بيتيس
as roma|roma|روما
borussia dortmund|dortmund|بوروسيا دورتموند|دورتموند
borussia monchengladbach|gladbach|m'gladbach|غلادباخ
bayer leverkusen|leverkusen|باير ليفركوزن
rb leipzig|leipzig|لايبزيغ
olympique marseille|marseille|om|مارسيليا
olympique lyonnais|lyon|ol|ليون
stade rennais|rennes|رين
sheffield united|sheffield utd
saudi arabia|السعودية
united arab emirates|uae|الإمارات
qatar|قطر
kuwait|الكويت
bahrain|البحرين
oman|عمان
iraq|العراق
jordan|الأردن
yemen|اليمن
syria|سوريا
lebanon|لبنان
palestine|فلسطين
egypt|مصر
morocco|المغرب
algeria|الجزائر
tunisia|تونس
libya|ليبيا
sudan|السودان
iran|إيران
japan|اليابان
south korea|korea republic|كوريا الجنوبية
australia|أستراليا
uzbekistan|أوزبكستان
china|الصين
senegal|السنغال
nigeria|نيجيريا
cameroon|الكاميرون
ghana|غانا
ivory coast|cote d'ivoire|ساحل العاج|كوت ديفوار
mali|مالي
south africa|جنوب أفريقيا
england|إنجلترا
france|فرنسا
spain|إسبانيا
germany|ألمانيا
italy|إيطاليا
portugal|البرتغال
netherlands|هولندا
belgium|بلجيكا
croatia|كرواتيا
turkey|turkiye|تركيا
argentina|الأرجنتين
brazil|البرازيل
uruguay|الأوروغواي
colombia|كولومبيا
mexico|المكسيك
united states|usa|الولايات المتحدة|أمريكا"""

    private val YOUTH = Regex("\\bu-?\\s?\\d\\d\\b|\\bwom[ea]n|\\bladies\\b|\\byouth\\b|\\bfemen|\\bfémin|سيدات|للسيدات|نسائي|شباب تحت|تحت \\d\\d|ناشئ|\\(w\\)|\\bii\\b", RegexOption.IGNORE_CASE)
    private val ARABIC = Regex("[\\u0600-\\u06ff]")

    /** Every way a team is written -> the numbers of the teams it can be. */
    private val alias: Map<String, Set<Int>> by lazy {
        val groups = ALSO.trim().lines().map { it.trim().split("|") }.toMutableList()
        for (lg in Leagues.all) {                  // "عربي|english|english|عربي ثاني|…": a new team at each Arabic name
            var cur = ArrayList<String>()
            for (n in lg.teamNames) {
                if (ARABIC.containsMatchIn(n) && cur.any { x -> x.all { it.code < 128 } }) { groups.add(cur); cur = ArrayList() }
                cur.add(n)
            }
            if (cur.isNotEmpty()) groups.add(cur)
        }
        val out = HashMap<String, MutableSet<Int>>()
        groups.forEachIndexed { i, g -> for (n in g) out.getOrPut(Leagues.teamKey(n)) { HashSet(2) }.add(i) }
        out
    }

    internal class Form(val key: String, val ids: Set<Int>, val words: Set<String>)
    private val forms = java.util.concurrent.ConcurrentHashMap<String, Form>()
    internal fun form(name: String): Form = forms[name] ?: Leagues.teamKey(name).let { k ->
        Form(k, alias[k] ?: emptySet(), k.split(' ').filter { it.isNotEmpty() }.toSet()).also { if (forms.size < 20_000) forms[name] = it }
    }

    /** Two ways of writing one team. Called for both sides of a match at once, so a loose half is safe. */
    fun sameTeam(a: String, b: String): Boolean {
        val x = form(a); val y = form(b)
        if (x.key == y.key || x.ids.any { it in y.ids }) return true
        if (x.ids.isNotEmpty() && y.ids.isNotEmpty()) return false       // both known, and different
        val (small, big) = if (x.words.size <= y.words.size) x.words to y.words else y.words to x.words
        return small.isNotEmpty() && big.containsAll(small) && small.maxOf { it.length } >= 4
    }

    fun youth(s: String) = YOUTH.containsMatchIn(s)

    // ------------------------------------------------------------------ asking
    /** The days ("20270102") the table has for this stretch of time: its days are New York's. */
    fun daysFor(from: Long, to: Long): List<String> {
        val f = java.text.SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val out = LinkedHashSet<String>()
        var t = from
        while (t < to) { out.add(f.format(java.util.Date((t - 5 * 3600) * 1000))); t += 86400 }
        out.add(f.format(java.util.Date((to - 5 * 3600) * 1000)))
        return out.toList()
    }

    /** The matches of these days. Football must answer; the other sport is a bonus. */
    fun fetch(days: List<String>): List<Fixture> {
        val out = LinkedHashMap<String, Fixture>()
        for (sport in SPORTS) for (d in days) try {
            val c = Net.open("$base/$sport/scoreboard?dates=$d&limit=900", 20)
            try { c.inputStream.use { inp -> for (f in parse(InputStreamReader(CappedStream(inp, 24L shl 20, count = false), Charsets.UTF_8))) out[f.id] = f } }
            finally { c.disconnect() }
        } catch (e: Exception) { if (sport == SPORTS[0]) throw e }
        return out.values.toList()
    }

    private fun time(s: String): Long {
        val m = Regex("^(\\d{4})-(\\d\\d)-(\\d\\d)T(\\d\\d):(\\d\\d)").find(s) ?: return 0
        val (y, mo, d, h, mi) = m.destructured
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(y.toInt(), mo.toInt() - 1, d.toInt(), h.toInt(), mi.toInt(), 0) }.timeInMillis / 1000
    }

    /** Reads the answer as it arrives (it is a few MB): only the matches are kept. */
    fun parse(reader: java.io.Reader): List<Fixture> {
        val out = ArrayList<Fixture>()
        val r = JsonReader(reader)
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() != "events" || r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
            r.beginArray()
            while (r.hasNext()) fixture(tree(r, 0) as? Map<*, *>)?.let { out.add(it) }
            r.endArray()
        }
        return out
    }

    private val WANTED = setOf("id", "uid", "date", "competitions", "competitors", "homeAway", "team", "displayName", "shortDisplayName",
        "location", "status", "type", "state", "name", "displayClock", "score")

    /** One event as maps and lists, without the parts nobody asks for. */
    private fun tree(r: JsonReader, depth: Int): Any? = when (r.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val m = HashMap<String, Any?>()
            r.beginObject()
            while (r.hasNext()) { val k = r.nextName(); if (k in WANTED && depth < 12) m[k] = tree(r, depth + 1) else r.skipValue() }
            r.endObject(); m
        }
        JsonToken.BEGIN_ARRAY -> { val l = ArrayList<Any?>(); r.beginArray(); while (r.hasNext()) l.add(tree(r, depth + 1)); r.endArray(); l }
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
        else -> { r.skipValue(); null }
    }

    private fun fixture(e: Map<*, *>?): Fixture? {
        val comp = (e?.get("competitions") as? List<*>)?.firstOrNull() as? Map<*, *> ?: return null
        val sides = (comp["competitors"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.associateBy { it["homeAway"] }
        fun names(s: String): List<String> = (sides[s]?.get("team") as? Map<*, *>)?.let { t ->
            listOf("displayName", "shortDisplayName", "location").mapNotNull { (t[it] as? String)?.takeIf { n -> n.isNotEmpty() }?.take(60) }.distinct() } ?: emptyList()
        val home = names("home"); val away = names("away")
        val st = (e["status"] ?: comp["status"]) as? Map<*, *> ?: return null
        val type = st["type"] as? Map<*, *> ?: return null
        val kind = type["name"] as? String ?: ""
        val state = if (kind in setOf("STATUS_POSTPONED", "STATUS_CANCELED", "STATUS_ABANDONED")) "off" else type["state"] as? String ?: ""
        val start = time(e["date"] as? String ?: "")
        val id = e["id"] as? String ?: return null
        if (home.isEmpty() || away.isEmpty() || start == 0L || state !in setOf("pre", "in", "post", "off")) return null
        val lid = Regex("~l:(\\d+)").find(e["uid"] as? String ?: "")?.groupValues?.get(1) ?: ""
        fun goals(s: String) = (sides[s]?.get("score") as? String ?: "0").take(3)
        return Fixture(id.take(20), home, away, start, state, if (kind == "STATUS_HALFTIME") "بين الشوطين" else (st["displayClock"] as? String ?: "").take(8),
            goals("home"), goals("away"), LEAGUE[lid] ?: "other")
    }

    // ------------------------------------------------------------------ what a slot in the guide is
    private const val BEFORE = 150 * 60L          // a slot starting this near kick-off is the match:
    private const val AFTER = 100 * 60L           // its repeat cannot start before it ends
    private val COVERED = setOf("sa", "epl", "laliga", "seriea", "bund", "ligue1")

    private val CUPS = setOf("ucl", "uel", "sa_cup", "afc", "caf")

    /**
     * A match the table does not have, of a team or a competition it always has: an old one shown again.
     * (Both teams had to be known at first: «Getafe × Levante» and «Deportivo × Real Madrid» of other years
     * stayed in the day's list, and as «live», since Levante and Deportivo are in no list of ours.)
     */
    fun surelyRepeat(a: String, b: String, comp: String = "", title: String = ""): Boolean {
        val na = Leagues.teamKey(a); val nb = Leagues.teamKey(b)
        return Leagues.all.any { it.key in COVERED && (na in it.teams || nb in it.teams) } || Leagues.of(a, b, comp, title).key.let { it in COVERED || it in CUPS }
    }

    /** Which of [found] a slot starting at [start] carries; null when it is a repeat. */
    fun airing(found: List<Pair<Fixture, Boolean>>, start: Long): Pair<Fixture, Boolean>? =
        found.filter { it.first.state != "off" && start - it.first.start in -BEFORE..AFTER }.minByOrNull { kotlin.math.abs(start - it.first.start) }

    /** Being played now: only when the table says so, and said so in the last five minutes. */
    fun isLive(f: Fixture, asked: Long, now: Long): Boolean = f.state == "in" && now - asked < 300

    fun isOver(f: Fixture, asked: Long, now: Long) = f.state == "post" || f.state == "off" || (now - asked > 900 && now >= f.start + 130 * 60)

    /** The fixtures and when they were asked for; finds a match by its two teams. Used by one thread. */
    class Table(val rows: List<Fixture>, val asked: Long) {
        private val at = HashMap<Any, MutableSet<Int>>()
        private val known = HashMap<Pair<String, String>, List<Pair<Fixture, Boolean>>>()

        init {
            rows.forEachIndexed { i, f -> for (n in f.home + f.away) form(n).let { x -> for (k in x.ids) at.getOrPut(k) { HashSet(4) }.add(i); for (k in x.words) at.getOrPut(k) { HashSet(4) }.add(i) } }
        }

        private fun near(name: String): Set<Int> = form(name).let { x -> val s = HashSet<Int>(); for (k in x.ids) at[k]?.let { s.addAll(it) }; for (k in x.words) at[k]?.let { s.addAll(it) }; s }

        /** The matches between these two, as (fixture, turned); turned: the guide writes the guest first. */
        fun find(a: String, b: String, title: String = ""): List<Pair<Fixture, Boolean>> {
            if (youth(title) || youth(a) || youth(b)) return emptyList()
            return known.getOrPut(a to b) {
                val nb = near(b)
                near(a).filter { it in nb }.sorted().mapNotNull { i ->
                    val f = rows[i]
                    fun fits(x: String, y: String) = f.home.any { sameTeam(x, it) } && f.away.any { sameTeam(y, it) }
                    if (fits(a, b)) f to false else if (fits(b, a)) f to true else null
                }
            }
        }

        /** One of these teams has a match about then, and the other's name is one we do not know: it may be that match. */
        fun maybe(a: String, b: String, start: Long): Boolean = listOf(a to b, b to a).any { (x, y) ->
            form(y).ids.isEmpty() && near(x).any { i -> rows[i].let { f -> f.state != "post" && f.state != "off" && kotlin.math.abs(f.start - start) < 3600 && (f.home + f.away).any { sameTeam(x, it) } } }
        }

        /** This table with some of its matches asked for again. */
        fun withNew(fresh: List<Fixture>, asked: Long): Table {
            val m = LinkedHashMap<String, Fixture>(); rows.forEach { m[it.id] = it }; fresh.forEach { m[it.id] = it }
            return Table(m.values.toList(), asked)
        }

        /** Something is being played or about to start: worth asking every minute. */
        fun busy(now: Long) = rows.filter { it.state == "in" || (it.state == "pre" && now > it.start - 600 && now < it.start + 3 * 3600) }
    }
}
