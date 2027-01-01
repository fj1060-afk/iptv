package com.liteiptv.tv

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * What went wrong last time, kept on the device and shown at the next start with a QR code the
 * person can photograph and send: crashes, errors caught in background jobs, and freezes of the
 * main thread (a watchdog notes where it was stuck). Nothing leaves the device by itself.
 */
object Crash {
    private const val FILE = "last-problem.txt"
    /** Every problem, newest last, kept between runs: «سجل المشاكل» in the settings. */
    private const val LOG = "problems-log.txt"
    private const val SEP = "\n\u001E\n"
    private const val KEEP = 40
    private var appVersion = ""

    fun install(ctx: Context) {
        appVersion = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { write(app, "إغلاق مفاجئ", "thread ${t.name}\n" + trace(e)) }
            prev?.uncaughtException(t, e)
        }
        if (Build.FINGERPRINT != "robolectric") Watchdog(app).start()   // tests pause the main thread on purpose
        runCatching { lastExit(app) }
    }

    /**
     * Ends the app cannot report itself (Android 11+ keeps them): a crash inside the video decoder,
     * Android stopping the app for memory while it was on screen, or a freeze Android gave up on.
     * Kills behind the screen are normal and not reported.
     */
    private fun lastExit(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(android.app.ActivityManager::class.java) ?: return
        val e = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull() ?: return
        val prefs = ctx.getSharedPreferences("liteiptv", Context.MODE_PRIVATE)
        if (prefs.getLong("exit_seen", 0) >= e.timestamp) return
        prefs.edit().putLong("exit_seen", e.timestamp).apply()
        val onScreen = e.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        val what = when (e.reason) {
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "انقفل (مشغّل الفيديو)"
            android.app.ApplicationExitInfo.REASON_ANR -> "تعليق (أندرويد أوقفه)"
            android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> if (onScreen) "انقفل (الذاكرة امتلأت)" else return
            android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "انقفل (استهلاك زائد)"
            else -> return
        }
        if (File(ctx.filesDir, FILE).exists()) return       // its own report says more
        write(ctx, what, "exit ${e.reason}/${e.status} imp ${e.importance} pss ${e.pss shr 10}MB rss ${e.rss shr 10}MB\n${e.description ?: ""}")
    }

    /** A failure that was caught (the app goes on): kept unless a worse report is waiting. */
    fun note(ctx: Context, e: Throwable) {
        val f = File(ctx.filesDir, FILE)
        if (f.exists() && !f.readText().startsWith("خطأ")) return
        runCatching { write(ctx, "خطأ", trace(e)) }
    }

    fun pending(ctx: Context): String? = File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText()?.let { Private.clean(it) }
    fun clear(ctx: Context) { File(ctx.filesDir, FILE).delete() }

    private fun head(kind: String) = "$kind · LiteIPTV $appVersion · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}" +
        " · heap ${Runtime.getRuntime().maxMemory() shr 20}MB · ${Perf.names.getOrElse(Perf.tier) { "?" }} (${Perf.summary})"

    private fun write(ctx: Context, kind: String, body: String) {
        val text = "${head(kind)}\n${Private.clean(body)}".take(6000)
        File(ctx.filesDir, FILE).writeText(text)
        append(ctx, text)
    }

    /**
     * A problem the app got over (a channel that would not play, a list that would not load):
     * into the log only, no screen at the next start. The same problem twice within a minute is kept once.
     */
    fun event(ctx: Context, kind: String, detail: String) {
        runCatching {
            val text = "${head(kind)}\n${Private.clean(detail).take(1500)}"
            val last = history(ctx).firstOrNull()
            if (last != null && last.substringAfter(" · ") == text && System.currentTimeMillis() - lastAt < 60_000) return
            append(ctx, text)
        }
    }

    @Volatile private var lastAt = 0L

    @Synchronized private fun append(ctx: Context, text: String) {
        val f = File(ctx.filesDir, LOG)
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
        val all = (if (f.exists()) f.readText().split(SEP).filter { it.isNotBlank() } else emptyList()) + "$stamp · $text"
        f.writeText(all.takeLast(KEEP).joinToString(SEP))
        lastAt = System.currentTimeMillis()
    }

    /** The log, newest first: each entry starts with its time. */
    fun history(ctx: Context): List<String> =
        File(ctx.filesDir, LOG).takeIf { it.exists() }?.readText()?.split(SEP)?.filter { it.isNotBlank() }?.map { Private.clean(it) }?.reversed() ?: emptyList()

    fun clearHistory(ctx: Context) { File(ctx.filesDir, LOG).delete() }

    fun trace(e: Throwable): String {
        val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
        // the app's own lines are what matter: keep them and the first lines of the rest
        val lines = sw.toString().lines()
        val keep = lines.filterIndexed { i, l -> i < 6 || "liteiptv" in l || l.startsWith("Caused by") }
        return keep.joinToString("\n") { it.replace("\tat ", " at ").replace("com.liteiptv.tv.", "") }
    }

    /** Pings the main thread every second; four seconds without an answer means it is frozen. */
    private class Watchdog(private val ctx: Context) : Thread("watchdog") {
        @Volatile private var answered = 0L
        private val main = Handler(Looper.getMainLooper())

        init { isDaemon = true }

        override fun run() {
            var reported = false
            while (true) {
                val asked = SystemClock.uptimeMillis()
                main.post { answered = SystemClock.uptimeMillis() }
                sleep(4000)
                if (answered < asked) {
                    if (!reported) {
                        reported = true
                        val st = Looper.getMainLooper().thread.stackTrace
                        val body = st.take(40).filterIndexed { i, el -> i < 8 || "liteiptv" in el.className }
                            .joinToString("\n") { " at " + it.toString().replace("com.liteiptv.tv.", "") }
                        runCatching { if (!File(ctx.filesDir, FILE).exists()) write(ctx, "تعليق (أكثر من 4 ثواني)", body) }
                    }
                } else reported = false
            }
        }
    }
}

