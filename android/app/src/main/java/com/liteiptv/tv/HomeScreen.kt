package com.liteiptv.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

abstract class Page(val home: HomeScreen) {
    val a: MainActivity get() = home.a
    abstract val view: View
    open fun onShow() {}
    open fun onHide() {}
    open fun onKey(e: KeyEvent): Boolean = false
    open fun onBack(): Boolean = false
    open fun onPlayer(state: Int, error: String?) {}
    abstract fun focusIn()
}

class HomeScreen(a: MainActivity) : Screen(a) {
    private val pages = LinkedHashMap<String, Page>()
    private val tabs = LinkedHashMap<String, TextView>()
    private val body = FrameLayout(a)
    var page: Page? = null
        private set
    private var pageKey = ""

    override val view: View = a.vbox().apply {
        val nav = FrameLayout(a)
        val brand = a.hbox(10).apply {
            addView(ImageView(a).apply { setImageResource(R.mipmap.ic_launcher) }, lp(a.dp(34), a.dp(34)))
        }
        nav.addView(brand, flp(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        val pill = a.hbox(4).apply {
            background = a.glass(28)
            setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6))
        }
        for ((k, label) in listOf("live" to "مباشر", "vod" to "أفلام", "series" to "مسلسلات", "follow" to "تابِع", "search" to "بحث", "account" to "الحساب")) {
            val t = a.text(label, 17f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
                isFocusable = true; isClickable = true
                gravity = Gravity.CENTER
                background = a.focusBg(22)
                setPadding(a.dp(20), a.dp(8), a.dp(20), a.dp(8))
                setOnClickListener { show(k, focus = true) }
                // Android also parks the focus here for a moment when the screen comes back:
                // switch only if it stays, so returning from a film does not jump to «مباشر»
                setOnFocusChangeListener { v, has ->
                    if (has && k != pageKey) a.ui.postDelayed({
                        if (v.hasFocus() && k != pageKey && a.top === this@HomeScreen) show(k, focus = false)
                    }, 200)
                }
            }
            tabs[k] = t
            pill.addView(t)
        }
        nav.addView(pill, flp(WRAP, WRAP, Gravity.CENTER))
        addView(nav, lp(MATCH, WRAP).apply { setMargins(a.dp(28), a.dp(18), a.dp(28), a.dp(10)) })
        addView(body, lp(MATCH, 0, 1f))
    }

    init {
        show("live", focus = true)
    }

    private fun make(k: String): Page = when (k) {
        "live" -> LivePage(this)
        "vod" -> GridPage(this, "vod")
        "series" -> GridPage(this, "series")
        "search" -> SearchPage(this)
        "follow" -> FollowPage(this)
        else -> AccountPage(this)
    }

    fun show(k: String, focus: Boolean) {
        if (k != pageKey) {
            page?.let { it.onHide(); it.view.visibility = View.GONE }
            val p = pages.getOrPut(k) { make(k).also { body.addView(it.view, flp(MATCH, MATCH)) } }
            pageKey = k; page = p
            p.view.visibility = View.VISIBLE
            tabs.forEach { (kk, t) -> t.isActivated = kk == k }
            p.onShow()
        }
        if (focus) page?.view?.post { page?.focusIn() }
    }

    fun focusNav() {
        tabs[pageKey]?.requestFocus()
    }

    fun inNav(): Boolean = tabs.values.any { it.hasFocus() }

    override fun onShow() {
        page?.onShow()
        // back from full screen or a film page: the focus returns to what you opened
        page?.view?.post { page?.focusIn() }
    }

    override fun onHide() {
        page?.onHide()
    }

    override fun onKey(e: KeyEvent) = page?.onKey(e) ?: false

    override fun onBack(): Boolean {
        if (page?.onBack() == true) return true
        if (!inNav()) {
            focusNav(); return true
        }
        if (pageKey != "live") {
            show("live", focus = true); return true
        }
        return false
    }

    override fun onPlayer(state: Int, error: String?) {
        page?.onPlayer(state, error)
    }
}

