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
        throw AssertionError("timed out waiting for $what; top=${a.top?.javaClass?.simpleName}; problem=${Crash.pending(a)?.take(1500)}")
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
        Fixtures.base = "http://127.0.0.1:8765/espn"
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
                val sealed = TestSeal.seal(qr.key!!, body)
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "text/plain")
                c.outputStream.use { it.write(sealed.toByteArray()) }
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
        waitFor(20000, "library") { a.top is SyncScreen || a.top is HomeScreen }
        pump(150)
        if (a.top is SyncScreen) shot("01d_sync")
        waitFor(30000, "home") { a.top is HomeScreen }
        val st = http("$url/status")
        println("phone status after sign-in: $st")
        assertTrue("phone told: $st", st.second.contains("\"ok\""))
        waitFor(20000, "channels") { a.sections["live"] != null }
        pump(1500)
        println("home page focus: " + focusedText())
        shot("02a_home")
        (a.top as HomeScreen).show("live", focus = true)
        pump(1500)
        println("focus on live: " + focusedText())
        shot("02_live")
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
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(600)          // the category button opens the categories
        println("categories -> " + focusedText())
        shot("07_category")
        key(KeyEvent.KEYCODE_BACK); pump(300)
        (a.top as HomeScreen).show("vod", focus = true)
        waitFor(20000, "movies") { a.sections["vod"] != null }
        pump(2500)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        pump(1000)
        println("movies focus: " + focusedText())
        run {
            // the posters must show their pictures (a change to the image queue once left them all empty)
            var shown = 0
            fun walk(v: View) { if (v is android.widget.ImageView && v.isShown && v.drawable != null && v.width > 100) shown++; if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
            waitFor(10000, "posters") { shown = 0; walk(a.top!!.view); shown >= 3 }
            println("posters with a picture: $shown")
        }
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
        assertTrue("back on the film's page", a.top is DetailScreen)
        key(KeyEvent.KEYCODE_BACK); pump(500)
        println("after detail back: " + a.top?.javaClass?.simpleName + " " + focusedText())
        // series
        (a.top as HomeScreen).show("series", focus = true)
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
        (a.top as HomeScreen).show("search", focus = true); pump(600)
        // typed with the on-screen keys, the way the remote does it
        for (ch in listOf("ر", "ي", "ا", "ض", "ة")) { btn(a.window.decorView, ch)!!.performClick(); pump(60) }
        pump(1500)
        println("search results: " + texts(a.top!!.view).filter { it.isNotBlank() }.drop(9).take(8).joinToString(" | "))
        assertTrue("the on-screen keys search", texts(a.top!!.view).any { it.contains("رياضة") && it != "رياضة" } || texts(a.top!!.view).any { it.startsWith("نتائج البحث") })
        shot("13_search")
        repeat(5) { btn(a.window.decorView, "حذف")!!.performClick() }
        for (ch in listOf("ق", "ق", "ق", "ظ")) btn(a.window.decorView, ch)!!.performClick()
        pump(1200)
        assertTrue("no results says so", texts(a.top!!.view).any { it == "لم نجد نتائج" })
        shot("13b_search_none")
        a.focused()?.focusSearch(View.FOCUS_UP)
        key(KeyEvent.KEYCODE_BACK); pump(300)
        println("from search: " + focusedText())
        key(KeyEvent.KEYCODE_DPAD_LEFT); pump(800)
        shot("14_after_search")
        (a.top as HomeScreen).show("home", focus = true)
        pump(1500)
        // today: the prayer times, then the day's big matches once the sports schedules are in
        assertTrue("prayer times on the home page", texts(a.top!!.view).any { it.startsWith("مواقيت الصلاة") })
        waitFor(30000, "big matches") { texts(a.top!!.view).any { it == "أهم مباريات اليوم" } }
        pump(1200)
        println("home with rows: " + focusedText())
        println("home texts: " + texts(a.top!!.view).filter { it.isNotBlank() }.drop(9).take(24).joinToString(" | "))
        shot("14b_home_rows")
        // the competitions followed: Saudi only leaves the Saudi matches
        a.store.followPicks = setOf("sa"); (a.top as HomeScreen).show("live", focus = false); (a.top as HomeScreen).show("home", focus = true); pump(800)
        assertTrue("still Saudi matches with Saudi only", texts(a.top!!.view).any { it == "أهم مباريات اليوم" })
        a.store.followPicks = Today.defaultPicks
        // the city of the prayer times: chosen in the settings, the home card follows
        run {
            fun row(v: View, first: String): View? {
                if (v.isFocusable && v.isClickable && v is ViewGroup && texts(v).firstOrNull() == first) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) row(v.getChildAt(i), first)?.let { return it }
                return null
            }
            fun side(v: View, name: String): View? {
                if (v is android.widget.LinearLayout && v.isFocusable && texts(v) == listOf(name)) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) side(v.getChildAt(i), name)?.let { return it }
                return null
            }
            val home = a.top as HomeScreen
            assertTrue("before a choice the card says how to choose", texts(home.view).any { it.startsWith("اختر مدينتك") })
            home.show("account", focus = true); pump(400)
            side(a.top!!.view, "الرئيسية")!!.requestFocus(); pump(400)
            row(a.top!!.view, "مدينة مواقيت الصلاة")!!.performClick(); pump(500)
            assertTrue("the city list opens", a.top is PickerScreen)
            shot("26a_city_picker")
            row(a.top!!.view, "جدة")!!.performClick(); pump(500)
            assertTrue("Jeddah chosen", a.store.prayerCity == "jeddah" && a.top is HomeScreen)
            assertTrue("the settings row shows it", texts(a.top!!.view).any { it == "جدة" })
            home.show("home", focus = true); pump(800)
            val jed = Today.city("jeddah")
            val asr = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone(jed.zone) }
                .format(java.util.Date(Today.prayers(jed)[3].at * 1000))
            println("home card after Jeddah: " + texts(home.view).filter { it.contains("مواقيت") || it.contains(":") }.take(8))
            assertTrue("the home card is Jeddah's", texts(home.view).any { it == "مواقيت الصلاة  ·  جدة" } && texts(home.view).any { it == asr })
            assertTrue("no hint once chosen", texts(home.view).none { it.startsWith("اختر مدينتك") })
            shot("26b_home_jeddah")
            // straight from the card: OK, then Dammam
            fun card(v: View): View? {
                if (v.isFocusable && v.isClickable && v is ViewGroup && texts(v).firstOrNull()?.startsWith("مواقيت الصلاة") == true) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) card(v.getChildAt(i))?.let { return it }
                return null
            }
            card(home.view)!!.apply { requestFocus(); pump(200); performClick() }; pump(500)
            assertTrue("OK on the card opens the cities", a.top is PickerScreen)
            row(a.top!!.view, "الدمام")!!.performClick(); pump(800)
            assertTrue("the card follows the new city", a.store.prayerCity == "dammam" && texts(home.view).any { it == "مواقيت الصلاة  ·  الدمام" })
            a.store.prayerCity = "riyadh"
        }
        (a.top as HomeScreen).show("account", focus = true)
        pump(800)
        shot("15_settings")
        a.push(PhoneScreen(a)); pump(600)
        shot("16_phone_screen")
        key(KeyEvent.KEYCODE_BACK); pump(300)

        // «المفضلة»: a film starred on its page shows under «الأفلام»; a channel under «القنوات»
        run {
            val film = a.sections["vod"]!!.items.first()
            if (!a.store.isFav(film)) a.store.toggleFav(film)
            val home = a.top as HomeScreen
            home.show("fav", focus = true); pump(800)
            println("favs (channels): " + texts(a.top!!.view).filter { it.isNotBlank() }.drop(9).take(10).joinToString(" | "))
            shot("20a_favs_channels")
            btn(a.window.decorView, "الأفلام")!!.performClick(); pump(600)
            println("favs (films): " + texts(a.top!!.view).filter { it.isNotBlank() }.drop(9).take(10).joinToString(" | "))
            assertTrue("a starred film is in the favourites", texts(a.top!!.view).any { it.contains(film.title) })
            shot("20b_favs_films")
            btn(a.window.decorView, "المسلسلات")!!.performClick(); pump(600)
            assertTrue("empty favourites say what to do", texts(a.top!!.view).any { it == "المفضلة فارغة" })
            shot("20c_favs_empty")
            // the guide grid
            home.show("guide", focus = true)
            waitFor(15000, "guide rows") { texts(a.top!!.view).count { it.contains(":") } > 4 }
            pump(2500)
            println("guide focus: " + focusedText())
            shot("21_guide")
            key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_LEFT); pump(300)
            println("guide after moves: " + focusedText())
            // the two sign-in stages
            a.push(LoginScreen(a)); pump(600)
            shot("22a_signin_qr")
            btn(a.window.decorView, "إدخال البيانات يدويًا")!!.performClick(); pump(400)
            shot("22b_signin_form")
            key(KeyEvent.KEYCODE_BACK); pump(300)
            assertTrue("back from the form returns to the code", texts(a.top!!.view).any { it == "أضف اشتراكك" })
            key(KeyEvent.KEYCODE_BACK); pump(300)
            // subscriptions, an ended subscription, a film left half way
            a.push(SubsScreen(a)); pump(600)
            println("subs: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(10).joinToString(" | "))
            assertTrue("the subscription in use is marked", texts(a.top!!.view).any { it.startsWith("نشط") })
            shot("23_subs")
            key(KeyEvent.KEYCODE_BACK); pump(300)
            a.expired(a.store.account!!); pump(400)
            assertTrue("an ended subscription says so", a.top is DialogScreen && texts(a.top!!.view).any { it == "انتهى الاشتراك" })
            shot("24_expired")
            key(KeyEvent.KEYCODE_BACK); pump(300)
            a.store.setPosition(film.key, 38 * 60_000L, 100 * 60_000L)
            a.resumeOrPlay(film); pump(400)
            assertTrue("a half-watched film asks where to start", texts(a.top!!.view).any { it == "أكمل من حيث توقفت؟" })
            shot("25_resume")
            key(KeyEvent.KEYCODE_BACK); pump(300)
            a.store.setPosition(film.key, 0, 0)
        }

        // «تابِع»: matches from the guide, a reminder, a search, the moment card
        (a.top as HomeScreen).show("follow", focus = true)
        waitFor(30000, "league cards") { texts(a.top!!.view).any { it.contains("مباري") || it.contains("مباراة") } }
        pump(800)
        println("follow: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(16).joinToString(" | "))
        println("follow focus: " + focusedText())
        shot("17_follow")
        key(KeyEvent.KEYCODE_DPAD_CENTER); pump(600)          // the first league
        println("league: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(14).joinToString(" | "))
        println("league focus: " + focusedText())
        shot("17a_league")
        run {
            fun find(v: View, pred: (View) -> Boolean): View? {
                if (pred(v)) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
                return null
            }
            val rv = find(a.top!!.view) { it is androidx.recyclerview.widget.RecyclerView && it.isShown } as androidx.recyclerview.widget.RecyclerView
            var b: View? = null
            for (i in 0 until (rv.adapter?.itemCount ?: 0)) {
                b = btn(rv, "حفظ"); if (b != null) break
                key(KeyEvent.KEYCODE_DPAD_DOWN); pump(80)
            }
            println("save found: ${b != null} focus " + focusedText())
            b!!.requestFocus(); pump(100); b.performClick(); pump(400)
        }
        assertTrue("reminder saved", a.store.reminders().size == 1)
        shot("17b_follow_saved")
        key(KeyEvent.KEYCODE_BACK); pump(400)
        btn(a.window.decorView, "محفوظاتي")!!.performClick(); pump(500)
        println("saved: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(10).joinToString(" | "))
        assertTrue("saved list shows it", btn(a.window.decorView, "✓ محفوظ") != null)
        shot("17c_saved")
        key(KeyEvent.KEYCODE_BACK); pump(400)
        btn(a.window.decorView, "ابحث عن فريق")!!.performClick(); pump(400)
        run {
            val f = ArrayList<EditText>(); fun ff(v: View) { if (v is EditText && v.isShown) f.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) ff(v.getChildAt(i)) }
            ff(a.top!!.view)
            f[0].setText("العين"); f[0].onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        }
        pump(600)
        println("search: " + texts(a.top!!.view).filter { it.isNotBlank() }.take(10).joinToString(" | "))
        assertTrue("search finds", texts(a.top!!.view).any { it.contains("العين") && it.contains("×") })
        shot("18_follow_search")
        key(KeyEvent.KEYCODE_BACK); pump(300)

        // settings: each section, then a dialog
        (a.top as HomeScreen).show("account", focus = true)
        pump(500)
        for (i in 0 until 5) { key(KeyEvent.KEYCODE_DPAD_DOWN); pump(200) }
        println("settings focus: " + focusedText())
        shot("15b_settings_account")
        key(KeyEvent.KEYCODE_DPAD_UP, 4); pump(300)
        shot("15c_settings_play")
        run {
            fun side(v: View): View? {
                if (v is android.widget.LinearLayout && v.isFocusable && texts(v) == listOf("الحساب")) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) side(v.getChildAt(i))?.let { return it }
                return null
            }
            side(a.top!!.view)!!.requestFocus(); pump(300)
        }
        run {
            fun row(v: View, label: String): View? {
                if (v.isFocusable && v.isClickable && v is ViewGroup && texts(v).any { it == label }) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) row(v.getChildAt(i), label)?.let { return it }
                return null
            }
            row(a.window.decorView, "تسجيل الخروج")!!.performClick(); pump(500)
        }
        println("dialog: " + a.top?.javaClass?.simpleName + " focus " + focusedText())
        assertTrue("a dialog asks first", a.top is DialogScreen)
        shot("15d_dialog")
        if (a.moment.open) { key(KeyEvent.KEYCODE_BACK); pump(300) }      // the saved match's card came up too
        key(KeyEvent.KEYCODE_BACK); pump(300)
        assertTrue("dialog closed, still signed in: top=${a.top?.javaClass?.simpleName} src=${a.source} stack=${texts(a.top!!.view).take(8)}", a.top is HomeScreen && a.source != null)
        // «سجل المشاكل»: what failed during this run, with no link in it (links carry the account)
        Crash.event(a, "تشغيل", "live «تجربة»\nERROR_CODE_IO_BAD_HTTP_STATUS (2004)")
        run {
            fun side(v: View): View? {
                if (v is android.widget.LinearLayout && v.isFocusable && texts(v) == listOf("سجل المشاكل")) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) side(v.getChildAt(i))?.let { return it }
                return null
            }
            side(a.top!!.view)!!.requestFocus(); pump(300)
        }
        val log = Crash.history(a)
        println("log: ${log.size} entries; first: ${log.firstOrNull()?.take(160)}")
        assertTrue("log kept", log.isNotEmpty())
        assertTrue("no links or passwords in the log", log.none { "/live/" in it || "password" in it || "demo/demo" in it })
        shot("15e_log")
        run {
            fun entry(v: View): View? {
                if (v.isFocusable && v.isClickable && v is ViewGroup && texts(v).firstOrNull()?.startsWith("تشغيل") == true) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) entry(v.getChildAt(i))?.let { return it }
                return null
            }
            entry(a.top!!.view)!!.apply { requestFocus(); performClick() }; pump(400)
        }
        println("log entry: " + a.top?.javaClass?.simpleName)
        assertTrue("an entry opens with its QR", a.top is CrashScreen)
        shot("15f_log_entry")
        key(KeyEvent.KEYCODE_BACK); pump(300)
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
