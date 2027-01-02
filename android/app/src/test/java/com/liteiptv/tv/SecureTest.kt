package com.liteiptv.tv

import android.util.Base64
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** The phone's half of [Sealed], written apart from it. */
object TestSeal {
    private fun mac(k: ByteArray, m: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(m) }
    fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    fun seal(hex: String, text: String): String {
        val k = bytes(hex); val n = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val t = mac(k, "text".toByteArray()); val b = text.toByteArray()
        for (i in b.indices) { val s = mac(t, n + java.nio.ByteBuffer.allocate(4).putInt(i / 32).array()); b[i] = (b[i].toInt() xor s[i % 32].toInt()).toByte() }
        return Base64.encodeToString(n + b + mac(mac(k, "seal".toByteArray()), n + b), Base64.NO_WRAP)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecureTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val acc = JSONObject().put("mode", "xtream").put("server", "http://my.host.tv:8080").put("user", "USERX").put("pass", "P@SSX")

    @After fun clear() { Vault.testKey = null; Home.provider = "" }

    private fun post(l: PhoneLink, body: String): String {
        val c = java.net.URL(l.url!!.substringBefore('#')).openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) }
        return c.inputStream.bufferedReader().readText()
    }

    @Test fun phoneSendsSealedOnly() {
        PhoneLink.addressOverride = "127.0.0.1"
        val l = PhoneLink { }
        l.start()
        try {
            val form = "mode=xtream&server=h.tv&user=USERX&pass=" + URLEncoder.encode("كلمة P@SS&=", "UTF-8")
            val good = TestSeal.seal(l.key, form)
            assertTrue("in the open", post(l, form).contains("\"ok\":false"))
            assertTrue("other key", post(l, TestSeal.seal("00".repeat(16), form)).contains("\"ok\":false"))
            val b = Base64.decode(good, Base64.DEFAULT).also { it[20] = (it[20] + 1).toByte() }
            assertTrue("changed on the way", post(l, Base64.encodeToString(b, Base64.NO_WRAP)).contains("\"ok\":false"))
            assertTrue("the right one", post(l, good).contains("\"ok\":true"))
            assertFalse("the key is not in the page", java.net.URL(l.url!!.substringBefore('#')).readText().contains(l.key))
        } finally { l.stop() }
    }

    /** SEALED: made by the page's own script in a real JavaScript engine (see the check in tests/test_phone_page.py). */
    @Test fun readsWhatThePageSeals() {
        val f = System.getProperty("sealed") ?: return
        java.io.File(f).readLines().filter { it.isNotBlank() }.forEach { val (k, s, t) = it.split(" "); assertEquals(t, Sealed.open(TestSeal.bytes(k), s)) }
        println("SEALED by the page and read here: " + java.io.File(f).readLines().size)
    }

    @Test fun reportsCarryNoSubscription() {
        Private.keep(acc)
        Crash.note(ctx, java.io.FileNotFoundException("http://my.host.tv:8080/live/USERX/P@SSX/1.ts"))
        Crash.event(ctx, "x", "GET /live/USERX/P%40SSX/1.ts from my.host.tv {'password': 'P@SSX'} user=USERX")
        for (t in Crash.history(ctx) + Crash.pending(ctx)!!) for (w in listOf("USERX", "SSX", "my.host")) assertFalse(t, t.contains(w))
        assertTrue(Crash.pending(ctx)!!.contains("FileNotFoundException"))
        java.io.File(ctx.filesDir, "problems-log.txt").writeText("old http://a.tv/live/u/p/1.ts")      // left by an older version
        assertFalse(Crash.history(ctx).first().contains("a.tv"))
    }

    @Test fun accountsAreLocked() {
        val p = ctx.getSharedPreferences("liteiptv", 0)
        p.edit().clear().putString("account", acc.toString()).putString("accounts", "[$acc]").commit()
        val s = Store(ctx)
        assertEquals("P@SSX", s.account!!.getString("pass"))
        s.lockAccounts()
        assertEquals("no key store here: nothing is lost", "P@SSX", s.account!!.getString("pass"))
        Vault.testKey = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        s.lockAccounts()
        for (k in listOf("account", "accounts")) assertTrue(p.getString(k, "")!!.startsWith("k1:"))
        assertEquals("P@SSX", s.account!!.getString("pass")); assertEquals(1, s.accounts().size)
        s.rememberAccount(JSONObject(acc.toString()).put("user", "other")); assertEquals(2, s.accounts().size)
        s.forgetAccount(acc); assertEquals("other", s.accounts().single().getString("user"))
        s.account = acc; assertFalse(p.all.values.any { it.toString().contains("SSX") })
        val kept = p.getString("account", "")!!
        // a fresh start: the screen must not wait for the key store, it asks first
        val known = Vault::class.java.getDeclaredField("opened").apply { isAccessible = true }.get(Vault) as MutableMap<*, *>
        known.clear(); assertFalse(s.accountReady)
        s.warm(); assertTrue(s.accountReady); assertEquals("P@SSX", s.account!!.getString("pass"))
        Vault.testKey = SecretKeySpec(ByteArray(32) { 8 }, "AES")
        p.edit().putString("account", kept.dropLast(8) + "AAAAAAA=").commit()
        assertNull("another key: sign in again, no crash", s.account)
    }

    @Test fun picturesStayOutside() {
        for (h in listOf("127.0.0.1", "192.168.1.1", "10.0.0.1", "172.16.0.1", "169.254.1.1", "0.0.0.0", "::1", "fe80::1", "fd00::1"))
            assertTrue(h, Home.inside(InetAddress.getByName(h)))
        for (h in listOf("8.8.8.8", "198.18.0.1", "2606:4700::1")) assertFalse(h, Home.inside(InetAddress.getByName(h)))
        ServerSocket(0, 9, InetAddress.getByName("127.0.0.1")).use { srv ->
            var asked = 0
            thread(isDaemon = true) {
                while (true) srv.accept().use { c ->
                    val path = c.getInputStream().bufferedReader().readLine().split(" ")[1]; asked++
                    c.getOutputStream().write((if (path == "/away") "HTTP/1.1 302 F\r\nLocation: http://localhost:${srv.localPort}/router\r\nContent-Length: 0\r\n\r\n"
                        else if (path == "/step") "HTTP/1.1 302 F\r\nLocation: /pic\r\nContent-Length: 0\r\n\r\n" else "HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\npic").toByteArray())
                }
            }
            val b = "http://127.0.0.1:${srv.localPort}"
            assertTrue(runCatching { Home.picture("$b/pic", 5, 99) }.isFailure); assertEquals(0, asked)
            Home.provider = "127.0.0.1"
            assertEquals("pic", String(Home.picture("$b/step", 5, 99))); asked = 0
            assertTrue(runCatching { Home.picture("$b/away", 5, 99) }.isFailure); assertEquals("the redirect was not followed", 1, asked)
        }
    }
}
