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

    // V3 home: today at a glance — the prayer times card, the day's big matches, a scene of the Kingdom
    private val prayTitle = a.text("", 14f, C.MUTED, Fonts.uiMed)
    private val prayNext = a.text("", 18f, C.TXT, Fonts.uiBold)
    private val prayGrid = a.vbox(4)
    private val prayHint = a.text("", 13f, C.MUTED)
    // OK on the card chooses the city (as «الإعدادات ← الرئيسية» does)
    private val prayCard = a.vbox(6).apply {
        panel(20, dark = true); setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
        foreground = a.ringBg(20)
        isFocusable = true; isClickable = true
        addView(prayTitle); addView(prayNext); addView(prayGrid, lp(MATCH, WRAP).apply { topMargin = a.dp(4) }); addView(prayHint)
        setOnClickListener { chooseCity() }
        setOnFocusChangeListener { _, _ -> drawPrayers() }
    }

    /** There while a newer version of the app is waiting. */
    private val updateBtn = a.button("تحديث التطبيق") { Updates.found?.let { a.push(UpdateScreen(a, it)) } }.apply { visibility = View.GONE }
    override fun onUpdate() { updateBtn.visibility = if (Updates.found != null) View.VISIBLE else View.GONE }

    private fun chooseCity() {
        a.push(PickerScreen(a, "مدينة مواقيت الصلاة", Today.cities.map { it.key to it.name }, setOf(a.store.prayerCity), multi = false) { sel ->
            sel.firstOrNull()?.let { a.store.prayerCity = it }
        })
    }
    private var sceneAt = (System.currentTimeMillis() / 86_400_000L % Today.scenes.size).toInt()
    private val sceneRun = object : Runnable {
        override fun run() {
            if (home.page !== this@HomePage || current != null || a.top !== home) return
            sceneAt = (sceneAt + 1) % Today.scenes.size
            showToday()
            if (Perf.tier != Perf.LIGHT) a.ui.postDelayed(this, 20_000)
        }
    }
    private val prayRun = object : Runnable {
        override fun run() { if (home.page === this@HomePage) { drawPrayers(); a.ui.postDelayed(this, 30_000) } }
    }

    // the large one at the top, the rows under it in their own scrolling space (they never overlap)
    override val view: View = a.vbox(0).apply {
        val col = a.vbox(0).apply { gravity = Gravity.START }
        col.addView(kicker, lp(WRAP, WRAP))
        col.addView(title, lp(MATCH, WRAP).apply { topMargin = a.dp(4) })
        col.addView(meta, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
        col.addView(a.hbox(0).apply { setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4)); clipChildren = false; clipToPadding = false
            addView(watch); addView(favBtn, lp(WRAP, WRAP).apply { marginStart = a.dp(10) }); addView(guideBtn, lp(WRAP, WRAP).apply { marginStart = a.dp(10) })
            addView(updateBtn, lp(WRAP, WRAP).apply { marginStart = a.dp(10) }) },
            lp(WRAP, WRAP).apply { topMargin = a.dp(14) })
        col.addView(empty, lp(MATCH, WRAP).apply { topMargin = a.dp(8) })
        val top = a.hbox(20).apply { gravity = Gravity.TOP }
        top.addView(col, lp(0, WRAP, 1f))
        top.addView(prayCard, lp(a.dp(330), WRAP))
        addView(top, lp(MATCH, WRAP).apply { topMargin = a.dp(10) })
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
        onUpdate()
        build()
        a.ui.removeCallbacks(prayRun); prayRun.run()
        a.ui.removeCallbacks(gamesRun); a.ui.postDelayed(gamesRun, 3_000)
        a.ui.removeCallbacks(sceneRun); if (Perf.tier != Perf.LIGHT) a.ui.postDelayed(sceneRun, 20_000)
    }

    override fun onHide() { home.backdrop(null); a.ui.removeCallbacks(sceneRun); a.ui.removeCallbacks(prayRun); a.ui.removeCallbacks(gamesRun) }

    // ------------------------------------------------------------------ today
    /** The large part when nothing is picked: the date, a greeting, the scene behind and its name. */
    private fun showToday() {
        current = null
        kicker.text = Today.dateLine()
        title.text = Today.greeting()
        watch.visibility = View.GONE
        val sc = Today.scenes[sceneAt]
        if (a.store.scenes) { meta.text = "${sc.place}  ·  ${sc.sight}"; home.backdrop("asset://${sc.file}") }
        else { meta.text = ""; home.backdrop(null) }
    }

    private fun drawPrayers() {
        val c = Today.city(a.store.prayerCity)
        val now = System.currentTimeMillis() / 1000
        val next = Today.next(c, now)
        prayTitle.text = "مواقيت الصلاة  ·  ${c.name}"
        // until a city is chosen, say how; while the card has the focus, say what OK does
        prayHint.text = if (prayCard.hasFocus() || prayCard.isFocused) "OK: تغيير المدينة" else if (!a.store.cityChosen) "اختر مدينتك: OK هنا أو من الإعدادات" else ""
        prayHint.visibility = if (prayHint.text.isEmpty()) View.GONE else View.VISIBLE
        val mins = ((next.at - now) / 60).toInt().coerceAtLeast(0)
        prayNext.text = if (mins < 1) "${next.name} الآن" else "${next.name} بعد ${minutes(mins)}"
        prayGrid.removeAllViews()
        // in the city's own time, whatever the TV's clock is set to
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone(c.zone) }
        // two columns, three rows: compact, so the rows under it keep their room
        val ps = Today.prayers(c)
        for (r in 0 until 3) {
            val line = a.hbox(8)
            for (k in 0..1) {
                val p = ps[r * 2 + k]
                val on = p.name == next.name && next.at - now < 86_400
                line.addView(a.hbox(6).apply {
                    setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
                    if (on) background = rr(C.TXT, a.dpf(10f))
                    addView(a.text(p.name, 14f, if (on) C.ON_ACC else C.TXT, Fonts.uiSemi), lp(0, WRAP, 1f))
                    addView(a.text(fmt.format(java.util.Date(p.at * 1000)), 14f, if (on) C.ON_ACC else C.MUTED, Fonts.num))
                }, lp(0, WRAP, 1f))
            }
            prayGrid.addView(line, lp(MATCH, WRAP))
        }
    }

    /** «أهم مباريات اليوم»: Saudi first, then Europe, then the rest you follow (settings). */
    private fun matchesRow(live: List<Item>) {
        val src = a.source as? Xtream ?: return
        val games = Guide.big
        if (games.isEmpty()) {
            if (!Guide.sportsRunning && (Guide.loadedAt == 0L || System.currentTimeMillis() - Guide.loadedAt > 3600_000L))
                a.ui.postDelayed({
                    if (home.page === this) Guide.ensureSports(src, live, a.store.favs.toSet(), a.store.recent.toSet(), { _, _ -> }) {
                        a.matchTimes { redraw() }
                        redraw()
                    }
                }, if (Perf.tier == Perf.LIGHT) 10_000 else 4_000)        // once the screen has settled
            return
        }
        rows.addView(a.text("أهم مباريات اليوم", 19f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        val strip = a.hbox(14).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = if (L.en) Gravity.START else Gravity.END
            setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(10)); clipChildren = false; clipToPadding = false
        }
        for (g in if (L.en) games else games.asReversed()) strip.addView(matchTile(g), lp(a.dp(300), a.dp(96)))
        val scroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false; isFocusable = false; clipChildren = false; clipToPadding = false
            layoutDirection = View.LAYOUT_DIRECTION_LTR; isFillViewport = true
            addView(strip, FrameLayout.LayoutParams(WRAP, WRAP))
        }
        rows.addView(scroll, lp(MATCH, WRAP))
        if (!L.en) scroll.post { scroll.scrollTo(strip.width, 0) }
        if (firstTile == null) firstTile = strip.getChildAt(if (L.en) 0 else strip.childCount - 1)
    }

    private fun redraw() { if (home.page === this && a.top === home && Guide.big.isNotEmpty()) refresh() }

    /** The matches move on while the page is open: every minute, unless you are among the tiles. */
    private val gamesRun = object : Runnable {
        override fun run() {
            a.ui.postDelayed(this, 60_000)
            val live = a.sections["live"]?.items ?: return
            if (home.page !== this@HomePage || a.top !== home || Guide.loadedAt == 0L) return
            a.matchTimes { if (!rows.hasFocus()) redraw() }
            Guide.refresh(live) { if (!rows.hasFocus()) redraw() }
        }
    }

    private fun refresh() {
        val f = a.focused()
        build()
        if (f == null || !f.isAttachedToWindow) focusIn()
    }

    private fun matchTile(g: Game): View = a.hbox(12).apply {
        isFocusable = true; isClickable = true
        layoutDirection = L.dir
        gravity = Gravity.CENTER_VERTICAL
        background = a.focusBg(16, rest = 0xE016171C.toInt())
        setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
        val on = g.on(); val play = on || g.showing()
        val ch = g.rows.first().first
        addView(LeagueBadge(a).apply { league = g.league }, lp(a.dp(44), a.dp(44)))
        val col = a.vbox(2)
        col.addView(a.text(gameTitle(g), 16f, C.TXT, Fonts.uiBold, focusAware = true).inRow())
        col.addView(a.text((if (on) if (g.clock.isEmpty()) "● مباشر" else "● ${iso(g.clock)}" else if (play) "يُعرض الآن" else hhmm(g.start)) + "   ·   " + iso(ch.title), 13f, if (on) C.RED else C.MUTED,
            focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
        addView(col.inRow(), lp(0, WRAP, 1f))
        val saved = a.store.reminder(ch.key, g.start) != null
        addView(a.text(if (play) "شاهد الآن" else if (saved) "✓ محفوظ" else "ذكّرني", 13f, C.ON_ACC, Fonts.uiSemi).apply {
            background = rr(C.TXT, a.dpf(14f)); setPadding(a.dp(12), a.dp(5), a.dp(12), a.dp(6))
        })
        setOnFocusChangeListener { _, has ->
            if (!has) return@setOnFocusChangeListener
            current = null
            kicker.text = g.league.name
            title.text = gameTitle(g)
            meta.text = (if (on) "● مباشر الحين" else if (play) "يُعرض الآن" else "يبدأ ${hhmm(g.start)}") + "   ·   " + iso(ch.title) +
                if (g.rows.size > 1) "   ·   ${g.rows.size} قنوات" else ""
            watch.visibility = View.GONE
        }
        setOnClickListener {
            if (play) { a.play(ch); a.push(PlayerScreen(a, ch, g.rows.map { r -> r.first })) }
            else {
                val l = a.store.reminders()
                val cur = l.firstOrNull { r -> r.key == ch.key && r.start == g.start }
                if (cur == null) { l.add(Store.Reminder(ch.key, g.start, g.stop, g.title, ch.title, false)); a.toast("✓  بننبهك قبل «${g.title}» بخمس دقائق") }
                else { l.remove(cur); a.toast("شلناها من محفوظاتك") }
                a.store.setReminders(l)
                refresh()
            }
        }
        scaleOnFocus(1.04f)
    }

    private fun build() {
        rows.removeAllViews(); firstTile = null
        val live = a.sections["live"]
        // the channels first and alone; the films only when one is half watched, and after them
        if (live == null) a.section("live") { s, err ->
            loadErr = err
            if (home.page === this) build()
        } else a.halfWatched { l -> if (l !== cont && home.page === this) { cont = l; if (l.isNotEmpty()) refresh() } }
        val idx = a.liveIndex
        val favs = a.store.favs.mapNotNull { idx[it] }
        val recent = a.store.recent.mapNotNull { idx[it] }.filter { it.key !in a.store.favs }

        val picks = ArrayList<Pick>()
        if (live != null) matchesRow(live.items)
        if (cont.isNotEmpty()) row("أكمل المشاهدة", cont.map { vodPick(it) })
        if (favs.isNotEmpty()) row("قنواتك المفضلة", favs.take(14).map { chanPick(it) })
        if (recent.isNotEmpty()) row(if (favs.isEmpty()) "شاهدتها مؤخراً" else "آخر القنوات", recent.take(14).map { chanPick(it) })
        val favFilms = a.store.favItems("vod"); val favSeries = a.store.favItems("series")
        if (favFilms.isNotEmpty()) row("أفلامك المفضلة", favFilms.take(14).map { favPick(it) })
        if (favSeries.isNotEmpty()) row("مسلسلاتك المفضلة", favSeries.take(14).map { favPick(it) })
        picks += cont.map { vodPick(it) } + favs.map { chanPick(it) } + recent.map { chanPick(it) }

        val first = picks.firstOrNull()
        if (first == null) {
            showToday()
            val err = loadErr
            empty.text = when {
                live != null -> ""                                  // today's summary says enough
                err != null -> "ما قدرنا نحمّل القنوات:\n$err"
                else -> loadingText()
            }
            empty.visibility = if (empty.text.isEmpty()) View.GONE else View.VISIBLE
            if (live == null && err != null) {
                watch.visibility = View.VISIBLE; watch.text = "حاول مرة ثانية"
                watch.setOnClickListener { loadErr = null; build() }
            } else watch.visibility = View.GONE
            if (live == null && err == null) { a.ui.removeCallbacks(ticker); a.ui.postDelayed(ticker, 700) }
        } else {
            empty.visibility = View.GONE
            showToday()
        }
    }

    private var cont: List<Item> = emptyList()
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
        if (p == null) { showToday(); return }
        watch.visibility = View.VISIBLE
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
