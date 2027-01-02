package com.liteiptv.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Everything the app remembers, in its private storage. Keys never contain stream links. */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE)

    var account: JSONObject?
        get() = p.getString("account", null)?.let { s -> runCatching { JSONObject(Vault.open(s)!!) }.getOrNull() }
        set(v) = synchronized(saving) { p.edit().putString("account", v?.let { Vault.lock(it.toString()) }).apply() }
    /** Whether [account] answers at once; if not, [warm] first, in the background. */
    val accountReady: Boolean get() = p.getString("account", null)?.let { Vault.ready(it) } ?: true
    fun warm() { account; accounts() }
    private val saving = Any()

    /** Subscriptions saved by an older version are locked too. In the background: a small TV takes a moment. */
    fun lockAccounts() = synchronized(saving) {
        for (k in listOf("account", "accounts")) {
            val s = p.getString(k, null) ?: continue
            if (!Vault.locked(s)) Vault.lock(s).let { if (it != s) p.edit().putString(k, it).apply() }
        }
    }

    private fun list(k: String): MutableList<String> {
        val a = runCatching { JSONArray(p.getString(k, "[]")) }.getOrDefault(JSONArray())
        return MutableList(a.length()) { a.optString(it) }
    }

    private fun putList(k: String, v: List<String>) = p.edit().putString(k, JSONArray(v).toString()).apply()

    val favs: MutableList<String> = list("favs")
    val recent: MutableList<String> = list("recent")

    fun isFav(it: Item) = it.key in favs
    fun toggleFav(it: Item): Boolean {
        val on = if (favs.remove(it.key)) false else {
            favs.add(0, it.key); true
        }
        putList("favs", favs)
        // films and series: a small record, so «المفضلة» shows them without loading a whole library
        if (it.kind == "vod" || it.kind == "series") {
            if (on) favInfo.put(it.key, JSONObject().put("kind", it.kind).put("id", it.id).put("name", it.name).put("url", it.url)
                .put("cat", it.cat).put("logo", it.logo).put("rating", it.rating).put("year", it.year))
            else favInfo.remove(it.key)
            p.edit().putString("fav_items", favInfo.toString()).apply()
        }
        return on
    }

    private val favInfo: JSONObject = runCatching { JSONObject(p.getString("fav_items", "{}")) }.getOrDefault(JSONObject())

    /** Favourite films or series, in your order. */
    fun favItems(kind: String): List<Item> = favs.mapNotNull { k ->
        val o = favInfo.optJSONObject(k)?.takeIf { it.optString("kind") == kind } ?: return@mapNotNull null
        Item(kind, o.optString("id"), o.optString("name"), o.optString("url"), o.optString("cat"), o.optString("logo"), 0,
            o.optString("rating"), o.optString("year"))
    }

    /** Moves a favourite one place among those of its kind ([keys] = that kind, in order). */
    fun moveFav(key: String, keys: List<String>, delta: Int) {
        val i = keys.indexOf(key); val j = i + delta
        if (i < 0 || j !in keys.indices) return
        val a = favs.indexOf(key); val b = favs.indexOf(keys[j])
        if (a < 0 || b < 0) return
        favs[a] = keys[j]; favs[b] = key
        putList("favs", favs)
    }

    fun touchRecent(it: Item) {
        recent.remove(it.key); recent.add(0, it.key)
        while (recent.size > 40) recent.removeAt(recent.size - 1)
        putList("recent", recent)
    }

    // measured picture of each copy: key -> (height, fps), so the real best copy plays first
    private val q: JSONObject = runCatching { JSONObject(p.getString("quality", "{}")) }.getOrDefault(JSONObject())
    fun measured(): Map<String, Pair<Int, Int>> {
        val m = HashMap<String, Pair<Int, Int>>()
        q.keys().forEach { k -> q.optJSONArray(k)?.let { m[k] = it.optInt(0) to it.optInt(1) } }
        return m
    }

    fun setMeasured(key: String, h: Int, fps: Int) {
        val old = q.optJSONArray(key)
        if (old != null && old.optInt(0) == h && old.optInt(1) == fps) return
        q.put(key, JSONArray(listOf(h, fps)))
        if (q.length() > 3000) q.remove(q.keys().next())
        p.edit().putString("quality", q.toString()).apply()
    }

    /** The copy you chose for a channel in the quality menu. */
    fun preferred(group: String): String? = p.getString("pref:$group", null)
    fun setPreferred(group: String, variant: String?) = p.edit().apply {
        if (variant == null) remove("pref:$group") else putString("pref:$group", variant)
    }.apply()

    // ------------------------------------------------------------------ «تابِع»
    /** A programme to be reminded of: channel key, start, title; `auto` plays it when it starts. */
    class Reminder(val key: String, val start: Long, val stop: Long, val title: String, val channel: String, var auto: Boolean) {
        val id get() = "$key|$start"
    }

    fun reminders(): MutableList<Reminder> {
        val a = try { JSONArray(p.getString("reminders", "[]")) } catch (e: Exception) { JSONArray() }
        val now = System.currentTimeMillis() / 1000
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }.map {
            Reminder(it.optString("key"), it.optLong("start"), it.optLong("stop"), it.optString("title"), it.optString("channel"), it.optBoolean("auto"))
        }.filter { it.stop > now }.toMutableList()
    }

    fun setReminders(l: List<Reminder>) = p.edit().putString("reminders", JSONArray(l.take(200).map {
        JSONObject().put("key", it.key).put("start", it.start).put("stop", it.stop).put("title", it.title)
            .put("channel", it.channel).put("auto", it.auto)
    }).toString()).apply()

    fun reminder(key: String, start: Long) = reminders().firstOrNull { it.key == key && it.start == start }

    /** Saved searches («الهلال / Al Hilal»), newest first. */
    var follows: List<String>
        get() = list("follows")
        set(v) = putList("follows", v.take(30))

    // ------------------------------------------------------------------ settings (V3)
    /** The home page: the city of the prayer times, the competitions followed, the scenes behind. */
    var prayerCity: String
        get() = p.getString("prayer_city", "riyadh") ?: "riyadh"
        set(v) = p.edit().putString("prayer_city", v).apply()
    /** A city was picked (the default Riyadh stands until then, with a hint to choose). */
    val cityChosen: Boolean get() = p.contains("prayer_city")
    var followPicks: Set<String>
        get() = p.getStringSet("follow_picks", null)?.toSet() ?: Today.defaultPicks
        set(v) = p.edit().putStringSet("follow_picks", v).apply()
    var scenes: Boolean
        get() = p.getBoolean("scenes", true)
        set(v) = p.edit().putBoolean("scenes", v).apply()
    /** Matches at their real kick-off, with what is being played now (Fixtures.kt). */
    var realTimes: Boolean
        get() = p.getBoolean("real_times", true)
        set(v) = p.edit().putBoolean("real_times", v).apply()
    /** The update last offered by itself, "code|when": offered again after a day, not at every start. */
    var updateOffered: String
        get() = p.getString("update_offered", "") ?: ""
        set(v) = p.edit().putString("update_offered", v).apply()
    /** Channels in the subscription's order (false), or Arabic sports channels first (true). */
    var sportsFirst: Boolean
        get() = p.getBoolean("sports_first", false)
        set(v) = p.edit().putBoolean("sports_first", v).apply()
    /** "ar" or "en": the interface language. */
    var lang: String
        get() = p.getString("lang", "ar") ?: "ar"
        set(v) = p.edit().putString("lang", v).apply()
    /** -1 automatic, else Perf.LIGHT/MEDIUM/FULL. */
    var perfChoice: Int
        get() = p.getInt("perf", -1)
        set(v) = p.edit().putInt("perf", v).apply()
    var reduceMotion: Boolean
        get() = p.getBoolean("reduce_motion", false)
        set(v) = p.edit().putBoolean("reduce_motion", v).apply()
    /** "home" or "live": where the app opens. */
    var startPage: String
        get() = p.getString("start_page", "home") ?: "home"
        set(v) = p.edit().putString("start_page", v).apply()
    /** Preferred audio language: "ar", "en" or "" (the stream's own). */
    var audioLang: String
        get() = p.getString("audio_lang", "ar") ?: "ar"
        set(v) = p.edit().putString("audio_lang", v).apply()
    var subsOn: Boolean
        get() = p.getBoolean("subs_on", false)
        set(v) = p.edit().putBoolean("subs_on", v).apply()
    var subsLang: String
        get() = p.getString("subs_lang", "ar") ?: "ar"
        set(v) = p.edit().putString("subs_lang", v).apply()

    /** Every subscription that has signed in here, newest first (the current one included). */
    fun accounts(): List<JSONObject> = try {
        val arr = JSONArray(Vault.open(p.getString("accounts", "[]") ?: "[]") ?: "[]"); (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    } catch (e: Exception) { emptyList() }

    fun accountId(o: JSONObject) = "${o.optString("mode")}|${o.optString("server")}|${o.optString("user")}|${o.optString("m3u")}"

    fun rememberAccount(o: JSONObject) = synchronized(saving) {
        val l = listOf(o) + accounts().filter { accountId(it) != accountId(o) }
        p.edit().putString("accounts", Vault.lock(JSONArray(l.take(8)).toString())).apply()
    }

    fun forgetAccount(o: JSONObject) = synchronized(saving) {
        p.edit().putString("accounts", Vault.lock(JSONArray(accounts().filter { accountId(it) != accountId(o) }).toString())).apply()
    }

    var aspect: Int
        get() = p.getInt("aspect", 0)
        set(v) = p.edit().putInt("aspect", v).apply()

    var lastChannel: String?
        get() = p.getString("last_channel", null)
        set(v) = p.edit().putString("last_channel", v).apply()

    fun position(key: String): Long = p.getLong("pos:$key", 0)
    /** Every item with a saved position (to ask "is anything half watched?" without asking each one). */
    fun positionKeys(): Set<String> = p.all.keys.filter { it.startsWith("pos:") }.map { it.substring(4) }.toSet()
    fun setPosition(key: String, ms: Long, duration: Long) {
        val e = p.edit()
        // almost finished counts as watched: start from the top next time
        if (ms < 30000 || (duration > 0 && ms > duration - 60000)) e.remove("pos:$key") else e.putLong("pos:$key", ms)
        e.apply()
    }

    fun logout() {
        p.edit().remove("account").remove("last_channel").apply()
    }
}

