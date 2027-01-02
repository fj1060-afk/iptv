package com.liteiptv.tv

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/** A match found in the guide: one entry however many channels carry it. */
class Game(val a: String, val b: String, var comp: String, val start: Long, val stop: Long, val raw: String = "") {
    val rows = ArrayList<Pair<Item, Prog>>()
    val title get() = "$a × $b"
    /** Its line in the table of real times, when it is there; [turned]: the guide writes the guest first. */
    var fx: Fixture? = null; var turned = false; var asked = 0L
    /** The guide alone says so, and there is a table that does not know it: its time is only the guide's. */
    var guess = false
    val league: League by lazy { fx?.let { Leagues.byKey(it.league) }?.takeIf { it.key != "other" } ?: Leagues.of(a, b, comp, raw) }

    /** Being played at this moment: the table of real times says so. The guide's word alone is not enough, old matches are shown all day. */
    fun on(now: Long = System.currentTimeMillis() / 1000): Boolean = fx?.let { Fixtures.isLive(it, asked, now) } ?: false
    /** On a channel at this moment, played now or not. */
    fun showing(now: Long = System.currentTimeMillis() / 1000) = start <= now && stop > now

    /** "2 - 1" in the order of the title, once it has started. */
    val score: String get() = fx?.takeIf { it.state == "in" }?.let { if (turned) "${it.awayGoals} - ${it.homeGoals}" else "${it.homeGoals} - ${it.awayGoals}" } ?: ""
    /** "67'" */
    val clock: String get() = fx?.takeIf { it.state == "in" }?.clock ?: ""
}

/**
 * The provider's full guide (XMLTV), kept small: the channels you have, programmes that have not
 * ended and start within two days. Port of the desktop's parse_guide / match_parts / todays_games.
 */
object Guide {
    const val MAX_PROGRAMMES = 120_000
    const val PER_CHANNEL = 120
    private const val MAX_BYTES = 300L shl 20

    @Volatile var progs: Map<String, List<Prog>> = emptyMap(); private set
    @Volatile var loadedAt = 0L; private set
    private var titles: Map<String, String> = emptyMap()      // title -> its search form
    private var games: Map<String, Parts> = emptyMap()

    /** Bumped when the account changes: schedules still arriving for the old one are dropped. */
    @Volatile private var gen = 0

