package com.liteiptv.tv

import android.content.Context
import android.os.Looper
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
 * What the app itself keeps in memory (Java heap, after a full collection), part by part, on the
 * big provider (127.0.0.1:8766: 40k channels, 80k films, 15k series). The test machinery's own
 * share is measured first and taken off.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class MemTest {
    private lateinit var a: MainActivity

    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(20) }
    }
    private fun waitFor(ms: Long, cond: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end && !cond()) pump(100) }
    private fun used(): Long {
        repeat(4) { System.gc(); System.runFinalization(); Thread.sleep(150) }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }
    private fun mb(b: Long) = String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)

    @Test
    fun memory() {
        Fixtures.base = "http://127.0.0.1:8766/espn"
        val up = runCatching { java.net.URL("http://127.0.0.1:8766/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess
        assumeTrue("big mock not running", up)
        val ctx: Context = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit()
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8766").put("user", "u").put("pass", "p").toString())
            .putInt("perf", (System.getProperty("tier") ?: "-1").toInt())
            .commit()
        // the first run downloads the library; then a clean start from the device, as people use it
        var c = Robolectric.buildActivity(MainActivity::class.java).setup()
        a = c.get(); waitFor(300_000) { a.top is HomeScreen && a.sections["live"] != null }; pump(1000)
        c.pause().stop().destroy(); pump(300)
        a.sections.clear()
        val k = MainActivity::class.java.declaredClasses.firstOrNull { it.simpleName == "Kept" }
        k?.getDeclaredField("INSTANCE")?.let { f -> f.isAccessible = true; val o = f.get(null)
            k.getDeclaredField("source").apply { isAccessible = true }.set(o, null)
            k.getDeclaredField("sections").apply { isAccessible = true }.set(o, emptyMap<String, Section>()) }
        Images.trim()
        val base = used()

        c = Robolectric.buildActivity(MainActivity::class.java).setup()
        a = c.get(); waitFor(120_000) { a.top is HomeScreen && a.sections["live"] != null }; pump(1500)
        val home = a.top as HomeScreen
        val tLive = used() - base
        val nLive = a.sections["live"]!!.items.size
        println("MEM level ${Perf.name}")
        println("MEM the app with the channels (home page): ${mb(tLive)}  — $nLive channels")
        home.show("live", focus = true); pump(1500)
        val tLivePage = used() - base
        println("MEM + the «مباشر» page: ${mb(tLivePage - tLive)}")
        home.show("vod", focus = true); waitFor(60_000) { a.sections["vod"] != null }; pump(2500)
        val tVod = used() - base
        val nVod = a.sections["vod"]!!.items.size
        println("MEM + films: ${mb(tVod - tLivePage)}  — $nVod films, ${(tVod - tLivePage) / maxOf(nVod, 1)} bytes each")
        home.show("series", focus = true); waitFor(60_000) { a.sections["series"] != null }; pump(2500)
        val tSer = used() - base
        val nSer = a.sections["series"]!!.items.size
        println("MEM + series: ${mb(tSer - tVod)}  — $nSer series (on a light device the films were let go: ${!a.sections.containsKey("vod")})")
        println("MEM pictures in memory now: ${mb(Images.cachedBytes().toLong())} of ${Perf.imageCacheMb} MB allowed")
        println("MEM total, everything open: ${mb(tSer)}")
        val vodList = java.lang.ref.WeakReference(a.sections["vod"])
        val pagesField = HomeScreen::class.java.getDeclaredField("pages").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val vodPage = java.lang.ref.WeakReference((pagesField.get(home) as Map<String, Any>)["vod"])
        val vodItem = java.lang.ref.WeakReference(a.sections["vod"]?.items?.get(100))
        home.show("live", focus = true); pump(500)
        a.releaseHidden(); pump(300)
        used()
        println("MEM freed? films list ${vodList.get() == null}, films page ${vodPage.get() == null}, one film ${vodItem.get() == null}")
        println("MEM after leaving the app (films, series and pictures let go): ${mb(used() - base)}; lists still in memory ${a.sections.keys}, pictures ${mb(Images.cachedBytes().toLong())}")
    }
}
