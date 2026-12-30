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
                    // only when you moved here with a key: a list that redraws can drop the focus here too
                    val byKey = android.os.SystemClock.uptimeMillis() - a.lastKeyAt < 600
                    if (has && byKey && k != pageKey) a.ui.postDelayed({
                        if (v.hasFocus() && k != pageKey && a.top === this@HomeScreen) show(k, focus = false)
                    }, 200)
                }
            }
            tabs[k] = t
            pill.addView(t)
        }
        nav.addView(pill, flp(WRAP, WRAP, Gravity.CENTER))
        addView(nav, lp(MATCH, WRAP).apply { setMargins(a.dp(48), a.dp(22), a.dp(48), a.dp(14)) })
        body.setPadding(a.dp(48), 0, a.dp(48), a.dp(26))      // TVs crop the edges: keep everything inside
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
    private var byKey: Map<String, Item> = emptyMap()
    private var cats: List<String> = emptyList()
    private var cat = ""
    private var shown: List<Item> = emptyList()
    private val epg get() = a.epg
    private var lastWatched: String? = null

    private val catList = RecyclerView(a)
    private val chList = RecyclerView(a)
    private val loadingText = a.text("جاري تحميل القنوات…", 18f, C.MUTED, lines = 4).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
    }
    private val chHead = a.text("", 17f, C.TXT, Fonts.uiBold)
    private val chCount = a.text("", 14f, C.DIM, Fonts.num)
    private val numEntry = a.text("", 40f, C.TXT, Fonts.numSemi).apply {
        background = a.glass(20, Glass.DARK); setPadding(a.dp(22), a.dp(8), a.dp(22), a.dp(8))
        visibility = View.GONE
    }

    private val catRows = Rows<String>({ _ ->
        a.text("", 16f, C.TXT, Fonts.uiMed, focusAware = true).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(14)
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = a.dp(2) }
        }
    }) { v, c, _ ->
        v as TextView
        v.text = iso(c)
        v.isActivated = c == cat
        v.setOnClickListener { selectCat(c); chList.post { focusChannel(0) } }
        v.setOnFocusChangeListener { _, has -> if (has) catFocus(c) }
    }

    private val chRows = Rows<Item>({ channelRow() }) { v, it, _ -> bindChannel(v, it) }

    // two columns, nothing else: categories (narrow, start side) and channels (wide). Each channel row
    // carries what is on now, so there is no third column to read. OK opens the channel full screen.
    override val view: View = FrameLayout(a).apply {
        val row = a.hbox(16).apply { gravity = Gravity.TOP }
        val catPanel = FrameLayout(a).apply { panel(24); setPadding(a.dp(10), a.dp(12), a.dp(10), a.dp(12)) }
        catList.layoutManager = LinearLayoutManager(a)
        catList.adapter = catRows
        catList.itemAnimator = null
        catList.isVerticalScrollBarEnabled = false
        catPanel.addView(catList, flp(MATCH, MATCH))
        row.addView(catPanel, lp(0, MATCH, 0.27f))
        val chPanel = a.vbox(6).apply { panel(24); setPadding(a.dp(12), a.dp(14), a.dp(12), a.dp(8)) }
        val head = a.hbox(10).apply { setPadding(a.dp(10), 0, a.dp(10), a.dp(4)) }
        head.addView(chHead, lp(0, WRAP, 1f)); head.addView(chCount)
        chPanel.addView(head, lp(MATCH, WRAP))
        val chBox = FrameLayout(a)
        chList.layoutManager = LinearLayoutManager(a)
        chList.adapter = chRows
        chList.itemAnimator = null
        chList.setItemViewCacheSize(20)
        chBox.addView(chList, flp(MATCH, MATCH))
        chBox.addView(loadingText, flp(MATCH, WRAP, Gravity.CENTER))
        chPanel.addView(chBox, lp(MATCH, 0, 1f))
        chPanel.addView(a.text("${iso("OK")} شاهد   ·   ☰ مفضلة   ·   الأرقام: رقم القناة   ·   رجوع: التصنيفات", 13f, C.DIM).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0, a.dp(4), 0, 0)
        }, lp(MATCH, WRAP))
        row.addView(chPanel, lp(0, MATCH, 0.73f))
        addView(row, flp(MATCH, MATCH))
        addView(numEntry, flp(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(a.dp(20), a.dp(16), a.dp(20), 0) })
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    init { load() }

    private fun load() {
        loadingText.visibility = View.VISIBLE
        loadingText.isFocusable = false
        loadingText.text = "جاري تحميل القنوات…"
        a.section("live") { s, err ->
            if (s == null) {
                loadingText.text = "ما قدرنا نحمّل القنوات.\n$err\n\nاضغط OK للمحاولة مرة ثانية"
                loadingText.isFocusable = true
                loadingText.setOnClickListener { load() }
                loadingText.requestFocus()
                return@section
            }
            a.bg({ group(s) to s.items.associateBy { it.key } }) { (g, k) ->
                items = s.items; byCat = g; byKey = k
                loadingText.visibility = View.GONE
                cats = listOf(ALL, FAV, RECENT) + byCat.keys
                catRows.items = cats
                selectCat(if (a.store.favs.isNotEmpty()) FAV else ALL)
                if (a.top === home && home.page === this) focusIn()
            }
        }
    }

    private fun group(s: Section): Map<String, List<Item>> {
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
        a.ui.postDelayed(catRun, 250)
    }

    private fun selectCat(c: String) {
        cat = c
        shown = listFor(c)
        catRows.refresh()
        chRows.items = shown
        chList.scrollToPosition(0)
        chHead.text = iso(c)
        chCount.text = if (shown.isEmpty()) "" else "${shown.size}"
        if (shown.isEmpty()) {
            loadingText.visibility = View.VISIBLE
            loadingText.text = when (c) {
                FAV -> "ما عندك قنوات مفضلة.\nوقف على قناة واضغط زر القائمة ☰"
                RECENT -> "ما شاهدت شي للحين"
                else -> "ما فيه قنوات هنا"
            }
        } else loadingText.visibility = View.GONE
    }

    private fun channelRow(): View = a.hbox(14).apply {
        isFocusable = true; isClickable = true; isLongClickable = true
        background = a.focusBg(16)
        setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(6))
        layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(74)).apply { bottomMargin = a.dp(2) }
        addView(a.text("", 16f, C.DIM, Fonts.numSemi, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow().apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, lp(a.dp(46), WRAP))
        addView(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, lp(a.dp(46), a.dp(46)))
        val col = a.vbox(4)
        col.addView(a.text("", 18f, C.TXT, Fonts.uiSemi, focusAware = true).inRow())
        col.addView(a.text("", 14f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
        col.inRow()
        addView(col, lp(0, WRAP, 1f))
        addView(a.text("★", 17f, C.GOLD, focusAware = true, focusedColor = 0xFF9A6B00.toInt()).inRow())
        addView(a.text("", 14f, C.MUTED, Fonts.num, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow().apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_END
        }, lp(a.dp(110), WRAP))
    }

    private fun bindChannel(v: View, it: Item) {
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = it.num.toString()
        Images.load(v.getChildAt(1) as ImageView, it.logo, a.dp(46))
        val col = v.getChildAt(2) as LinearLayout
        (col.getChildAt(0) as TextView).text = iso(it.title)
        val t = System.currentTimeMillis() / 1000
        val now = epg[it.key]?.second?.firstOrNull { p -> p.start <= t && p.stop > t }
        val tags = listOf(iso(it.tag), if (it.variants.size > 1) "${it.variants.size} نسخ" else "").filter { s -> s.isNotEmpty() }
        (col.getChildAt(1) as TextView).text = if (now != null) (tags + now.title).joinToString("  ·  ")
            else (tags + iso(it.cat)).joinToString("  ·  ")
        v.getChildAt(3).visibility = if (a.store.isFav(it)) View.VISIBLE else View.GONE
        (v.getChildAt(4) as TextView).text = if (now != null) "باقي ${minutes(((now.stop - t) / 60).toInt().coerceAtLeast(1))}" else ""
        v.isActivated = lastWatched == it.key
        v.setOnClickListener { _ -> watch(it) }
        v.setOnLongClickListener { _ -> fav(it); true }
        v.setOnFocusChangeListener { _, has -> if (has) channelFocus(it) }
    }

    private fun watch(it: Item) {
        lastWatched = it.key
        a.play(it)
        a.push(PlayerScreen(a, it, shown))
    }

    private fun fav(it: Item) {
        val on = a.store.toggleFav(it)
        a.toast(if (on) "انضافت ${it.title} للمفضلة" else "انشالت ${it.title} من المفضلة")
        if (cat == FAV) {
            selectCat(FAV)
            if (shown.isNotEmpty()) chList.post { focusChannel(0) } else catList.requestFocus()
        } else chRows.refresh()
    }

    // what is on: asked for the channel you stop on (one request at a time, kept 10 minutes)
    private var focusedItem: Item? = null
    private val focusRun = Runnable { focusedItem?.let { fetchEpg(it) } }
    private fun channelFocus(it: Item) {
        focusedItem = it
        a.ui.removeCallbacks(focusRun)
        a.ui.postDelayed(focusRun, 300)
    }

    private fun fetchEpg(it: Item) {
        val c = epg[it.key]
        val now = System.currentTimeMillis() / 1000
        if (c != null && now - c.first < 600) return
        val src = a.source ?: return
        epg[it.key] = now to (c?.second ?: emptyList())
        a.io({ src.shortEpg(it) }) { r ->
            if (r == null) return@io
            epg[it.key] = now to r
            val i = shown.indexOf(it)
            if (i >= 0) chRows.notifyItemChanged(i)
        }
    }

    private fun focusChannel(i: Int) {
        if (shown.isEmpty()) { catList.requestFocus(); return }
        val idx = i.coerceIn(0, shown.size - 1)
        val lm = chList.layoutManager as LinearLayoutManager
        val v = lm.findViewByPosition(idx)
        if (v != null) v.requestFocus() else {
            lm.scrollToPositionWithOffset(idx, a.dp(140))
            chList.post { lm.findViewByPosition(idx)?.requestFocus() }
        }
    }

    override fun focusIn() {
        val i = lastWatched?.let { k -> shown.indexOfFirst { it.key == k } } ?: -1
        if (shown.isNotEmpty()) focusChannel(if (i >= 0) i else 0) else catList.requestFocus()
    }

    override fun onShow() {
        a.hideVideo()
        a.ambient.show(null)
        // back from full screen: the stream stops, the list shows what was watched
        if (a.top === home && a.current != null) { lastWatched = a.current?.key ?: lastWatched; a.stop() }
        if (items.isNotEmpty()) {
            if (cat == FAV || cat == RECENT) selectCat(cat) else chRows.refresh()
        }
    }

    override fun onHide() {
        a.ui.removeCallbacks(focusRun)
        numEntry.visibility = View.GONE
    }

    // channel number typed on the remote
    private var typed = ""
    private val jump = Runnable {
        val n = typed.toIntOrNull(); typed = ""; numEntry.visibility = View.GONE
        val it = items.firstOrNull { x -> x.num == n }
        if (it == null) a.toast("ما فيه قناة برقم $n") else {
            if (!shown.contains(it)) selectCat(ALL)
            watch(it)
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
        return false
    }

    override fun onBack(): Boolean {
        val f = a.focused()
        if (f != null && f.parent === chList) {
            val i = cats.indexOf(cat)
            (catList.layoutManager as LinearLayoutManager).findViewByPosition(i)?.requestFocus() ?: catList.requestFocus()
            return true
        }
        return false
    }
}
