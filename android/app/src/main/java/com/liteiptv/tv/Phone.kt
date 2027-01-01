package com.liteiptv.tv

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Add the subscription from a phone: the TV serves one small page on the home network, the QR
 * code opens it, the phone posts the details straight to the TV. Nothing passes through the
 * internet. The address carries a random token, so other devices on the network can't post
 * without having seen the screen; the server lives only while the code is on screen. What the phone
 * sends is sealed with a key from the same code ([Sealed]), which is never sent over the network.
 */
class PhoneLink(private val onAccount: (JSONObject) -> Unit) {
    val token: String = SecureRandom().let { r ->
        val abc = "abcdefghjkmnpqrstuvwxyz23456789"
        (1..20).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }
    private val secret = ByteArray(16).also { SecureRandom().nextBytes(it) }
    /** The last part of the address in the code: it stays in the phone. */
    val key: String = secret.joinToString("") { "%02x".format(it) }
    @Volatile var state = "waiting"      // waiting · checking · ok · error
    @Volatile var message = ""
    private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    var url: String? = null; private set

    /** Starts listening; the address to put in the QR code, or null when the TV has no home network. */
    fun start(): String? {
        if (server != null) return url
        val ip = lanAddress() ?: return null
        val s = try {
            ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(8899)) }
        } catch (e: Exception) {
            ServerSocket(0)
        }
        server = s
        url = "http://$ip:${s.localPort}/t/$token#$key"
        Thread({
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: Exception) { break }
                pool.execute { handle(c) }
            }
        }, "phone-link").apply { isDaemon = true }.start()
        return url
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        pool.shutdownNow()
    }

    /** Called by the screen when the TV's own check of the details is done. */
    fun result(error: String?) {
        state = if (error == null) "ok" else "error"
        message = error ?: "تم! التلفزيون يفتح قنواتك الحين"
    }

    private fun handle(c: Socket) = c.use { sock ->
        try {
            sock.soTimeout = 10000
            val inp = sock.getInputStream()
            val head = readHead(inp) ?: return
            val lines = head.split("\r\n")
            val parts = lines.first().split(" ")
            if (parts.size < 2) return
            val method = parts[0]; val path = parts[1].substringBefore('?')
            val length = lines.drop(1).firstOrNull { it.startsWith("content-length:", true) }
                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
            val base = "/t/$token"
            when {
                method == "GET" && path == base -> reply(sock, 200, "text/html; charset=utf-8", PAGE)
                method == "GET" && path == "$base/status" ->
                    reply(sock, 200, "application/json", JSONObject().put("state", state).put("message", message).toString())
                method == "POST" && path == base -> {
                    if (length <= 0 || length > 8192) { reply(sock, 413, "text/plain", "too large"); return }
                    val body = ByteArray(length)
                    var got = 0
                    while (got < length) {
                        val n = inp.read(body, got, length - got)
                        if (n < 0) break
                        got += n
                    }
                    val form = Sealed.open(secret, String(body, 0, got, Charsets.ISO_8859_1))
                    val err = if (form == null) "ما قدرنا نقرأ المعلومات. صوّر الرمز اللي على الشاشة مرة ثانية" else accept(form)
                    reply(sock, 200, "application/json",
                        JSONObject().put("ok", err == null).put("message", err ?: "").toString())
                }
                else -> reply(sock, 404, "text/plain", "not found")
            }
        } catch (_: Exception) {
        }
    }

    /** Validates the form; null when it was taken and the TV is checking it. */
    private fun accept(body: String): String? {
        if (state == "checking") return "التلفزيون يتحقق من اشتراك قبله، انتظر لحظة"
        val f = body.split('&').mapNotNull {
            val k = it.substringBefore('=', ""); if (k.isEmpty()) null
            else k to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }.toMap()
        val acc = JSONObject()
        if (f["mode"] == "m3u") {
            val l = f["m3u"].orEmpty().trim()
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(l)) return "الرابط لازم يبدأ بـ http:// أو https://"
            acc.put("mode", "m3u").put("m3u", l)
        } else {
            var s = f["server"].orEmpty().trim(); var u = f["user"].orEmpty().trim(); var p = f["pass"].orEmpty()
            Xtream.splitLink(s)?.let { (srv, uu, pp) -> s = srv; if (u.isEmpty()) u = uu; if (p.isEmpty()) p = pp }
            if (s.isEmpty() || u.isEmpty()) return "اكتب عنوان السيرفر واسم المستخدم"
            acc.put("mode", "xtream").put("server", s).put("user", u).put("pass", p)
        }
        state = "checking"; message = "التلفزيون يتحقق من الاشتراك…"
        main.post { onAccount(acc) }
        return null
    }

    private fun readHead(inp: InputStream): String? {
        val buf = java.io.ByteArrayOutputStream()
        var last4 = 0
        while (buf.size() < 8192) {
            val b = inp.read()
            if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return buf.toString("ISO-8859-1")
        }
        return null
    }

    private fun reply(s: Socket, code: Int, type: String, body: String) {
        val b = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) { 200 -> "OK"; 404 -> "Not Found"; else -> "Payload Too Large" }
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        s.getOutputStream().apply { write(head.toByteArray(Charsets.ISO_8859_1)); write(b); flush() }
    }

    companion object {
        /** Tests have no home network: they point the code at this machine. */
        var addressOverride: String? = null

        /** The TV's address on the home network: Wi-Fi or cable, never mobile data or a VPN. */
        fun lanAddress(): String? = addressOverride ?: try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("tun") && !it.name.startsWith("rmnet") }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        } catch (e: Exception) {
            null
        }

        fun qr(text: String, px: Int, low: Boolean = false): Bitmap {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(
                EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to if (low) ErrorCorrectionLevel.L else ErrorCorrectionLevel.M
            ))
            val scale = (px / m.width).coerceAtLeast(1)
            val size = m.width * scale
            val pixels = IntArray(size * size)
            for (y in 0 until size) for (x in 0 until size)
                pixels[y * size + x] = if (m.get(x / scale, y / scale)) 0xFF0B0D12.toInt() else Color.WHITE
            return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        }

        // The phone page: one file, no outside resources, same glass look as the TV.
        val PAGE = """<!DOCTYPE html><html lang="ar" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>LiteIPTV · أضف اشتراكك</title>
<style>
:root{color-scheme:dark}*{box-sizing:border-box}
body{margin:0;min-height:100vh;font:16px/1.5 system-ui,-apple-system,"Segoe UI",Tahoma,sans-serif;color:#F4F5F7;
background:radial-gradient(60% 40% at 85% 0%,#2f6fe05c,transparent),radial-gradient(55% 45% at 10% 100%,#7b3fe44a,transparent),#07090D;
display:flex;align-items:flex-start;justify-content:center;padding:28px 16px}
.card{width:100%;max-width:440px;padding:22px;border-radius:28px;background:linear-gradient(#ffffff1f,#ffffff0a);
border:1px solid #ffffff2e;box-shadow:inset 0 1px 0 #ffffff40,0 20px 60px #0008;backdrop-filter:blur(24px);-webkit-backdrop-filter:blur(24px)}
h1{font-size:22px;margin:0 0 2px}p.sub{margin:0 0 18px;color:#A9AFBA;font-size:15px}
.tabs{display:flex;gap:6px;padding:4px;border-radius:18px;background:#ffffff14;border:1px solid #ffffff1f;margin-bottom:16px}
.tabs button{flex:1;border:0;border-radius:14px;padding:10px;font:inherit;font-weight:600;color:#F4F5F7;background:transparent}
.tabs button.on{background:#F4F5F7;color:#0B0D12}
label{display:block;font-size:14px;color:#A9AFBA;margin:12px 0 6px}
input{width:100%;padding:13px 14px;border-radius:14px;border:1px solid #ffffff2e;background:#ffffff14;color:#F4F5F7;font:inherit;direction:ltr;text-align:left}
input:focus{outline:2px solid #F4F5F7;outline-offset:1px}
.go{width:100%;margin-top:20px;padding:14px;border:0;border-radius:18px;background:#F4F5F7;color:#0B0D12;font:inherit;font-weight:700;font-size:17px}
.go:disabled{opacity:.55}
#msg{min-height:24px;margin-top:14px;font-size:15px;color:#A9AFBA}#msg.err{color:#FF8A8D}#msg.ok{color:#5BE0A8}
.hide{display:none}.note{margin-top:16px;font-size:13px;color:#8E94A1}
</style></head><body><main class="card">
<h1>أضف اشتراكك للتلفزيون</h1><p class="sub">المعلومات تروح للتلفزيون مباشرة على شبكة بيتك.</p>
<div class="tabs" role="tablist"><button type="button" id="tx" class="on">Xtream</button><button type="button" id="tm">رابط M3U</button></div>
<form id="f" autocomplete="off">
<div id="x"><label for="server">عنوان السيرفر، أو رابط get.php كامل</label>
<input id="server" name="server" inputmode="url" placeholder="example.com:8080" autocapitalize="off" spellcheck="false">
<label for="user">اسم المستخدم</label><input id="user" name="user" autocapitalize="off" spellcheck="false">
<label for="pass">كلمة المرور</label><input id="pass" name="pass" type="password"></div>
<div id="m" class="hide"><label for="m3u">رابط القائمة (M3U)</label>
<input id="m3u" name="m3u" inputmode="url" placeholder="http://…/playlist.m3u" autocapitalize="off" spellcheck="false"></div>
<button class="go" id="go">أرسل للتلفزيون</button><div id="msg" role="status" aria-live="polite"></div></form>
<p class="note">لازم الجوال والتلفزيون على نفس الواي فاي.</p></main>
<script>${Sealed.JS}
var mode="xtream",base=location.pathname,$=function(i){return document.getElementById(i)},timer;
function setMode(v){mode=v;$("tx").className=v=="xtream"?"on":"";$("tm").className=v=="m3u"?"on":"";
$("x").className=v=="xtream"?"":"hide";$("m").className=v=="m3u"?"":"hide"}
$("tx").onclick=function(){setMode("xtream")};$("tm").onclick=function(){setMode("m3u")};
function say(t,c){var m=$("msg");m.textContent=t;m.className=c||""}
function poll(){fetch(base+"/status",{cache:"no-store"}).then(function(r){return r.json()}).then(function(s){
if(s.state=="checking"){say(s.message);timer=setTimeout(poll,1000)}
else if(s.state=="ok"){say(s.message,"ok");$("go").disabled=true}
else if(s.state=="error"){say(s.message,"err");$("go").disabled=false}
else timer=setTimeout(poll,1000)}).catch(function(){say("انقطع الاتصال بالتلفزيون. تأكد إن رمز QR لسا ظاهر على الشاشة","err");$("go").disabled=false})}
$("f").onsubmit=function(e){e.preventDefault();clearTimeout(timer);var d=new URLSearchParams();d.append("mode",mode);
["server","user","pass","m3u"].forEach(function(k){d.append(k,$(k).value)});
var k=location.hash.slice(1);if(!/^[0-9a-f]{32}$/.test(k)){say("صوّر الرمز اللي على شاشة التلفزيون بالكاميرا","err");return}
$("go").disabled=true;say("نرسل…");
fetch(base,{method:"POST",headers:{"Content-Type":"text/plain"},body:seal(k,d.toString())}).then(function(r){return r.json()}).then(function(j){
if(j.ok)poll();else{say(j.message,"err");$("go").disabled=false}}).catch(function(){say("ما قدرنا نوصل للتلفزيون. تأكد إنكم على نفس الواي فاي","err");$("go").disabled=false})};
</script></body></html>"""
    }
}

