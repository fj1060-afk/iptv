package com.liteiptv.tv

import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.text.Normalizer

const val USER_AGENT = "VLC/3.0.21 LibVLC/3.0.21"
const val MAX_DOWNLOAD = 96L * 1024 * 1024

open class UserError(msg: String) : Exception(msg)
/** The provider says the subscription has ended (V3: «انتهى الاشتراك»). */
class ExpiredError : UserError("الاشتراك منتهي. جدّده عند المزوّد")

class Item(
    val kind: String,              // live | vod | series | episode
    val id: String,
    name: String,
    url: String,
    var cat: String,
    logo: String,
    var num: Int = 0,
    val rating: String = "",
    val year: String = "",
    val epg: String = "",
    /** Extra details (archive days, a short plot, season…); most items have none and share one empty map. */
    val ext: Map<String, String> = emptyMap(),
) {
    val name: String = name.trim().ifEmpty { "بدون اسم" }.take(300)

    // The link and the picture's address are kept in parts: what repeats across a list (the server and
    // the account, the picture host) is held once. Whole, they were a third of a big library's memory.
    private val urlHead: String; private val urlTail: String
    private val logoHead: String; private val logoTail: String
    /** The link is urlHead + id + urlTail; else it is urlHead alone. */
    private val byId: Boolean
    val url: String get() = if (byId) urlHead + id + urlTail else urlHead
    val logo: String get() = if (logoHead.isEmpty()) logoTail else logoHead + logoTail

    init {
        val i = if (id.isEmpty()) -1 else url.lastIndexOf(id)
        val head = if (i >= 0) Parts.one(url.substring(0, i)) else null
        val tail = if (head != null) Parts.one(url.substring(i + id.length)) else null
        byId = head != null && tail != null
        urlHead = if (byId) head!! else url
        urlTail = if (byId) tail!! else ""
        val j = logo.lastIndexOf('/') + 1
        val lh = if (j > 8) Parts.one(logo.substring(0, j)) else null
        logoHead = lh ?: ""
        logoTail = if (lh != null) logo.substring(j) else logo
    }

    /** One copy of each repeated beginning; past a few thousand different ones they are not worth sharing. */
    private object Parts {
        private val kept = java.util.concurrent.ConcurrentHashMap<String, String>()
        fun one(s: String): String? = kept[s] ?: if (kept.size < 4000) (kept.putIfAbsent(s, s) ?: s) else null
    }

    /** Copies of this channel (SD/HD/FHD/4K, other sources), best first; empty for a single stream. */
    var variants: List<Item> = emptyList()

    // Made the first time they are asked and kept. Plain fields, not `by lazy`: a lazy property costs
    // two small objects per item, and with 135k items that was ~16 MB. A race only computes the same
    // value twice.
    private var _title: String? = null
    private var _key: String? = null
    /** Worked out by someone else already (merging cleans every name anyway). */
    internal fun knownTitle(t: String) { _title = t }
    val title: String get() = _title ?: (if (kind == "live") Merge.clean(this.name) else this.name.trim()).also { _title = it }
    /** Quality the name promises: "FHD", "4K"… (for a merged channel: its best copy). */
    val tag: String get() = Merge.label(Merge.claimedOf(variants.firstOrNull() ?: this))
    /** Stable id that does not carry the account's password (stream links do). */
    val key: String get() = _key ?: (if (url.isEmpty()) "$kind:$id" else "u:" + sha(url).take(24)).also { _key = it }
}

private val digests = object : ThreadLocal<MessageDigest>() { override fun initialValue(): MessageDigest = MessageDigest.getInstance("SHA-256") }
private val HEX = "0123456789abcdef".toCharArray()

/** Hex by table: with a format call per byte, the ids of 80k films took a minute on a TV box. */
fun sha(s: String): String {
    val d = digests.get()!!.digest(s.toByteArray())
    val out = CharArray(d.size * 2)
    for (i in d.indices) { val b = d[i].toInt(); out[i * 2] = HEX[(b shr 4) and 15]; out[i * 2 + 1] = HEX[b and 15] }
    return String(out)
}

