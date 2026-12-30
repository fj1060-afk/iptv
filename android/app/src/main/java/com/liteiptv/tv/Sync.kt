package com.liteiptv.tv

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The first time a subscription is added: the whole library (channels, films, series) is
 * downloaded once, one list after the other, with how far it has got. After this the app
 * opens on the copy on the device and keeps it current behind the screen.
 */
class SyncScreen(a: MainActivity, private val then: () -> Unit) : Screen(a) {
    private val kinds = a.kinds()
    private val names = mapOf("live" to "القنوات", "vod" to "الأفلام", "series" to "المسلسلات")
    /** Share of the bar each list takes, by its usual size. */
    private val weight = mapOf("live" to 0.3, "vod" to 0.5, "series" to 0.2)
    /** Usual item counts, to move the bar when the server does not say how big a list is. */
    private val usual = mapOf("live" to 12000.0, "vod" to 25000.0, "series" to 5000.0)
    private var step = 0
    private var shown = 0
    private var failed = false

    private val percent = a.text("0%", 64f, C.TXT, Fonts.numSemi).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val bar = ProgressLine(a).apply { color = C.TXT }
    private val now = a.text("", 16f, C.MUTED).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val rows = a.vbox(10)
    private val err = a.text("", 15f, C.MUTED, lines = 3).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; visibility = View.GONE }
    private val buttons = a.hbox(12).apply { gravity = Gravity.CENTER; visibility = View.GONE; clipChildren = false; clipToPadding = false; setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6)) }

    override val view: View = a.vbox(14).apply {
        gravity = Gravity.CENTER
        addView(a.hbox(10).apply {
            gravity = Gravity.CENTER
            addView(android.widget.ImageView(a).apply { setImageResource(R.mipmap.ic_launcher) }, lp(a.dp(34), a.dp(34)))
            addView(a.text("LiteIPTV", 20f, C.TXT, Fonts.numSemi))
        }, lp(WRAP, WRAP))
        addView(a.text("نجهّز مكتبتك", 30f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP).apply { topMargin = a.dp(18) })
        addView(a.text("نحمّل القوائم كاملة مرة وحدة. بعدها يفتح التطبيق على طول، والتحديثات تنزل لحالها في الخلفية.", 16f, C.MUTED, lines = 2).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, lp(a.dp(620), WRAP))
        addView(percent, lp(MATCH, WRAP).apply { topMargin = a.dp(14) })
        addView(bar, lp(a.dp(560), a.dp(6)))
        addView(now, lp(MATCH, WRAP))
        for (k in kinds) rows.addView(a.hbox(16).apply {
            addView(a.text(names[k]!!, 17f, C.TXT, Fonts.uiSemi), lp(0, WRAP, 1f))
            addView(a.text("بالانتظار", 15f, C.DIM, Fonts.num).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END })
        }, lp(MATCH, WRAP))
        addView(rows, lp(a.dp(360), WRAP).apply { topMargin = a.dp(10) })
        addView(err, lp(a.dp(620), WRAP))
        addView(buttons, lp(WRAP, WRAP))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private val tick = object : Runnable {
        override fun run() {
            if (failed || step >= kinds.size) return
            update(); a.ui.postDelayed(this, 250)
        }
    }

    init { next() }

    private fun state(i: Int, text: String, color: Int) {
        val t = (rows.getChildAt(i) as LinearLayout).getChildAt(1) as TextView
        t.text = text; t.setTextColor(color)
    }

    private fun next() {
        if (step >= kinds.size) { setPercent(100); now.text = "جاهز"; a.ui.postDelayed({ if (a.top === this) then() }, 400); return }
        val k = kinds[step]
        state(step, "…", C.TXT)
        Net.resetProgress()
        a.ui.removeCallbacks(tick); a.ui.post(tick)
        val mine = step
        a.fetch(k) { n, e ->
            if (a.top !== this || mine != step) return@fetch
            if (n == null) { fail(e ?: ""); return@fetch }
            state(step, if (n >= 0) "✓  " + String.format(java.util.Locale.US, "%,d", n) else "✓", C.MUTED)
            step++
            next()
        }
    }

    /** Lists done, plus how far the current one is: its bytes when the server gave the size, else its items. */
    private fun update() {
        val k = kinds[step]
        val total = Net.total; val read = Net.bytesRead; val n = Net.counted
        val frac = when {
            total > 0 && read > 0 -> read.toDouble() / total
            n > 0 -> n / (n + usual[k]!!)
            read > 0 -> read / (read + 20e6)
            else -> 0.0
        }.coerceIn(0.0, 0.97)
        val sum = kinds.sumOf { weight[it]!! }
        val done = kinds.take(step).sumOf { weight[it]!! }
        setPercent(((done + weight[k]!! * frac) / sum * 100).toInt())
        now.text = names[k] + "…  " + when {
            n > 0 -> String.format(java.util.Locale.US, "%,d", n)
            read > 0 -> String.format(java.util.Locale.US, "%.1f MB", read / 1e6)
            else -> "نتصل بالمزوّد"
        }
    }

    private fun setPercent(p: Int) {
        shown = maxOf(shown, p.coerceIn(0, 100))           // never goes backwards
        percent.text = "$shown%"
        bar.fraction = shown / 100f
    }

    private fun fail(msg: String) {
        failed = true
        state(step, "تعذّر", C.RED)
        err.text = "ما قدرنا نحمّل ${names[kinds[step]]}: $msg"
        err.visibility = View.VISIBLE
        buttons.removeAllViews()
        buttons.addView(a.button("حاول مرة ثانية", primary = true) { retry() })
        // the channels are needed; films and series can come later, behind the app
        if (kinds[step] != "live") buttons.addView(a.button("كمّل بدونها") { then() })
        buttons.visibility = View.VISIBLE
        buttons.post { buttons.getChildAt(0)?.requestFocus() }
    }

    private fun retry() {
        failed = false; err.visibility = View.GONE; buttons.visibility = View.GONE
        next()
    }

    override fun onKey(e: KeyEvent): Boolean = false
    override fun onHide() { a.ui.removeCallbacks(tick) }
}