/** The glass card with the code: shown beside the sign-in form and from the account page. */
class QrCard(private val a: MainActivity, private val compact: Boolean = false, private val bare: Boolean = false) : LinearLayout(a) {
    /** Called when the code has been shown this long without an answer (V3 «انتهت صلاحية الرمز»). */
    var onExpired: (() -> Unit)? = null
    private val expire = Runnable { if (link != null) { stop(); img.alpha = 0.25f; status.text = "انتهت صلاحية الرمز"; status.visibility = View.VISIBLE; onExpired?.invoke() } }
    private var link: PhoneLink? = null
    private val img = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val imgBox = FrameLayout(a).apply {
        background = rr(Color.WHITE, a.dpf(20f)); setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
        addView(img, flp(MATCH, MATCH))
    }
    private val addr = a.text("", 13f, C.DIM, Fonts.num).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    val status = a.text("", 15f, C.MUTED, lines = 3).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        if (bare) {
            // V3 sign-in: only the code, its address and its state; the words are beside it
            val sz = 236
            addView(imgBox, LayoutParams(a.dp(sz), a.dp(sz)))
            addView(addr, lp(MATCH, WRAP).apply { topMargin = a.dp(10) })
            addView(status, lp(MATCH, WRAP).apply { topMargin = a.dp(4) })
            status.visibility = View.GONE
        }
    }
    private fun full() {
        panel(28)
        setPadding(a.dp(24), a.dp(22), a.dp(24), a.dp(22))
        addView(a.text("أضفه من جوالك", 20f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
        addView(a.text("صوّر الرمز بكاميرا الجوال واكتب معلوماتك هناك", 14f, C.MUTED, lines = 2).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0, a.dp(4), 0, a.dp(14))
        })
        val s = if (compact) 200 else 220
        addView(imgBox, LayoutParams(a.dp(s), a.dp(s)))
        addView(addr, lp(MATCH, WRAP).apply { topMargin = a.dp(10) })
        addView(status, lp(MATCH, WRAP).apply { topMargin = a.dp(6) })
        addView(a.text("الجوال والتلفزيون لازم يكونون على نفس الواي فاي", 13f, C.DIM, lines = 2).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0, a.dp(8), 0, 0)
        })
    }
    init { if (!bare) full() }

    val token get() = link?.token
    val key get() = link?.key

    fun start() {
        if (link != null) return
        val l = PhoneLink { acc -> onAccount(acc) }
        val u = l.start()
        if (u == null) {
            imgBox.visibility = View.GONE
            status.text = "التلفزيون مو متصل بشبكة البيت. وصّله بالواي فاي وارجع لهذي الصفحة"
            status.visibility = View.VISIBLE
            return
        }
        link = l
        imgBox.visibility = View.VISIBLE; img.alpha = 1f
        a.ui.removeCallbacks(expire); a.ui.postDelayed(expire, 10 * 60_000L)
        img.setImageBitmap(PhoneLink.qr(u, a.dp(200)))
        addr.text = u.substringBefore("/t/")
        status.setTextColor(C.MUTED); status.text = "ننتظر جوالك…"
        status.visibility = if (bare) View.GONE else View.VISIBLE
    }

    private val stopRun = Runnable { link?.stop(); link = null; a.ui.removeCallbacks(expire) }

    /** Keeps answering a few seconds after a success so the phone can show it. */
    fun stop(delayed: Boolean = false) {
        a.ui.removeCallbacks(stopRun)
        if (delayed) a.ui.postDelayed(stopRun, 8000) else stopRun.run()
    }

    private fun onAccount(acc: JSONObject) {
        status.setTextColor(C.MUTED); status.text = "وصلت المعلومات من الجوال، نتحقق…"; status.visibility = View.VISIBLE
        val l = link
        a.connect(acc, onOk = { l?.result(null); stop(delayed = true) }) { msg ->
            l?.result(msg)
            status.setTextColor(C.RED); status.text = msg
        }
    }
}

/** From the account page: change the subscription with the phone. */
class PhoneScreen(a: MainActivity) : Screen(a) {
    private val card = QrCard(a)
    override val view: View = FrameLayout(a).apply {
        addView(card, flp(a.dp(380), WRAP, Gravity.CENTER))
        layoutDirection = L.dir
    }

    override fun onShow() { a.hideVideo(); card.start() }
    override fun onHide() { card.stop(delayed = true) }
    override fun onKey(e: KeyEvent) = false
}