/** [work] on every item, shared between the cores (the lists are too long for one on a TV). */
fun <T> List<T>.spread(work: (T) -> Unit) {
    val n = if (size < 2000) 1 else Runtime.getRuntime().availableProcessors().coerceIn(1, 3)
    if (n == 1) { forEach(work); return }
    val quiet = Net.quiet.get() == true
    val prio = if (quiet) Thread.MIN_PRIORITY else Thread.NORM_PRIORITY
    val at = java.util.concurrent.atomic.AtomicInteger()
    val failed = java.util.concurrent.atomic.AtomicReference<Throwable>()
    val run = Runnable {
        try {
            while (failed.get() == null) {
                val a = at.getAndAdd(500); if (a >= size) break
                for (i in a until minOf(a + 500, size)) work(this[i])
            }
        } catch (e: Throwable) { failed.compareAndSet(null, e) }
    }
    val ts = List(if (quiet) 0 else n - 1) { Thread(run, "spread-$it").apply { priority = prio; start() } }
    run.run(); ts.forEach { it.join() }
    failed.get()?.let { throw it }
}

class Section(val cats: List<String>, val items: List<Item>)

class Prog(
    val title: String, val desc: String, val start: Long, val stop: Long,
    val archive: Boolean = false,
    /** the server's own start time ("2025-01-31 20:00:00"), what catch-up links need */
    val startStr: String = "",
)

class Info(
    val plot: String, val genre: String, val cast: String, val year: String, val rating: String,
    val poster: String, val backdrop: String, val duration: String,
    val seasons: LinkedHashMap<String, List<Item>> = LinkedHashMap(),
)

object Net {
    /** Items read so far by the list being downloaded (shown while it loads). */
    @Volatile @JvmStatic var counted = 0
    /** Bytes read so far, and the size the server announced (-1 when it did not). */
    @Volatile @JvmStatic var bytesRead = 0L
    @Volatile @JvmStatic var total = -1L
    /** Set on the thread that refreshes the lists behind the app: it reads gently. */
    @JvmField val quiet = ThreadLocal<Boolean>()
    /** Something is playing: a quiet download then keeps to [QUIET_BPS] so the picture has the line. */
    @Volatile @JvmStatic var streaming = false
    const val QUIET_BPS = 512 * 1024L

    fun resetProgress() { counted = 0; bytesRead = 0; total = -1 }

