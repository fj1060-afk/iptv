package com.liteiptv.tv

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The saved subscriptions, locked with a key that lives in the TV's own key store and cannot be copied
 * out of it. Android 5 has no such key, and a broken key store must not lose the subscription: there
 * they stay as before, in the app's private storage.
 */
object Vault {
    private const val MARK = "k1:"
    private const val NAME = "liteiptv"
    private val opened = ConcurrentHashMap<String, String>()      // asked for often, slow on a small TV
    /** Tests have no key store: they put a key here. */
    @Volatile var testKey: SecretKey? = null

    private fun key(): SecretKey? = testKey ?: if (Build.VERSION.SDK_INT < 23) null else {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(NAME, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun locked(s: String) = s.startsWith(MARK)

    @Synchronized fun lock(s: String): String = try {
        val k = key()
        if (k == null) s else {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            val out = MARK + Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
            if (read(out) == s) out.also { remember(it, s) } else s       // never keep what can't be read back
        }
    } catch (e: Exception) { s }

    /** Whether [open] answers at once. If not, ask in the background: a busy TV's key store can take seconds. */
    fun ready(s: String) = !locked(s) || opened.containsKey(s)

    /** Null when it was locked with a key this TV no longer has: the person signs in again. */
    fun open(s: String): String? = if (!locked(s)) s else opened[s] ?: unlock(s)      // known: never waits behind a lock

    @Synchronized private fun unlock(s: String): String? {
        opened[s]?.let { return it }
        return try { read(s).also { remember(s, it) } } catch (e: Exception) { null }
    }

    private fun remember(s: String, t: String) { if (opened.size > 32) opened.clear(); opened[s] = t }

    private fun read(s: String): String {
        val b = Base64.decode(s.substring(MARK.length), Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }
}

/** What must never reach a problem report: links, and this subscription's own words in any shape. */
object Private {
    @Volatile private var words: List<String> = emptyList()
    private val link = Regex("\\b[a-z][a-z0-9+.-]*://\\S+", RegexOption.IGNORE_CASE)
    private val field = Regex("\\b(username|password|user|pass)\\b([\"']?\\s*[=:]\\s*)(\"[^\"]*\"|'[^']*'|[^&\\s,;}\"']+)", RegexOption.IGNORE_CASE)
    private val path = Regex("/(live|movie|series|timeshift|streaming)/[^/\\s]+/[^/\\s]+", RegexOption.IGNORE_CASE)

    fun keep(acc: JSONObject) {
        val w = listOf(Home.hostOf(acc.optString("server")), Home.hostOf(acc.optString("m3u")), acc.optString("user"), acc.optString("pass"))
            .filter { it.length > 3 }
        words = (words + w + w.map { URLEncoder.encode(it, "UTF-8") }).distinct().sortedByDescending { it.length }
    }

    fun clean(text: String): String {
        var t = link.replace(text, "(رابط)")
        t = field.replace(t) { it.groupValues[1] + it.groupValues[2] + "…" }
        t = path.replace(t) { "/" + it.groupValues[1] + "/…/…" }
        for (w in words) t = t.replace(w, "…")
        return t
    }
}

/** Pictures come from links in the provider's list: they may not reach the router or another device at home. */
object Home {
    /** A provider on the home network may keep its pictures there. */
    @Volatile @JvmStatic var provider = ""

    fun hostOf(url: String): String {
        if (url.isBlank()) return ""
        return runCatching { URL(if ("://" in url) url.trim() else "http://" + url.trim()).host }.getOrNull().orEmpty()
            .trim('[', ']').trimEnd('.').lowercase()
    }

    fun inside(a: InetAddress): Boolean {
        val b = a.address
        return a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress ||
            (b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC) || (b.size == 4 && b[0].toInt() == 0)
    }

    /** Looks the name up: never on the main thread. */
    fun reaches(url: String): Boolean {
        val h = hostOf(url)
        if (h.isEmpty()) return true
        if (h == provider) return false
        return InetAddress.getAllByName(h).any { inside(it) }
    }

    /** A picture, each step of the way checked. */
    fun picture(url: String, timeoutS: Int, limit: Long): ByteArray {
        var u = url
        repeat(6) {
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u) || reaches(u)) throw UserError("رابط صورة غير مسموح")
            val c = URL(u).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15000; c.readTimeout = timeoutS * 1000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", USER_AGENT)
                val code = c.responseCode
                val to = c.getHeaderField("Location")
                if (code in 300..399 && to != null) { u = URL(URL(u), to).toString(); return@repeat }
                if (code !in 200..299) throw UserError("$code")
                return c.inputStream.use { Net.readCapped(it, limit) }
            } finally {
                c.disconnect()
            }
        }
        throw UserError("تحويلات كثيرة")
    }
}

