package com.liteiptv.tv

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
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

    private fun texts(v: View, acc: MutableList<String> = ArrayList()): List<String> {
        if (v.visibility != View.VISIBLE) return acc
        if (v is android.widget.TextView) acc.add(v.text.toString())
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), acc)
        return acc
    }

    private fun shot(name: String) {
        val v = a.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        java.io.File("build/shots").apply { mkdirs() }.let { java.io.File(it, "$name.png") }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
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
        Fixtures.base = "http://127.0.0.1:8766/espn"
        val ctx: Context = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit()
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8766").put("user", "u").put("pass", "p").toString())
            .commit()
        System.gc()
        val base = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20
        println("BIG heap before app: $base MB")
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        // the first time: the whole library behind «نجهّز مكتبتك», with its percentage
        waitFor(30_000) { a.top is SyncScreen }
        val seen = ArrayList<String>()
        val ts = System.currentTimeMillis()
        while (a.top is SyncScreen && System.currentTimeMillis() - ts < 300_000) {
            pump(500)
            val pc = texts(a.top!!.view).firstOrNull { it.endsWith("%") } ?: ""
            if (seen.lastOrNull() != pc) seen.add(pc)
            if (System.currentTimeMillis() - ts in 1500..2100) shot("big_sync")
        }
        println("BIG sync took ${System.currentTimeMillis() - ts} ms; percent seen: ${seen.joinToString(" ")}")
        report("first-time library")
        val t = waitFor(120_000) { a.sections["live"] != null && a.top is HomeScreen }
        assertTrue("channels in memory, films and series on the device",
            a.sections.containsKey("live") && a.filesDir.listFiles()!!.count { it.name.startsWith("catalog-") } == 3)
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
        run { repeat(3) { System.gc(); Thread.sleep(200) }; println("BIG kept before refresh (after GC): ${Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20} MB") }
        report("second start")
        // the lists grow old: refreshed behind the app, the screen never waits
        a.filesDir.listFiles()!!.filter { it.name.startsWith("catalog-") }.forEach { it.setLastModified(System.currentTimeMillis() - 13 * 3600_000L) }
        (a.top as HomeScreen).show("live", focus = true); pump(500)
        worst = 0; blocked = 0
        println("BIG ages before: " + listOf("live", "vod", "series").map { k -> k to (Catalog.age(a, a.acctKey(), k)?.div(3600_000)) })
        a.startRefresh()
        pump(3000)
        println("BIG ages 3s after start: " + listOf("live", "vod", "series").map { k -> k to (Catalog.age(a, a.acctKey(), k)?.div(3600_000)) })
        val tr = waitFor(300_000) { (a.listGen["series"] ?: 0) >= 1 }
        report("refresh behind the app (done after $tr ms, gens ${a.listGen})")
        Crash.history(a).take(4).forEach { println("BIG log: " + it.take(500).replace("\n", " | ")) }
        assertTrue("refreshed", a.listGen["live"] == 1 && a.listGen["vod"] == 1)
        fun kept(): Long { repeat(3) { System.gc(); Thread.sleep(200) }; return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20 }
        println("BIG kept after refresh (after GC): ${kept()} MB")
        (a.top as HomeScreen).show("vod", focus = true); pump(1500)
        report("films page rebuilt on the new list")
        (a.top as HomeScreen).show("series", focus = true); pump(1000); (a.top as HomeScreen).show("live", focus = true); pump(1000)
        println("BIG kept once every page is on the new lists (after GC): ${kept()} MB")
        // leaving the app gives memory back; the films come back from the device when opened
        (a.top as HomeScreen).show("live", focus = true); pump(300)
        a.releaseHidden()
        println("BIG after leaving the app (after GC): ${kept()} MB; lists in memory ${a.sections.keys}")
        assertTrue("films and series freed", !a.sections.containsKey("vod") && !a.sections.containsKey("series"))
        // the screen is destroyed while the process lives (Back, or Android): nothing loads again
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        a = c.get(); waitFor(60_000) { a.sections["live"] != null && a.top is HomeScreen }; pump(300)
        c.pause().stop().destroy()
        val t5 = System.currentTimeMillis()
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        println("BIG back after the screen was destroyed: home ${a.top?.javaClass?.simpleName}, channels in memory ${a.sections["live"] != null} after ${System.currentTimeMillis() - t5} ms")
        assertTrue("reopened on what was in memory", a.top is HomeScreen && a.sections["live"] != null)
    }
}