    fun open(url: String, timeoutS: Int): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = timeoutS * 1000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", USER_AGENT)
        val code = c.responseCode
        if (code !in 200..299) {
            c.disconnect()
            throw UserError(
                when (code) {
                    401, 403 -> "السيرفر رفض الطلب ($code). تأكد من اسم المستخدم وكلمة المرور، أو إن الاشتراك شغّال وما تجاوزت عدد الأجهزة"
                    404 -> "العنوان موجود بس الصفحة مو موجودة (404). تأكد من عنوان السيرفر أو رابط القائمة"
                    in 500..599 -> "السيرفر عنده مشكلة الحين ($code). جرّب بعد شوي"
                    else -> "السيرفر رد برمز $code"
                }
            )
        }
        return c
    }

    fun bytes(url: String, timeoutS: Int = 60, limit: Long = MAX_DOWNLOAD): ByteArray {
        val c = open(url, timeoutS)
        try {
            if (c.contentLengthLong > 0) total = c.contentLengthLong
            return CappedStream(c.inputStream, Long.MAX_VALUE).use { readCapped(it, limit) }
        } finally {
            c.disconnect()
        }
    }

    fun readCapped(inp: InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw UserError("الرد من السيرفر أكبر من المعقول")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun human(e: Throwable): String = when (e) {
        is UserError -> e.message ?: ""
        is UnknownHostException -> "ما لقينا السيرفر. تأكد من العنوان ومن اتصال الإنترنت"
        is SocketTimeoutException -> "السيرفر ما رد في الوقت. جرّب مرة ثانية"
        is java.net.ConnectException -> "ما قدرنا نتصل بالسيرفر. تأكد من العنوان ورقم المنفذ"
        is javax.net.ssl.SSLException -> "مشكلة في شهادة الأمان عند السيرفر. جرّب http بدل https"
        is IOException -> "انقطع الاتصال بالسيرفر. تأكد من الإنترنت وجرّب مرة ثانية"
        is org.json.JSONException, is IllegalStateException -> "رد السيرفر غير مفهوم. تأكد من العنوان"
        else -> "صار خطأ: ${e.javaClass.simpleName}"
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

object Names {
    private val fold = mapOf(
        'أ' to 'ا', 'إ' to 'ا', 'آ' to 'ا', 'ٱ' to 'ا', 'ة' to 'ه', 'ى' to 'ي', 'ؤ' to 'و', 'ئ' to 'ي',
    )
    private val tashkeel = Regex("[ً-ٰٟـ]")
    private val spaces = Regex("\\s+")

    /** Letters whose compatibility form is themselves: most names need none of the full machinery below. */
    private fun plain(c: Char) = c in ' '..'~' || c in '\u00C0'..'\u012F' || c in '\u0621'..'\u0652' || c in '\u0660'..'\u0674' || c in '\u0679'..'\u06BF'

    fun norm(s: String): String = StringBuilder(s.length).also { normInto(s, it) }.toString()

    /** [s] in its search form, written over [out] (one buffer serves a whole list). */
    fun normInto(s: String, out: StringBuilder) {
        out.setLength(0)
        for (c in s) if (!plain(c)) { out.append(normFull(s)); return }
        var gap = false
        for (c in s) {
            if (c == ' ') { gap = out.isNotEmpty(); continue }
            if (c in '\u064B'..'\u065F' || c == '\u0670' || c == '\u0640') continue
            if (gap) { out.append(' '); gap = false }
            out.append(if (c < '\u0080') (if (c in 'A'..'Z') c + 32 else c) else if (c < '\u0600') Character.toLowerCase(c) else fold[c] ?: c)
        }
    }

    internal fun normFull(s: String): String {
        val t = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        val sb = StringBuilder(t.length)
        for (ch in t) sb.append(fold[ch] ?: ch)
        return tashkeel.replace(sb, "").split(spaces).filter { it.isNotEmpty() }.joinToString(" ")
    }

}

interface Source {
    val kind: String
    fun auth(): Map<String, String>
    fun section(kind: String): Section
    /** Drop anything held from the last download (the M3U file), so the next one is fresh. */
    fun forget() {}
    fun shortEpg(item: Item, limit: Int = 4): List<Prog> = emptyList()
    fun vodInfo(item: Item): Info? = null
    fun seriesInfo(item: Item): Info? = null
    /** Two days or so of programmes, the past ones marked when they can be watched again. */
    fun schedule(item: Item): List<Prog> = emptyList()
    fun catchup(item: Item, prog: Prog): String? = null
    /** The full programme guide (XMLTV), for «تابِع». */
    fun guideUrl(): String? = null
}

class Xtream(server: String, private val user: String, private val pass: String) : Source {
    override val kind = "xtream"
    val server: String = server.trim().trimEnd('/').let {
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(it)) it else "http://$it"
    }
    private val q = "username=${Net.enc(user)}&password=${Net.enc(pass)}"
    private val u = Net.enc(user).replace("+", "%20")
    private val p = Net.enc(pass).replace("+", "%20")

    private fun api(timeoutS: Int = 60, vararg params: Pair<String, String>): String {
        val sb = StringBuilder("$server/player_api.php?$q")
        for ((k, v) in params) sb.append('&').append(k).append('=').append(Net.enc(v))
        return sb.toString()
    }

    private fun json(url: String, timeoutS: Int = 60): Any? {
        val s = String(Net.bytes(url, timeoutS), Charsets.UTF_8).trim()
        if (s.isEmpty()) return null
        return when (s[0]) {
            '{' -> JSONObject(s)
            '[' -> JSONArray(s)
            else -> null
        }
    }

    override fun auth(): Map<String, String> {
        val info = json(api(30), 30) as? JSONObject
        val ui = info?.optJSONObject("user_info")
            ?: throw UserError("هذا العنوان ما يرد كسيرفر IPTV (Xtream). تأكد من عنوان السيرفر ورقم المنفذ")
        if (ui.optString("auth", "0") != "1") throw UserError("اسم المستخدم أو كلمة المرور غلط")
        val status = ui.optString("status").lowercase()
        val exp = ui.optString("exp_date").toDoubleOrNull()?.toLong() ?: 0L
        if (status == "expired" || (exp > 0 && exp < System.currentTimeMillis() / 1000)) {
            throw ExpiredError()
        }
        if (status == "banned" || status == "disabled") throw UserError("المزوّد أوقف هذا الحساب. تواصل معه")
        return mapOf(
            "exp" to exp.toString(),
            "max" to ui.optString("max_connections"),
            "active" to ui.optString("active_cons"),
            "status" to ui.optString("status"),
        )
    }

    private fun cats(action: String): List<Pair<String, String>> {
        val a = json(api(60, "action" to action)) as? JSONArray ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(o.optString("category_id") to o.optString("category_name").take(200))
        }
        return out
    }

    /** Big providers send tens of MB of JSON here: read it as a stream, keep only what we use. */
    override fun section(kind: String): Section {
        val (catA, listA) = when (kind) {
            "live" -> "get_live_categories" to "get_live_streams"
            "vod" -> "get_vod_categories" to "get_vod_streams"
            else -> "get_series_categories" to "get_series"
        }
        val cats = cats(catA)
        val names = cats.toMap()
        val items = ArrayList<Item>()
        val c = Net.open(api(120, "action" to listA), 120)
        Net.total = c.contentLengthLong
        try {
            val r = JsonReader(InputStreamReader(CappedStream(c.inputStream, MAX_DOWNLOAD), Charsets.UTF_8))
            if (r.peek() != JsonToken.BEGIN_ARRAY) return Section(cats.map { it.second }, items)
            r.beginArray()
            var i = 0
            // the same few ratings, years and container names over and over: one copy each
            val shared = HashMap<String, String>()
            fun pool(x: String?): String = if (x.isNullOrEmpty()) "" else shared.getOrPut(x) { x }
            while (r.hasNext()) {
                i++
                if (i and 255 == 0) Net.counted = i
                val o = readFlat(r) ?: continue
                val cat = names[o["category_id"]] ?: ""
                when (kind) {
                    "live" -> {
                        val sid = o["stream_id"]?.takeIf { it.isNotEmpty() } ?: continue
                        items.add(Item("live", sid, o["name"] ?: "", "$server/live/$u/$p/$sid.ts", cat,
                            o["stream_icon"] ?: "", num(o["num"]).takeIf { it > 0 } ?: i,
                            epg = pool((o["epg_channel_id"] ?: "").take(120)),
                            ext = if (o["tv_archive"] == "1") mapOf("archive" to (o["tv_archive_duration"] ?: "1")) else emptyMap()))
                    }
                    "vod" -> {
                        val sid = o["stream_id"]?.takeIf { it.isNotEmpty() } ?: continue
                        val ext = ext(o["container_extension"], "mp4")
                        items.add(Item("vod", sid, o["name"] ?: "", "$server/movie/$u/$p/$sid.$ext", cat,
                            o["stream_icon"] ?: "", i, pool(rating(o["rating"])), pool((o["year"] ?: "").take(4))))
                    }
                    else -> {
                        val sid = o["series_id"]?.takeIf { it.isNotEmpty() } ?: continue
                        items.add(Item("series", sid, o["name"] ?: "", "", cat, o["cover"] ?: "", i,
                            pool(rating(o["rating"])), pool((o["releaseDate"] ?: o["release_date"] ?: "").take(4)),
                            ext = (o["plot"] ?: "").take(280).let { pl -> if (pl.isEmpty()) emptyMap() else java.util.Collections.singletonMap("plot", pl) }))
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        return Section(cats.map { it.second }, items)
    }

    override fun shortEpg(item: Item, limit: Int): List<Prog> {
        // a channel merged from several copies has an id of our own ("grp:…"): ask for one of its
        // real streams, the first that has a guide id
        val s = if (item.id.startsWith("grp:")) item.variants.firstOrNull { it.epg.isNotEmpty() } ?: item.variants.firstOrNull() ?: return emptyList()
            else item
        val d = json(api(15, "action" to "get_short_epg", "stream_id" to s.id, "limit" to limit.toString()), 15) as? JSONObject
            ?: return emptyList()
        return progs(d.optJSONArray("epg_listings"))
    }

    override fun guideUrl() = "$server/xmltv.php?username=$u&password=$p"

    override fun schedule(item: Item): List<Prog> {
        val d = json(api(30, "action" to "get_simple_data_table", "stream_id" to item.id), 30) as? JSONObject
            ?: return emptyList()
        val days = (item.ext["archive"]?.toIntOrNull() ?: 0).coerceIn(0, 14)
        val now = System.currentTimeMillis() / 1000
        return progs(d.optJSONArray("epg_listings"))
            .filter { it.stop > now - maxOf(days, 1) * 86400L && it.start < now + 36 * 3600 }
            .take(400)
    }

    override fun catchup(item: Item, prog: Prog): String? {
        if (!prog.archive || item.ext["archive"] == null) return null
        // the server reads the start in its own clock: use its string when it gave one
        val m = Regex("^(\\d{4}-\\d{2}-\\d{2})[ T](\\d{2}):(\\d{2})").find(prog.startStr)
        val start = if (m != null) "${m.groupValues[1]}:${m.groupValues[2]}-${m.groupValues[3]}"
        else java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US).format(java.util.Date(prog.start * 1000))
        val minutes = ((prog.stop - prog.start) / 60).coerceIn(1, 600)
        return "$server/timeshift/$u/$p/$minutes/$start/${item.id}.ts"
    }

    override fun vodInfo(item: Item): Info? {
        val d = json(api(30, "action" to "get_vod_info", "vod_id" to item.id), 30) as? JSONObject ?: return null
        val info = d.optJSONObject("info") ?: JSONObject()
        fun g(vararg ks: String) = ks.map { info.optString(it) }.firstOrNull { it.isNotEmpty() && it != "null" } ?: ""
        return Info(
            g("plot", "description").take(4000), g("genre"), g("cast", "actors"),
            g("releasedate", "release_date").take(4).ifEmpty { item.year }, rating(info.optString("rating")).ifEmpty { item.rating },
            g("movie_image", "cover_big").ifEmpty { item.logo }, backdrop(info), g("duration"),
        )
    }

    override fun seriesInfo(item: Item): Info? {
        val d = json(api(30, "action" to "get_series_info", "series_id" to item.id), 30) as? JSONObject ?: return null
        val info = d.optJSONObject("info") ?: JSONObject()
        val seasons = LinkedHashMap<String, List<Item>>()
        val eps = d.opt("episodes")
        val pairs = ArrayList<Pair<String, JSONArray>>()
        when (eps) {
            is JSONObject -> eps.keys().forEach { k -> eps.optJSONArray(k)?.let { pairs.add(k to it) } }
            is JSONArray -> for (i in 0 until eps.length()) eps.optJSONArray(i)?.let { pairs.add((i + 1).toString() to it) }
        }
        pairs.sortBy { it.first.toIntOrNull() ?: 9999 }
        for ((season, lst) in pairs) {
            val out = ArrayList<Item>()
            for (i in 0 until lst.length()) {
                val e = lst.optJSONObject(i) ?: continue
                val eid = e.optString("id").takeIf { it.isNotEmpty() } ?: continue
                val ei = e.optJSONObject("info") ?: JSONObject()
                val n = num(e.optString("episode_num")).takeIf { it > 0 } ?: (out.size + 1)
                val t = e.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: "الحلقة $n"
                out.add(Item("episode", eid, t, "$server/series/$u/$p/$eid.${ext(e.optString("container_extension"), "mp4")}",
                    item.name, ei.optString("movie_image").ifEmpty { item.logo }, n,
                    ext = hashMapOf("season" to season, "plot" to ei.optString("plot").take(1000),
                        "duration" to ei.optString("duration"), "series" to item.key)))
            }
            if (out.isNotEmpty()) seasons[season] = out
        }
        fun g(k: String) = info.optString(k).takeIf { it != "null" } ?: ""
        return Info(
            g("plot").take(4000).ifEmpty { item.ext["plot"] ?: "" }, g("genre"), g("cast"),
            (g("releaseDate").ifEmpty { g("release_date") }).take(4).ifEmpty { item.year },
            rating(info.optString("rating")).ifEmpty { item.rating }, g("cover").ifEmpty { item.logo },
            backdrop(info), "", seasons,
        )
    }

    private fun backdrop(info: JSONObject): String = when (val b = info.opt("backdrop_path")) {
        is JSONArray -> if (b.length() > 0) b.optString(0) else ""
        is String -> b
        else -> ""
    }

    companion object {
        fun progs(a: JSONArray?): List<Prog> {
            if (a == null) return emptyList()
            val out = ArrayList<Prog>()
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val start = e.optString("start_timestamp").toLongOrNull() ?: continue
                val stop = e.optString("stop_timestamp").toLongOrNull() ?: continue
                if (start !in 946684800L until stop || stop > start + 2 * 86400) continue
                out.add(Prog(b64(e.optString("title")).take(300), b64(e.optString("description")).take(2000), start, stop,
                    e.optString("has_archive") == "1", e.optString("start").take(19)))
            }
            return out.sortedBy { it.start }
        }

        fun b64(s: String): String = try {
            String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8).trim()
        } catch (e: IllegalArgumentException) {
            s
        }

        fun num(v: String?): Int = v?.toDoubleOrNull()?.toInt() ?: 0
        fun ext(v: String?, def: String): String =
            v?.lowercase()?.takeIf { Regex("^[a-z0-9]{1,5}$").matches(it) } ?: def

        fun rating(v: String?): String {
            val f = v?.toDoubleOrNull() ?: return ""
            return if (f > 0 && f <= 10) String.format(java.util.Locale.US, "%.1f", f) else ""
        }

        /** One object of a list, flattened to strings; nested values are skipped. */
        fun readFlat(r: JsonReader): Map<String, String>? {
            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                r.skipValue(); return null
            }
            val m = HashMap<String, String>(16)
            r.beginObject()
            while (r.hasNext()) {
                val k = r.nextName()
                when (r.peek()) {
                    JsonToken.STRING, JsonToken.NUMBER -> m[k] = r.nextString()
                    JsonToken.BOOLEAN -> m[k] = if (r.nextBoolean()) "1" else "0"
                    JsonToken.NULL -> r.nextNull()
                    else -> r.skipValue()
                }
            }
            r.endObject()
            return m
        }

        /** 'http://h:8080/get.php?username=U&password=P&type=m3u' -> (server, user, pass), else null. */
        fun splitLink(text: String): Triple<String, String, String>? {
            val m = Regex("^(https?://)?([^/?#\\s]+)(/[^?#]*)?\\?([^#]*)", RegexOption.IGNORE_CASE).find(text.trim()) ?: return null
            val qs = m.groupValues[4].split('&').mapNotNull {
                val kv = it.split('=', limit = 2)
                if (kv.size == 2) kv[0].lowercase() to java.net.URLDecoder.decode(kv[1], "UTF-8") else null
            }.toMap()
            val user = qs["username"] ?: return null
            return Triple((m.groupValues[1].ifEmpty { "http://" }) + m.groupValues[2], user, qs["password"] ?: "")
        }
    }
}

