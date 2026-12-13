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
        get() = p.getString("account", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        set(v) = p.edit().putString("account", v?.toString()).apply()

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
        return on
    }

    fun touchRecent(it: Item) {
        recent.remove(it.key); recent.add(0, it.key)
        while (recent.size > 40) recent.removeAt(recent.size - 1)
        putList("recent", recent)
    }

    var lastChannel: String?
        get() = p.getString("last_channel", null)
        set(v) = p.edit().putString("last_channel", v).apply()

    fun position(key: String): Long = p.getLong("pos:$key", 0)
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
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(48 shl 20)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()

    fun load(view: ImageView, url: String?, maxPx: Int, placeholder: Int = 0) {
        view.tag = url
        val u = url?.trim().orEmpty()
        if (!Regex("^https?://[^/\\\\\\s]", RegexOption.IGNORE_CASE).containsMatchIn(u) || u in failed) {
            if (placeholder != 0) view.setImageResource(placeholder) else view.setImageDrawable(null)
            return
        }
        val k = "$u@$maxPx"
        cache.get(k)?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        pool.execute {
            val bmp = try {
                decode(Net.bytes(u, 15, 6L shl 20), maxPx)
            } catch (e: Throwable) {
                null
            }
            main.post {
                if (bmp == null) synchronized(failed) { failed.add(u) } else cache.put(k, bmp)
                if (view.tag == url && bmp != null) view.setImageBitmap(bmp)
            }
        }
    }

    private fun decode(b: ByteArray, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= maxPx && o.outHeight / (s * 2) >= maxPx / 2) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply {
            inSampleSize = s   // logos keep their transparency; posters can drop it
            inPreferredConfig = if (maxPx <= 200) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        })
    }
}