/** Posters and logos: small thread pool, memory cache sized to the device, downsampled on decode. */
object Images {
    /** Newest request first: while scrolling, what is on screen now loads before what was passed. */
    private val pool by lazy {
        val lifo = object : java.util.concurrent.LinkedBlockingDeque<Runnable>() {
            override fun offer(e: Runnable) = offerFirst(e)
        }
        java.util.concurrent.ThreadPoolExecutor(Perf.imageThreads, Perf.imageThreads, 30, java.util.concurrent.TimeUnit.SECONDS, lifo)
    }
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(48 shl 20)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()

    /** The app went behind or Android is short of memory: drop the pictures (they load again when seen). */
    fun trim() { cache.evictAll() }
    fun resize(bytes: Int) { cache.resize(bytes) }
    fun cachedBytes(): Int = cache.size()

    fun load(view: ImageView, url: String?, maxPx: Int, placeholder: Int = 0) {
        view.tag = url
        if (!usable(url)) {
            if (placeholder != 0) view.setImageResource(placeholder) else view.setImageDrawable(null)
            return
        }
        cache.get("${url!!.trim()}@$maxPx")?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        // the request does not hold the poster (a page that was closed can go), and is dropped if,
        // by its turn, the poster was reused for another film or is gone
        val ref = java.lang.ref.WeakReference(view)
        // (not "on screen": a list asks while it binds, before the poster is attached)
        fetch(url, maxPx, wanted = { ref.get()?.tag == url }) { bmp ->
            val v = ref.get(); if (v != null && v.tag == url && bmp != null) v.setImageBitmap(bmp)
        }
    }

