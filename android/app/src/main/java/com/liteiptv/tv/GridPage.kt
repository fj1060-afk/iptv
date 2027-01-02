package com.liteiptv.tv

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** A poster: picture with a white focus frame, rating in the corner, title under it. */
fun MainActivity.posterCard(): View = FrameLayout(this).apply {
    isFocusable = true; isClickable = true
    layoutParams = RecyclerView.LayoutParams(MATCH, dp(206)).apply { setMargins(dp(6), dp(6), dp(6), dp(8)) }
    background = rr(C.SURF2, dpf(14f))
    foreground = ringBg(14)
    clipToOutline = true
    addView(ImageView(this@posterCard).apply { scaleType = ImageView.ScaleType.CENTER_CROP }, flp(MATCH, MATCH))
    addView(text("", 16f, C.DIM, Fonts.uiSemi, lines = 3).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(dp(10), 0, dp(10), 0)
    }, flp(MATCH, WRAP, Gravity.CENTER))
    addView(text("", 12f, C.ON_ACC, Fonts.numSemi).apply {
        background = rr(C.GOLD, dpf(8f)); setPadding(dp(7), dp(1), dp(7), dp(2))
    }, flp(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(7), dp(7), dp(7), dp(7)) })
    addView(View(this@posterCard).apply {
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xE609090B.toInt(), 0x0009090B))
    }, flp(MATCH, dp(70), Gravity.BOTTOM))
    addView(text("", 14f, C.TXT, Fonts.uiSemi, lines = 2).apply {
        setPadding(dp(10), 0, dp(10), dp(9)); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }, flp(MATCH, WRAP, Gravity.BOTTOM))
    addView(ProgressLine(this@posterCard).apply { color = C.ACC }, flp(MATCH, dp(3), Gravity.BOTTOM))
    setOnFocusChangeListener { v, has -> if (has) ambient.show(v.tag as? String) }
    scaleOnFocus(1.06f)
}

fun MainActivity.bindPoster(v: View, it: Item, progress: Float = 0f) {
    v as FrameLayout
    v.tag = it.logo
    val img = v.getChildAt(0) as ImageView
    val fallback = v.getChildAt(1) as TextView
    Images.load(img, it.logo, dp(140) * 2)
    fallback.text = it.title
    fallback.visibility = if (it.logo.isBlank()) View.VISIBLE else View.GONE
    val r = v.getChildAt(2) as TextView
    r.text = it.rating; r.visibility = if (it.rating.isEmpty()) View.GONE else View.VISIBLE
    (v.getChildAt(4) as TextView).text = iso(it.title)
    val bar = v.getChildAt(5) as ProgressLine
    bar.visibility = if (progress > 0f) View.VISIBLE else View.GONE
    bar.fraction = progress
}

class GridPage(home: HomeScreen, val kind: String) : Page(home) {
    private val ALL = "الكل"
    private val CONT = "أكمل المشاهدة"
    private var items: List<Item> = emptyList()
    private var byCat: Map<String, List<Item>> = emptyMap()
    private var cats: List<String> = emptyList()
    private var cat = ALL
    private var shown: List<Item> = emptyList()
    private val catList = TvList(a)
    private val grid = TvList(a)
    private val msg = a.text("", 18f, C.MUTED, lines = 4).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private var lastFocus = 0

    private val title = a.text(if (kind == "vod") "الأفلام" else "المسلسلات", 32f, C.TXT, Fonts.uiBold)
    private val meta = a.text("", 15f, C.MUTED, Fonts.ui)

    // V3: the categories are a row of chips under the title
    private val catRows = Rows<String>({
        a.text("", 16f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(20)
            setPadding(a.dp(18), a.dp(7), a.dp(18), a.dp(8))
            layoutParams = RecyclerView.LayoutParams(WRAP, WRAP).apply { marginEnd = a.dp(6) }
        }
    }) { v, c, _ ->
        v as TextView
        v.text = iso(c); v.isActivated = c == cat
        v.setOnClickListener { select(c); grid.settled { focusGrid(0) } }
        v.setOnFocusChangeListener { _, has -> if (has) catFocus(c) }
    }

