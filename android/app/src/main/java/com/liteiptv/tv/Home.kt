package com.liteiptv.tv

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * «الرئيسية» (V3): one thing large — what you were watching, or a favourite — with its picture
 * behind the whole screen, and under it rows to pick up from: films half watched, your channels.
 * Moving along a row changes the large one; OK plays it.
 */
class HomePage(home: HomeScreen) : Page(home) {
    private class Pick(val item: Item, val kicker: String, val meta: String, val picture: String, val resumeMs: Long = 0)

    private val kicker = a.text("", 15f, C.MUTED, Fonts.uiMed)
    private val title = a.text("", 32f, C.TXT, Fonts.uiBold, lines = 1)
    private val meta = a.text("", 15f, C.MUTED, Fonts.ui)
    private val watch = a.button("شاهد الآن", primary = true) { current?.let { open(it) } }
    private val favBtn = a.button("المفضلة") { home.show("fav", focus = true) }
    private val guideBtn = a.button("دليل البرامج") { home.show("guide", focus = true) }
    private val rows = a.vbox(10)
    private val empty = a.text("", 17f, C.MUTED, lines = 3)
    private var current: Pick? = null
    private var firstTile: View? = null

    // the large one at the top, the rows under it in their own scrolling space (they never overlap)
    override val view: View = a.vbox(0).apply {
        val col = a.vbox(0).apply { gravity = Gravity.START }
        col.addView(kicker, lp(WRAP, WRAP))
        col.addView(title, lp(MATCH, WRAP).apply { topMargin = a.dp(4) })
        col.addView(meta, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
        col.addView(a.hbox(0).apply { setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4)); clipChildren = false; clipToPadding = false
            addView(watch); addView(favBtn, lp(WRAP, WRAP).apply { marginStart = a.dp(10) }); addView(guideBtn, lp(WRAP, WRAP).apply { marginStart = a.dp(10) }) },
            lp(WRAP, WRAP).apply { topMargin = a.dp(14) })
        col.addView(empty, lp(MATCH, WRAP).apply { topMargin = a.dp(8) })
        addView(col, lp(a.dp(560), WRAP).apply { topMargin = a.dp(10) })
        val sc = android.widget.ScrollView(a).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; clipToPadding = false; isFillViewport = true
            addView(a.vbox(0).apply { gravity = Gravity.BOTTOM; addView(rows, lp(MATCH, WRAP)) }, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        addView(sc, lp(MATCH, 0, 1f).apply { topMargin = a.dp(10) })
        layoutDirection = L.dir
    }

    override fun onShow() {
        a.hideVideo()
        a.ambient.show(null)
        build()
    }

    override fun onHide() { home.backdrop(null) }

    private fun build() {
        rows.removeAllViews(); firstTile = null
        val live = a.sections["live"]
        val vod = a.sections["vod"]
        // the channels first and alone; the films only when one is half watched, and after them
        if (live == null) a.section("live") { s, err ->
            loadErr = err
            if (home.page === this) build()
        } else if (vod == null && a.source is Xtream && a.store.positionKeys().isNotEmpty())
            a.section("vod") { s, _ -> if (s != null && home.page === this) build() }
        val idx = a.liveIndex
        val favs = a.store.favs.mapNotNull { idx[it] }
        val recent = a.store.recent.mapNotNull { idx[it] }.filter { it.key !in a.store.favs }
        val pos = a.store.positionKeys()
        val cont = vod?.items?.filter { it.key in pos }?.take(12).orEmpty()

        val picks = ArrayList<Pick>()
        if (cont.isNotEmpty()) row("أكمل المشاهدة", cont.map { vodPick(it) })
        if (favs.isNotEmpty()) row("قنواتك المفضلة", favs.take(14).map { chanPick(it) })
        if (recent.isNotEmpty()) row(if (favs.isEmpty()) "شاهدتها مؤخراً" else "آخر القنوات", recent.take(14).map { chanPick(it) })
        val favFilms = a.store.favItems("vod"); val favSeries = a.store.favItems("series")
        if (favFilms.isNotEmpty()) row("أفلامك المفضلة", favFilms.take(14).map { favPick(it) })
        if (favSeries.isNotEmpty()) row("مسلسلاتك المفضلة", favSeries.take(14).map { favPick(it) })
        picks += cont.map { vodPick(it) } + favs.map { chanPick(it) } + recent.map { chanPick(it) }

        val first = picks.firstOrNull()
        if (first == null) {
            show(null)
            val err = loadErr
            empty.text = when {
                live != null -> "اختر قناة من «مباشر» أو فيلم من «أفلام»، وبتلقاها هنا المرة الجاية"
                err != null -> "ما قدرنا نحمّل القنوات:\n$err"
                else -> loadingText()
            }
            empty.visibility = View.VISIBLE
            if (live == null && err != null) {
                watch.visibility = View.VISIBLE; watch.text = "حاول مرة ثانية"
                watch.setOnClickListener { loadErr = null; build() }
            } else watch.visibility = View.GONE
            if (live == null && err == null) { a.ui.removeCallbacks(ticker); a.ui.postDelayed(ticker, 700) }
        } else {
            empty.visibility = View.GONE
            watch.visibility = View.VISIBLE
            show(first)
        }
    }

