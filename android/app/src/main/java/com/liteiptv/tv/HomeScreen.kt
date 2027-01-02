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
    /** The lists this page was built on (see MainActivity.listGen). */
    val builtOn: Map<String, Int> = HashMap(home.a.listGen)
    abstract val view: View
    open fun onShow() {}
    open fun onHide() {}
    open fun onKey(e: KeyEvent): Boolean = false
    open fun onBack(): Boolean = false
    open fun onPlayer(state: Int, error: String?) {}
    /** Whether there is a newer version of the app has become known. */
    open fun onUpdate() {}
    abstract fun focusIn()
}

class HomeScreen(a: MainActivity) : Screen(a) {
    private val pages = LinkedHashMap<String, Page>()
    private val tabs = LinkedHashMap<String, TextView>()
    private val body = FrameLayout(a)
    var page: Page? = null
        private set
    private var pageKey = ""
    private val clock = a.text("", 18f, C.TXT, Fonts.numSemi)
    private val tick = object : Runnable {
        override fun run() { clock.text = hhmm(System.currentTimeMillis() / 1000); a.ui.postDelayed(this, 15_000) }
    }

    /** A picture behind everything (the bar included), darkened toward the text; pages set it. */
    private val backA = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private val backB = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private var backFront = backA
    private var backUrl: String? = null

    /** V3: the picture behind changes once the focus has rested 350 ms, so passing tiles do not flicker it. */
    fun backdrop(url: String?) {
        pendingBack = url
        a.ui.removeCallbacks(backRun)
        if (url.isNullOrBlank()) backRun.run() else a.ui.postDelayed(backRun, 350)
    }
    private var pendingBack: String? = null
    private val backRun = Runnable { backdropNow(pendingBack) }

    private fun backdropNow(url: String?) {
        if (url == backUrl) return
        backUrl = url
        val shipped = url?.startsWith("asset://") == true
        val px = if (shipped) a.dp(960) else Perf.backdropPx(a)
        if (url.isNullOrBlank() || px == 0) { fadeOut(backFront); return }   // light devices: no downloaded full-screen pictures
        Images.get(url, px) { bmp ->
            if (backUrl != url) return@get
            val next = if (backFront === backA) backB else backA
            if (bmp == null) { fadeOut(backFront); return@get }
            next.animate().cancel()
            next.setImageBitmap(bmp); next.visibility = View.VISIBLE; shade.visibility = View.VISIBLE
            next.animate().alpha(1f).setDuration(250).start()
            fadeOut(backFront.takeIf { it !== next } ?: return@get)
            backFront = next
        }
    }

    /** A picture that has faded out is let go: nothing left to draw, nothing kept in memory. */
    private fun fadeOut(v: android.widget.ImageView) {
        v.animate().alpha(0f).setDuration(300).withEndAction {
            v.setImageDrawable(null); v.visibility = View.INVISIBLE
            if (backA.visibility != View.VISIBLE && backB.visibility != View.VISIBLE) shade.visibility = View.GONE
        }.start()
    }

