package com.liteiptv.tv

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Updating the app from inside it. The download repository holds `update.json` beside the APK: the
 * version, its size and its SHA-256. A file is offered to Android's installer only when it is exactly
 * that one, is this app, newer, and signed with this app's own key (Android checks the key again).
 * Nothing about the user or the subscription is sent.
 */
object Updates {
    class New(val code: Long, val name: String, val file: String, val size: Long, val sha: String, val notes: String)

    @JvmStatic var base = "https://raw.githubusercontent.com/fj1060-afk/liteiptv-tv/main/"
    /** Looks by itself while the app is open (not in the computer's tests, unless asked). */
    @JvmStatic var auto = Build.FINGERPRINT != "robolectric"
    const val EVERY_MS = 6 * 3600_000L
    private const val MAX = 150L shl 20

    /** A newer version, once one is known. */
    @Volatile @JvmStatic var found: New? = null

    fun parse(text: String, mine: Long): New? {
        val o = JSONObject(text)
        val n = New(o.getLong("code"), o.getString("name"), o.getString("file"), o.getLong("size"), o.getString("sha256").lowercase(),
            o.optString(if (L.en) "notes_en" else "notes").take(300))
        if (!Regex("[0-9][0-9.]{0,11}").matches(n.name) || !Regex("[A-Za-z0-9._-]{1,60}\\.apk").matches(n.file) ||
            !Regex("[0-9a-f]{64}").matches(n.sha) || n.size !in 1..MAX) throw UserError("ملف التحديث غير مفهوم. جرّب بعد شوي")
        return n.takeIf { it.code > mine }
    }

    /** In the background: asks, and remembers the answer. */
    fun look(a: MainActivity): New? = parse(String(Net.bytes(base + "update.json", 20, 64 * 1024), Charsets.UTF_8), mine(a)).also { found = it }

    @Suppress("DEPRECATION")
    fun mine(a: MainActivity): Long = a.packageManager.getPackageInfo(a.packageName, 0).let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
    fun myName(a: MainActivity): String = a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: ""

    /** Before Android 7 the installer reads files only from the shared storage. */
    private fun dir(a: MainActivity) = File((if (Build.VERSION.SDK_INT < 24) a.externalCacheDir else null) ?: a.cacheDir, "update")
    fun file(a: MainActivity) = File(dir(a), "LiteIPTV.apk")

    /** The file already on the device is this version, whole. */
    fun have(a: MainActivity, n: New) = file(a).let { it.length() == n.size && sha(it) == n.sha }

    /** What an earlier update left behind (the app has started on the new version since). */
    fun tidy(a: MainActivity) { if (found == null) dir(a).deleteRecursively() }

