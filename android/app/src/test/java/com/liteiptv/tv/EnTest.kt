package com.liteiptv.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

/**
 * The English interface on the small provider (127.0.0.1:8765): every screen visited, and any
 * Arabic left on screen that is not the provider's own content (channel, film, programme names)
 * listed. The layout must read left to right.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class EnTest {
    private lateinit var a: MainActivity
    private val out = File(System.getProperty("shots") ?: "build/shots").apply { mkdirs() }
    private val left = LinkedHashMap<String, String>()

    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(20) }
    }
    private fun waitFor(ms: Long, cond: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end && !cond()) pump(100) }
    private fun shot(name: String) {
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(out, "en_$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun texts(v: View, acc: MutableList<String> = ArrayList()): List<String> {
        if (v.visibility != View.VISIBLE) return acc
        if (v is TextView) acc.add(v.text.toString())
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), acc)
        return acc
    }
    private fun key(code: Int) {
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)); pump(200)
    }

    private val content = HashSet<String>()
    private fun learnContent() {
        for (s in a.sections.values) for (it in s.items) { content.add(it.title); content.add(it.name); content.add(it.cat) }
        for (c in a.sections.values.flatMap { it.cats }) content.add(c)
        for ((_, v) in a.epg) for (p in v.second) content.add(p.title)
    }
    private val arabic = Regex("[\\u0621-\\u064a]")
    private fun check(where: String) {
        learnContent()
        for (t in texts(a.window.decorView)) {
            val clean = t.replace(Regex("[\\u2066-\\u2069]"), "").trim()
            if (!arabic.containsMatchIn(clean)) continue
            // content names, alone or inside a line (e.g. "Now: <programme>")
            val stripped = content.filter { it.length > 1 && clean.contains(it) }.fold(clean) { acc, c -> acc.replace(c, "") }
            if (!arabic.containsMatchIn(stripped)) continue
            if (clean.length == 1) continue                     // a letter on the keyboard
            left.putIfAbsent(clean.take(120), where)
        }
        shot(where)
    }

    @Test
    fun english() {
        val up = runCatching { java.net.URL("http://127.0.0.1:8765/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess
        assumeTrue("small mock not running", up)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fixtures.base = "http://127.0.0.1:8765/espn"
        val ctx: Context = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit()
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8765").put("user", "demo").put("pass", "demo").put("name", "Home").toString())
            .putString("lang", "en").commit()
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        waitFor(60_000) { a.top is SyncScreen || a.top is HomeScreen }
        if (a.top is SyncScreen) { pump(150); check("sync") }
        waitFor(60_000) { a.top is HomeScreen && a.sections["live"] != null }
        pump(1500)
        assertTrue("left to right", a.root.layoutDirection == View.LAYOUT_DIRECTION_LTR || (a.top as HomeScreen).view.layoutDirection == View.LAYOUT_DIRECTION_LTR)
        val home = a.top as HomeScreen
        check("home")
        for (p in listOf("live", "vod", "series", "follow", "search", "guide", "fav", "account")) {
            home.show(p, focus = true)
            waitFor(15_000) { p !in listOf("vod", "series") || a.sections[p] != null }
            pump(2000); check(p)
        }
        // settings sections
        home.show("account", focus = true); pump(400)
        repeat(6) { key(KeyEvent.KEYCODE_DPAD_DOWN); pump(300); check("settings_${it + 1}") }
        // a film page, the player and its menu
        home.show("vod", focus = true); pump(1500); key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_CENTER); pump(2500); check("film")
        key(KeyEvent.KEYCODE_BACK); pump(500)
        home.show("live", focus = true); pump(1500); key(KeyEvent.KEYCODE_DPAD_CENTER); pump(1500); check("player")
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(500); check("player_controls")
        key(KeyEvent.KEYCODE_MENU); pump(600); check("player_menu")
        key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_BACK); pump(500)
        // the follow league page
        home.show("follow", focus = true); waitFor(20_000) { texts(a.top!!.view).any { it.contains("match") } }; pump(800)
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(600); check("league")
        key(KeyEvent.KEYCODE_BACK); pump(300)
        // dialogs and screens
        a.push(SubsScreen(a)); pump(500); check("subs"); key(KeyEvent.KEYCODE_BACK)
        a.expired(a.store.account!!); pump(300); check("expired"); key(KeyEvent.KEYCODE_BACK)
        a.push(LoginScreen(a)); pump(500); check("signin"); a.push(LoginScreen(a, manual = true)); pump(400); check("signin_form")
        key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_BACK); pump(300)

        println("EN untranslated: ${left.size}")
        left.forEach { (t, w) -> println("EN left [$w] $t") }
    }
}