    /** What the pages show, worked out on [worker]: a list of a thousand matches froze a TV box when it was made on the screen's thread. */
    @Volatile var today: List<Game> = emptyList(); private set
    /** The day's big matches among the competitions followed, for the home page. */
    @Volatile var big: List<Game> = emptyList(); private set
    @Volatile var table: Fixtures.Table? = null; private set
    /** Whose favourites come first among a match's channels, and the competitions followed: set by the activity. */
    @Volatile var favs: Set<String> = emptySet()
    @Volatile var picks: Set<String> = Today.defaultPicks
    /** Reminders made from the guide's time: channel, its time, the real one. */
    @Volatile var moved: List<Triple<String, Long, Long>> = emptyList(); private set

    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "guide") }
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    private fun workOut(live: List<Item>, now: Long = System.currentTimeMillis() / 1000) {
        today = games(live, now); big = Today.bigMatches(today, picks, now)
    }

    /** [today] made again (a minute passed, the table changed, other favourites); [done] on the main thread. */
    fun refresh(live: List<Item>, done: () -> Unit) {
        val g = gen
        worker.execute { if (g == gen) runCatching { workOut(live) }; main.post { if (g == gen) done() } }
    }

    // the table of real times: all of it every ten minutes, the day being played every minute
    private var fullAt = 0L; private var triedAt = 0L; @Volatile private var asking = false
    @Volatile var timesProblem = ""; private set

    /** Asks for the real times when they are due; [done] (main thread) only when something new came. */
    fun refreshTimes(live: List<Item>, done: () -> Unit) {
        val now = System.currentTimeMillis() / 1000
        if (asking || now - triedAt < 50) return
        val t = table
        val full = t == null || now - fullAt > 600
        val days = if (full) Fixtures.daysFor(now - 5 * 3600, endOfTomorrow())
            else t!!.busy(now).ifEmpty { return }.flatMap { Fixtures.daysFor(it.start, it.start) }.distinct()
        triedAt = now; asking = true
        val g = gen
        worker.execute {
            val r = runCatching {
                val rows = Fixtures.fetch(days)
                if (g != gen) return@runCatching
                val at = System.currentTimeMillis() / 1000
                table = if (full) Fixtures.Table(rows, at) else t!!.withNew(rows, at)
                if (full) fullAt = at
                workOut(live)
            }
            asking = false
            timesProblem = r.exceptionOrNull()?.let { it.javaClass.simpleName } ?: ""
            if (r.isSuccess) main.post { if (g == gen) done() }
        }
    }

    /** «توقيت المباريات الحقيقي» was turned off. */
    fun dropTimes() { table = null; fullAt = 0; triedAt = 0; moved = emptyList() }

    private fun endOfTomorrow() = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 2); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
    }.timeInMillis / 1000

    fun clear() { gen++; today = emptyList(); big = emptyList(); moved = emptyList(); progs = emptyMap(); titles = emptyMap(); games = emptyMap(); loadedAt = 0; sportsMap = emptyMap()
        running = false; partListeners.clear(); doneListeners.clear() }

    // one sports pass at a time, shared by whoever asks (the home page, «تابِع»)
    private var running = false
    private val partListeners = ArrayList<(Int, Int) -> Unit>()
    private val doneListeners = ArrayList<() -> Unit>()

    /** The sports pass if it has not run in the last hour; callers asking while it runs share it. Main thread. */
    fun ensureSports(src: Source, live: List<Item>, favs: Set<String>, recent: Set<String>,
                     onPart: (Int, Int) -> Unit, onDone: () -> Unit) {
        if (!running && loadedAt > 0 && System.currentTimeMillis() - loadedAt < 3600_000L) { onDone(); return }
        partListeners.add(onPart); doneListeners.add(onDone)
        if (running) return
        running = true
        loadSports(src, live, favs, recent,
            onPart = { d, t -> partListeners.toList().forEach { it(d, t) } },
            onDone = {
                running = false
                worker.execute { runCatching { report() } }
                val l = doneListeners.toList(); partListeners.clear(); doneListeners.clear()
                l.forEach { it() }
            })
    }

    val sportsRunning get() = running

    /** Where the diagnostic report goes («سجل المشاكل»); set by the activity. */
    @JvmStatic var log: ((String) -> Unit)? = null
    @Volatile private var lastStats = ""

    /**
     * «تشخيص تابِع»: what the pass found, and a sample of the sports titles it could not read as a
     * match, so a provider's own way of writing them can be learnt from a photo of the QR code.
     */
    private fun report() {
        val gs = today
        val now = System.currentTimeMillis() / 1000
        val missed = progs.values.asSequence().flatten().filter { it.stop > now && match(it.title) == null }
            .map { it.title.take(70) }.distinct().filter { it.any { c -> c.isLetter() } }.take(14).toList()
        log?.invoke("$lastStats\nمباريات تعرّفنا عليها: ${gs.size}  ·  بالدوريات: " +
            gs.groupBy { it.league.key }.entries.joinToString(" ") { "${it.key}=${it.value.size}" } +
            "\nالتوقيت الحقيقي: " + (table?.let { t -> "${t.rows.size} مباراة في الجدول، لقينا منها ${gs.count { it.fx != null }}" } ?: "بدون ${timesProblem}".trim()) +
            "\nعناوين ما تعرّفنا عليها كمباراة:\n" + missed.joinToString("\n"))
    }

    // ------------------------------------------------------------------ sports channels, one by one
    /** Which channel each schedule belongs to. */
    @Volatile var sportsMap: Map<String, Item> = emptyMap(); private set
    const val MATCH_LEN = 150 * 60L        // a football match is over two and a half hours after kick-off

    /**
     * Today's and tomorrow's matches without the provider's full guide (hundreds of MB, too much for
     * a TV): the schedule of each sports channel, one small request each, four at a time, favourites
     * and Arabic channels first. [onPart] runs on the main thread as schedules arrive.
     */
    fun loadSports(src: Source, live: List<Item>, favs: Set<String>, recent: Set<String>,
                   onPart: (done: Int, total: Int) -> Unit, onDone: () -> Unit) {
        // choosing among fifty thousand channels takes a second or two on a TV: not on the screen's thread
        val g = gen
        worker.execute { if (g == gen) pickSports(g, src, live, favs, recent, onPart, onDone) }
    }

    private val ARABIC_NAME = Regex("[\\u0600-\\u06FF]|\\b(?:AR|SA|KSA|ARAB)\\b", RegexOption.IGNORE_CASE)

    private fun pickSports(myGen: Int, src: Source, live: List<Item>, favs: Set<String>, recent: Set<String>,
                           onPart: (done: Int, total: Int) -> Unit, onDone: () -> Unit) {
        class Pick(val rank: Int, val num: Int, val eid: String, val stream: Item, val chan: Item)
        val picks = ArrayList<Pick>(); val seen = HashSet<String>()
        for (it in live) {
            if (!isSport(it)) continue
            val arabic = ARABIC_NAME.containsMatchIn("${it.cat} ${it.name}")
            val rank = if (it.key in favs) 0 else if (it.key in recent) 1 else if (arabic) 2 else 3
            for (v in it.variants.ifEmpty { listOf(it) }) if (v.epg.isNotEmpty() && seen.add(v.epg)) picks.add(Pick(rank, it.num, v.epg, v, it))
        }
        picks.sortWith(compareBy({ it.rank }, { it.num }))
        val todo = picks.take(Perf.sportsChannels)
        if (myGen != gen) return
        sportsMap = todo.associate { it.eid to it.chan }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(Perf.guideThreads)
        val part = HashMap<String, List<Prog>>()
        val lock = Any()
        val done = java.util.concurrent.atomic.AtomicInteger()
        var last = 0L
        fun flush(final: Boolean) {
            val p: Map<String, List<Prog>>
            synchronized(lock) { p = HashMap(part); part.clear() }
            worker.execute {
                if (myGen != gen) return@execute       // another account since
                runCatching { merge(p); workOut(live) }
                main.post {
                    if (myGen != gen) return@post
                    onPart(done.get(), todo.size)
                    if (final) onDone()
                }
            }
        }
        if (todo.isEmpty()) { main.post { if (myGen != gen) return@post; loadedAt = System.currentTimeMillis(); onDone() }; return }
        val stats = IntArray(5)            // answered, programmes, capped (≤ 4: the provider limits it), full day used, more than four in the end
        for (pk in todo) pool.execute {
            if (myGen != gen) { if (done.incrementAndGet() == todo.size) pool.shutdown(); return@execute }
            // once five channels came back capped and none came back whole, the short schedule is not worth asking for
            val capped = synchronized(stats) { stats[3] >= 5 && stats[3] == stats[4] }
            var raw = if (capped) emptyList() else runCatching { src.shortEpg(pk.stream, 48) }.getOrDefault(emptyList())
            // many providers answer the short schedule with only what is on and next, whatever was
            // asked: then the channel's whole day, so tonight's matches are not missed
            if (raw.size <= 4) {
                synchronized(stats) { stats[2]++ }
                val nowS = System.currentTimeMillis() / 1000
                val full = runCatching { src.schedule(pk.stream) }.getOrDefault(emptyList()).filter { it.stop > nowS }
                if (full.size > raw.size) { raw = full; synchronized(stats) { stats[3]++ } }
            }
            synchronized(stats) { if (raw.isNotEmpty()) stats[0]++; if (raw.size > 4) stats[4]++; stats[1] += raw.size }
            val l = raw.map { p -> matchInDesc(p.title, p.desc)?.let { t -> Prog(t, "", p.start, p.stop) } ?: p }
            val n = done.incrementAndGet()
            synchronized(lock) { if (l.isNotEmpty()) part[pk.eid] = l }
            val now = System.currentTimeMillis()
            if (n == todo.size) {
                lastStats = "قنوات رياضية: ${todo.size} (من ${picks.size})  ·  ردّت: ${stats[0]}  ·  برامج: ${stats[1]}" +
                    "  ·  جدولها مختصر: ${stats[2]}  ·  أخذنا اليوم كامل: ${stats[3]}"
                flush(true); pool.shutdown()
            }
            else if (now - last > 1500) { last = now; flush(false) }
        }
    }

    /** New schedules in (on [worker]): matches are recognised once per title. */
    private fun merge(p: Map<String, List<Prog>>) {
        if (p.isEmpty()) { loadedAt = System.currentTimeMillis(); return }
        val all = HashMap(progs); all.putAll(p)
        val t = HashMap(titles); val g = HashMap(games)
        for (lst in p.values) for (e in lst) if (e.title !in t) {
            t[e.title] = Names.norm(e.title)
            match(e.title)?.let { g[e.title] = it }
        }
        titles = t; games = g; progs = all
        loadedAt = System.currentTimeMillis()
    }

    private val COMPETITION = Regex("(دوري|كأس|بطولة|نهائي|مباراة|league|liga|cup|serie a|bundesliga|ligue|champions|premier|copa|derby|ديربي|match|football|soccer|كرة)", RegexOption.IGNORE_CASE)
    private val SENTENCE = Regex("(?:^|\\s)(?:of|the|from|at|in|on|live|coverage|between|في|من|على|بين|مباشرة)(?:\\s|$)", RegexOption.IGNORE_CASE)

    /** "الدوري السعودي" + "الهلال × النصر …" in the description -> "الهلال × النصر — الدوري السعودي". */
    fun matchInDesc(title: String, desc: String): String? {
        if (desc.isEmpty() || match(title) != null || !COMPETITION.containsMatchIn(title)) return null
        for (line in desc.take(400).split(Regex("[\\n.!؟?]+")).take(3)) {
            val m = match(line.trim()) ?: continue
            if (m.strong && listOf(m.a, m.b).all { it.split(" ").size <= 3 && !SENTENCE.containsMatchIn(it) }) return "${m.a} × ${m.b} — $title"
        }
        return null
    }

    fun load(url: String, ids: Set<String>) {
        val c = Net.open(url, 120)
        try {
            var inp: InputStream = BufferedInputStream(CappedStream(c.inputStream, MAX_BYTES), 1 shl 16)
            inp.mark(2)
            val gz = inp.read() == 0x1f && inp.read() == 0x8b
            inp.reset()
            if (gz) inp = BufferedInputStream(CappedStream(GZIPInputStream(inp, 1 shl 16), MAX_BYTES * 4), 1 shl 16)
            val p = parse(inp, ids)
            val t = HashMap<String, String>()
            val g = HashMap<String, Parts>()
            for (lst in p.values) for (e in lst) if (e.title !in t) {
                t[e.title] = Names.norm(e.title)
                match(e.title)?.let { g[e.title] = it }
            }
            titles = t; games = g; progs = p
            loadedAt = System.currentTimeMillis()
        } finally {
            c.disconnect()
        }
    }

    fun parse(inp: InputStream, ids: Set<String>, days: Int = 2, now: Long = System.currentTimeMillis() / 1000): Map<String, List<Prog>> {
        val end = now + days * 86400L
        val out = HashMap<String, MutableList<Prog>>()
        val shared = HashMap<String, String>()
        var kept = 0
        val x = Xml.newPullParser()
        x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        x.setInput(inp, null)
        var ch = ""; var start = 0L; var stop = 0L; var inTitle = false; var title: String? = null; var want = false
        try {
            var ev = x.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (x.name) {
                        "programme" -> {
                            ch = x.getAttributeValue(null, "channel") ?: ""
                            want = ch in ids && kept < MAX_PROGRAMMES && (out[ch]?.size ?: 0) < PER_CHANNEL
                            if (want) {
                                start = time(x.getAttributeValue(null, "start")); stop = time(x.getAttributeValue(null, "stop"))
                                want = start > 0 && stop > now && start < end && start < stop && stop <= start + 2 * 86400
                            }
                            title = null
                        }
                        "title" -> inTitle = want && title == null
                    }
                    XmlPullParser.TEXT -> if (inTitle) title = x.text
                    XmlPullParser.END_TAG -> when (x.name) {
                        "title" -> inTitle = false
                        "programme" -> {
                            val t = title?.trim()?.take(300)
                            if (want && !t.isNullOrEmpty()) {
                                val s = shared.getOrPut(t) { t }
                                out.getOrPut(ch) { ArrayList() }.add(Prog(s, "", start, stop))
                                kept++
                            }
                            want = false
                        }
                    }
                }
                ev = x.next()
            }
        } catch (e: Exception) {
            // a file cut off at the end still gives everything before the break
            if (out.isEmpty()) throw IllegalStateException("دليل البرامج من المزوّد غير مفهوم")
        }
        for (l in out.values) l.sortBy { it.start }
        return out
    }

    private val XT = Regex("^\\s*(\\d{4})(\\d\\d)(\\d\\d)(\\d\\d)(\\d\\d)(\\d\\d)?\\s*([+-]\\d{4})?")

    /** "20261213200000 +0300" -> epoch seconds, or 0. */
    fun time(v: String?): Long {
        val m = XT.find(v ?: "") ?: return 0
        val g = m.groupValues
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear(); set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
        }
        var t = c.timeInMillis / 1000
        val tz = g[7]
        if (tz.isNotEmpty()) {
            val off = (tz.substring(1, 3).toInt() * 60 + tz.substring(3, 5).toInt()) * 60
            t -= if (tz[0] == '+') off else -off
        }
        return if (t in 946684800L until 4102444800L) t else 0
    }

    // ------------------------------------------------------------------ matches
    class Parts(val a: String, val b: String, val comp: String, val strong: Boolean)

    private val REPLAY = Regex("(إعاد[ةه]|مسجل[ةه]?|ملخص|مقتطفات|أهداف|highlights?|replay|rerun|repeat|classic|delayed|\\(r\\)|\\bre-?air|recorded|best of|goals|\\barhiva\\b|archiw|\\d{1,2}\\.\\d{1,2}\\.(?:19|20)\\d\\d)", RegexOption.IGNORE_CASE)
    private val LIVE = Regex("^\\s*(?:\\(?\\s*(?:live(?![a-z])|مباشر|بث مباشر|ᴸᴵⱽᴱ)\\s*\\)?\\s*[:|\\-–—]?\\s*)+|\\s*[(\\[]\\s*(?:live|مباشر|hd|fhd|4k)\\s*[)\\]]\\s*$", RegexOption.IGNORE_CASE)
    private val STRONG = Regex("\\s+(?:vs\\.?|v\\.?|x|×|ضد)\\s+", RegexOption.IGNORE_CASE)
    private val WEAK = Regex("\\s+[-–—]\\s+")
    // «A @ B» and «A at B», the American way; "at" only where the title names one of those leagues
    private val AT_SEP = Regex("\\s+@\\s+")
    private val AT_WORD = Regex("\\s+at\\s+", RegexOption.IGNORE_CASE)
    private val US = Regex("\\b(NFL|NBA|WNBA|NHL|MLB|MLS|NCAA)\\b")
    private val US_LEAD = Regex("^(?:NFL|NBA|WNBA|NHL|MLB|MLS|NCAA)\\s+")
    // "Dog Park S1 - E2", "EP 17", «الحلقة 5»: an episode, never a match
    private val EPISODE = Regex("\\b[Ss]\\d{1,2}\\b|\\bE\\d{1,3}\\b|\\b(?:EP|Ep|ep|Episode)\\.?\\s?\\d{1,3}\\b|الحلق[ةه]|الموسم")
    private val TAIL = Regex("(?:\\s*\\([^()]*\\))+\\s*$")       // "Al Nassr (KSA) vs …": the country is not the team
    private val DATE = Regex("\\d{1,2}[/.]\\d{1,2}(?:[/.]\\d{2,4})?")
    private val DASH = Regex("[-–—]")
    private val CUT = Regex("\\s+[-–—|]\\s+|\\s*[(\\[]|\\s*[:|]\\s*|\\s*[,،]\\s+")
    private val NOT_TEAM = Regex("(دوري|كأس|بطولة|استوديو|ستوديو|تحليل|برنامج|أخبار|نشرة|موجز|league|cup|studio|show|news|magazine|preview|review|round|week|jornada|journée|interview|report|summary|qualifying|practice|grand prix|podsumowanie|\\bliga\\b|bundesliga|\\brace\\b|\\bsprint\\b|\\bkup\\b|world cup|tour de)", RegexOption.IGNORE_CASE)
    val SPORT = Regex("sport|رياض|bein|\\bssc\\b|ملاعب|كور[ةه]|koora|thmanyah|ثماني[ةه]|alkass|الكأس|dazn|espn|arena|football|كرة|\\bmatch\\b|starz.?play", RegexOption.IGNORE_CASE)
    // beIN's other channels (children, films, series, cooking…) carry the name but no sport
    private val NOT_SPORT = Regex("\\bentertainment\\b|ترفيه|\\bbein\\s+(?:baby|baraem|jeem|movies?|series?|drama|gourmet|food|hg|" +
        "nat\\s*geo\\w*|bbc|cartoon|travel|star|fox|fatafeat|box office|od)\\b", RegexOption.IGNORE_CASE)
    private const val TRIM = " .-–—:|"

    /** A channel whose schedule is worth asking for matches. */
    fun isSport(it: Item): Boolean = "${it.cat} ${it.name}".let { t -> SPORT.containsMatchIn(t) && !NOT_SPORT.containsMatchIn(t) }

    /** "Al Nassr-Al Hilal", no spaces around the dash: only when both sides are teams we know. */
    private fun joinedTeams(t0: String): Parts? {
        val i = t0.lastIndexOf(": ")
        val lead = if (i > 0) t0.substring(0, i).trim() else ""
        val t = if (i > 0) t0.substring(i + 2) else t0
        for (m in DASH.findAll(t)) {
            val a = t.substring(0, m.range.first).trim(); val b = t.substring(m.range.last + 1).trim()
            if (Leagues.knownTeam(a) && Leagues.knownTeam(b) && Leagues.teamKey(a) != Leagues.teamKey(b)) return Parts(a, b, lead.take(50), false)
        }
        return null
    }

    private fun side(t: String, keepEnd: Boolean): String {
        val parts = CUT.split(t).filter { it.isNotBlank() }
        if (parts.isEmpty()) return ""
        val s = (if (keepEnd) parts.last() else parts.first()).trim().trim { it in TRIM }
        return if (s.length in 2..40 && s.split(Regex("\\s+")).size <= 5 && !s.all { it.isDigit() }) s else ""
    }

    /** "دوري روشن: الهلال × النصر (مباشر)" -> الهلال, النصر, دوري روشن. Null when not a live match. */
    fun match(title: String): Parts? {
        if (title.isEmpty() || title.length > 160 || REPLAY.containsMatchIn(title) || EPISODE.containsMatchIn(title)) return null
        var t = LIVE.replace(LIVE.replace(title, "").trim(), "").trim()
        var m = STRONG.find(t)
        val strong = m != null
        var lead = ""
        if (m == null) m = AT_SEP.find(t) ?: if (US.containsMatchIn(t)) AT_WORD.find(t) else null
        if (m == null) {
            var ms = WEAK.findAll(t).toList()
            if (ms.size > 1) {
                // "Nogomet - Saudijska liga: Nassr - Hilal": the two sides come after the last colon
                val i = t.lastIndexOf(": ")
                if (i > 0) { lead = t.substring(0, i); t = t.substring(i + 2) }
                ms = WEAK.findAll(t).toList()
            }
            if (ms.isEmpty()) return joinedTeams(t)
            val before = t.substring(0, ms[0].range.first)
            if (ms.size != 1 || before.count { it == '(' } > before.count { it == ')' }) return null
            m = ms[0]
        }
        val left = TAIL.replace(t.substring(0, m.range.first), ""); val right = t.substring(m.range.last + 1)
        var a = side(left, true); val b = side(right, false)
        if (!strong) {
            a = US_LEAD.replace(a, "")
            if (DATE.matches(a) || DATE.matches(b)) return null
        }
        if (a.isEmpty() || b.isEmpty() || Names.norm(a) == Names.norm(b)) return null
        if (!strong && (NOT_TEAM.containsMatchIn(a) || NOT_TEAM.containsMatchIn(b) || a.split(" ").size > 3 || b.split(" ").size > 3)) return null
        val i = left.lastIndexOf(a)
        val rest = (if (i > 0) left.substring(0, i) else lead).trim { it in TRIM || it.isWhitespace() }
        val j = right.indexOf(b)
        val after = if (j >= 0) right.substring(j + b.length).trim { it in "$TRIM()[],،" || it.isWhitespace() } else ""
        var comp = ""
        for (c0 in listOf(rest, after)) {
            var c = LIVE.replace(c0, "").trim { it in "$TRIM()[]" || it.isWhitespace() }
            if (c.count { it == '(' } > c.count { it == ')' }) c += ")"
            if (c.length in 2..50 && !c.all { it.isDigit() }) { comp = c; break }
        }
        return Parts(a, b, comp, strong)
    }

    /** Channels by guide id; a merged channel answers for every copy's id. */
    fun channels(live: List<Item>): Map<String, Item> {
        val m = HashMap<String, Item>()
        for (it in live) {
            if (it.epg.isNotEmpty()) m.putIfAbsent(it.epg, it)
            for (v in it.variants) if (v.epg.isNotEmpty()) m.putIfAbsent(v.epg, it)
        }
        return m
    }

    /** Every channel that shares a guide id with the schedules we have: the same channel in other packages. */
    private fun carriers(live: List<Item>): Map<String, List<Item>> {
        val m = HashMap<String, MutableList<Item>>()
        for (id in progs.keys) m[id] = ArrayList(1)
        for (it in live) {
            if (it.epg.isNotEmpty()) m[it.epg]?.add(it)
            for (v in it.variants) if (v.epg != it.epg && v.epg.isNotEmpty()) m[v.epg]?.let { l -> if (l.lastOrNull() !== it) l.add(it) }
        }
        for ((id, it) in sportsMap) m[id]?.let { l -> if (l.none { x -> x.key == it.key }) l.add(0, it) }
        return m
    }

    private val ARABIC = Regex("[\\u0600-\\u06FF]|\\b(?:AR|SA|KSA|ARAB)\\b", RegexOption.IGNORE_CASE)
    private val ARABIC_LETTER = Regex("[\\u0600-\\u06FF]")

    /**
     * Matches from now to the end of tomorrow. With the table of real times: one entry per match at its
     * real kick-off, its repeats and the finished ones left out. Without it: one per pairing and time.
     */
    fun games(live: List<Item>, now: Long = System.currentTimeMillis() / 1000): List<Game> {
        val chans = carriers(live)
        val end = endOfTomorrow()
        val t = table
        val sport = HashMap<String, Boolean>()
        class Hit(val it: Item, val e: Prog, val m: Parts)
        val found = ArrayList<Hit>()
        val real = LinkedHashMap<String, Game>(); val realKeys = HashMap<String, HashSet<String>>()
        val shift = ArrayList<Triple<String, Long, Long>>()
        for ((id, lst) in progs) {
            val its = chans[id]?.takeIf { it.isNotEmpty() } ?: continue
            for (e in lst) {
                if (e.start >= end) break
                val m = games[e.title] ?: continue
                if (e.stop - e.start > 5 * 3600) continue
                if (t != null) {
                    val fx = t.find(m.a, m.b, e.title)
                    val x = Fixtures.airing(fx, e.start)
                    if (x != null) {
                        val (f, turned) = x
                        if (Fixtures.isOver(f, t.asked, now) || f.start >= end) continue
                        var g = real[f.id]
                        if (g == null || (!ARABIC_LETTER.containsMatchIn(g.a) && ARABIC_LETTER.containsMatchIn(m.a))) {     // a channel that writes them in Arabic
                            val old = g
                            g = Game(m.a, m.b, m.comp, f.start, f.start + 7200, e.title).also { n -> n.fx = f; n.turned = turned; n.asked = t.asked; if (old != null) n.rows.addAll(old.rows) }
                            real[f.id] = g
                        }
                        val keys = realKeys.getOrPut(f.id) { HashSet() }
                        for (it in its) if (keys.add(it.key)) {
                            g.rows.add(it to Prog(e.title, "", f.start, maxOf(e.stop, f.start + 7200)))
                            if (e.start != f.start) shift.add(Triple(it.key, e.start, f.start))
                        }
                        continue
                    }
                    if (fx.isNotEmpty() || (Fixtures.surelyRepeat(m.a, m.b, m.comp, e.title) && !t.maybe(m.a, m.b, e.start))) continue            // its repeat
                }
                if (now >= minOf(e.stop, e.start + MATCH_LEN)) continue   // over
                for (it in its) if (m.strong || sport.getOrPut(it.key) { isSport(it) }) found.add(Hit(it, e, m))
            }
        }
        found.sortWith(compareBy({ it.e.start }, { it.it.num }, { it.it.name }))
        val out = ArrayList<Game>()
        val open = HashMap<String, Game>(); val inGame = HashMap<Game, HashSet<String>>()
        for (h in found) {
            val ka = Leagues.teamKey(h.m.a); val kb = Leagues.teamKey(h.m.b)
            val k = if (ka < kb) "$ka|$kb" else "$kb|$ka"
            var g = open[k]
            // the same pairing hours later: another match, or (once we have real times) only its repeat
            if (g != null && t != null && h.e.start - g.start > 1800) continue
            if (g == null || h.e.start - g.start > 1800) {
                g = Game(h.m.a, h.m.b, h.m.comp, h.e.start, h.e.stop, h.e.title).also { it.guess = t != null }; open[k] = g; out.add(g)
            }
            if (inGame.getOrPut(g) { HashSet() }.add(h.it.key)) g.rows.add(h.it to h.e)
            if (g.comp.isEmpty()) g.comp = h.m.comp
        }
        moved = shift
        out.addAll(real.values)
        val arabic = HashMap<String, Boolean>()
        for (g in out) g.rows.sortWith(compareBy({ it.first.key !in favs }, { !arabic.getOrPut(it.first.key) { ARABIC.containsMatchIn("${it.first.cat} ${it.first.name}") } }, { it.first.num }))
        return out.sortedWith(compareBy({ !(it.fx != null && it.on(now)) }, { it.start }))
    }

    /** One thing a search found: [repeat] when it is an old match shown again. */
    class Hit(val item: Item, val prog: Prog, val repeat: Boolean = false, val live: Boolean = false)

    /** [search] on [worker], the answer on the main thread. */
    fun searchLater(live: List<Item>, terms: List<String>, done: (List<Hit>) -> Unit) = worker.execute {
        val r = runCatching { search(live, terms) }.getOrDefault(emptyList()); main.post { done(r) }
    }

    /** Upcoming programmes whose title holds any of the terms (Arabic letter forms folded). */
    fun search(live: List<Item>, terms: List<String>, limit: Int = 200, now: Long = System.currentTimeMillis() / 1000): List<Hit> {
        val qs = terms.map { Names.norm(it) }.filter { it.isNotEmpty() }
        if (qs.isEmpty()) return emptyList()
        val ok = titles.filter { (_, n) -> qs.any { q -> q in n } }.keys
        if (ok.isEmpty()) return emptyList()
        val chans = HashMap(channels(live)); chans.putAll(sportsMap)
        val t = table
        val hits = ArrayList<Hit>()
        for ((id, lst) in progs) {
            val it = chans[id] ?: continue
            for (e in lst) {
                if (e.stop <= now || e.title !in ok) continue
                val m = if (t != null) games[e.title] else null
                if (m == null) { hits.add(Hit(it, e)); continue }
                // a match: at its real time, or marked as a repeat
                val fx = t!!.find(m.a, m.b, e.title)
                val f = Fixtures.airing(fx, e.start)?.first
                if (f != null) { if (!Fixtures.isOver(f, t.asked, now)) hits.add(Hit(it, Prog(e.title, "", f.start, maxOf(e.stop, f.start + 7200)), live = Fixtures.isLive(f, t.asked, now))) }
                else hits.add(Hit(it, e, repeat = fx.isNotEmpty() || (Fixtures.surelyRepeat(m.a, m.b, m.comp, e.title) && !t.maybe(m.a, m.b, e.start))))
            }
        }
        // one row per programme even when several copies of a channel carry it
        return hits.distinctBy { "${it.item.key}|${it.prog.start}" }.sortedWith(compareBy({ it.prog.start }, { it.item.num })).take(limit)
    }

    /** "الهلال / Al Hilal، Hilal" -> [الهلال, Al Hilal, Hilal] */
    fun terms(text: String) = text.split(Regex("[/|،,]+")).map { it.trim() }.filter { it.isNotEmpty() }.take(8)
}