    fun download(a: MainActivity, n: New, go: () -> Unit, at: (Int) -> Unit) {
        dir(a).deleteRecursively(); dir(a).mkdirs()
        if (dir(a).usableSpace < n.size * 3) throw UserError("مساحة الجهاز ما تكفي للتحديث. فضّي شوي وجرّب")
        val part = File(dir(a), "part")
        val c = Net.open(base + n.file, 30)
        try {
            var got = 0L; var shown = -1
            c.inputStream.use { i -> part.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    go()
                    val k = i.read(buf); if (k < 0) break
                    got += k
                    if (got > n.size) break
                    o.write(buf, 0, k)
                    val p = (got * 100 / n.size).toInt()
                    if (p != shown) { shown = p; at(p) }
                }
            } }
            if (got != n.size || sha(part) != n.sha) throw UserError("الملف ما وصل كامل. جرّب بعد كم دقيقة")
        } finally { c.disconnect() }
        check(part.renameTo(file(a)))
    }

    /** Not this app, not newer, or not signed with its key: never handed to the installer. */
    @Suppress("DEPRECATION")
    fun trusted(a: MainActivity): Boolean {
        val pm = a.packageManager
        val x = pm.getPackageArchiveInfo(file(a).path, PackageManager.GET_SIGNATURES) ?: return false
        val own = pm.getPackageInfo(a.packageName, PackageManager.GET_SIGNATURES)
        val code = if (Build.VERSION.SDK_INT >= 28) x.longVersionCode else x.versionCode.toLong()
        val keys = x.signatures?.toSet().orEmpty()
        return x.packageName == a.packageName && code > mine(a) && keys.isNotEmpty() && keys == own.signatures?.toSet()
    }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val k = i.read(b); if (k < 0) break; d.update(b, 0, k) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Android 8 and later ask the user, once, to let this app install. */
    fun allowed(a: MainActivity) = Build.VERSION.SDK_INT < 26 || a.packageManager.canRequestPackageInstalls()

    fun askAllowed(a: MainActivity): Boolean {
        if (Build.VERSION.SDK_INT < 26) return true
        val to = Uri.parse("package:${a.packageName}")
        return listOf(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, to), Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
            Intent(Settings.ACTION_SECURITY_SETTINGS), Intent(Settings.ACTION_SETTINGS)).any { runCatching { a.startActivity(it) }.isSuccess }
    }

    fun install(a: MainActivity): Boolean {
        return runCatching {
            val uri = if (Build.VERSION.SDK_INT < 24) Uri.fromFile(file(a))
                else androidx.core.content.FileProvider.getUriForFile(a, "${a.packageName}.update", file(a))
            a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
}

/** «تحديث التطبيق»: the download with how far it has got, then Android's installer. Back stops it. */
class UpdateScreen(a: MainActivity, private val n: Updates.New) : Screen(a) {
    override val overlay = true
    private val title = a.text("تحديث LiteIPTV ${n.name}", 22f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val line = a.text("", 15f, C.MUTED, lines = 4).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val bar = android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; progressTintList = android.content.res.ColorStateList.valueOf(C.TXT); isFocusable = false
    }
    private val act = a.button("تثبيت", primary = true) { next() }
    private val no = a.button("إلغاء") { a.pop() }
    private var job: Job? = null
    private var ready = false
    private var sent = false

    override val view: View = FrameLayout(a).apply {
        setBackgroundColor(0x9909090B.toInt()); isClickable = true
        val card = a.vbox(10).apply {
            panel(22, dark = true); gravity = Gravity.CENTER_HORIZONTAL
            setPadding(a.dp(30), a.dp(22), a.dp(30), a.dp(20))
        }
        card.addView(title, lp(MATCH, WRAP)); card.addView(line, lp(MATCH, WRAP)); card.addView(bar, lp(MATCH, a.dp(8)))
        card.addView(a.hbox(10).apply { gravity = Gravity.CENTER; clipChildren = false; clipToPadding = false; setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6))
            addView(act); addView(no) }, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
        addView(card, flp(a.dp(480), WRAP, Gravity.CENTER))
        layoutDirection = L.dir
    }

    override fun onShow() { start() }
    override fun onHide() { job?.cancel() }

    override fun onKey(e: android.view.KeyEvent) =
        e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP || e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN   // the focus stays on the card

    private fun start() {
        ready = false
        line.text = "ننزّل النسخة الجديدة…"; bar.progress = 0; bar.visibility = View.VISIBLE
        act.visibility = View.GONE; no.visibility = View.VISIBLE; view.post { no.requestFocus() }
        job = a.scope.launch {
            val r = withContext(Dispatchers.IO) {
                val ctx = coroutineContext
                runCatching {
                    if (!Updates.have(a, n)) Updates.download(a, n, { ctx.ensureActive() }) { p -> a.ui.post { bar.progress = p; line.text = "ننزّل النسخة الجديدة… $p%" } }
                    if (!Updates.trusted(a)) { Updates.file(a).delete(); throw UserError("الملف مو موقّع بمفتاح التطبيق، فما ثبّتناه") }
                }
            }
            if (a.top !== this@UpdateScreen) return@launch
            bar.visibility = View.GONE
            act.visibility = View.VISIBLE
            r.onSuccess { ready = true; next() }.onFailure {
                line.text = if (it is UserError) it.message else "ما قدرنا ننزّل التحديث. تأكد من الإنترنت وجرّب مرة ثانية"
                act.text = "حاول مرة ثانية"; act.requestFocus()
            }
        }
    }

    private fun next() {
        if (!ready) { start(); return }
        act.visibility = View.VISIBLE; act.requestFocus()
        if (!Updates.allowed(a)) {
            line.text = "باقي خطوة وحدة (أول مرة بس): افتح الإعدادات، وفعّل LiteIPTV في «تثبيت تطبيقات غير معروفة»، ثم ارجع هنا."
            act.text = "افتح الإعدادات"
            if (sent && !Updates.askAllowed(a)) line.text = "من إعدادات الجهاز: التطبيقات ← الأمان ← مصادر غير معروفة، وفعّل LiteIPTV، ثم ارجع هنا."
            sent = true
            a.store.updateOffered = ""          // Android may close the app when it is allowed: offered again at once
            return
        }
        line.text = "اضغط «تثبيت» أو «تحديث» في شاشة النظام، وبعدها افتح التطبيق. اشتراكك ومفضلتك يبقون."
        act.text = "تثبيت"
        if (!Updates.install(a)) line.text = "ما قدرنا نفتح مثبّت النظام على هذا الجهاز"
    }

    /** Back from Android's settings with the permission given: go on by itself. */
    fun resumed() { if (ready && act.text.toString() == L.t("افتح الإعدادات") && Updates.allowed(a)) next() }
}
