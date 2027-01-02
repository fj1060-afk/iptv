package com.liteiptv.tv

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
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

/**
 * Hammering the remote on the big provider (127.0.0.1:8766): keys far faster than a person,
 * thousands of random keys over every screen, OK/Back over and over, zapping in the player.
 * Checks nothing throws, nothing freezes, screens do not pile up and memory does not creep.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class StressTest {
    private lateinit var a: MainActivity
    private val errors = ArrayList<String>()
    private var worst = 0L; private var worstWhere = ""
    private var keys = 0

    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { step { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }; Thread.sleep(10) }
    }
    private fun waitFor(ms: Long, cond: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end && !cond()) pump(100) }
    private fun used(): Long { repeat(4) { System.gc(); Thread.sleep(150) }; return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20 }
    private fun stackDepth(): Int = MainActivity::class.java.getDeclaredField("stack").apply { isAccessible = true }.get(a).let { (it as List<*>).size }

    /** Runs app code; anything it throws is written down (with where), and the run goes on. */
    private fun step(block: () -> Unit) {
        try { block() } catch (e: Throwable) {
            if (errors.size < 12) errors.add("${a.top?.javaClass?.simpleName}: ${Crash.trace(e).lines().take(8).joinToString(" | ")}")
            else if (errors.size == 12) errors.add("…")
        }
    }

    /** One key, the way the system delivers it: the app first, then the focus moves if it did not use it. */
    private fun key(code: Int, settle: Boolean = true) {
        keys++
        val t0 = System.nanoTime()
        step {
            val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            if (!used) {
                val dir = when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                    KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT; else -> 0
                }
                if (dir != 0) a.window.decorView.findFocus()?.focusSearch(dir)?.requestFocus()
            }
            if (settle) shadowOf(Looper.getMainLooper()).idle()
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        if (ms > worst) { worst = ms; worstWhere = "${a.top?.javaClass?.simpleName}/${(a.top as? HomeScreen)?.pageKeyNow ?: ""} ${KeyEvent.keyCodeToString(code)}" }
    }

    /** Signed out by a random OK on «سجّل خروج»? Back in, like a person would. */
    private fun keepSignedIn(acc: JSONObject) {
        if (a.top is LoginScreen || a.top is PhoneScreen) { step { a.connect(acc) }; waitFor(120_000) { a.top is HomeScreen } }
    }

    @Test
    fun hammer() {
        val up = runCatching { java.net.URL("http://127.0.0.1:8766/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess
        assumeTrue("big mock not running", up)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fixtures.base = "http://127.0.0.1:8766/espn"
        val acc = JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8766").put("user", "u").put("pass", "p")
        val ctx: Context = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit()
            .putString("account", acc.toString()).putInt("perf", (System.getProperty("tier") ?: "-1").toInt()).commit()
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        waitFor(300_000) { a.top is HomeScreen && a.sections["live"] != null }
        pump(1500)
        val home = a.top as HomeScreen
        val mem0 = used()
        println("STRESS level ${Perf.name}, memory at start $mem0 MB")

        // 1. far faster than a person: 200 keys with no pause at all between them, on each list
        for (page in listOf("live", "vod", "series")) {
            home.show(page, focus = true); waitFor(60_000) { page == "live" || a.sections[page] != null }; pump(1500)
            fun where(): String { val f = a.window.decorView.findFocus(); return "${f?.javaClass?.simpleName}${(f as? android.widget.TextView)?.text?.let { " «$it»" } ?: ""}${if (generateSequence(f?.parent) { it.parent }.any { it is androidx.recyclerview.widget.RecyclerView }) " [list]" else ""}" }
            val trail = ArrayList<String>(); trail.add("start " + where())
            var caught: String? = null
            val spy = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { old, new ->
                val wasIn = generateSequence(old?.parent) { it.parent }.any { it is androidx.recyclerview.widget.RecyclerView }
                val isIn = generateSequence(new?.parent) { it.parent }.any { it is androidx.recyclerview.widget.RecyclerView }
                if (caught == null && !isIn && new != null) caught = "from ${old?.javaClass?.simpleName ?: "nothing"} (was in list $wasIn) " + "to ${new?.javaClass?.simpleName} ${(new as? android.widget.TextView)?.text ?: ""}: " +
                    Thread.currentThread().stackTrace.drop(2).take(120).filter { ("liteiptv" in it.className && "Test" !in it.className) || ("recyclerview" in it.className) || "removeView" in it.methodName || "clearFocus" in it.methodName || "Detach" in it.methodName || "unFocus" in it.methodName }
                        .take(20).joinToString(" | ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            }
            a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(spy)
            repeat(150) { i -> key(KeyEvent.KEYCODE_DPAD_DOWN, settle = false); if (i < 6 || i % 25 == 0) trail.add("$i " + where()) }
            println("STRESS trail $page: ${trail.joinToString(" → ")}")
            shadowOf(Looper.getMainLooper()).idle()
            a.window.decorView.viewTreeObserver.removeOnGlobalFocusChangeListener(spy)
            println("STRESS focus left the $page list: ${caught ?: "never"}")
            val afterDown = a.window.decorView.findFocus()
            println("STRESS after 150 fast ↓ on $page: in the list ${generateSequence(afterDown?.parent) { it.parent }.any { it is androidx.recyclerview.widget.RecyclerView }} (${afterDown?.javaClass?.simpleName} ${(afterDown as? android.widget.TextView)?.text ?: ""})")
            repeat(50) { key(KeyEvent.KEYCODE_DPAD_LEFT, settle = false) }
            pump(800)
            val f = a.window.decorView.findFocus()
            val inList = generateSequence(f?.parent) { it.parent }.any { it is androidx.recyclerview.widget.RecyclerView }
            println("STRESS burst on $page: focus ${f?.javaClass?.simpleName} «${(f as? android.widget.TextView)?.text ?: (f as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).mapNotNull { (g.getChildAt(it) as? android.widget.TextView)?.text }.joinToString(" | ") }}», in the list $inList, screens ${stackDepth()}")
            assertTrue("fast keys keep the focus in the $page list", inList)
        }

        // 2. zapping: 60 channels down in the player as fast as the keys come, then where are we
        home.show("live", focus = true); pump(1000)
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(600)
        val first = a.current?.key
        val plays0 = a.plays
        repeat(60) { key(KeyEvent.KEYCODE_DPAD_DOWN, settle = false) }
        pump(1500)
        val opened = a.plays - plays0
        println("STRESS zap: top ${a.top?.javaClass?.simpleName}, playing ${a.current?.name}, changed ${a.current?.key != first}, streams opened for 60 keys: $opened, screens ${stackDepth()}")
        assertTrue("zapping goes on even when channels fail (no dialog in the way)", a.top is PlayerScreen && a.current?.key != first)
        assertTrue("flipping fast opens few streams ($opened)", opened <= 3)
        key(KeyEvent.KEYCODE_BACK); pump(500)

        // 3. open and close, over and over: a film, the player, the menu
        home.show("vod", focus = true); pump(1500)
        repeat(60) { key(KeyEvent.KEYCODE_DPAD_CENTER); key(KeyEvent.KEYCODE_BACK) }
        pump(800)
        val afterFilms = stackDepth()
        home.show("live", focus = true); pump(800)
        repeat(40) { key(KeyEvent.KEYCODE_DPAD_CENTER); key(KeyEvent.KEYCODE_MENU); key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_BACK) }
        pump(1000)
        println("STRESS open/close: screens after films $afterFilms, after player+menu ${stackDepth()}, top ${a.top?.javaClass?.simpleName}")

        // 4. thousands of random keys over everything (seeded: the same run every time)
        val rnd = java.util.Random(20261230)
        val pool = intArrayOf(
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_5,
        )
        val tabs = listOf("home", "live", "vod", "series", "follow", "search", "account")
        var maxDepth = 0
        val memSeen = ArrayList<Long>()
        for (round in 0 until 6) {
            for (i in 0 until 500) {
                key(pool[rnd.nextInt(pool.size)], settle = rnd.nextInt(4) == 0)    // most keys arrive before the last one settled
                if (i % 50 == 0) { pump(120); keepSignedIn(acc); (a.top as? HomeScreen)?.let { if (rnd.nextInt(3) == 0) step { it.show(tabs[rnd.nextInt(tabs.size)], focus = true) } } }
                maxDepth = maxOf(maxDepth, stackDepth())
            }
            pump(1500); keepSignedIn(acc)
            // back to the start between rounds, so memory is compared like for like
            repeat(8) { if (a.top !is HomeScreen) key(KeyEvent.KEYCODE_BACK) }
            (a.top as? HomeScreen)?.let { step { it.show("live", focus = true) } }
            pump(800); step { a.releaseHidden() }
            memSeen.add(used())
        }
        println("STRESS random: ${6 * 500} keys, most screens open at once $maxDepth, memory after each round ${memSeen.joinToString(" ")} MB")

        println("STRESS total keys $keys, slowest key $worst ms ($worstWhere), problems ${errors.size}")
        errors.forEach { println("STRESS problem: $it") }
        val logged = Crash.history(a).filter { it.contains("· خطأ ·") || it.contains("إغلاق مفاجئ") }
        logged.take(5).forEach { println("STRESS logged: ${it.take(400).replace("\n", " | ")}") }
        assertTrue("nothing thrown", errors.isEmpty())
        assertTrue("no caught errors logged", logged.isEmpty())
        assertTrue("screens do not pile up", maxDepth <= 6)
        assertTrue("memory does not creep (rounds: $memSeen)", memSeen.last() - memSeen.first() < 25)
    }
}
