package com.liteiptv.tv

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * A big provider (40k channels, 80k films, 15k series, on 127.0.0.1:8766): how long the main
 * thread is blocked at each step, and how much memory the lists take. Skipped without that server.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class BigTest {
    private lateinit var a: MainActivity
    private var worst = 0L
    private var blocked = 0L

    /** Runs the main looper; any single turn that takes long is the UI being frozen. */
    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            val t = System.nanoTime()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
            val d = (System.nanoTime() - t) / 1_000_000
            if (d > worst) worst = d
            if (d > 100) blocked += d
            Thread.sleep(4)
        }
    }

    private fun waitFor(ms: Long, cond: () -> Boolean): Long {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            pump(50); if (cond()) return System.currentTimeMillis() - t0
        }
        return -1
    }

    private fun report(step: String) {
        System.gc(); Thread.sleep(200); System.gc()
        val rt = Runtime.getRuntime()
        println("BIG $step: worst main-thread block ${worst} ms, blocked >100ms total ${blocked} ms, heap used ${(rt.totalMemory() - rt.freeMemory()) shr 20} MB")
        worst = 0; blocked = 0
    }

    @Test
    fun bigProvider() {
        val up = runCatching { java.net.URL("http://127.0.0.1:8766/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess
        assumeTrue("big mock not running", up)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val ctx: Context = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit()
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8766").put("user", "u").put("pass", "p").toString())
            .commit()
        System.gc()
        val base = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20
        println("BIG heap before app: $base MB")
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val t = waitFor(120_000) { a.sections["live"] != null && a.top is HomeScreen }
        println("BIG live ready after $t ms, ${a.sections["live"]?.items?.size} rows")
        pump(1500)
        report("live list")
        // scroll the channels like holding the down key
        repeat(60) { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN)); a.focused()?.focusSearch(View.FOCUS_DOWN)?.requestFocus(); pump(30) }
        pump(1000)
        report("60 channels down")
        for (k in listOf("vod", "series", "live", "vod", "live")) {
            (a.top as HomeScreen).show(k, focus = true)
            val tt = waitFor(120_000) { k == "live" || a.sections[k] != null }
            pump(1500)
            report("page $k (ready after $tt ms)")
        }
        (a.top as HomeScreen).show("follow", focus = true)
        val tf = waitFor(600_000) { Guide.loadedAt > 0 }
        pump(2000)
        report("«تابِع» (guide after $tf ms)")
        // a second start: the lists come from the device, not the network
        a.finish(); pump(500)
        val t0 = System.currentTimeMillis()
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val t2 = waitFor(120_000) { a.sections["live"] != null && a.top is HomeScreen }
        pump(1000)
        println("BIG second start: live ready after $t2 ms (from the saved lists)")
        (a.top as HomeScreen).show("vod", focus = true)
        val t3 = waitFor(120_000) { a.sections["vod"] != null }
        println("BIG second start: films ready after $t3 ms")
        report("second start")
    }
}