    private val cards = Rows<Item>({ a.posterCard() }) { v, it, pos ->
        val p = if (kind == "vod") a.store.position(it.key) else 0L
        a.bindPoster(v, it, if (p > 0) 0.5f else 0f)
        v.setOnClickListener { _ -> lastFocus = pos; a.push(DetailScreen(a, it)) }
        val prev = v.onFocusChangeListener
        v.setOnFocusChangeListener { x, has -> prev?.onFocusChange(x, has); if (has) meta.text = metaOf(it) }
    }

    private fun metaOf(it: Item) = listOf(iso(it.title), it.year, it.rating.takeIf { r -> r.isNotEmpty() }?.let { r -> "★ $r" } ?: "")
        .filter { s -> s.isNotEmpty() }.joinToString("   •   ")

    override val view: View = a.vbox(8).apply {
        addView(title, lp(MATCH, WRAP))
        catList.layoutManager = LinearLayoutManager(a, LinearLayoutManager.HORIZONTAL, false)
        catList.adapter = catRows
        catList.itemAnimator = null
        catList.isHorizontalScrollBarEnabled = false
        catList.clipToPadding = false
        catList.setPadding(a.dp(2), a.dp(4), a.dp(2), a.dp(4))
        addView(catList, lp(MATCH, WRAP))
        val box = FrameLayout(a)
        grid.layoutManager = GridLayoutManager(a, 6)
        grid.adapter = cards
        grid.itemAnimator = null
        grid.clipToPadding = false
        grid.setPadding(0, a.dp(6), 0, a.dp(30))
        grid.setItemViewCacheSize(18)
        // enough cards kept for reuse that scrolling never builds new ones (it cost 20% of each step)
        grid.recycledViewPool.setMaxRecycledViews(0, Perf.gridPool)
        box.addView(grid, flp(MATCH, MATCH))
        box.addView(msg, flp(MATCH, WRAP, Gravity.CENTER))
        addView(box, lp(MATCH, 0, 1f))
        addView(meta, lp(MATCH, WRAP))
        layoutDirection = L.dir
    }

    private fun load() {
        msg.visibility = View.VISIBLE
        msg.text = loadingText()
        Net.counted = 0
        a.ui.removeCallbacks(countRun); a.ui.postDelayed(countRun, 500)
        a.section(kind) { s, err ->
            a.ui.removeCallbacks(countRun)
            if (s == null) {
                msg.text = "ما قدرنا نحمّلها.\n$err\n\nاضغط OK للمحاولة مرة ثانية"
                msg.isFocusable = true
                msg.setOnClickListener { waitKey = a.lastKeyAt; msg.isFocusable = false; load() }
                arrived()
                return@section
            }
            a.bg({
                val m = LinkedHashMap<String, MutableList<Item>>()
                for (c in s.cats) m[c] = ArrayList()
                for (it in s.items) m.getOrPut(it.cat) { ArrayList() }.add(it)
                m.filterValues { it.isNotEmpty() }
            }) { g ->
                items = s.items
                byCat = g
                refreshCats()
                select(if (cats.contains(CONT)) CONT else ALL)
                arrived()
            }
        }
    }

    /** You came in while it was loading, and have pressed nothing since: the focus goes where you were going. */
    private var waitKey = -1L
    private fun arrived() {
        val go = waitKey == a.lastKeyAt && a.top === home && home.page === this
        waitKey = -1
        if (go) grid.settled { if (home.page === this && a.top === home) focusIn() }
    }

    /** How far it has got, while it loads. */
    private fun loadingText(): String {
        val n = Net.counted
        return (if (kind == "vod") "جاري تحميل الأفلام…" else "جاري تحميل المسلسلات…") +
            if (n > 0) "\n${String.format(java.util.Locale.US, "%,d", n)}" else ""
    }
    private val countRun = object : Runnable {
        override fun run() { if (items.isEmpty()) { msg.text = loadingText(); a.ui.postDelayed(this, 500) } }
    }

    private fun refreshCats() {
        val pk = if (kind == "vod") a.store.positionKeys() else emptySet()
        shownPositions = pk
        val cont = pk.isNotEmpty() && items.any { it.key in pk }
        cats = listOf(ALL) + (if (cont) listOf(CONT) else emptyList()) + byCat.keys
        catRows.items = cats
    }