class M3u(private val link: String) : Source {
    override val kind = "m3u"
    private var all: List<Item>? = null

    private fun load(): List<Item> {
        all?.let { return it }
        val text = String(Net.bytes(link, 120), Charsets.UTF_8)
        return parse(text).also { all = it }
    }

    override fun forget() { all = null }

    override fun auth(): Map<String, String> {
        if (load().isEmpty()) throw UserError("القائمة فاضية أو الرابط غير صحيح")
        return emptyMap()
    }

    override fun section(kind: String): Section {
        val items = load().filter { it.kind == kind }
        val order = LinkedHashSet<String>()
        items.forEachIndexed { i, it -> it.num = i + 1; order.add(it.cat) }
        return Section(order.toList(), items)
    }

    companion object {
        private val attr = Regex("([\\w-]+)=\"([^\"]*)\"")
        fun parse(text: String): List<Item> {
            val out = ArrayList<Item>()
            var name = ""; var group = ""; var logo = ""; var epg = ""; var have = false
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#EXTINF")) {
                    val l = line.take(16000)
                    val a = attr.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    val lastQ = l.lastIndexOf('"')
                    val comma = l.indexOf(',', if (lastQ >= 0) lastQ + 1 else 0)
                    name = (if (comma >= 0) l.substring(comma + 1).trim() else "").ifEmpty { a["tvg-name"] ?: "" }
                    group = a["group-title"] ?: ""; logo = a["tvg-logo"] ?: ""; epg = a["tvg-id"] ?: ""; have = true
                } else if (line.startsWith("#EXTGRP:") && have) {
                    if (group.isEmpty()) group = line.substring(8)
                } else if (!line.startsWith("#")) {
                    if (!Regex("^(https?|rtmp|rtsp|udp|rtp)://", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                        have = false; continue
                    }
                    val low = line.lowercase()
                    val kind = if ("/movie/" in low) "vod" else if ("/series/" in low) "series_ep" else "live"
                    if (kind != "series_ep") {
                        out.add(Item(kind, line, if (have) name else line, line, group.ifEmpty { "بدون تصنيف" }, logo, epg = epg))
                    }
                    have = false; name = ""; group = ""; logo = ""; epg = ""
                }
            }
            return out
        }
    }
}

/** [count]: part of the list download whose progress is shown. */
class CappedStream(private val inp: InputStream, private val limit: Long, private val count: Boolean = true) : InputStream() {
    private var n = 0L
    private val quiet = Net.quiet.get() == true
    private var t0 = System.nanoTime()
    private var since = 0L

    private fun counted(r: Int) {
        n += r
        if (n > limit) throw UserError("الرد من السيرفر أكبر من المعقول")
        if (!count) return
        Net.bytesRead += r
        if (!quiet) return
        if (!Net.streaming) { t0 = System.nanoTime(); since = 0; return }
        // behind the picture: no faster than QUIET_BPS
        since += r
        val ahead = since * 1_000_000_000L / Net.QUIET_BPS - (System.nanoTime() - t0)
        if (ahead > 2_000_000L) Thread.sleep(ahead / 1_000_000L)
    }

    override fun read(): Int {
        val b = inp.read()
        if (b >= 0) counted(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val r = inp.read(b, off, len)
        if (r > 0) counted(r)
        return r
    }

    override fun close() = inp.close()
}
