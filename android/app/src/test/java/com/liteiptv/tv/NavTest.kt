package com.liteiptv.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import org.json.JSONObject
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

/**
 * Smoothness of moving around with the remote, on the big provider (127.0.0.1:8766): every key
 * press is timed twice, the work it sets off on the main thread, then drawing the whole screen.
 * On a TV both are several times slower than here, so anything over 16 ms here is worth a look.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class NavTest {
    private lateinit var a: MainActivity
    private class Sample(val step: String, val key: String, val work: Long, val draw: Long)
    private val samples = ArrayList<Sample>()
    private lateinit var frame: Bitmap

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(20) }
    }

    private fun waitFor(ms: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !cond()) pump(100)
    }

    /** One press: the work it causes on the main thread (handlers it posts included), then a full frame. */
    private fun press(step: String, code: Int, times: Int = 1) {
        repeat(times) {
            val t0 = SystemClock.elapsedRealtimeNanos(); val w0 = System.nanoTime()
            val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            if (!used) {
                val dir = when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                    KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT; else -> 0
                }
                if (dir != 0) a.window.decorView.findFocus()?.focusSearch(dir)?.requestFocus()
            }
            idle()
            val work = (System.nanoTime() - w0) / 1_000_000
            val d0 = System.nanoTime()
            val v = a.window.decorView
            v.measure(View.MeasureSpec.makeMeasureSpec(v.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(v.height, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, v.width, v.height)
            v.draw(Canvas(frame))
            val draw = (System.nanoTime() - d0) / 1_000_000
            samples.add(Sample(step, KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_"), work, draw))
            Thread.sleep(30)                              // a person holding a key repeats about every 50 ms
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
        }
    }

    /** Samples the main thread every 2 ms while [block] runs; prints where the app's own time went. */
    private fun profile(name: String, block: () -> Unit) {
        val main = Thread.currentThread()
        val hits = HashMap<String, Int>(); val self = HashMap<String, Int>()
        var n = 0
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = Thread {
            while (on.get()) {
                val st = main.stackTrace
                val mine = st.filter { "liteiptv" in it.className && "Test" !in it.className }
                if (mine.isNotEmpty()) {
                    n++
                    mine.map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }.toSet().forEach { hits[it] = (hits[it] ?: 0) + 1 }
                    // the deepest frame outside the app: what the app's code was waiting on
                    val leaf = st.first(); self["${leaf.className.substringAfterLast('.')}.${leaf.methodName}"] = (self["${leaf.className.substringAfterLast('.')}.${leaf.methodName}"] ?: 0) + 1
                }
                Thread.sleep(2)
            }
        }
        t.start(); block(); on.set(false); t.join()
        println("PROF $name: $n samples in app code")
        hits.entries.sortedByDescending { it.value }.take(18).forEach { println("PROF   ${it.value * 100 / maxOf(n, 1)}%  ${it.key}") }
        self.entries.sortedByDescending { it.value }.take(8).forEach { println("PROF   leaf ${it.value * 100 / maxOf(n, 1)}%  ${it.key}") }
    }

    @Test
    fun navigation() {
        val up = runCatching { java.net.URL("http://127.0.0.1:8766/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess
        assumeTrue("big mock not running", up)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fixtures.base = "http://127.0.0.1:8766/espn"
        val ctx: Context = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit()
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8766").put("user", "u").put("pass", "p").toString())
            .putInt("perf", (System.getProperty("tier") ?: "-1").toInt())
            .commit()
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        println("NAV device level ${Perf.name} (detected ${Perf.names[Perf.detected]}: ${Perf.summary}), heap limit ${Runtime.getRuntime().maxMemory() shr 20} MB")
        waitFor(300_000) { a.top is HomeScreen && a.sections["live"] != null }
        pump(1500)
        val v = a.window.decorView
        frame = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val home = a.top as HomeScreen
        home.focusNav(); pump(300)

        // across the tabs and back (each tab builds or shows its page)
        press("tabs →", KeyEvent.KEYCODE_DPAD_LEFT, 6); pump(1500)
        press("tabs ←", KeyEvent.KEYCODE_DPAD_RIGHT, 6); pump(800)
        // live: into the list and down fast, like holding the key
        home.show("live", focus = true); pump(1500)
        press("live list hold ↓", KeyEvent.KEYCODE_DPAD_DOWN, 40)
        press("live list hold ↑", KeyEvent.KEYCODE_DPAD_UP, 20)
        pump(1200)                                         // the preview behind starts
        profile("open full screen") {
            repeat(4) { press("live open full screen", KeyEvent.KEYCODE_DPAD_CENTER); pump(600); press("live back from player", KeyEvent.KEYCODE_BACK); pump(600) }
        }
        press("live open full screen", KeyEvent.KEYCODE_DPAD_CENTER); pump(800)
        press("player zap ↓", KeyEvent.KEYCODE_DPAD_DOWN, 5); pump(500)
        press("player controls", KeyEvent.KEYCODE_DPAD_CENTER); pump(300)
        press("player controls →", KeyEvent.KEYCODE_DPAD_LEFT, 4)
        press("player back", KeyEvent.KEYCODE_BACK, 2); pump(800)
        press("live categories", KeyEvent.KEYCODE_BACK); pump(300)
        // films: a big grid
        home.show("vod", focus = true); waitFor(60_000) { a.sections["vod"] != null }; pump(2500)
        press("films grid hold ↓", KeyEvent.KEYCODE_DPAD_DOWN, 25)
        press("films grid →", KeyEvent.KEYCODE_DPAD_LEFT, 10)
        press("films open", KeyEvent.KEYCODE_DPAD_CENTER); pump(1000)
        press("film page back", KeyEvent.KEYCODE_BACK); pump(600)
        // series
        home.show("series", focus = true); waitFor(60_000) { a.sections["series"] != null }; pump(2500)
        press("series grid hold ↓", KeyEvent.KEYCODE_DPAD_DOWN, 15)
        press("series open", KeyEvent.KEYCODE_DPAD_CENTER); pump(1500)
        press("series episodes ↓", KeyEvent.KEYCODE_DPAD_DOWN, 8)
        press("series back", KeyEvent.KEYCODE_BACK); pump(600)
        // home, «تابِع», settings
        home.show("home", focus = true); pump(1000)
        press("home rows", KeyEvent.KEYCODE_DPAD_LEFT, 6)
        home.show("follow", focus = true); waitFor(120_000) { Guide.loadedAt > 0 }; pump(1500)
        press("follow cards", KeyEvent.KEYCODE_DPAD_LEFT, 4)
        press("follow league", KeyEvent.KEYCODE_DPAD_CENTER); pump(400)
        press("follow matches ↓", KeyEvent.KEYCODE_DPAD_DOWN, 10)
        press("follow back", KeyEvent.KEYCODE_BACK); pump(400)
        home.show("account", focus = true); pump(500)
        press("settings sections ↓", KeyEvent.KEYCODE_DPAD_DOWN, 6)

        // the report: worst first, then by step
        val all = samples.map { it.work + it.draw }.sorted()
        fun pct(p: Double) = all[((all.size - 1) * p).toInt()]
        println("NAV presses ${samples.size}: median ${pct(0.5)} ms, 95% ${pct(0.95)} ms, worst ${all.last()} ms; over 16 ms: ${all.count { it > 16 }}, over 50 ms: ${all.count { it > 50 }}, over 100 ms: ${all.count { it > 100 }}")
        repeat(3) { System.gc(); Thread.sleep(200) }
        println("NAV memory in use at the end (after GC): ${Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20} MB")
        val work = samples.map { it.work }.sorted()
        println("NAV work only (the app's code, what a TV's CPU pays): median ${work[work.size / 2]} ms, 95% ${work[((work.size - 1) * 0.95).toInt()]} ms, worst ${work.last()} ms; over 50 ms: ${work.count { it > 50 }}")
        for ((step, ss) in samples.groupBy { it.step }) {
            val t = ss.map { it.work + it.draw }
            val w = ss.map { it.work }.sorted()
            println("NAV %-26s n=%2d  work median %3d worst %3d ms   (with software drawing: median %3d)".format(step, ss.size, w[w.size / 2], w.last(), t.sorted()[t.size / 2]))
        }
    }
}