/** Shown once after a problem: what happened, and a QR code with the details to send. */
class CrashScreen(a: MainActivity, private val report: String, private val fromLog: Boolean = false) : Screen(a) {
    override val view: View = FrameLayout(a).apply {
        val card = a.vbox(12).apply {
            panel(28, dark = true)
            setPadding(a.dp(32), a.dp(26), a.dp(32), a.dp(26))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        // an entry from the log starts with its time: "2026-12-30 21:40 · خطأ · …"
        val kind = (if (fromLog) report.substringAfter(" · ") else report).substringBefore(" ·")
        card.addView(a.text(if (fromLog) "$kind · ${report.take(16)}"
            else if (kind.startsWith("تعليق")) "البرنامج علّق آخر مرة" else if (kind.startsWith("خطأ")) "صار خطأ آخر مرة"
            else "البرنامج انقفل آخر مرة", 22f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
        card.addView(a.text("صوّر الرمز بجوالك وأرسله، فيه سبب المشكلة بالضبط. ما فيه أي معلومات عن اشتراكك.", 15f, C.MUTED, lines = 2).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, lp(MATCH, WRAP))
        val box = FrameLayout(a).apply { background = rr(android.graphics.Color.WHITE, a.dpf(18f)); setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10)) }
        box.addView(ImageView(a).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(PhoneLink.qr(report.take(1800), a.dp(260), low = true))
        }, flp(MATCH, MATCH))
        card.addView(box, lp(a.dp(270), a.dp(270)))
        card.addView(a.text(report.lines().getOrNull(1)?.take(90) ?: "", 13f, C.DIM, Fonts.num).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        val ok = a.button(if (fromLog) "رجوع" else "تم، كمّل", primary = true) { if (!fromLog) Crash.clear(a); a.pop() }
        card.addView(ok, lp(WRAP, WRAP))
        addView(card, flp(a.dp(560), WRAP, Gravity.CENTER))
        layoutDirection = L.dir
    }

    override fun onShow() {
        a.hideVideo()
        view.post { (view as FrameLayout).findFocus() ?: view.focusSearch(View.FOCUS_DOWN)?.requestFocus() }
        // the button is the only focusable thing
        fun first(v: View): View? = if (v.isFocusable) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { first(g.getChildAt(it)) } }
        view.post { first(view)?.requestFocus() }
    }

    override fun onBack(): Boolean { if (!fromLog) Crash.clear(a); return false }
    override fun onKey(e: KeyEvent) = false
}