    private var loadErr: String? = null
    private val ticker = object : Runnable {
        override fun run() {
            if (a.sections["live"] != null || loadErr != null || home.page !== this@HomePage) return
            empty.text = loadingText(); a.ui.postDelayed(this, 700)
        }
    }

    private fun loadingText(): String {
        val n = Net.counted
        return if (n > 0) "نحمّل قائمة القنوات من مزوّدك…  ${String.format(java.util.Locale.US, "%,d", n)} قناة"
        else "نتصل بمزوّدك ونحمّل قائمة القنوات…\nأول مرة بس تاخذ وقت، بعدها تفتح من الجهاز مباشرة"
    }

    private fun vodPick(it: Item): Pick {
        val p = a.store.position(it.key)
        return Pick(it, "أكمل المشاهدة", listOf(it.year, if (p > 0) "وقفت عند ${clock(p)}" else "").filter { s -> s.isNotEmpty() }.joinToString("  •  "),
            it.logo, p)
    }

    private fun favPick(it: Item) = Pick(it, if (it.kind == "vod") "من أفلامك المفضلة" else "من مسلسلاتك المفضلة",
        listOf(it.year, iso(it.cat)).filter { s -> s.isNotEmpty() }.joinToString("  •  "), it.logo)

    private fun chanPick(it: Item): Pick {
        val t = System.currentTimeMillis() / 1000
        val now = a.epg[it.key]?.second?.firstOrNull { p -> p.start <= t && p.stop > t }
        return Pick(it, listOf(iso(it.cat), it.tag).filter { s -> s.isNotEmpty() }.joinToString("  •  "),
            now?.let { p -> "الحين: ${p.title}" } ?: "قناة مباشرة", "")
    }

    private fun show(p: Pick?) {
        current = p
        if (p == null) {
            kicker.text = ""; title.text = "أهلاً"; meta.text = ""; home.backdrop(null); return
        }
        kicker.text = p.kicker
        title.text = iso(p.item.title)
        meta.text = p.meta
        watch.text = if (p.resumeMs > 0) "أكمل المشاهدة" else "شاهد الآن"
        watch.setOnClickListener { current?.let { open(it) } }
        home.backdrop(p.picture.ifBlank { null })
    }

    private fun open(p: Pick) {
        val it = p.item
        when (it.kind) {
            "live" -> { a.play(it); a.push(PlayerScreen(a, it, a.store.favs.mapNotNull { k -> a.liveIndex[k] })) }
            "vod" -> if (p.resumeMs > 0) a.resumeOrPlay(it) else a.push(DetailScreen(a, it))
            "series" -> a.push(DetailScreen(a, it))
            else -> a.push(PlayerScreen(a, it, emptyList(), p.resumeMs))
        }
    }

    /** A titled row of 16:9 tiles; an LTR scroller with tiles reversed reads right to left. */
    private fun row(label: String, picks: List<Pick>) {
        rows.addView(a.text(label, 19f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        val strip = a.hbox(14).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = if (L.en) Gravity.START else Gravity.END
            setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(10)); clipChildren = false; clipToPadding = false
        }
        for (p in if (L.en) picks else picks.asReversed()) strip.addView(tile(p), lp(a.dp(168), a.dp(94)))
        val scroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false; isFocusable = false; clipChildren = false; clipToPadding = false
            layoutDirection = View.LAYOUT_DIRECTION_LTR; isFillViewport = true
            addView(strip, FrameLayout.LayoutParams(WRAP, WRAP))
        }
        rows.addView(scroll, lp(MATCH, WRAP))
        scroll.post { scroll.scrollTo(strip.width, 0) }
        if (firstTile == null) firstTile = strip.getChildAt(strip.childCount - 1)
    }

    private fun tile(p: Pick): View = FrameLayout(a).apply {
        isFocusable = true; isClickable = true
        background = rr(C.SURF2, a.dpf(14f))
        foreground = a.ringBg(14)
        clipToOutline = true
        val live = p.item.kind == "live"
        addView(ImageView(a).apply {
            scaleType = if (live) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            if (live) setPadding(a.dp(40), a.dp(18), a.dp(40), a.dp(30))
            Images.load(this, p.item.logo, a.dp(if (live) 96 else 200))
        }, flp(MATCH, MATCH))
        addView(View(a).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xD909090B.toInt(), 0x0009090B))
        }, flp(MATCH, a.dp(56), Gravity.BOTTOM))
        addView(a.text(iso(p.item.title), 14f, C.TXT, Fonts.uiSemi).apply {
            setPadding(a.dp(10), 0, a.dp(10), a.dp(8)); textAlignment = View.TEXT_ALIGNMENT_VIEW_END
        }, flp(MATCH, WRAP, Gravity.BOTTOM))
        if (p.resumeMs > 0) addView(ProgressLine(a).apply { color = C.ACC; fraction = 0.5f }, flp(MATCH, a.dp(3), Gravity.BOTTOM))
        setOnClickListener { open(p) }
        setOnFocusChangeListener { _, has -> if (has) show(p) }
        scaleOnFocus(1.06f)
    }

    override fun focusIn() {
        val t = firstTile ?: watch.takeIf { it.visibility == View.VISIBLE }
        if (t == null || !t.requestFocus()) home.focusNav()       // nothing to pick yet: the tabs
    }
}