    // dark at the bottom (rows) and on the start side (titles), the picture open elsewhere; painted
    // once, and only there while a picture is behind
    private val shade = View(a).apply {
        visibility = View.GONE
        background = Baked { c, w, h ->
            val p = android.graphics.Paint()
            p.shader = android.graphics.LinearGradient(0f, h, 0f, h * 0.35f, C.BG, 0x0009090B, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = android.graphics.LinearGradient(w, 0f, w * 0.35f, 0f, 0xCC09090B.toInt(), 0x0009090B, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.22f, 0x9909090B.toInt(), 0x0009090B, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
        }
    }

    override val view: View = FrameLayout(a).apply {
        addView(backA, flp(MATCH, MATCH)); addView(backB, flp(MATCH, MATCH)); addView(shade, flp(MATCH, MATCH))
        addView(buildFrame(), flp(MATCH, MATCH))
        layoutDirection = L.dir
    }

    private fun buildFrame(): View = a.vbox().apply {
        val nav = FrameLayout(a)
        // V3: the wordmark on the start side, the clock on the end side, the tabs in the middle
        val brand = a.hbox(8).apply {
            // the mark stays on the outer side of the word in both languages
            val word = a.text("LiteIPTV", 19f, C.TXT, Fonts.numSemi)
            val mark = ImageView(a).apply { setImageResource(R.mipmap.ic_launcher) }
            if (L.en) { addView(mark, lp(a.dp(24), a.dp(24))); addView(word) } else { addView(word); addView(mark, lp(a.dp(24), a.dp(24))) }
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        nav.addView(brand, flp(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        nav.addView(clock, flp(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        val pill = a.hbox(2).apply {
            background = a.glass(24)
            setPadding(a.dp(5), a.dp(5), a.dp(5), a.dp(5))
        }
        for ((k, label) in listOf("home" to "الرئيسية", "live" to "مباشر", "vod" to "أفلام", "series" to "مسلسلات", "follow" to "تابِع", "search" to "بحث", "account" to "الحساب")) {
            val t = a.text(label, 15f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
                isFocusable = true; isClickable = true
                gravity = Gravity.CENTER
                background = a.focusBg(20)
                setPadding(a.dp(16), a.dp(6), a.dp(16), a.dp(7))
                setOnClickListener { show(k, focus = true) }
                // Android also parks the focus here for a moment when the screen comes back:
                // switch only if it stays, so returning from a film does not jump to another page
                setOnFocusChangeListener { v, has ->
                    if (!has || k == pageKey) return@setOnFocusChangeListener
                    // a tab opens when you move along the tabs to it; focus that lands here any other way
                    // (up from the page, or a list redrawn under it) goes to the tab of the page you are on
                    if (alongTabs) a.ui.postDelayed({
                        if (v.hasFocus() && k != pageKey && a.top === this@HomeScreen) show(k, focus = false)
                    }, 200)
                    else v.post { if (v.hasFocus() && k != pageKey) focusNav() }
                }
            }
            tabs[k] = t
            pill.addView(t)
        }
        nav.addView(pill, flp(WRAP, WRAP, Gravity.CENTER))
        addView(nav, lp(MATCH, WRAP).apply { setMargins(a.dp(48), a.dp(20), a.dp(48), a.dp(10)) })
        body.setPadding(a.dp(48), 0, a.dp(48), a.dp(26))      // TVs crop the edges: keep everything inside
        addView(body, lp(MATCH, 0, 1f))
    }

    init {
        show(a.store.startPage, focus = true)
        tick.run()
    }

    private fun make(k: String): Page = when (k) {
        "home" -> HomePage(this)
        "live" -> LivePage(this)
        "vod" -> GridPage(this, "vod")
        "series" -> GridPage(this, "series")
        "search" -> SearchPage(this)
        "follow" -> FollowPage(this)
        "fav" -> FavPage(this)
        "guide" -> GuidePage(this)
        else -> SettingsPage(this)
    }

    val pageKeyNow: String get() = pageKey
    /** On a light device: the big list of the page being left, let go once another page shows. */
    private var pendingDrop: String? = null

    /** A page that is not on screen goes (its list is being freed); it is built again when opened. */
    fun dropPage(k: String) {
        if (k == pageKey) return
        pages.remove(k)?.let { it.onHide(); body.removeView(it.view) }
    }

    /** A list was refreshed behind the app: pages built on the old one and not on screen go now (freeing it). */
    fun dropStale() {
        for (k in pages.keys.toList()) {
            if (k == pageKey) continue
            val kind = when (k) { "live", "vod", "series" -> k; else -> continue }
            val p = pages[k] ?: continue
            if (p.builtOn[kind] != a.listGen[kind]) { p.onHide(); body.removeView(p.view); pages.remove(k) }
        }
    }

    fun show(k: String, focus: Boolean) {
        if (k != pageKey) {
            page?.let { it.onHide(); it.view.visibility = View.GONE }
            // all but the strongest devices hold one big list besides the channels: opening films lets the series go, and back
            if (Perf.tier != Perf.FULL && (k == "vod" || k == "series")) {
                val other = if (k == "vod") "series" else "vod"
                if (pageKey != other) { dropPage(other); a.sections.remove(other) }
                else pendingDrop = other
            }
            // a list was refreshed behind the app since this page was built: build it again
            val kind = when (k) { "live" -> "live"; "vod" -> "vod"; "series" -> "series"; else -> null }
            pages[k]?.let { old -> if (kind != null && old.builtOn[kind] != a.listGen[kind]) { body.removeView(old.view); pages.remove(k) } }
            val p = pages.getOrPut(k) { make(k).also { body.addView(it.view, flp(MATCH, MATCH)) } }
            pageKey = k; page = p
            a.ui.removeCallbacks(letGo)
            if (Perf.tier != Perf.FULL) a.ui.postDelayed(letGo, 120_000)
            pendingDrop?.let { d -> pendingDrop = null; if (d != k) { dropPage(d); a.sections.remove(d) } }
            p.view.visibility = View.VISIBLE
            tabs.forEach { (kk, t) -> t.isActivated = kk == k }
            p.onShow()
        }
        if (focus) page?.view?.post { page?.focusIn() }
    }

    /** Two minutes after leaving the films or series (and not in the search, which reads them) their list goes. */
    private val letGo = Runnable { if (pageKey != "search" && a.top === this) a.releaseLists() }

    fun focusNav() {
        tabs[pageKey]?.requestFocus()
    }

    fun inNav(): Boolean = tabs.values.any { it.hasFocus() }

    override fun onShow() {
        page?.onShow()
        a.ui.removeCallbacks(letGo)
        if (Perf.tier != Perf.FULL) a.ui.postDelayed(letGo, 120_000)
        // back from full screen or a film page: the focus returns to what you opened
        page?.view?.post { page?.focusIn() }
    }

    override fun onHide() {
        page?.onHide()
    }

    /** The key being handled moves along the tabs. */
    private var alongTabs = false

    override fun onKey(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN)
            alongTabs = (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) && inNav()
        if (page?.onKey(e) == true) return true
        // left and right stay in the page: at its edge (the letters, before any result) they climbed to a tab and opened it
        if (e.action != KeyEvent.ACTION_DOWN || inNav()) return false
        val dir = when (e.keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT; else -> return false }
        return a.focused()?.takeIf { it !is android.widget.EditText }?.focusSearch(dir)?.let { n -> tabs.values.any { it === n } } ?: false
    }

    override fun onBack(): Boolean {
        if (page?.onBack() == true) return true
        if (!inNav()) {
            focusNav(); return true
        }
        if (pageKey != "home") {
            show("home", focus = true); return true
        }
        return false
    }

    fun updateKnown() { page?.onUpdate() }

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
    private var picking = false              // the list shows categories instead of channels

    private val list = TvList(a)
    private val loadingText = a.text("جاري تحميل القنوات…", 17f, C.MUTED, lines = 4).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
    }
    private val head = a.text("", 26f, C.TXT, Fonts.uiBold)
    private val catBtn = a.text("", 15f, C.MUTED, Fonts.uiMed, focusAware = true, focusedColor = C.ON_ACC).apply {
        isFocusable = true; isClickable = true
        background = a.focusBg(14)
        setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(7))
        setOnClickListener { pickCategory() }
    }
    // what plays behind the list
    private val pKicker = a.text("", 14f, C.MUTED, Fonts.uiMed)
    private val pTitle = a.text("", 26f, C.TXT, Fonts.uiBold, lines = 2)
    private val pTime = a.text("", 15f, C.MUTED, Fonts.num)
    private val numEntry = a.text("", 40f, C.TXT, Fonts.numSemi).apply {
        background = a.glass(20, Glass.DARK); setPadding(a.dp(22), a.dp(8), a.dp(22), a.dp(8))
        visibility = View.GONE
    }

    private val catRows = Rows<String>({ _ -> rowView() }) { v, c, _ ->
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = iso(c)
        (v.getChildAt(1) as TextView).text = if (c == cat) "✓" else (listFor(c).size.takeIf { it > 0 }?.toString() ?: "")
        v.getChildAt(2).visibility = View.GONE
        v.isActivated = c == cat
        v.setOnClickListener { picking = false; selectCat(c); list.adapter = chRows; list.settled { focusChannel(0) } }
        v.setOnFocusChangeListener(null)
        v.setOnLongClickListener(null)
    }
    private val chRows = Rows<Item>({ _ -> rowView() }) { v, it, _ -> bindChannel(v, it) }

    /** One row: name on the start side; quality, «يُعرض الآن» or a count on the end side; a star. */
    private fun rowView(): View = a.hbox(10).apply {
        isFocusable = true; isClickable = true; isLongClickable = true
        background = a.focusBg(13)
        setPadding(a.dp(14), 0, a.dp(14), 0)
        layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(54)).apply { bottomMargin = a.dp(1) }
        addView(a.text("", 17f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
        addView(a.text("", 13f, C.MUTED, Fonts.num, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
        addView(a.text("★", 15f, C.GOLD, focusAware = true, focusedColor = 0xFF9A6B00.toInt()).inRow())
    }

    // V3: the channel fills the screen behind; the list stands on the start side; what plays, bottom end
    override val view: View = FrameLayout(a).apply {
        val panel = a.vbox(4).apply { setPadding(0, a.dp(8), 0, 0) }
        panel.addView(head, lp(MATCH, WRAP).apply { marginStart = a.dp(8) })
        panel.addView(a.hbox(0).apply { addView(catBtn) }, lp(MATCH, WRAP).apply { bottomMargin = a.dp(6) })
        panel.addView(View(a).apply { setBackgroundColor(0x1FFFFFFF) }, lp(MATCH, a.dp(1)).apply { bottomMargin = a.dp(4) })
        val box = FrameLayout(a)
        list.layoutManager = LinearLayoutManager(a)
        list.adapter = chRows
        list.itemAnimator = null
        list.isVerticalScrollBarEnabled = false
        box.addView(list, flp(MATCH, MATCH))
        box.addView(loadingText, flp(MATCH, WRAP, Gravity.CENTER))
        panel.addView(box, lp(MATCH, 0, 1f))
        addView(panel, flp(a.dp(330), MATCH, Gravity.START))
        val info = a.vbox(4)
        info.addView(pKicker); info.addView(pTitle, lp(MATCH, WRAP)); info.addView(pTime)
        addView(info, flp(a.dp(420), WRAP, Gravity.END or Gravity.BOTTOM).apply { bottomMargin = a.dp(6) })
        addView(numEntry, flp(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(a.dp(20), a.dp(16), a.dp(20), 0) })
        layoutDirection = L.dir
    }

    init { load() }

    /** «حاول مرة ثانية» was pressed: the list takes the focus when it comes, if nothing was pressed since. */
    private var retryKey = -1L

    private fun load() {
        loadingText.visibility = View.VISIBLE
        loadingText.isFocusable = false
        loadingText.text = "جاري تحميل القنوات…"
        a.section("live") { s, err ->
            if (s == null) {
                loadingText.text = "ما قدرنا نحمّل القنوات.\n$err\n\nاضغط OK للمحاولة مرة ثانية"
                loadingText.isFocusable = true
                loadingText.setOnClickListener { retryKey = a.lastKeyAt; load() }
                if (!home.inNav() || retryKey == a.lastKeyAt) loadingText.requestFocus()
                return@section
            }
            a.bg({ group(s) to s.items.associateBy { it.key } }) { (g, k) ->
                items = s.items; byCat = g; byKey = k
                loadingText.visibility = View.GONE
                cats = listOf(ALL, FAV, RECENT) + byCat.keys
                selectCat(if (a.store.favs.isNotEmpty()) FAV else ALL)
                // passing along the tabs while it loads: the focus stays there, or the next key was lost in the list
                if (a.top === home && home.page === this && (!home.inNav() || retryKey == a.lastKeyAt)) focusIn()
                retryKey = -1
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

    private fun selectCat(c: String) {
        cat = c
        shown = listFor(c)
        chRows.items = shown
        list.scrollToPosition(0)
        head.text = if (c == ALL) "كل القنوات" else iso(c)
        catBtn.text = "${iso(if (c == ALL) "كل التصنيفات" else c)}  ·  ${shown.size}  ⌄"
        if (shown.isEmpty()) {
            loadingText.visibility = View.VISIBLE
            loadingText.text = when (c) {
                FAV -> "ما عندك قنوات مفضلة.\nوقف على قناة واضغط زر القائمة ☰"
                RECENT -> "ما شاهدت شي للحين"
                else -> "ما فيه قنوات هنا"
            }
        } else loadingText.visibility = View.GONE
    }

    /** The categories take the list's place; OK on one brings its channels back. */
    private fun pickCategory() {
        if (cats.isEmpty()) return
        picking = true
        head.text = "التصنيفات"
        loadingText.visibility = View.GONE
        list.adapter = catRows
        catRows.items = cats
        val i = cats.indexOf(cat).coerceAtLeast(0)
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(i, a.dp(100))
        list.settled { list.layoutManager?.findViewByPosition(i)?.requestFocus() }
    }

    private fun bindChannel(v: View, it: Item) {
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = iso(it.title)
        val playing = a.current?.key == it.key
        (v.getChildAt(1) as TextView).text = if (playing) "يُعرض الآن" else iso(it.tag)
        v.getChildAt(2).visibility = if (a.store.isFav(it)) View.VISIBLE else View.GONE
        v.isActivated = playing
        v.setOnClickListener { _ -> watch(it) }
        v.setOnLongClickListener { _ -> fav(it); true }
        v.setOnFocusChangeListener { _, has -> if (has) channelFocus(it) }
    }

    private fun watch(it: Item) {
        if (a.current?.key != it.key || a.playError != null) a.play(it) else a.watched(it)
        a.push(PlayerScreen(a, it, shown))
    }

    private fun fav(it: Item) {
        if (a.store.isFav(it)) {               // removing asks first (V3)
            a.ask("", "إزالة القناة من المفضلة؟", "ستبقى قناة «${it.title}» متاحة ضمن كل القنوات.",
                "إزالة" to { doFav(it) }, "إلغاء" to {})
        } else doFav(it)
    }

    private fun doFav(it: Item) {
        val on = a.store.toggleFav(it)
        a.toast(if (on) "✓  أُضيفت ${it.title} إلى المفضلة" else "✓  أُزيلت ${it.title} من المفضلة")
        if (cat == FAV) {
            selectCat(FAV)
            if (shown.isNotEmpty()) list.settled { focusChannel(0) } else catBtn.requestFocus()
        } else chRows.refresh()
    }

    // stop on a channel: after a moment it plays behind the list (one stream at a time)
    private var focusedItem: Item? = null
    private val previewRun = Runnable {
        val it = focusedItem ?: return@Runnable
        if (a.top !== home || home.page !== this) return@Runnable
        if (a.current?.key != it.key) { a.play(it, preview = true); a.showVideo(null); chRows.refresh() }
        showInfo(it)
    }
    private val epgRun = Runnable { focusedItem?.let { fetchEpg(it) } }
    private fun channelFocus(it: Item) {
        focusedItem = it
        a.ui.removeCallbacks(previewRun)
        if (Perf.previewMs > 0) a.ui.postDelayed(previewRun, Perf.previewMs) else showInfo(it)
        a.ui.removeCallbacks(epgRun); a.ui.postDelayed(epgRun, 300)
    }

    private fun showInfo(it: Item?) {
        if (it == null) { pKicker.text = ""; pTitle.text = ""; pTime.text = ""; return }
        val t = System.currentTimeMillis() / 1000
        val now = epg[it.key]?.second?.firstOrNull { p -> p.start <= t && p.stop > t }
        pKicker.text = listOf("معاينة", iso(it.title)).joinToString("   /   ")
        pTitle.text = now?.title ?: iso(it.title)
        pTime.text = now?.let { p -> iso("${hhmm(p.start)} – ${hhmm(p.stop)}") } ?: iso(it.tag)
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
            if (a.current?.key == it.key) showInfo(it)
        }
    }

    private fun focusChannel(i: Int) {
        if (shown.isEmpty()) { catBtn.requestFocus(); return }
        val idx = i.coerceIn(0, shown.size - 1)
        val lm = list.layoutManager as LinearLayoutManager
        val v = lm.findViewByPosition(idx)
        if (v != null) v.requestFocus() else {
            lm.scrollToPositionWithOffset(idx, a.dp(120))
            list.settled { lm.findViewByPosition(idx)?.requestFocus() }
        }
    }

    override fun focusIn() {
        if (picking) { list.getChildAt(0)?.requestFocus(); return }
        val i = a.current?.let { c -> shown.indexOfFirst { it.key == c.key } } ?: -1
        if (shown.isNotEmpty()) focusChannel(if (i >= 0) i else 0) else catBtn.requestFocus()
    }

    override fun onShow() {
        a.ambient.show(null)
        home.backdrop(null)
        val c = a.current
        if (c != null && c.kind != "live") a.stop()
        // back from full screen the channel goes on playing behind the list
        if (a.current != null) { a.showVideo(null); showInfo(a.current) } else { a.hideVideo(); showInfo(null) }
        if (items.isNotEmpty() && !picking) {
            if (cat == FAV || cat == RECENT) selectCat(cat) else chRows.refresh()
        }
    }

    override fun onHide() {
        a.ui.removeCallbacks(previewRun); a.ui.removeCallbacks(epgRun)
        numEntry.visibility = View.GONE
        if (a.top === home) { a.stop(); a.hideVideo() }      // another page: the stream stops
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
        if ((k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_BOOKMARK) && !picking) {
            val f = a.focused()
            if (f != null && f.parent === list) {
                val pos = list.getChildAdapterPosition(f)
                if (pos in shown.indices) fav(shown[pos])
                return true
            }
        }
        return false
    }

    override fun onBack(): Boolean {
        if (picking) { picking = false; selectCat(cat); list.adapter = chRows; list.settled { focusIn() }; return true }
        val f = a.focused()
        if (f != null && f.parent === list) { catBtn.requestFocus(); return true }
        return false
    }
}