    /** For pictures shipped with the app ("asset://ksa/riyadh.jpg"). */
    @JvmStatic var assets: android.content.res.AssetManager? = null

    private fun usable(url: String?): Boolean {
        val u = url?.trim().orEmpty()
        if (u.startsWith("asset://")) return assets != null
        return Regex("^https?://[^/\\\\\\s]", RegexOption.IGNORE_CASE).containsMatchIn(u) && synchronized(failed) { u !in failed }
    }

    /** The bitmap on the main thread (null if it can't be had); from memory right away when cached. */
    fun get(url: String?, maxPx: Int, cb: (Bitmap?) -> Unit) = fetch(url, maxPx, { true }, cb)

    private fun fetch(url: String?, maxPx: Int, wanted: () -> Boolean, cb: (Bitmap?) -> Unit) {
        if (!usable(url)) { cb(null); return }
        val u = url!!.trim(); val k = "$u@$maxPx"
        cache.get(k)?.let { cb(it); return }
        val shipped = u.startsWith("asset://")
        pool.execute {
            if (!wanted()) return@execute                  // scrolled past: not worth the download
            val bmp = try {
                if (shipped) decode(assets!!.open(u.removePrefix("asset://")).use { it.readBytes() }, maxPx, fine = Perf.tier != Perf.LIGHT)
                else decode(Home.picture(u, 15, 6L shl 20), maxPx)
            } catch (e: Throwable) {
                null
            }
            main.post {
                if (bmp == null) synchronized(failed) { failed.add(u) }
                else if (!shipped) cache.put(k, bmp)        // a full-screen scene is 9 MB and on the device anyway: not at the posters' cost
                cb(bmp)
            }
        }
    }

    /** [fine]: every colour kept, for a full-screen picture whose sky shows bands without them. */
    private fun decode(b: ByteArray, maxPx: Int, fine: Boolean = false): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= maxPx && o.outHeight / (s * 2) >= maxPx / 2) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply {
            inSampleSize = s   // logos keep their transparency; posters can drop it
            inPreferredConfig = if (fine || maxPx <= 200) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        })
    }
}
