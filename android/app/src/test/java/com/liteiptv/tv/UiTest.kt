package com.liteiptv.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class UiTest {
    private val out = File(System.getProperty("shots") ?: "build/shots").apply { mkdirs() }
    private lateinit var a: MainActivity

    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(25)
        }
    }

    private fun waitFor(ms: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            pump(100); if (cond()) return
        }
        throw AssertionError("timed out waiting for $what")
    }

    private fun shot(name: String) {
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** What ViewRootImpl does on a device: keys the app does not use move the focus. */
    private fun key(code: Int, times: Int = 1) {
        repeat(times) {
            val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            val dir = when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
                else -> 0
            }
            if (!used && dir != 0) a.focused()?.focusSearch(dir)?.requestFocus(dir)
            pump(150)
        }
    }

    private fun texts(v: View, acc: MutableList<String> = ArrayList()): List<String> {
        if (v.visibility != View.VISIBLE) return acc
        if (v is TextView) acc.add(v.text.toString())
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), acc)
        return acc
    }

    private fun focusedText(): String {
        val f = a.window.decorView.findFocus() ?: a.root.findFocus()
        return f?.let { f.javaClass.simpleName + ": " + texts(it).joinToString(" | ") } ?: "(none; decor hasFocus=${a.window.decorView.hasFocus()} root=${a.root.hasFocus()})"
    }

    @Test
    fun walkThrough() {
        // a TV is driven by keys, never in touch mode; Robolectric starts in touch mode
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        PhoneLink.addressOverride = "127.0.0.1"
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        println("touch mode: " + a.window.decorView.isInTouchMode)
        pump(500)
        shot("01_login")
        val edits = ArrayList<EditText>()
        fun find(v: View) { if (v is EditText) edits.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i)) }
        find(a.window.decorView)
        edits[0].setText("http://127.0.0.1:8765/get.php?username=demo&password=demo&type=m3u")
        edits[1].requestFocus()
        pump(200)
        assertTrue("splits link: ${edits[1].text}", edits[0].text.toString().contains("get.php"))
        shot("01b_login_filled")
        fun btn(v: View, label: String): View? {
            if (v is TextView && v.text.toString() == label && v.isFocusable) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) btn(v.getChildAt(i), label)?.let { return it }
            return null
        }
        // sign in the way a phone does: through the QR code's address
        fun findQr(v: View): QrCard? {
            if (v is QrCard) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) findQr(v.getChildAt(i))?.let { return it }
            return null
        }
        val qr = findQr(a.window.decorView)!!
        val host = texts(qr).first { it.startsWith("http://") }
        val url = "$host/t/${qr.token}"
        println("qr url: $url")
        fun http(u: String, body: String? = null): Pair<Int, String> {
            val c = java.net.URL(u).openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 5000
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            return code to text
        }
        val page = http(url)
        assertTrue("page: ${page.first}", page.first == 200 && page.second.contains("أضف اشتراكك"))
        assertTrue("wrong token refused", http("$host/t/nottherighttoken").first == 404)
        val bad = http(url, "mode=xtream&server=x&user=&pass=")
        assertTrue("missing user rejected: $bad", bad.second.contains("\"ok\":false"))
        val enc = java.net.URLEncoder.encode("http://127.0.0.1:8765/get.php?username=demo&password=demo&type=m3u", "UTF-8")
        val good = http(url, "mode=xtream&server=$enc&user=&pass=")
        assertTrue("accepted: $good", good.second.contains("\"ok\":true"))
        pump(300)
        shot("01c_login_phone_checking")
        waitFor(20000, "home") { a.top is HomeScreen }
        val st = http("$url/status")
        println("phone status after sign-in: $st")
        assertTrue("phone told: $st", st.second.contains("\"ok\""))
        waitFor(20000, "channels") { a.sections["live"] != null }
        pump(1500)
        println("focus on home: " + focusedText())
        shot("02_live")
        run {
            val row = a.focused() as android.widget.LinearLayout
            val col = row.getChildAt(2) as android.widget.LinearLayout
            for (i in 0 until col.childCount) {
                val t = col.getChildAt(i) as? TextView ?: continue
                println("rowdbg $i '${t.text}' vis=${t.visibility} ${t.width}x${t.height} y=${t.top} color=${Integer.toHexString(t.currentTextColor)} colH=${col.height} rowH=${row.height}")
            }
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        pump(800)
        println("focus after 2 down: " + focusedText())
        shot("03_live_focus")
        key(KeyEvent.KEYCODE_MENU)
        pump(400)
        println("after fav focus: " + focusedText() + " / " + a.focused()?.javaClass?.simpleName)
        shot("04_fav_toast")
        // one OK: full screen
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        pump(1200)
        println("top after OK: " + a.top?.javaClass?.simpleName + " playing " + a.current?.name)
        assertTrue("one OK opens the channel full screen", a.top is PlayerScreen && a.current != null)
        shot("05_fullscreen")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        pump(800)
        println("zapped to: " + a.current?.name)
        shot("06_zap")
        // the player menu: copies of a merged channel, then the schedule and a catch-up
        key(KeyEvent.KEYCODE_DPAD_UP, 3); pump(600)
        println("menu channel: " + a.current?.name + " copies " + a.current?.variants?.size)
        key(KeyEvent.KEYCODE_MENU); pump(500)
        println("menu: " + texts((a.top as PlayerScreen).view).filter { it.isNotBlank() }.joinToString(" | "))
        shot("06b_menu")
        fun row(v: View, label: String): View? {
            if (v.isFocusable && v.isClickable && v is ViewGroup && texts(v).any { it == label }) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) row(v.getChildAt(i), label)?.let { return it }
            return null
        }
        val cur = a.current!!
        if (cur.variants.size > 1) {
            val r = row(a.window.decorView, "الجودة")!!
            println("copy row: ${r.javaClass.simpleName} parent ${(r.parent as View).javaClass.simpleName} clickable ${r.isClickable} hasL ${r.hasOnClickListeners()}")
            println("click -> " + r.performClick()); pump(400)
            println("after click: " + texts((a.top as PlayerScreen).view).filter { it.isNotBlank() }.joinToString(" | "))
            shot("06c_copies")
            val second = cur.variants[1]
            row(a.window.decorView, "نسخة " + Merge.variantLabel(second))!!.performClick(); pump(500)
            assertTrue("copy chosen", a.stream?.key == second.key && a.store.preferred(cur.key) == second.key)
            key(KeyEvent.KEYCODE_MENU); pump(500)
        }
        row(a.window.decorView, "جدول البرامج")!!.performClick()
        waitFor(10000, "schedule") { a.top is ScheduleScreen && texts(a.top!!.view).any { it == "شاهد" } }
        pump(600)
        println("schedule focus: " + focusedText())
        shot("06d_schedule")
        fun watchRow(v: View): View? {
            if (v.isClickable && v is ViewGroup && texts(v).contains("شاهد")) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) watchRow(v.getChildAt(i))?.let { return it }
            return null
        }
        watchRow(a.top!!.view)!!.performClick(); pump(800)
        println("catch-up url: " + a.current?.url)
        assertTrue("catch-up plays", a.top is PlayerScreen && a.current?.url?.contains("/timeshift/demo/demo/60/") == true)
        shot("06e_catchup")
        key(KeyEvent.KEYCODE_BACK); pump(400)
        key(KeyEvent.KEYCODE_BACK); pump(600)
        println("after schedule: " + a.top?.javaClass?.simpleName + " playing " + a.current?.name)
        // OK in full screen: the buttons (quality, audio, subtitles…); «القنوات» opens the carousel
        val before = a.current!!.key
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(500)
        println("controls: " + focusedText())
        shot("06e2_controls")
        assertTrue("buttons with quality and audio", texts(a.top!!.view).any { it.startsWith("الجودة") } && texts(a.top!!.view).contains("الصوت"))
        run {
            fun ctl(v: View, label: String): View? {
                if (v is TextView && v.isClickable && v.text.toString().startsWith(label)) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) ctl(v.getChildAt(i), label)?.let { return it }
                return null
            }
            ctl(a.top!!.view, "الصوت")!!.performClick(); pump(500)
            println("audio list: " + texts(a.top!!.view).filter { it.isNotBlank() }.takeLast(4).joinToString(" | "))
            shot("06e3_audio")
            key(KeyEvent.KEYCODE_BACK); pump(400)
            key(KeyEvent.KEYCODE_DPAD_CENTER); pump(500)
            ctl(a.top!!.view, "القنوات")!!.performClick(); pump(500)
        }
        shot("06f_carousel")
        key(KeyEvent.KEYCODE_DPAD_LEFT, 2); pump(800)
        shot("06g_carousel_moved")
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(600)
        println("carousel picked: " + a.current?.name)
        assertTrue("carousel changed channel", a.current!!.key != before && a.top is PlayerScreen)
        key(KeyEvent.KEYCODE_BACK)
        pump(800)
        println("back on: " + a.top?.javaClass?.simpleName + " focus " + focusedText())
        key(KeyEvent.KEYCODE_BACK)
        println("back from list -> " + focusedText())
        key(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        pump(800)
        println("category -> " + focusedText())
        shot("07_category")
        key(KeyEvent.KEYCODE_BACK)
        println("back from categories -> " + focusedText())
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        println("nav left -> " + focusedText())
        waitFor(20000, "movies") { a.sections["vod"] != null }
        pump(2500)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        pump(1000)
        println("movies focus: " + focusedText())
        shot("08_movies")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        pump(2500)
        println("detail: " + a.top?.javaClass?.simpleName + " focus " + focusedText())
        shot("09_movie_detail")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        pump(2500)
        shot("10_movie_player")
        key(KeyEvent.KEYCODE_DPAD_LEFT, 2)
        pump(300)
        shot("11_seek")
        key(KeyEvent.KEYCODE_BACK); pump(500)
        println("after player back: " + a.top?.javaClass?.simpleName)
        key(KeyEvent.KEYCODE_BACK); pump(500)
        println("after detail back: " + a.top?.javaClass?.simpleName + " " + focusedText())
        // series
        key(KeyEvent.KEYCODE_BACK, 2); pump(300)
        println("to nav: " + focusedText())
        key(KeyEvent.KEYCODE_DPAD_LEFT); pump(300)
        println("nav left: " + focusedText())
        waitFor(20000, "series") { a.sections["series"] != null }
        pump(2500)
        key(KeyEvent.KEYCODE_DPAD_DOWN); pump(800)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        pump(3000)
        println("series detail focus: " + focusedText())
        shot("12_series_detail")
        key(KeyEvent.KEYCODE_BACK); pump(500)
        println("after series back: " + focusedText())
        key(KeyEvent.KEYCODE_BACK, 2); pump(300)
        println("to nav 2: " + focusedText())
        key(KeyEvent.KEYCODE_DPAD_LEFT); pump(500)
        println("search: " + focusedText())
        a.currentFocus?.let { if (it is EditText) it.setText("رياضة") }
        pump(1500)
        shot("13_search")
        a.focused()?.focusSearch(View.FOCUS_UP)
        key(KeyEvent.KEYCODE_BACK); pump(300)
        println("from search: " + focusedText())
        key(KeyEvent.KEYCODE_DPAD_LEFT); pump(800)
        shot("14_after_search")
        (a.top as HomeScreen).show("account", focus = true)
        pump(800)
        shot("15_account")
        a.push(PhoneScreen(a)); pump(600)
        shot("16_phone_screen")
        key(KeyEvent.KEYCODE_BACK); pump(300)

        // «تابِع»: matches from the guide, a reminder, a search, the moment card
        (a.top as HomeScreen).show("follow", focus = true)
        waitFor(30000, "games") { texts(a.top!!.view).any { it.contains("×") } }
        pump(800)
        println("follow: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(16).joinToString(" | "))
        println("follow focus: " + focusedText())
        shot("17_follow")
        run {
            fun find(v: View, pred: (View) -> Boolean): View? {
                if (pred(v)) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
                return null
            }
            val rv = find(a.top!!.view) { it is androidx.recyclerview.widget.RecyclerView && it.isShown && (it as androidx.recyclerview.widget.RecyclerView).adapter?.itemCount ?: 0 > 3 } as androidx.recyclerview.widget.RecyclerView
            find(a.top!!.view) { it is EditText && it.isShown }?.requestFocus(); pump(100)   // scrolling in code recycles a focused row
            fun scrollUntil(pred: (View) -> Boolean): View? {
                for (i in 0 until (rv.adapter?.itemCount ?: 0)) {
                    find(rv, pred)?.let { return it }
                    rv.scrollToPosition(i); pump(60)
                }
                return find(rv, pred)
            }
            if (find(rv) { it is TextView && it.isShown && it.text.toString() == "نبّهني" } == null) {
                scrollUntil { it is TextView && it.isShown && it.isClickable && it.text.toString().startsWith("اعرض الكل") }?.performClick(); pump(600)
            }
            val r = scrollUntil { it is TextView && it.isShown && it.text.toString() == "نبّهني" }
            println("remind button found: ${r != null}; items ${rv.adapter?.itemCount}; rv ${rv.width}x${rv.height} shown=${rv.isShown}; " + texts(rv).filter { it.isNotBlank() }.take(30).joinToString(" | "))
            r?.requestFocus(); pump(200)
        }
        println("remind focus: " + focusedText())
        btn(a.window.decorView, "نبّهني")!!.performClick(); pump(300)
        println("after remind focus: " + focusedText())
        pump(400)
        println("after remind focus 2: " + focusedText() + " page " + (a.top as HomeScreen).page?.javaClass?.simpleName)
        assertTrue("reminder saved", a.store.reminders().size == 1)
        shot("17b_follow_reminded")
        run {
            val f = ArrayList<EditText>(); fun ff(v: View) { if (v is EditText && v.isShown) f.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) ff(v.getChildAt(i)) }
            ff(a.top!!.view)
            f[0].setText("العين"); f[0].onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        }
        pump(600)
        println("search: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(10).joinToString(" | "))
        assertTrue("search finds", texts(a.top!!.view).any { it.contains("العين") && it.contains("×") })
        shot("18_follow_search")
        val now = System.currentTimeMillis() / 1000
        val ch = a.sections["live"]!!.items.first { it.epg.isNotEmpty() }
        a.store.setReminders(a.store.reminders() + Store.Reminder(ch.key, now + 120, now + 3720, "الهلال × النصر", ch.title, false))
        waitFor(40000, "moment") { a.moment.open }
        pump(500)
        println("moment focus: " + focusedText())
        shot("19_moment")
        key(KeyEvent.KEYCODE_BACK); pump(500)
        assertTrue("moment dismissed", !a.moment.open)
    }
}