/**
 * What the phone sends to the TV, sealed. The key is in the QR code after «#», a part of an address that
 * browsers never send, so someone listening on the same Wi-Fi sees only the sealed text.
 * HMAC-SHA256 does both jobs (a key stream by counter, then a seal over it): the phone's page is plain
 * http, where browsers switch their own encryption off, and this is small enough to carry in the page.
 */
object Sealed {
    private fun mac(k: ByteArray, vararg parts: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); parts.forEach { update(it) }; doFinal() }

    fun open(key: ByteArray, sealed: String): String? {
        val b = try { Base64.decode(sealed.trim(), Base64.DEFAULT) } catch (e: Exception) { return null }
        if (b.size < 16 + 32) return null
        val nonce = b.copyOfRange(0, 16); val body = b.copyOfRange(16, b.size - 32); val seal = b.copyOfRange(b.size - 32, b.size)
        if (!MessageDigest.isEqual(seal, mac(mac(key, "seal".toByteArray()), nonce, body))) return null
        val k = mac(key, "text".toByteArray())
        for (i in body.indices step 32) {
            val n = i / 32
            val s = mac(k, nonce, byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte()))
            for (j in i until minOf(i + 32, body.size)) body[j] = (body[j].toInt() xor s[j - i].toInt()).toByte()
        }
        return String(body, Charsets.UTF_8)
    }

    /** The phone's half, in the page. */
    const val JS = """
function sha(m){var K=sha.K,H=[1779033703,3144134277,1013904242,2773480762,1359893119,2600822924,528734635,1541459225],i,j,t,l=m.length;
if(!K){K=sha.K=[];var f=function(x){return(x-Math.floor(x))*4294967296|0};for(i=2;K.length<64;i++){for(j=2;j*j<=i&&i%j;j++);if(j*j>i)K.push(f(Math.cbrt(i)))}}
var b=new Uint8Array((l+72)>>6<<6);b.set(m);b[l]=128;var d=new DataView(b.buffer);d.setUint32(b.length-4,l*8);
for(var o=0;o<b.length;o+=64){var w=[],s=H.slice();for(i=0;i<64;i++){if(i<16)w[i]=d.getInt32(o+i*4);else{var x=w[i-15],y=w[i-2];
w[i]=(w[i-16]+((x>>>7|x<<25)^(x>>>18|x<<14)^x>>>3)+w[i-7]+((y>>>17|y<<15)^(y>>>19|y<<13)^y>>>10))|0}
var e=s[4],a=s[0];t=(s[7]+((e>>>6|e<<26)^(e>>>11|e<<21)^(e>>>25|e<<7))+(e&s[5]^~e&s[6])+K[i]+w[i])|0;
var v=(((a>>>2|a<<30)^(a>>>13|a<<19)^(a>>>22|a<<10))+(a&s[1]^a&s[2]^s[1]&s[2]))|0;s=[(t+v)|0,a,s[1],s[2],(s[3]+t)|0,e,s[5],s[6]]}
for(i=0;i<8;i++)H[i]=(H[i]+s[i])|0}
var r=new Uint8Array(32),q=new DataView(r.buffer);for(i=0;i<8;i++)q.setInt32(i*4,H[i]);return r}
function cat(a,b){var r=new Uint8Array(a.length+b.length);r.set(a);r.set(b,a.length);return r}
function mac(k,m){var i=new Uint8Array(64),o=new Uint8Array(64),n;i.set(k);o.set(k);for(n=0;n<64;n++){i[n]^=54;o[n]^=92}return sha(cat(o,sha(cat(i,m))))}
function utf(s){s=unescape(encodeURIComponent(s));var r=new Uint8Array(s.length),i;for(i=0;i<s.length;i++)r[i]=s.charCodeAt(i);return r}
function seal(hex,text){var k=new Uint8Array(hex.match(/../g).map(function(h){return parseInt(h,16)})),n=new Uint8Array(16),b=utf(text),t=mac(k,utf("text")),i,s;
crypto.getRandomValues(n);for(i=0;i<b.length;i++){if(i%32==0){var c=i/32;s=mac(t,cat(n,new Uint8Array([c>>>24,c>>>16,c>>>8,c])))}b[i]^=s[i%32]}
var a=cat(n,b),z="";a=cat(a,mac(mac(k,utf("seal")),a));for(i=0;i<a.length;i++)z+=String.fromCharCode(a[i]);return btoa(z)}
"""
}
