package com.liteiptv.tv

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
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

/** What went wrong on a real box (1 January 2027), on the small provider (mock_provider.py 8765 small). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class JumpTest {
    private lateinit var a: MainActivity
    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20)); Thread.sleep(15) }
    }
    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 40_000
        while (!cond() && System.currentTimeMillis() < end) pump(60)
        assertTrue(what, cond())
    }
    private fun key(code: Int, wait: Long = 30) {
        val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        val dir = when (code) { KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT; else -> 0 }
        if (!used && dir != 0) a.focused()?.focusSearch(dir)?.requestFocus()
        pump(wait)
    }
    private fun views(v: View = a.window.decorView): Sequence<View> = sequence { yield(v); if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i))) }
    private fun texts() = views().filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
    private val home get() = a.top as HomeScreen

    private fun start(tier: Int = Perf.MEDIUM) {
        assumeTrue("mock not running", runCatching { java.net.URL("http://127.0.0.1:8765/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fixtures.base = "http://127.0.0.1:8765/espn"
        Guide.clear(); Guide.dropTimes()
        (RuntimeEnvironment.getApplication() as Context).getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit().putInt("perf", tier)
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8765").put("user", "demo").put("pass", "demo").toString()).commit()
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        waitFor("home") { a.top is HomeScreen && a.sections["live"] != null }
        pump(600)
    }

    @Test fun changingCategoryNeverLeavesThePage() {
        start()
        for (page in listOf("vod", "series")) {
            home.show(page, focus = true); waitFor(page) { a.sections[page] != null }; pump(700)
            for (gap in listOf(0L, 60L, 150L, 210L, 230L, 400L)) {
                key(KeyEvent.KEYCODE_BACK, 60)                         // from the cards to the categories
                repeat(2) { key(KeyEvent.KEYCODE_DPAD_LEFT, gap) }
                key(KeyEvent.KEYCODE_DPAD_DOWN, 20); key(KeyEvent.KEYCODE_DPAD_DOWN, 500)
                assertEquals("$page after $gap ms", page, home.pageKeyNow)
                assertTrue("$page, $gap ms: the focus is on a card", !home.inNav() && (a.focused() as? ViewGroup)?.parent is TvList)
                key(KeyEvent.KEYCODE_BACK, 60); repeat(4) { key(KeyEvent.KEYCODE_DPAD_RIGHT, 10) }; key(KeyEvent.KEYCODE_DPAD_DOWN, 300)
                assertEquals("$page back, $gap ms", page, home.pageKeyNow)
            }
        }
    }

    @Test fun upFromAPageGoesToItsOwnTab() {
        start()
        for (page in listOf("vod", "series", "follow", "search", "account", "live")) {
            home.show(page, focus = true); pump(900)
            repeat(12) { if (!home.inNav()) key(KeyEvent.KEYCODE_DPAD_UP, 60) }
            pump(400)
            assertEquals(page, home.pageKeyNow)
            if (home.inNav()) assertTrue("$page: its own tab has the focus", a.focused()!!.isActivated)
        }
        // and along the tabs they still open as before
        home.show("vod", focus = false); home.focusNav(); pump(200)
        key(KeyEvent.KEYCODE_DPAD_LEFT, 500); assertEquals("series", home.pageKeyNow)
        key(KeyEvent.KEYCODE_DPAD_RIGHT, 500); assertEquals("vod", home.pageKeyNow)
    }

    @Test fun everySettingIsInSight() {
        start()
        home.show("account", focus = true); pump(500)
        repeat(7) { key(KeyEvent.KEYCODE_DPAD_DOWN, 200) }
        val f = a.focused()!!
        val t = views(f).filterIsInstance<TextView>().first { it.text.toString() == "سجل المشاكل" }
        val r = android.graphics.Rect(); assertTrue(t.getGlobalVisibleRect(r)); assertEquals("its whole name shows", t.height, r.height())
    }

    @Test fun matchesAtTheirRealTimes() {
        start()
        home.show("follow", focus = true)
        waitFor("the table") { Guide.table != null && !Guide.sportsRunning }; pump(800)
        val g = Guide.today
        println("JUMP matches: ${g.map { "${it.title} ${it.fx?.state} x${it.rows.size}" }}")
        assertEquals("six in the table, one only in the guide, no repeats", 7, g.size)
        assertEquals(1, g.count { it.on() })
        key(KeyEvent.KEYCODE_DPAD_CENTER, 700)
        println("JUMP league page: ${texts().drop(9).take(14)}")
        assertTrue("the score", texts().any { "2 - 1" in it }); assertTrue("the minute", texts().any { "67'" in it })
        val at = a.focused(); pump(1000); Guide.refresh(a.sections["live"]!!.items) {}; pump(500)
        assertTrue("new scores do not move the focus", at != null && !home.inNav())
    }

    @Test fun aListArrivingLeavesTheTabsAlone() {
        start()
        for (page in listOf("live", "vod", "series")) {
            home.show("home", focus = false); home.focusNav(); pump(100)
            a.sections.remove(page); home.dropPage(page); pump(50)
            repeat(listOf("live", "vod", "series").indexOf(page) + 1) { key(KeyEvent.KEYCODE_DPAD_LEFT, if (it == listOf("live", "vod", "series").indexOf(page)) 260 else 20) }
            assertEquals(page, home.pageKeyNow); waitFor(page) { a.sections[page] != null }; pump(900)
            assertTrue("$page: the focus is still on its tab", home.inNav())
            key(KeyEvent.KEYCODE_DPAD_DOWN, 300); assertTrue("$page: and down goes in", !home.inNav())
        }
    }

    @Test fun settingsColumns() {
        start()
        home.show("account", focus = true); pump(500)
        fun line() = views(a.focused()!!).filterIsInstance<TextView>().first().text.toString()
        val names = listOf("المظهر", "الرئيسية", "التشغيل", "الصوت", "الترجمة", "الاتصال", "الحساب", "سجل المشاكل")
        for ((i, n) in names.withIndex()) {
            if (i > 0) key(KeyEvent.KEYCODE_DPAD_DOWN, 20)                    // straight in, before its rows were drawn
            assertEquals(n, line())
            key(KeyEvent.KEYCODE_DPAD_LEFT, 30); val first = line()
            if (i < 7) assertTrue("$n: into its rows", first != n) else if (first == n) continue
            repeat(8) { key(KeyEvent.KEYCODE_DPAD_DOWN, 10) }
            assertTrue("$n: down stays in its rows, not ${line()}", line() !in names)
            key(KeyEvent.KEYCODE_DPAD_RIGHT, 30); assertEquals("back to its own section", n, line())
            key(KeyEvent.KEYCODE_DPAD_LEFT, 30); assertEquals("the first row", first, line())
            key(KeyEvent.KEYCODE_DPAD_RIGHT, 200)
        }
    }

    @Test fun sidewaysStaysInThePage() {
        start()
        for (page in listOf("search", "vod", "follow", "account", "live", "home")) for (k in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            home.show(page, focus = true); pump(900)
            if (home.inNav()) key(KeyEvent.KEYCODE_DPAD_DOWN, 300)
            if (home.inNav()) continue                                // nothing to stand on yet
            repeat(9) { key(k, 40); assertTrue("$page: a sideways key does not reach the tabs", !home.inNav()); assertEquals(page, home.pageKeyNow) }
        }
    }

    @Test fun previewIsNotWatching() {
        start()
        home.show("live", focus = true); pump(4000)
        assertTrue("the preview started", a.plays > 0)
        assertTrue("and is not in what you watched: ${a.store.recent}", a.store.recent.isEmpty())
        key(KeyEvent.KEYCODE_DPAD_CENTER, 500)
        assertTrue(a.top is PlayerScreen); assertEquals(1, a.store.recent.size)
    }

    @Test fun backTakesOneStep() {
        start()
        home.show("live", focus = true); pump(600)
        key(KeyEvent.KEYCODE_DPAD_CENTER, 400); val p = a.top as PlayerScreen
        key(KeyEvent.KEYCODE_DPAD_CENTER, 300)                     // the buttons
        views(p.view).filterIsInstance<TextView>().first { it.text.toString() == "القنوات" }.performClick(); pump(300)
        key(KeyEvent.KEYCODE_BACK, 300); assertTrue("the carousel closed, the channel stays", a.top === p)
        key(KeyEvent.KEYCODE_MENU, 300); key(KeyEvent.KEYCODE_BACK, 300); assertTrue("the menu closed, the channel stays", a.top === p)
        key(KeyEvent.KEYCODE_BACK, 300); assertTrue("then back to the list", a.top is HomeScreen)
        // a film that does not play: Back leaves the message and the black screen together
        home.show("vod", focus = true); waitFor("films") { a.sections["vod"] != null }; pump(600)
        key(KeyEvent.KEYCODE_DPAD_CENTER, 800); assertTrue(a.top is DetailScreen)
        key(KeyEvent.KEYCODE_DPAD_CENTER, 300); waitFor("the message") { a.top is DialogScreen }
        key(KeyEvent.KEYCODE_BACK, 300); assertTrue("${a.top?.javaClass?.simpleName}", a.top is DetailScreen)
        key(KeyEvent.KEYCODE_BACK, 300); assertTrue(a.top is HomeScreen)
    }

    @Test fun listsGoOnceLeft() {
        start()
        home.show("vod", focus = true); waitFor("films") { a.sections["vod"] != null }; pump(300)
        home.show("series", focus = true); waitFor("series") { a.sections["series"] != null }; pump(300)
        home.show("home", focus = true); pump(300)
        assertTrue("one big list at a time", !a.sections.containsKey("vod"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(130)); pump(200)
        assertTrue("none, two minutes later", !a.sections.containsKey("series"))
        home.show("series", focus = true); waitFor("series again") { a.sections["series"] != null }
    }

    @Test fun anotherSubscriptionWhileLoading() {
        start()
        a.sections.clear()
        var first = false; var second = false
        a.section("vod") { _, _ -> first = true }
        a.source = a.makeSource(a.store.account!!)                // switched while it loads
        a.section("vod") { s, _ -> second = s != null }
        waitFor("the new one's films come") { second }
    }
}