    private var pending: String? = null
    private val catRun = Runnable { val c = pending; pending = null; if (c != null && c != cat) select(c) }
    private fun applyPending() {
        a.ui.removeCallbacks(catRun)
        val c = pending ?: return
        pending = null
        if (c != cat) select(c, enter = true)
    }

    /**
     * Down from the categories before the one in focus has opened: it opens now, and the focus goes to
     * its first card. (It used to open a moment later, under the card just reached: the card went, and
     * the focus fell to the tabs and opened the home page.)
     */
    override fun onKey(e: KeyEvent): Boolean {
        val f = a.focused() ?: return false
        if (f === grid && e.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) return true   // its cards are changing
        if (e.action != KeyEvent.ACTION_DOWN || e.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return false
        if (f.parent !== catList) return false
        applyPending()
        if (shown.isEmpty()) return true                     // nothing under it: stay
        lastFocus = 0
        if (!grid.hasFocus()) focusGrid(0)
        return true
    }

    override fun onHide() { a.ui.removeCallbacks(catRun); a.ui.removeCallbacks(countRun) }

    private fun catFocus(c: String) {
        pending = c; a.ui.removeCallbacks(catRun); a.ui.postDelayed(catRun, 220)
    }

    private fun select(c: String, enter: Boolean = false) {
        // the cards are about to be replaced: if one has the focus, it goes to the first new one
        val inGrid = enter || grid.hasFocus()
        if (inGrid) { grid.isFocusable = true; grid.descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS; grid.requestFocus() }
        cat = c
        shown = when (c) {
            ALL -> items
            CONT -> items.filter { a.store.position(it.key) > 0 }
            else -> byCat[c] ?: emptyList()
        }
        catRows.refresh()
        cards.items = shown
        grid.scrollToPosition(0)
        title.text = (if (kind == "vod") "الأفلام" else "المسلسلات")
        meta.text = "${iso(c)}  ·  ${shown.size}"
        msg.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        if (shown.isEmpty()) msg.text = "ما فيه شي هنا"
        if (inGrid) grid.settled {
            grid.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS; grid.isFocusable = false
            lastFocus = 0
            if (shown.isEmpty()) catList.getChildAt(0)?.requestFocus() else focusGrid(0)
        }
    }

    private fun focusGrid(i: Int) {
        if (shown.isEmpty()) return
        val idx = i.coerceIn(0, shown.size - 1)
        val lm = grid.layoutManager as GridLayoutManager
        lm.findViewByPosition(idx)?.requestFocus() ?: run {
            lm.scrollToPositionWithOffset(idx, a.dp(40))
            grid.settled { lm.findViewByPosition(idx)?.requestFocus() }
        }
    }

    override fun focusIn() {
        when {
            shown.isNotEmpty() -> focusGrid(lastFocus)
            msg.isFocusable -> msg.requestFocus()                       // «try again»
            catList.childCount > 0 -> (catList.layoutManager?.findViewByPosition(cats.indexOf(cat)) ?: catList.getChildAt(0)).requestFocus()
            else -> { waitKey = a.lastKeyAt; home.focusNav() }         // still loading
        }
    }

    private var shownPositions: Set<String>? = null

    override fun onShow() {
        if (items.isEmpty()) return
        // back from a film: only what you watched can have changed; the whole list (80k on a big
        // provider) is looked at again only when the set of half-watched films changed
        val pk = if (kind == "vod") a.store.positionKeys() else emptySet()
        if (pk != shownPositions) { shownPositions = pk; refreshCats() }
        if (cat == CONT) select(CONT) else if (lastFocus in shown.indices) cards.notifyItemChanged(lastFocus)
    }

    init { load() }                 // after every property above has its value

    override fun onBack(): Boolean {
        val f = a.focused()
        if (f != null && f.parent === grid) {
            (catList.layoutManager as LinearLayoutManager).findViewByPosition(cats.indexOf(cat))?.requestFocus()
                ?: catList.requestFocus()
            return true
        }
        return false
    }
}

class DetailScreen(a: MainActivity, val item: Item) : Screen(a) {
    private var info: Info? = null
    private val title = a.text(iso(item.title), 30f, C.TXT, Fonts.uiBold, lines = 2)
    private val meta = a.text("", 16f, C.MUTED, Fonts.uiMed)
    private val plot = a.text(item.ext["plot"] ?: "", 16f, C.MUTED, lines = 4)
    private val cast = a.text("", 14f, C.DIM, lines = 2)
    private val buttons = a.hbox(12).apply { setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4)); clipToPadding = false; clipChildren = false }
    private val poster = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val epList = TvList(a)
    private val status = a.text("جاري التحميل…", 16f, C.DIM)
    private var season = ""
    private var episodes: List<Item> = emptyList()
    private val epPanel = a.vbox(8)

    // HorizontalScrollView mis-places its content right to left, so the row is laid out
    // left to right with the seasons reversed: season 1 still sits on the right
    private val seasonRow = a.hbox(8).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = (if (L.en) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
    }
    private val seasonScroll = android.widget.HorizontalScrollView(a).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        isHorizontalScrollBarEnabled = false; isFillViewport = true
        addView(seasonRow, android.widget.FrameLayout.LayoutParams(WRAP, WRAP))
    }

    private fun buildSeasons(keys: List<String>) {
        seasonRow.removeAllViews()
        if (!L.en) seasonScroll.post { seasonScroll.scrollTo(seasonScroll.getChildAt(0).width, 0) }   // fullScroll would also move the focus
        for (s in if (L.en) keys else keys.reversed()) {
            seasonRow.addView(a.text("الموسم $s", 16f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
                isFocusable = true; isClickable = true; tag = s
                background = a.focusBg(20, rest = C.SURF2)
                setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8))
                setOnClickListener { showSeason(s) }
                setOnFocusChangeListener { _, has -> if (has && s != season) showSeason(s) }
            })
        }
    }

    private val epRows = Rows<Item>({
        a.hbox(12).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(14)
            setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = a.dp(2) }
            addView(a.text("", 18f, C.DIM, Fonts.numSemi, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow().apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            }, lp(a.dp(36), WRAP))
            val col = a.vbox(3)
            col.addView(a.text("", 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow())
            col.addView(a.text("", 13f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
            addView(col.inRow(), lp(0, WRAP, 1f))
        }
    }) { v, e, pos ->
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = e.num.toString()
        val col = v.getChildAt(1) as LinearLayout
        (col.getChildAt(0) as TextView).text = iso(e.name)
        val p = a.store.position(e.key)
        val d = e.ext["duration"].orEmpty()
        (col.getChildAt(1) as TextView).text = listOfNotNull(
            d.takeIf { it.isNotEmpty() }, if (p > 0) "وقفت عند ${clock(p)}" else null
        ).joinToString("  ·  ")
        v.setOnClickListener { a.push(PlayerScreen(a, e, episodes)) }
    }

    // V3: the picture across the whole screen, the text and buttons on the start side over a shade
    override val view: View = FrameLayout(a).apply {
        setBackgroundColor(C.BG)
        addView(poster, flp(MATCH, MATCH))
        addView(object : View(a) {
            private val p = android.graphics.Paint()
            override fun onDraw(c: android.graphics.Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                p.shader = android.graphics.LinearGradient(w, 0f, w * 0.25f, 0f, 0xF209090B.toInt(), 0x4009090B, android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, p)
                p.shader = android.graphics.LinearGradient(0f, h, 0f, h * 0.4f, C.BG, 0x0009090B, android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, p)
            }
        }, flp(MATCH, MATCH))
        val row = a.hbox(28).apply { setPadding(a.dp(56), a.dp(48), a.dp(56), a.dp(30)); gravity = Gravity.BOTTOM }
        val col = a.vbox(12)
        title.textSize = 34f
        col.addView(title); col.addView(meta); col.addView(plot); col.addView(cast)
        col.addView(buttons)
        col.addView(status)
        if (item.kind == "series") col.addView(seasonScroll, lp(MATCH, WRAP))
        row.addView(col, lp(0, WRAP, 1f))
        if (item.kind == "series") {
            epPanel.panel(22, dark = true)
            epPanel.setPadding(a.dp(10), a.dp(14), a.dp(10), a.dp(10))
            epPanel.addView(a.text("الحلقات", 18f, C.TXT, Fonts.uiBold).apply { setPadding(a.dp(12), 0, a.dp(12), a.dp(4)) })
            epList.layoutManager = LinearLayoutManager(a)
            epList.adapter = epRows
            epList.itemAnimator = null
            epPanel.addView(epList, lp(MATCH, 0, 1f))
            row.addView(epPanel, lp(a.dp(360), MATCH))
        } else row.addView(View(a), lp(a.dp(300), 1))       // the picture shows on the end side
        addView(row, flp(MATCH, MATCH))
        layoutDirection = L.dir
    }

    init {
        Perf.backdropPx(a).takeIf { it > 0 }?.let { Images.load(poster, item.logo, it / 2) }
        meta.text = metaLine(item.year, item.rating, "", "")
        val src = a.source
        if (src != null) {
            a.io({ if (item.kind == "series") src.seriesInfo(item) else src.vodInfo(item) }) { r -> loaded(r) }
        }
        if (item.kind == "vod") makeButtons()
    }

    private fun metaLine(year: String, rating: String, duration: String, genre: String) =
        listOf(year, if (rating.isNotEmpty()) "★ $rating" else "", duration, genre)
            .filter { it.isNotBlank() }.joinToString("   ·   ") { iso(it) }

    private fun loaded(r: Info?) {
        info = r
        if (r == null) {
            status.text = if (item.kind == "series") "ما قدرنا نجيب الحلقات. ارجع وجرّب مرة ثانية" else ""
            status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
            return
        }
        meta.text = metaLine(r.year, r.rating, r.duration, r.genre)
        if (r.plot.isNotEmpty()) plot.text = r.plot
        cast.text = if (r.cast.isNotEmpty()) "بطولة: ${r.cast}" else ""
        val px = Perf.backdropPx(a)
        (r.backdrop.ifEmpty { r.poster }).let { u -> if (px > 0 && u.isNotEmpty() && u != item.logo) Images.load(poster, u, px / 2) }
        if (item.kind == "series") {
            if (r.seasons.isEmpty()) {
                status.text = "ما فيه حلقات لهذا المسلسل عند المزوّد"; return
            }
            status.visibility = View.GONE
            buildSeasons(r.seasons.keys.toList())
            // start at the season you were watching
            val watching = r.seasons.entries.firstOrNull { (_, eps) -> eps.any { a.store.position(it.key) > 0 } }?.key
            showSeason(watching ?: r.seasons.keys.first())
            epList.post { focusEpisode() }
        } else status.visibility = View.GONE
    }

    private fun showSeason(s: String) {
        season = s
        episodes = info?.seasons?.get(s) ?: emptyList()
        for (i in 0 until seasonRow.childCount) seasonRow.getChildAt(i).let { it.isActivated = it.tag == s }
        epRows.items = episodes
    }

    private fun focusEpisode() {
        val i = episodes.indexOfFirst { a.store.position(it.key) > 0 }.coerceAtLeast(0)
        val lm = epList.layoutManager as LinearLayoutManager
        lm.scrollToPosition(i)
        epList.post { lm.findViewByPosition(i)?.requestFocus() }
    }

    private fun makeButtons() {
        buttons.removeAllViews()
        val p = a.store.position(item.key)
        if (p > 0) {
            buttons.addView(a.button("أكمل من ${clock(p)}", primary = true) { a.push(PlayerScreen(a, item, emptyList(), p)) })
            buttons.addView(a.button("من البداية") { a.push(PlayerScreen(a, item, emptyList(), 0)) })
        } else buttons.addView(a.button("تشغيل", primary = true) { a.push(PlayerScreen(a, item, emptyList(), 0)) })
        val fav = a.store.isFav(item)
        buttons.addView(a.button(if (fav) "✓ في المفضلة" else "إضافة للمفضلة") {
            val on = a.store.toggleFav(item)
            a.toast(if (on) "✓  أُضيف ${item.title} إلى المفضلة" else "✓  أُزيل ${item.title} من المفضلة")
            val i = buttons.indexOfChild(a.focused()); makeButtons(); buttons.getChildAt(i)?.requestFocus()
        })
    }

    override fun onShow() {
        a.hideVideo()
        a.ambient.show(item.logo)
        if (item.kind == "vod") {
            makeButtons(); view.post { buttons.getChildAt(0)?.requestFocus() }
        } else epRows.refresh()
    }

    override fun onKey(e: KeyEvent) = false
}