/** The thin «how far into this programme» line. Fills from the right in Arabic. */
class ProgressLine(ctx: Context) : View(ctx) {
    var fraction = 0f
        set(v) {
            field = v.coerceIn(0f, 1f); invalidate()
        }
    var color = C.ACC
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        p.color = 0x33FFFFFF
        r.set(0f, 0f, width.toFloat(), h); c.drawRoundRect(r, h / 2, h / 2, p)
        if (fraction <= 0f) return
        p.color = color
        val w = width * fraction
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        if (rtl) r.set(width - w, 0f, width.toFloat(), h) else r.set(0f, 0f, w, h)
        c.drawRoundRect(r, h / 2, h / 2, p)
    }
}

class LivePage(home: HomeScreen) : Page(home) {
    private val ALL = "كل القنوات"
    private val FAV = "المفضلة"
    private val RECENT = "شاهدتها مؤخراً"
    private var items: List<Item> = emptyList()
    private var byCat: Map<String, List<Item>> = emptyMap()
    private var cats: List<String> = emptyList()
    private var cat = ""
    private var shown: List<Item> = emptyList()
    private var focused: Item? = null
    private val epg get() = a.epg
    private var started = false

    private val catList = RecyclerView(a)
    private val chList = RecyclerView(a)
    private val loadingText = a.text("جاري تحميل القنوات…", 18f, C.MUTED, lines = 4).apply { gravity = Gravity.CENTER }
    private val chHead = a.text("", 15f, C.DIM, Fonts.uiSemi)
    val preview = FrameLayout(a)
    private val hint = a.text("", 16f, C.TXT, Fonts.uiMed, lines = 4).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = a.glass(16, Glass.DARK)
        setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
    }
    private val iName = a.text("", 22f, C.TXT, Fonts.uiBold)
    private val iLive = a.text("الآن", 13f, C.ON_ACC, Fonts.uiBold).apply {
        background = rr(C.RED, a.dpf(8f)); setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(3))
    }
    private val iTime = a.text("", 14f, C.MUTED, Fonts.num)
    private val iNow = a.text("", 18f, C.TXT, Fonts.uiSemi, lines = 2)
    private val iBar = ProgressLine(a)
    private val iNext = a.text("", 15f, C.MUTED, lines = 1)
    private val iDesc = a.text("", 14f, C.DIM, lines = 3)
    // «قنواتك»: favourites, or what was watched lately, one press away
    private val shelfHead = a.text("", 15f, C.MUTED, Fonts.uiSemi)
    private val shelfRow = a.hbox(10).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6)) }
    private val shelfScroll = android.widget.HorizontalScrollView(a).apply {
        isHorizontalScrollBarEnabled = false; isFocusable = false; clipToPadding = false
        layoutDirection = View.LAYOUT_DIRECTION_LTR; isFillViewport = true
        addView(shelfRow, android.widget.FrameLayout.LayoutParams(WRAP, MATCH))
    }
    private val nowRow = a.hbox(10)
    private val numEntry = a.text("", 40f, C.TXT, Fonts.numSemi).apply {
        background = a.glass(20, Glass.DARK); setPadding(a.dp(22), a.dp(8), a.dp(22), a.dp(8))
        visibility = View.GONE
    }

    private val catRows = Rows<String>({ parent ->
        a.text("", 16f, C.TXT, Fonts.uiMed, focusAware = true).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(14)
            setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = a.dp(2) }
        }
    }) { v, c, _ ->
        v as TextView
        v.text = iso(c)
        v.isActivated = c == cat
        v.setOnClickListener { selectCat(c); chList.post { focusChannel(0) } }
        v.setOnFocusChangeListener { _, has -> if (has) catFocus(c) }
    }

    private val chRows = Rows<Item>({ parent -> channelRow() }) { v, it, _ -> bindChannel(v, it) }

    override val view: View = a.hbox().apply {
        setPadding(a.dp(28), a.dp(6), a.dp(28), a.dp(24))
        // categories (start side: right in Arabic)
        val catPanel = FrameLayout(a).apply { panel(24); setPadding(a.dp(10), a.dp(12), a.dp(10), a.dp(12)) }
        catList.layoutManager = LinearLayoutManager(a)
        catList.adapter = catRows
        catList.itemAnimator = null
        catList.isVerticalScrollBarEnabled = false
        catPanel.addView(catList, flp(MATCH, MATCH))
        addView(catPanel, lp(a.dp(210), MATCH).apply { marginEnd = a.dp(14) })
        // channels
        val chPanel = a.vbox(8).apply { panel(24); setPadding(a.dp(10), a.dp(14), a.dp(10), a.dp(10)) }
        chPanel.addView(chHead, lp(MATCH, WRAP).apply { marginStart = a.dp(12) })
        val chBox = FrameLayout(a)
        chList.layoutManager = LinearLayoutManager(a)
        chList.adapter = chRows
        chList.itemAnimator = null
        chList.setItemViewCacheSize(20)
        chBox.addView(chList, flp(MATCH, MATCH))
        chBox.addView(loadingText, flp(MATCH, WRAP, Gravity.CENTER))
        chPanel.addView(chBox, lp(MATCH, 0, 1f))
        addView(chPanel, lp(0, MATCH, 1f).apply { marginEnd = a.dp(14) })
        // preview + programme
        val info = a.vbox(10).apply { panel(24); setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(16)) }
        preview.background = a.glass(16, Glass.CLEAR)
        preview.addView(hint, flp(WRAP, WRAP, Gravity.CENTER).apply { setMargins(a.dp(14), a.dp(14), a.dp(14), a.dp(14)) })
        info.addView(preview, lp(a.dp(336), a.dp(189)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val txt = a.vbox(8).apply { setPadding(a.dp(6), a.dp(4), a.dp(6), 0) }
        txt.addView(iName)
        nowRow.addView(iLive); nowRow.addView(iTime)
        txt.addView(nowRow)
        txt.addView(iNow)
        txt.addView(iBar, lp(MATCH, a.dp(4)))
        txt.addView(iNext)
        info.addView(txt, lp(MATCH, 0, 1f))
        info.addView(shelfHead, lp(MATCH, WRAP).apply { marginStart = a.dp(6) })
        info.addView(shelfScroll, lp(MATCH, a.dp(90)))
        addView(info, lp(a.dp(400), MATCH))
        // number typed on the remote
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    init {
        (a.root).addView(numEntry, flp(WRAP, WRAP, Gravity.TOP or Gravity.LEFT).apply { setMargins(a.dp(40), a.dp(40), 0, 0) })
        showInfo(null)
        load()
    }

    private fun load() {
        loadingText.visibility = View.VISIBLE
        loadingText.text = "جاري تحميل القنوات…"
        a.section("live") { s, err ->
            if (s == null) {
                loadingText.text = "ما قدرنا نحمّل القنوات.\n$err\n\nاضغط OK للمحاولة مرة ثانية"
                loadingText.isFocusable = true
                loadingText.setOnClickListener { loadingText.isFocusable = false; load() }
                loadingText.requestFocus()
                return@section
            }
            a.bg({ groupByCat(s) to s.items.associateBy { it.key } }) { (g, k) -> byKey = k; ready(s, g) }
        }
    }

    private fun ready(s: Section, g: Map<String, List<Item>>) {
        run {
            loadingText.visibility = View.GONE
            items = s.items
            byCat = g
            cats = listOf(ALL, FAV, RECENT) + byCat.keys
            catRows.items = cats
            selectCat(if (a.store.favs.isNotEmpty()) FAV else ALL)
            // pick up where you left off: last channel plays in the preview
            if (!started) {
                started = true
                val last = a.store.lastChannel?.let { k -> items.firstOrNull { it.key == k } }
                if (last != null && a.current == null) {
                    a.play(last)
                    val i = shown.indexOf(last)
                    if (i >= 0) chList.scrollToPosition(i)
                }
                showInfo(last ?: shown.firstOrNull())
                bindShelf()
                if (a.top === home && home.page === this) focusIn()
                placeVideo()
            }
        }
    }

    private var byKey: Map<String, Item> = emptyMap()

    private fun groupByCat(s: Section): Map<String, List<Item>> {
        val m = LinkedHashMap<String, MutableList<Item>>()
        for (c in s.cats) m[c] = ArrayList()
        for (it in s.items) m.getOrPut(it.cat) { ArrayList() }.add(it)
        return m.filterValues { it.isNotEmpty() }
    }

    private fun listFor(c: String): List<Item> = when (c) {
        ALL -> items
        FAV -> a.store.favs.mapNotNull { byKey[it] }
        RECENT -> a.store.recent.mapNotNull { byKey[it] }
        else -> byCat[c] ?: emptyList()
    }

    private var catPending: String? = null
    private val catRun = Runnable { catPending?.let { if (it != cat) selectCat(it) } }
    private fun catFocus(c: String) {
        catPending = c
        a.ui.removeCallbacks(catRun)
        a.ui.postDelayed(catRun, 220)
    }

    private fun selectCat(c: String) {
        cat = c
        shown = listFor(c)
        catRows.refresh()
        chRows.items = shown
        chList.scrollToPosition(0)
        chHead.text = "${iso(c)}  ·  ${shown.size}"
        if (shown.isEmpty()) {
            loadingText.visibility = View.VISIBLE
            loadingText.text = when (c) {
                FAV -> "ما عندك قنوات مفضلة.\nوقف على قناة واضغط زر القائمة ☰"
                RECENT -> "ما شاهدت شي للحين"
                else -> "ما فيه قنوات هنا"
            }
        } else loadingText.visibility = View.GONE
    }

    private fun channelRow(): View = a.hbox(12).apply {
        isFocusable = true; isClickable = true; isLongClickable = true
        background = a.focusBg(14)
        setPadding(a.dp(12), a.dp(5), a.dp(12), a.dp(5))
        layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(70)).apply { bottomMargin = a.dp(2) }
        addView(a.text("", 15f, C.DIM, Fonts.num, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow().apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, lp(a.dp(42), WRAP))
        addView(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, lp(a.dp(40), a.dp(40)))
        val col = a.vbox(3)
        col.addView(a.text("", 17f, C.TXT, Fonts.uiSemi, focusAware = true).inRow())
        col.addView(a.text("", 13f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
        col.inRow()
        addView(col, lp(0, WRAP, 1f))
        addView(a.text("★", 16f, C.GOLD, focusAware = true, focusedColor = 0xFF9A6B00.toInt()).inRow())
    }

    private fun bindChannel(v: View, it: Item) {
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = it.num.toString()
        Images.load(v.getChildAt(1) as ImageView, it.logo, a.dp(40))
        val col = v.getChildAt(2) as LinearLayout
        (col.getChildAt(0) as TextView).text = iso(it.title)
        val now = epg[it.key]?.second?.firstOrNull { p -> p.stop > System.currentTimeMillis() / 1000 }
        (col.getChildAt(1) as TextView).text =
            listOf(iso(it.tag), if (it.variants.size > 1) "${it.variants.size} نسخ" else "",
                iso(now?.title ?: if (it.variants.size > 1) "" else it.cat))
                .filter { s -> s.isNotEmpty() }.joinToString("  ·  ")
        v.getChildAt(3).visibility = if (a.store.isFav(it)) View.VISIBLE else View.GONE
        v.isActivated = a.current?.key == it.key
        v.setOnClickListener { _ -> click(it) }
        v.setOnLongClickListener { _ -> fav(it); true }
        v.setOnFocusChangeListener { _, has -> if (has) channelFocus(it) }
    }

    private fun click(it: Item) {
        if (a.current?.key == it.key && a.playError == null) {
            a.push(PlayerScreen(a, it, shown))
        } else {
            a.play(it)
            placeVideo()
            chRows.refresh()
            showInfo(it)
        }
    }

    private fun fav(it: Item) {
        val on = a.store.toggleFav(it)
        a.toast(if (on) "انضافت ${it.title} للمفضلة" else "انشالت ${it.title} من المفضلة")
        val keep = a.focused()
        bindShelf()
        if (keep != null && keep.isAttachedToWindow && keep.parent != null) keep.requestFocus()
        if (cat == FAV) {
            val f = a.focused()
            selectCat(FAV)
            if (f != null && shown.isNotEmpty()) chList.post { focusChannel(0) }
        } else chRows.refresh()
    }

    private val focusRun = Runnable { focused?.let { showInfo(it); fetchEpg(it) } }
    private fun channelFocus(it: Item) {
        focused = it
        a.ui.removeCallbacks(focusRun)
        a.ui.postDelayed(focusRun, 280)
    }

    private fun fetchEpg(it: Item) {
        val c = epg[it.key]
        val now = System.currentTimeMillis() / 1000
        if (c != null && now - c.first < 600) return
        val src = a.source ?: return
        epg[it.key] = now to (c?.second ?: emptyList())   // one request at a time per channel
        a.io({ src.shortEpg(it) }) { r ->
            if (r == null) return@io
            epg[it.key] = now to r
            if (focused === it || a.current === it) showInfo(it)
            val i = shown.indexOf(it)
            if (i >= 0) chRows.notifyItemChanged(i)
        }
    }

    private fun bindShelf() {
        val favs = a.store.favs.mapNotNull { byKey[it] }
        val list = favs.ifEmpty { a.store.recent.mapNotNull { byKey[it] } }.take(12)
        shelfHead.text = if (favs.isNotEmpty()) "قنواتك المفضلة" else if (list.isNotEmpty()) "شاهدتها مؤخراً" else ""
        shelfHead.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        shelfScroll.visibility = shelfHead.visibility
        shelfRow.removeAllViews()
        for (it in list.asReversed()) {          // reversed in an LTR row: the first sits on the right
            val tile = FrameLayout(a).apply {
                isFocusable = true; isClickable = true
                background = a.glassState(18, rest = Glass.RAISED)
                setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8))
                addView(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; Images.load(this, it.logo, a.dp(56)) },
                    flp(a.dp(44), a.dp(40), Gravity.CENTER_HORIZONTAL or Gravity.TOP))
                addView(a.text(it.num.toString(), 13f, C.MUTED, Fonts.numSemi, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow(),
                    flp(WRAP, WRAP, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
                setOnClickListener { _ -> click(it) }
                setOnFocusChangeListener { _, has -> if (has) { showInfo(it); fetchEpg(it) } }
                scaleOnFocus(1.06f)
            }
            shelfRow.addView(tile, lp(a.dp(76), a.dp(76)))
        }
        shelfScroll.post { shelfScroll.scrollTo(shelfRow.width, 0) }   // fullScroll would also move the focus
    }

    private fun showInfo(it: Item?) {
        if (it == null) {
            iName.text = ""; nowRow.visibility = View.GONE; iNow.text = ""; iBar.visibility = View.GONE
            iNext.text = ""; iDesc.text = ""
            updateOverlay(); return
        }
        iName.text = iso(it.title)
        a.ambient.show(it.logo)
        val now = System.currentTimeMillis() / 1000
        val ps = epg[it.key]?.second.orEmpty().filter { p -> p.stop > now }
        val cur = ps.firstOrNull { p -> p.start <= now }
        val next = ps.firstOrNull { p -> p.start > now }
        nowRow.visibility = if (cur != null) View.VISIBLE else View.GONE
        if (cur != null) {
            iTime.text = iso("${hhmm(cur.start)} – ${hhmm(cur.stop)}")
            iNow.text = cur.title
            iBar.visibility = View.VISIBLE
            iBar.fraction = (now - cur.start).toFloat() / (cur.stop - cur.start)
            iDesc.text = cur.desc
        } else {
            iNow.text = ""
            iBar.visibility = View.GONE
            iDesc.text = if (epg.containsKey(it.key)) "ما فيه دليل برامج لهذي القناة" else ""
        }
        iNext.text = if (next != null) "بعدها ${iso(hhmm(next.start))}  ${next.title}" else ""
        updateOverlay()
    }

    private fun updateOverlay(state: Int = a.player.playbackState) {
        val err = a.playError
        val t = when {
            a.current == null -> "وقف على قناة واضغط OK عشان تشتغل هنا"
            err != null -> err
            state == Player.STATE_BUFFERING -> "جاري التحميل…"
            else -> ""
        }
        hint.text = t
        hint.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onPlayer(state: Int, error: String?) = updateOverlay(state)

    fun placeVideo() {
        preview.post {
            if (a.top === home && home.page === this && a.current != null) a.showVideo(preview) else a.hideVideo()
        }
    }

    private fun focusChannel(i: Int) {
        if (shown.isEmpty()) {
            catList.requestFocus(); return
        }
        val idx = i.coerceIn(0, shown.size - 1)
        val lm = chList.layoutManager as LinearLayoutManager
        val v = lm.findViewByPosition(idx)
        if (v != null) v.requestFocus() else {
            lm.scrollToPositionWithOffset(idx, a.dp(120))
            chList.post { lm.findViewByPosition(idx)?.requestFocus() }
        }
    }

    override fun focusIn() {
        val i = a.current?.let { c -> shown.indexOfFirst { it.key == c.key } } ?: -1
        if (shown.isNotEmpty()) focusChannel(if (i >= 0) i else 0) else catList.requestFocus()
    }

    override fun onShow() {
        if (items.isNotEmpty()) {
            if (cat == FAV || cat == RECENT) selectCat(cat) else chRows.refresh()
            bindShelf()
        }
        val c = a.current
        if (c != null && c.kind != "live") a.stop()
        if (a.current == null && lastLive != null) a.play(lastLive!!)
        placeVideo()
        a.current?.let { showInfo(it) }
    }

    private var lastLive: Item? = null
    override fun onHide() {
        a.ui.removeCallbacks(focusRun)
        numEntry.visibility = View.GONE
        if (a.top !is PlayerScreen) {             // leaving for another page: stop the stream
            lastLive = a.current?.takeIf { it.kind == "live" }
            a.stop()
        }
    }

    // channel number typed on the remote
    private var typed = ""
    private val jump = Runnable {
        val n = typed.toIntOrNull(); typed = ""; numEntry.visibility = View.GONE
        val it = items.firstOrNull { x -> x.num == n }
        if (it == null) a.toast("ما فيه قناة برقم $n") else {
            if (!shown.contains(it)) selectCat(ALL)
            a.play(it); placeVideo(); showInfo(it); chRows.refresh()
            chList.post { focusChannel(shown.indexOf(it)) }
        }
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return false
        val k = e.keyCode
        if (k in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 && items.isNotEmpty()) {
            if (typed.length < 5) typed += (k - KeyEvent.KEYCODE_0).toString()
            numEntry.text = typed; numEntry.visibility = View.VISIBLE
            a.ui.removeCallbacks(jump); a.ui.postDelayed(jump, 1500)
            return true
        }
        if (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_BOOKMARK) {
            val f = a.focused()
            if (f != null && f.parent === chList) {
                val pos = chList.getChildAdapterPosition(f)
                if (pos in shown.indices) fav(shown[pos])
                return true
            }
        }
        if (k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            val c = a.current ?: return false
            val i = shown.indexOfFirst { it.key == c.key }
            if (i < 0 || shown.isEmpty()) return false
            val n = shown[(i + (if (k == KeyEvent.KEYCODE_CHANNEL_UP) -1 else 1) + shown.size) % shown.size]
            a.play(n); showInfo(n); chRows.refresh()
            return true
        }
        return false
    }

    override fun onBack(): Boolean {
        val f = a.focused()
        if (f != null && f.parent === chList) {
            // back from the channels goes to the categories first
            val i = cats.indexOf(cat)
            (catList.layoutManager as LinearLayoutManager).findViewByPosition(i)?.requestFocus() ?: catList.requestFocus()
            return true
        }
        return false
    }
}
