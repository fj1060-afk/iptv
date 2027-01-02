package com.liteiptv.tv

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.media3.common.C as MC
import androidx.media3.common.Player

/** Full screen. Live: up/down changes channel. OK brings up the buttons (channels, quality, audio, subtitles…). Films: left/right seek. */
class PlayerScreen(a: MainActivity, first: Item, private val list: List<Item>, private val startMs: Long = 0) : Screen(a) {
    var item: Item = first; private set
    private val live = first.kind == "live"
    private val menu = PlayerMenu(a, this)
    private val carousel = Carousel(a)
    private val banner = a.hbox(18)
    private val bLogo = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val bNum = a.text("", 30f, C.TXT, Fonts.numSemi)
    private val bName = a.text("", 24f, C.TXT, Fonts.uiBold)
    private val bNow = a.text("", 17f, C.TXT, Fonts.uiMed)
    private val bBar = ProgressLine(a)
    private val bNext = a.text("", 15f, C.MUTED)
    private val bClock = a.text("", 20f, C.TXT, Fonts.numSemi)
    private val status = a.text("", 18f, C.TXT, Fonts.uiMed, lines = 4).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = a.glass(20, Glass.DARK); setPadding(a.dp(26), a.dp(16), a.dp(26), a.dp(16))
        visibility = View.GONE
    }
    private val numEntry = a.text("", 44f, C.TXT, Fonts.numSemi).apply {
        background = a.glass(20, Glass.DARK); setPadding(a.dp(24), a.dp(8), a.dp(24), a.dp(8))
        visibility = View.GONE
    }
    private val seekText = a.text("", 26f, C.TXT, Fonts.numSemi).apply {
        background = a.glass(20, Glass.DARK); setPadding(a.dp(22), a.dp(8), a.dp(22), a.dp(8))
        visibility = View.GONE
    }
    private val vTitle = a.text("", 22f, C.TXT, Fonts.uiBold)
    private val vBar = ProgressLine(a).apply { color = C.ACC }
    private val vTime = a.text("", 16f, C.MUTED, Fonts.num)
    private val vState = a.text("", 16f, C.MUTED, Fonts.uiMed)
    /** The buttons OK brings up: quality, audio, subtitles… where they can be seen. */
    private val controls = a.hbox(10).apply { visibility = View.GONE; clipChildren = false; clipToPadding = false; setPadding(a.dp(4), a.dp(6), a.dp(4), a.dp(10)) }

    // V3: the information straight on the picture (a dark gradient under it), no card
    private val bDot = a.text("●", 13f, C.RED)
    private val bStart = a.text("", 15f, C.TXT, Fonts.num)
    private val bEnd = a.text("", 15f, C.TXT, Fonts.num)
    private val vKick = a.text("", 14f, C.MUTED, Fonts.uiMed)
    private val vTotal = a.text("", 15f, C.TXT, Fonts.num)
    private val pill = a.hbox(2).apply {
        background = a.glass(26, Glass.DARK)
        setPadding(a.dp(5), a.dp(5), a.dp(5), a.dp(5)); clipChildren = false; clipToPadding = false
        visibility = View.GONE
    }

    override val view: View = FrameLayout(a).apply {
        background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE609090B.toInt(), 0x8009090B.toInt(), 0x0009090B, 0x0009090B))
        banner.orientation = android.widget.LinearLayout.VERTICAL
        banner.setPadding(0, 0, 0, a.dp(6))
        if (live) {
            bName.setTextColor(C.MUTED); bName.textSize = 14f; bName.typeface = Fonts.uiMed
            bNow.textSize = 30f; bNow.typeface = Fonts.uiBold
            banner.addView(a.hbox(8).apply { addView(bDot); addView(bName) })
            banner.addView(bNow, lp(MATCH, WRAP).apply { topMargin = a.dp(2) })
            banner.addView(a.hbox(14).apply {
                addView(bStart); addView(bBar, lp(0, a.dp(4), 1f)); addView(bEnd)
            }, lp(MATCH, WRAP).apply { topMargin = a.dp(12) })
        } else {
            vTitle.textSize = 30f
            banner.addView(vKick)
            banner.addView(vTitle, lp(MATCH, WRAP).apply { topMargin = a.dp(2) })
            banner.addView(a.hbox(14).apply {
                addView(vTime); addView(vBar, lp(0, a.dp(4), 1f)); addView(vTotal)
            }, lp(MATCH, WRAP).apply { topMargin = a.dp(12) })
            banner.addView(vState)
        }
        controls.setPadding(0, 0, 0, 0)
        pill.addView(controls)
        val bottom = a.vbox(16).apply { clipChildren = false; clipToPadding = false }
        bottom.addView(banner, lp(MATCH, WRAP))
        bottom.addView(pill, lp(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(bottom, flp(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(a.dp(56), 0, a.dp(56), a.dp(28)) })
        addView(status, flp(WRAP, WRAP, Gravity.CENTER).apply { setMargins(a.dp(80), 0, a.dp(80), 0) })
        addView(numEntry, flp(WRAP, WRAP, Gravity.TOP or Gravity.LEFT).apply { setMargins(a.dp(48), a.dp(40), 0, 0) })
        addView(seekText, flp(WRAP, WRAP, Gravity.CENTER))
        addView(carousel, flp(MATCH, MATCH))
        addView(menu, flp(MATCH, MATCH))
        layoutDirection = L.dir
    }

    private fun ctl(label: String, run: () -> Unit) = a.text(label, 16f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true; isClickable = true
        gravity = Gravity.CENTER
        background = a.focusBg(22)
        setPadding(a.dp(20), a.dp(8), a.dp(20), a.dp(9))
        setOnClickListener { run() }
    }

    private fun buildControls() {
        controls.removeAllViews()
        val p = a.player
        if (!live) controls.addView(ctl(if (p.playWhenReady) "إيقاف مؤقت" else "تشغيل") {
            p.playWhenReady = !p.playWhenReady; buildControls(); controls.getChildAt(0)?.requestFocus()
        })
        if (live) controls.addView(ctl("القنوات") { hideControls(); openCarousel() })
        controls.addView(ctl("الجودة") { hideControls(); menu.openAt("quality") })
        controls.addView(ctl("الصوت") { hideControls(); menu.openAt("audio") })
        controls.addView(ctl("الترجمة") { hideControls(); menu.openAt("subs") })
        if (live) controls.addView(ctl(if (a.store.isFav(item)) "★ المفضلة" else "المفضلة") {
            val on = a.store.toggleFav(item)
            a.toast(if (on) "✓  أُضيفت ${item.title} إلى المفضلة" else "✓  أُزيلت ${item.title} من المفضلة")
            val i = controls.indexOfChild(a.focused()); buildControls(); controls.getChildAt(i)?.requestFocus()
        })
        controls.addView(ctl("المزيد") { hideControls(); menu.openAt("more") })
    }

    private val hideControlsRun = Runnable { hideControls() }
    private fun showControls() {
        buildControls()
        controls.visibility = View.VISIBLE; pill.visibility = View.VISIBLE
        showBanner(0)
        controls.post { controls.getChildAt(0)?.requestFocus() }
        a.ui.removeCallbacks(hideControlsRun); a.ui.postDelayed(hideControlsRun, 9000)
    }
    private fun hideControls() {
        a.ui.removeCallbacks(hideControlsRun)
        if (controls.visibility != View.VISIBLE) return
        controls.visibility = View.GONE; pill.visibility = View.GONE
        showBanner(2500)
    }

    private val hideBanner = Runnable { banner.animate().alpha(0f).setDuration(250).withEndAction { banner.visibility = View.GONE }.start() }
    private val tick = object : Runnable {
        override fun run() {
            if (!live) updateVod()
            if (System.currentTimeMillis() - savedAt > 15000) savePosition()
            a.ui.postDelayed(this, 500)
        }
    }
    private var savedAt = System.currentTimeMillis()

    override fun onShow() {
        a.showVideo(null)
        if (a.current?.key != item.key || a.playError != null) a.play(item, startMs)
        bindLive()
        showBanner()
        onPlayer(a.player.playbackState, a.playError)
        a.ui.post(tick)
    }

    override fun onHide() {
        a.ui.removeCallbacks(zapRun)
        a.ui.removeCallbacks(tick)
        a.ui.removeCallbacks(hideBanner)
        a.ui.removeCallbacks(jump)
        a.ui.removeCallbacks(closeCarousel)
        a.ui.removeCallbacks(hideControlsRun)
        savePosition()
        if (!live) a.stop()
    }

    fun savePosition() {
        savedAt = System.currentTimeMillis()
        if (live || item.kind == "catchup" || a.current?.key != item.key) return
        val d = a.player.duration
        a.store.setPosition(item.key, a.player.currentPosition, if (d == MC.TIME_UNSET) 0 else d)
    }

    private fun showBanner(ms: Long = 5000) {
        banner.animate().cancel()
        banner.alpha = 1f; banner.visibility = View.VISIBLE
        if (!live) updateVod()
        a.ui.removeCallbacks(hideBanner)
        if (ms > 0) a.ui.postDelayed(hideBanner, ms)
    }

    private fun bindLive() {
        if (!live) {
            vTitle.text = iso(item.title)
            vKick.text = when (item.kind) {
                "episode" -> listOf(iso(item.cat), "الموسم ${item.ext["season"] ?: ""}", "الحلقة ${item.num}").joinToString("   /   ")
                "catchup" -> "إعادة   /   ${iso(item.cat)}"
                else -> listOf("فيلم", item.year).filter { it.isNotEmpty() }.joinToString("   /   ")
            }
            return
        }
        bNum.text = item.num.toString()
        // what the copy really delivers once measured, else what its name promises
        val seen = a.stream?.let { a.store.measured()[it.key] }?.first?.let { Merge.label(it) }
        val q = seen ?: item.tag
        bName.text = listOf("مباشر", iso(item.title), iso(q)).filter { it.isNotEmpty() }.joinToString("   /   ")
        Images.load(bLogo, item.logo, a.dp(64))
        bClock.text = hhmm(System.currentTimeMillis() / 1000)
        val now = System.currentTimeMillis() / 1000
        val cached = a.epg[item.key]
        fun show(ps: List<Prog>) {
            val cur = ps.firstOrNull { it.start <= now && it.stop > now }
            val next = ps.firstOrNull { it.start > now }
            bNow.text = cur?.title ?: iso(item.title)
            val vis = if (cur == null) View.GONE else View.VISIBLE
            bBar.visibility = vis; bStart.visibility = vis; bEnd.visibility = vis
            if (cur != null) {
                bBar.fraction = (now - cur.start).toFloat() / (cur.stop - cur.start)
                bStart.text = hhmm(cur.start); bEnd.text = hhmm(cur.stop)
            }
            bNext.text = next?.let { "بعدها ${iso(hhmm(it.start))}  ${it.title}" } ?: ""
        }
        show(cached?.second.orEmpty())
        val src = a.source ?: return
        if (cached == null || now - cached.first > 600) {
            val it = item
            a.io({ src.shortEpg(it) }) { r ->
                if (r != null) {
                    a.epg[it.key] = now to r; if (item === it) show(r)
                }
            }
        }
    }

    private fun updateVod() {
        val p = a.player
        val d = p.duration
        val pos = p.currentPosition
        vBar.fraction = if (d > 0 && d != MC.TIME_UNSET) pos.toFloat() / d else 0f
        vTime.text = clock(pos)
        vTotal.text = if (d > 0 && d != MC.TIME_UNSET) clock(d) else ""
        vState.text = if (!p.playWhenReady) "موقوف" else if (p.playbackState == Player.STATE_BUFFERING) "جاري التحميل…" else ""
    }

    override fun onPlayer(state: Int, error: String?) {
        if (state == -1) {                     // the picture's size is known: show the real quality
            if (live) bindLive()
            return
        }
        when {
            error != null -> {
                showBanner(0)
                val net = "الإنترنت" in error || "نوصل" in error
                if (live) {
                    // on screen, not a dialog: while flipping channels a dead one must not stop the
                    // remote; up/down go on to the next channel, OK tries this one again
                    status.text = (if (net) "انقطع الاتصال. تحقق من اتصال الجهاز بالإنترنت" else "«${item.title}» ما اشتغلت: $error") +
                        "\n\nأعلى / أسفل: قناة ثانية     ·     OK: حاول مرة ثانية     ·     ☰: القائمة"
                    status.visibility = View.VISIBLE
                } else if (a.top === this) {
                    status.visibility = View.GONE
                    a.ask(if (net) "⌁" else "▭", if (net) "انقطع الاتصال" else "تعذّر التشغيل", error,
                        "إعادة المحاولة" to { a.play(item, a.player.currentPosition) }, "رجوع" to { a.pop() })
                }
            }
            state == Player.STATE_BUFFERING -> {
                status.text = "جاري التحميل…"; status.visibility = View.VISIBLE
            }
            state == Player.STATE_ENDED && !live -> {
                a.store.setPosition(item.key, 0, 0)
                val i = list.indexOfFirst { it.key == item.key }
                if (i >= 0 && i + 1 < list.size) {
                    item = list[i + 1]
                    a.toast("الحلقة التالية: ${item.name}")
                    a.play(item); bindLive(); showBanner()
                } else a.pop()
            }
            else -> status.visibility = View.GONE
        }
        if (!live) updateVod()
    }

    /**
     * Next/previous channel: the name shows at once, the stream starts when the key stops for a
     * moment. Flipping through ten channels opens one stream, not ten (providers count connections).
     */
    private fun zap(step: Int) {
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.key == item.key }
        item = list[((if (i < 0) 0 else i) + step + list.size) % list.size]
        status.visibility = View.GONE
        bindLive(); showBanner()
        a.ui.removeCallbacks(zapRun); a.ui.postDelayed(zapRun, 350)
    }

    private val zapRun = Runnable { if (a.top === this && a.current?.key != item.key) a.play(item) }

    private val closeCarousel = Runnable { if (carousel.open) carousel.close() }

    private fun openCarousel() {
        val all = a.sections["live"]?.items.orEmpty()
        val byKey = a.liveIndex
        val srcs = listOf(
            Carousel.Source("هذي القائمة", list.ifEmpty { all }),
            Carousel.Source("المفضلة", a.store.favs.mapNotNull { byKey[it] }),
            Carousel.Source("شاهدتها مؤخراً", a.store.recent.mapNotNull { byKey[it] }),
        )
        a.ui.removeCallbacks(hideBanner); hideBanner.run()
        carousel.show(srcs, item)
        a.ui.removeCallbacks(closeCarousel); a.ui.postDelayed(closeCarousel, 10000)
    }

    private var seekAcc = 0L
    private val doSeek = Runnable {
        val p = a.player
        var t = p.currentPosition + seekAcc
        if (p.duration > 0 && p.duration != MC.TIME_UNSET) t = t.coerceIn(0, p.duration - 1000)
        p.seekTo(t.coerceAtLeast(0)); seekAcc = 0
        seekText.visibility = View.GONE
    }

    private fun seek(ms: Long) {
        seekAcc += ms
        seekText.text = iso((if (seekAcc >= 0) "+" else "−") + clock(kotlin.math.abs(seekAcc)))
        seekText.visibility = View.VISIBLE
        showBanner()
        a.ui.removeCallbacks(doSeek); a.ui.postDelayed(doSeek, 700)
    }

    private var typed = ""
    private val jump = Runnable {
        val n = typed.toIntOrNull(); typed = ""; numEntry.visibility = View.GONE
        val all = a.sections["live"]?.items.orEmpty()
        val it = all.firstOrNull { it.num == n }
        if (it == null) a.toast("ما فيه قناة برقم $n") else {
            item = it; a.play(it); bindLive(); showBanner()
        }
    }

    override fun onKey(e: KeyEvent): Boolean {
        val k = e.keyCode
        val menuKey = k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_BOOKMARK
        if (menu.open) {
            // the menu is ordinary focusable rows: arrows and OK go to them
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE || menuKey) {
                if (e.action == KeyEvent.ACTION_UP) { if (menuKey) menu.close() else menu.back() }
                return true
            }
            return false
        }
        if (carousel.open) {
            // Back closes it when let go: closed on the press, the letting go left the channel too
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) { if (e.action == KeyEvent.ACTION_UP) carousel.close(); return true }
            if (e.action != KeyEvent.ACTION_DOWN) return true
            a.ui.removeCallbacks(closeCarousel); a.ui.postDelayed(closeCarousel, 10000)
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> carousel.move(if (L.en) -1 else 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> carousel.move(if (L.en) 1 else -1)
                KeyEvent.KEYCODE_DPAD_UP -> carousel.switchList(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> carousel.switchList(1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    carousel.current?.let { if (it.key != item.key) { item = it; a.play(it); bindLive() } }
                    carousel.close(); showBanner()
                }
            }
            return true
        }
        if (controls.visibility == View.VISIBLE) {
            a.ui.removeCallbacks(hideControlsRun); a.ui.postDelayed(hideControlsRun, 9000)
            when (k) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { if (e.action == KeyEvent.ACTION_UP) hideControls(); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN) hideControls(); return true }
            }
            if (!menuKey) return false              // left/right and OK work the buttons
        }
        if (menuKey) {
            if (e.action == KeyEvent.ACTION_UP) { hideControls(); a.ui.removeCallbacks(hideBanner); hideBanner.run(); menu.show() }
            return true
        }
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) return false
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (ok && a.playError != null) {
            a.play(item); return true
        }
        if (live) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> zap(-1)
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> zap(1)
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                    if (typed.length < 5) typed += (k - KeyEvent.KEYCODE_0).toString()
                    numEntry.text = typed; numEntry.visibility = View.VISIBLE
                    a.ui.removeCallbacks(jump); a.ui.postDelayed(jump, 1500)
                }
                else -> if (ok) showControls() else showBanner()
            }
            return true
        }
        val p = a.player
        when (k) {
            KeyEvent.KEYCODE_DPAD_LEFT -> seek(if (L.en) -10000 else 10000)           // Arabic: time runs right to left
            KeyEvent.KEYCODE_DPAD_RIGHT -> seek(if (L.en) 10000 else -10000)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seek(30000)
            KeyEvent.KEYCODE_MEDIA_REWIND -> seek(-30000)
            KeyEvent.KEYCODE_MEDIA_PLAY -> p.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> p.pause()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { p.playWhenReady = !p.playWhenReady; showBanner(if (p.playWhenReady) 3000 else 0) }
            else -> if (ok) showControls() else showBanner()
        }
        return true
    }
}
