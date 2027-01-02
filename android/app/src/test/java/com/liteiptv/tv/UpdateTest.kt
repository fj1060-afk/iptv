package com.liteiptv.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.net.ServerSocket
import java.security.MessageDigest

/** The update from inside the app, against a small server of its own (the home page: mock_provider.py 8765 small). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class UpdateTest {
    private lateinit var a: MainActivity
    private val apk = ByteArray(700_000) { (it * 31).toByte() }
    private val files = HashMap<String, ByteArray>()
    private val server = ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1"))
    private val mine = Signature("aa11"); private val other = Signature("bb22")

    private fun manifest(code: Long, sha: String = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }, file: String = "LiteIPTV.apk") =
        JSONObject().put("code", code).put("name", "9.9").put("file", file).put("size", apk.size).put("sha256", sha).put("notes", "أسرع").toString()

    @Before fun serve() {
        Thread { while (true) { val s = try { server.accept() } catch (e: Exception) { break }
            s.use { runCatching {
                val r = it.getInputStream().bufferedReader(); val path = r.readLine().split(" ")[1].trim('/'); while (!r.readLine().isNullOrEmpty()) {}
                val b = files[path]; val o = it.getOutputStream()
                o.write("HTTP/1.1 ${if (b == null) "404 No" else "200 OK"}\r\nContent-Length: ${b?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray()); if (b != null) o.write(b); o.flush()
            } } } }.apply { isDaemon = true }.start()
        Updates.base = "http://127.0.0.1:${server.localPort}/"; Updates.found = null; L.en = false
        files["LiteIPTV.apk"] = apk
        // it remembers the folders of the first test's app; each test has an app (and folders) of its own
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
    }
    @After fun stop() { server.close(); Updates.auto = false; Updates.found = null }

    private fun pump(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20)); Thread.sleep(15) } }
    private fun waitFor(what: String, cond: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!cond() && System.currentTimeMillis() < end) pump(60); assertTrue("$what; on screen: ${texts()}", cond()) }
    private fun views(v: View = a.window.decorView): Sequence<View> = sequence { yield(v); if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i))) }
    private fun texts() = views().filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
    private fun press(t: String) { var v: View = views().filterIsInstance<TextView>().last { it.isShown && it.text.toString() == t }; while (!v.isClickable) v = v.parent as View; v.requestFocus(); pump(200); v.performClick(); pump(200) }
    private fun back() { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)); pump(200) }

    private fun start() {
        assumeTrue("mock not running", runCatching { java.net.URL("http://127.0.0.1:8765/player_api.php").openConnection(java.net.Proxy.NO_PROXY).apply { connectTimeout = 1500 }.getInputStream().close() }.isSuccess)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fixtures.base = "http://127.0.0.1:8765/espn"; Guide.clear(); Guide.dropTimes()
        val c = RuntimeEnvironment.getApplication() as Context
        c.getSharedPreferences("liteiptv", Context.MODE_PRIVATE).edit().putInt("perf", Perf.MEDIUM)
            .putString("account", JSONObject().put("mode", "xtream").put("server", "127.0.0.1:8765").put("user", "demo").put("pass", "demo").toString()).commit()
        shadowOf(c.packageManager).getInternalMutablePackageInfo(c.packageName).signatures = arrayOf(mine)
        a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        waitFor("home") { a.top is HomeScreen && a.sections["live"] != null }
        pump(300)
    }
    /** What Android reads in the downloaded file. */
    private fun holds(pkg: String, code: Long, key: Signature) = shadowOf(a.packageManager).setPackageArchiveInfo(Updates.file(a).path,
        PackageInfo().apply { packageName = pkg; longVersionCode = code; signatures = arrayOf(key) })
    private fun installer() = generateSequence { shadowOf(a).nextStartedActivity }.firstOrNull { it.action == Intent.ACTION_VIEW }

    @Test fun whatTheFileMaySay() {
        assertNotNull(Updates.parse(manifest(5), 4)); assertNull(Updates.parse(manifest(4), 4)); assertNull(Updates.parse(manifest(3), 4))
        for (bad in listOf(manifest(5, sha = "xyz"), manifest(5, file = "../x.apk"), manifest(5, file = "http://x/y.apk"), "{}", "<html>"))
            assertTrue(bad, runCatching { Updates.parse(bad, 4) }.isFailure)
    }

    @Test fun noticeThenInstall() {
        files["update.json"] = manifest(99).toByteArray()
        start()
        assertFalse(texts().contains("تحديث التطبيق"))
        Updates.auto = true; a.lookForUpdate(); waitFor("home button") { texts().contains("تحديث التطبيق") }
        holds(a.packageName, 99, mine); shadowOf(a.packageManager).setCanRequestPackageInstalls(false)
        press("تحديث التطبيق")
        waitFor("asks for the permission") { texts().contains("افتح الإعدادات") }
        assertNull("not installed before it is allowed", installer())
        press("افتح الإعدادات")
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(a).nextStartedActivity.action)
        shadowOf(a.packageManager).setCanRequestPackageInstalls(true)
        (a.top as UpdateScreen).resumed(); pump(200)
        val i = installer(); assertNotNull("the system's installer", i)
        assertEquals("content", i!!.data!!.scheme); assertTrue(i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(a.contentResolver.openInputStream(i.data!!)!!.use { it.readBytes() }.contentEquals(apk))
        back(); assertTrue(a.top is HomeScreen)
    }

    @Test fun offeredByItselfOnceADay() {
        files["update.json"] = manifest(99).toByteArray()
        Updates.auto = true; start()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20)); waitFor("known") { Updates.found != null }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(16)); pump(200)
        waitFor("notice") { texts().contains("نسخة جديدة: LiteIPTV 9.9") }
        press("لاحقاً"); assertTrue(a.top is HomeScreen)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(60)); pump(200)
        assertTrue("not again the same day", a.top is HomeScreen); assertTrue("the button stays", texts().contains("تحديث التطبيق"))
    }

    @Test fun neverAWrongFile() {
        files["update.json"] = manifest(99).toByteArray(); start()
        a.lookForUpdate(); waitFor("known") { Updates.found != null }
        shadowOf(a.packageManager).setCanRequestPackageInstalls(true)
        for ((pkg, code, key) in listOf(Triple(a.packageName, 99L, other), Triple("com.other", 99L, mine), Triple(a.packageName, 1L, mine))) {
            holds(pkg, code, key); press("تحديث التطبيق")
            waitFor("refused") { texts().any { it.contains("مو موقّع") } }; assertNull(installer()); back()
        }
        holds(a.packageName, 99, mine)
        files["LiteIPTV.apk"] = apk.copyOf(apk.size - 5); press("تحديث التطبيق")
        waitFor("short file") { texts().any { it.contains("ما وصل كامل") } }; assertNull(installer())
        files["LiteIPTV.apk"] = apk.copyOf().also { it[9] = 1 }; press("حاول مرة ثانية")
        waitFor("changed file") { texts().any { it.contains("ما وصل كامل") } }; assertNull(installer())
        files.remove("LiteIPTV.apk"); press("حاول مرة ثانية"); waitFor("gone") { texts().contains("حاول مرة ثانية") }; assertNull(installer())
        files["LiteIPTV.apk"] = apk; press("حاول مرة ثانية"); waitFor("right at last") { texts().contains("تثبيت") }; assertNotNull(installer())
    }

    @Test fun fromTheSettings() {
        files["update.json"] = manifest(1).toByteArray(); start()
        val home = a.top as HomeScreen; home.show("account", focus = true); pump(400)
        press("تحديث التطبيق"); pump(300)
        press("ابحث عن تحديث"); waitFor("latest") { texts().contains("عندك آخر نسخة  ✓") }
        files.remove("update.json"); press("ابحث عن تحديث"); waitFor("says why") { texts().any { it.startsWith("ما قدرنا نقرأ صفحة التحديث") } }
        files["update.json"] = manifest(99).toByteArray(); press("ابحث عن تحديث"); waitFor("found") { texts().contains("حدّث إلى 9.9") }
        holds(a.packageName, 99, mine); shadowOf(a.packageManager).setCanRequestPackageInstalls(true)
        press("حدّث إلى 9.9"); waitFor("installer") { texts().contains("تثبيت") }; assertNotNull(installer())
        back(); assertEquals(home, a.top)
    }
}
