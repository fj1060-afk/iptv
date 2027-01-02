package com.liteiptv.tv

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** One row of «تابِع»: a match (several channels) or one programme found by a search. */
class Upcoming(val title: String, val sub: String, val start: Long, val stop: Long, val channels: List<Item>,
               val kind: Int = MATCH, val league: League? = null, val count: Int = 0,
               /** The match itself, when it is one of the day's; [repeat]: an old one shown again. */
               val game: Game? = null, val repeat: Boolean = false, val live: Boolean = false) {
    fun on(now: Long) = !repeat && (game?.on(now) ?: live)
    val channel get() = channels.first()
    companion object { const val MATCH = 1; const val HEAD = 0; const val MORE = 2 }
}

/** "الهلال  2 - 1  النصر" while it is played, else "الهلال × النصر": each side's goals next to its name in both directions. */
fun gameTitle(g: Game): String = if (g.score.isEmpty()) g.title
    else "${iso(g.a)}  ${if (L.en) "\u2066" else "\u2067"}${g.score}\u2069  ${iso(g.b)}"

/** A competition's badge, drawn: its colour and a short name (no logos are shipped). */
class LeagueBadge(ctx: android.content.Context) : View(ctx) {
    var league: League? = null
        set(v) { field = v; invalidate() }
    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val txt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE; textAlign = android.graphics.Paint.Align.CENTER; typeface = Fonts.uiBold
    }
    override fun onDraw(c: android.graphics.Canvas) {
        val lg = league ?: return
        val w = width.toFloat(); val h = height.toFloat(); val r = w * 0.28f
        fill.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, blend(lg.color, 0.22f), lg.color, android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, w, h, r, r, fill)
        if (lg.badge.isEmpty()) {
            txt.style = android.graphics.Paint.Style.STROKE; txt.strokeWidth = w * 0.06f
            c.drawCircle(w / 2, h / 2, w * 0.26f, txt); txt.style = android.graphics.Paint.Style.FILL
            return
        }
        val b = L.t(lg.badge)
        txt.textSize = h * (if (b.length <= 3) 0.40f else if (b.length <= 5) 0.28f else 0.21f)
        c.drawText(b, w / 2, h / 2 - (txt.descent() + txt.ascent()) / 2, txt)
    }
    private fun blend(c: Int, k: Float): Int {
        fun ch(x: Int) = (x + (255 - x) * k).toInt().coerceIn(0, 255)
        return android.graphics.Color.rgb(ch(android.graphics.Color.red(c)), ch(android.graphics.Color.green(c)), ch(android.graphics.Color.blue(c)))
    }
}

/**
 * «تابِع»: today's and tomorrow's matches from the guide, or what a search finds, with
 * watch now / remind me / play it for me. Searches can be saved as follows.
 */
class FollowPage(home: HomeScreen) : Page(home) {
    private enum class Mode { LEAGUES, LEAGUE, SAVED, SEARCH }
    private var mode = Mode.LEAGUES
    private var league: League? = null
    private var live: List<Item> = emptyList()
    private var loading = false
    private var progress = ""
    private var games: List<Game> = emptyList()

    private val kicker = a.text("", 14f, C.MUTED, Fonts.uiMed)
    private val title = a.text("دوريات اليوم", 32f, C.TXT, Fonts.uiBold)
    private val sub = a.text("اختر الدوري لعرض مبارياته المنقولة اليوم", 15f, C.MUTED)
    private val headBadge = LeagueBadge(a).apply { visibility = View.GONE }
    private val list = TvList(a)
    // V3 «لا توجد مباريات منقولة اليوم»: a title, a line, and the way back to watching
    private val noneTitle = a.text("لا توجد مباريات منقولة اليوم", 21f, C.TXT, Fonts.uiBold).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; visibility = View.GONE
    }
    private val backToLive = a.button("العودة إلى البث", primary = true) { home.show("live", focus = true) }.apply { visibility = View.GONE }

    private val msg = a.text("", 17f, C.MUTED, lines = 4).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val btnSaved = pill("محفوظاتي") { show(Mode.SAVED) }
    private val btnSearch = pill("ابحث عن فريق") { show(Mode.SEARCH) }
    private val field = EditText(a).apply {
        hint = L.t("اكتب اسم فريقك")
        setHintTextColor(C.DIM); setTextColor(C.TXT); typeface = Fonts.ui; textSize = 17f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rr(0x33FFFFFF, a.dpf(20f), a.dp(2), C.ACC))
            addState(intArrayOf(), a.glass(20, Glass.RAISED))
        }
        setPadding(a.dp(18), a.dp(10), a.dp(18), a.dp(10))
        visibility = View.GONE
        setOnEditorActionListener { _, _, _ -> draw(); false }
    }

    private fun pill(t: String, run: () -> Unit) = a.text(t, 15f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true; isClickable = true; gravity = Gravity.CENTER
        background = a.focusBg(20, rest = C.SURF2)
        setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(9))
        setOnClickListener { run() }
    }

    // ------------------------------------------------------------------ league cards
    private val cards = Rows<Pair<League, List<Game>>>({
        a.vbox(6).apply {
            isFocusable = true; isClickable = true
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(a.dp(8), a.dp(8), a.dp(8), a.dp(12)) }
            val card = FrameLayout(a).apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xFFF1F2F6.toInt(), 0xFFD9DBE3.toInt())).apply { cornerRadius = a.dpf(16f) }
                foreground = a.ringBg(16)
                isDuplicateParentStateEnabled = true
                addView(LeagueBadge(a), flp(a.dp(64), a.dp(64), Gravity.CENTER))
            }
            addView(card, lp(MATCH, a.dp(112)))
            addView(a.text("", 17f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
            addView(a.text("", 14f, C.MUTED).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
            scaleOnFocus(1.05f)
        }
    }) { v, (lg, lst), _ ->
        v as LinearLayout
        ((v.getChildAt(0) as FrameLayout).getChildAt(0) as LeagueBadge).league = lg
        (v.getChildAt(1) as TextView).text = lg.name
        val now = System.currentTimeMillis() / 1000
        val on = lst.count { it.on(now) }
        val count = if (lst.size == 1) "مباراة وحدة" else if (lst.size == 2) "مباراتان" else "${lst.size} ${if (lst.size <= 10) "مباريات" else "مباراة"}"
        (v.getChildAt(2) as TextView).text = android.text.SpannableStringBuilder(L.t(count)).apply {
            if (on > 0) {
                append("   ·   "); val st = length; append(L.t("● مباشر"))
                setSpan(android.text.style.ForegroundColorSpan(C.RED), st, length, 0)
            }
        }
        v.setOnClickListener { league = lg; show(Mode.LEAGUE) }
    }

    // ------------------------------------------------------------------ match rows
    private val rows = Rows<Upcoming>({ matchRow() }) { v, u, _ -> bindMatch(v as LinearLayout, u) }

    private fun matchRow(): LinearLayout = a.hbox(16).apply {
        background = a.glass(16)
        setPadding(a.dp(18), a.dp(8), a.dp(14), a.dp(8))
        layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(76)).apply { bottomMargin = a.dp(8) }
        val time = a.vbox(0)
        time.addView(a.text("", 13f, C.MUTED, Fonts.uiSemi))
        time.addView(a.text("", 19f, C.TXT, Fonts.numSemi))
        addView(time, lp(a.dp(84), WRAP))
        addView(a.text("", 18f, C.TXT, Fonts.uiBold), lp(0, WRAP, 1.3f))
        val ch = a.vbox(0)
        ch.addView(a.text("", 15f, C.TXT, Fonts.uiSemi))
        ch.addView(a.text("", 13f, C.MUTED))
        addView(ch, lp(0, WRAP, 1f))
        addView(pill("") {}.apply { minWidth = a.dp(104) })
    }

    private fun bindMatch(v: LinearLayout, u: Upcoming) {
        val now = System.currentTimeMillis() / 1000
        val on = u.on(now)
        val play = on || (u.start <= now && u.stop > now)             // a repeat on now can be watched too
        val time = v.getChildAt(0) as LinearLayout
        (time.getChildAt(0) as TextView).apply { text = if (on) "● مباشر" else if (u.repeat) "إعادة" else if (play) "يُعرض الآن" else dayName(u.start); setTextColor(if (on) C.RED else C.MUTED) }
        (time.getChildAt(1) as TextView).text = if (on && !u.game?.clock.isNullOrEmpty()) iso(u.game!!.clock) else hhmm(u.start)
        (v.getChildAt(1) as TextView).text = u.title
        val ch = v.getChildAt(2) as LinearLayout
        (ch.getChildAt(0) as TextView).text = iso(u.channel.title)
        (ch.getChildAt(1) as TextView).text = when (u.channels.size) { 1 -> ""; 2 -> "قناتان متاحتان"; else -> "${u.channels.size} قنوات متاحة" }
        val b = v.getChildAt(3) as TextView
        if (play) {
            b.text = "شاهد الآن"
            b.setOnClickListener { if (u.channels.size > 1) chooseCarrier(u) else a.watch(u.channel, u.channels) }
        } else {
            val saved = a.store.reminder(u.channel.key, u.start) != null
            b.text = if (saved) "✓ محفوظ" else "حفظ"
            b.setOnClickListener { toggleSave(u) }
        }
    }

    private fun toggleSave(u: Upcoming) {
        val l = a.store.reminders()
        val cur = l.firstOrNull { it.key == u.channel.key && it.start == u.start }
        if (cur == null) {
            l.add(Store.Reminder(u.channel.key, u.start, u.stop, u.title, u.channel.title, false))
            a.toast("حفظناها، وبننبهك قبلها بخمس دقائق")
        } else { l.remove(cur); a.toast("شلناها من محفوظاتك") }
        a.store.setReminders(l)
        if (mode == Mode.SAVED) draw() else rows.refresh()
    }

    // ------------------------------------------------------------------ the carrier
    private val carrier = a.vbox(6).apply {
        panel(22, dark = true); setPadding(a.dp(16), a.dp(18), a.dp(16), a.dp(14)); visibility = View.GONE
    }

    private fun chooseCarrier(u: Upcoming) {
        carrier.removeAllViews()
        carrier.addView(a.text(league?.name ?: "", 13f, C.MUTED))
        carrier.addView(a.text(u.title, 20f, C.TXT, Fonts.uiBold))
        carrier.addView(a.text("اختر القناة الناقلة", 14f, C.MUTED).apply { setPadding(0, 0, 0, a.dp(6)) })
        val rowsIn = a.vbox(6)
        for (c in u.channels) {
            rowsIn.addView(a.hbox(10).apply {
                isFocusable = true; isClickable = true
                background = a.focusBg(13)
                setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
                addView(a.text(iso(c.title), 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
                addView(a.text(iso(c.tag), 13f, C.MUTED, Fonts.num, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
                setOnClickListener { carrier.visibility = View.GONE; a.watch(c, u.channels) }
            }, lp(MATCH, WRAP))
        }
        // a big match can be on thirty channels: seven show, the rest scroll
        carrier.addView(android.widget.ScrollView(a).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; addView(rowsIn)
        }, lp(MATCH, if (u.channels.size > 7) a.dp(7 * 48) else WRAP))
        carrier.visibility = View.VISIBLE
        carrier.post { rowsIn.getChildAt(0)?.requestFocus() }
    }

    override val view: View = FrameLayout(a).apply {
        val col = a.vbox(6)
        val top = a.hbox(14).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(headBadge, lp(a.dp(60), a.dp(60)))
        top.addView(a.vbox(0).apply { addView(kicker); addView(title); addView(sub) }, lp(0, WRAP, 1f))
        top.addView(btnSearch); top.addView(btnSaved)
        col.addView(top, lp(MATCH, WRAP))
        col.addView(field, lp(MATCH, WRAP).apply { topMargin = a.dp(6) })
        val box = FrameLayout(a)
        list.itemAnimator = null
        list.clipToPadding = false
        list.setPadding(0, a.dp(10), 0, a.dp(20))
        box.addView(list, flp(MATCH, MATCH))
        box.addView(a.vbox(10).apply {
            gravity = Gravity.CENTER
            addView(noneTitle, lp(MATCH, WRAP)); addView(msg, lp(MATCH, WRAP)); addView(backToLive, lp(WRAP, WRAP))
        }, flp(MATCH, WRAP, Gravity.CENTER))
        col.addView(box, lp(MATCH, 0, 1f))
        addView(col, flp(MATCH, MATCH))
        addView(carrier, flp(a.dp(380), WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        layoutDirection = L.dir
    }

    private fun dayName(ts: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ts * 1000 }
        val t = java.util.Calendar.getInstance()
        return when (c.get(java.util.Calendar.DAY_OF_YEAR) - t.get(java.util.Calendar.DAY_OF_YEAR) +
            365 * (c.get(java.util.Calendar.YEAR) - t.get(java.util.Calendar.YEAR))) {
            0 -> "اليوم"; 1 -> "بكرة"; else -> String.format(java.util.Locale.US, "%d/%d", c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1)
        }
    }

    // ------------------------------------------------------------------ modes
    private fun show(m: Mode) {
        mode = m
        carrier.visibility = View.GONE
        found = emptyList()
        field.visibility = if (m == Mode.SEARCH) View.VISIBLE else View.GONE
        draw()
        if (m == Mode.SEARCH) field.post { field.requestFocus() } else list.settled { focusIn() }
    }

    /** You came in before the first matches, and have pressed nothing since: the first card takes the focus. */
    private var waitKey = -1L

    private fun draw() {
        val lg = league
        headBadge.visibility = if (mode == Mode.LEAGUE && lg != null) View.VISIBLE else View.GONE
        headBadge.league = lg
        btnSaved.visibility = if (mode == Mode.LEAGUES) View.VISIBLE else View.GONE
        btnSearch.visibility = btnSaved.visibility
        when (mode) {
            Mode.LEAGUES -> {
                kicker.text = ""; title.text = "دوريات اليوم"
                sub.text = if (loading) "نجيب جداول القنوات الرياضية… $progress" else "اختر الدوري لعرض مبارياته المنقولة اليوم"
                val groups = grouped()
                if (list.adapter !== cards) {
                    list.layoutManager = androidx.recyclerview.widget.GridLayoutManager(a, 4)
                    list.adapter = cards
                }
                cards.items = groups
                if (groups.isNotEmpty() && waitKey >= 0) {
                    if (waitKey == a.lastKeyAt) list.settled { if (mode == Mode.LEAGUES && home.page === this && a.top === home) focusIn() }
                    waitKey = -1
                }
                empty(groups.isEmpty(), if (loading) "نجيب جداول القنوات الرياضية… المباريات تطلع هنا أول ما توصل"
                    else "تظهر هنا الدوريات اللي تنقل قنواتك مبارياتها اليوم.", none = !loading)
            }
            Mode.LEAGUE -> {
                kicker.text = "تابِع   /   دوريات اليوم"; title.text = lg?.name ?: ""
                sub.text = if (Guide.table != null) "مباريات اليوم وبكرة بتوقيتها الحقيقي" else "مباريات اليوم وبكرة"
                setRows(games.filter { it.league == lg }.map { upcoming(it) })
                empty(rows.items.isEmpty(), "ما فيه مباريات لهذا الدوري")
            }
            Mode.SAVED -> {
                kicker.text = "تابِع"; title.text = "المباريات المحفوظة"; sub.text = "نننبهك قبل كل وحدة بخمس دقائق"
                val idx = a.liveIndex
                setRows(a.store.reminders().sortedBy { it.start }.mapNotNull { r ->
                    val c = idx[r.key] ?: return@mapNotNull null
                    Upcoming(r.title, r.channel, r.start, r.stop, listOf(c), game = games.firstOrNull { g -> g.start == r.start && g.rows.any { it.first.key == r.key } })
                })
                empty(rows.items.isEmpty(), "ما حفظت مباريات للحين. اختر دوري واضغط «حفظ»")
            }
            Mode.SEARCH -> {
                kicker.text = "تابِع"; title.text = "ابحث عن فريق"; sub.text = "في جداول القنوات الرياضية لليوم وبكرة"
                val q = field.text.toString().trim()
                setRows(found)
                empty(found.isEmpty(), if (q.isEmpty()) "اكتب اسم فريقك" else "نبحث…")
                if (q.isNotEmpty()) Guide.searchLater(live, Guide.terms(q)) { l ->
                    if (mode != Mode.SEARCH || field.text.toString().trim() != q) return@searchLater
                    found = l.map { h -> Upcoming(h.prog.title, iso(h.item.title), h.prog.start, h.prog.stop, listOf(h.item), repeat = h.repeat, live = h.live) }
                    setRows(found)
                    empty(found.isEmpty(), "ما لقينا «$q» لليومين الجايين")
                }
            }
        }
    }

    private var found: List<Upcoming> = emptyList()

    private fun upcoming(g: Game) = Upcoming(gameTitle(g), g.comp, g.start, g.stop, g.rows.map { it.first }, league = g.league, game = g)

    private fun setRows(l: List<Upcoming>) {
        // the list holds the focus while its rows change, or it falls to the tabs
        val inList = list.hasFocus()
        if (inList) { list.isFocusable = true; list.descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS; list.requestFocus() }
        if (list.adapter !== rows) { list.layoutManager = LinearLayoutManager(a); list.adapter = rows }
        rows.items = l
        if (inList) list.settled {
            list.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS; list.isFocusable = false; focusIn()
        }
    }

    private fun empty(isEmpty: Boolean, text: String, none: Boolean = false) {
        msg.visibility = if (isEmpty) View.VISIBLE else View.GONE
        msg.text = text
        noneTitle.visibility = if (isEmpty && none) View.VISIBLE else View.GONE
        backToLive.visibility = noneTitle.visibility
    }

    override fun onShow() {
        a.hideVideo()
        home.backdrop(null)
        a.section("live") { s, err ->
            if (s == null) { msg.text = err ?: "ما قدرنا نحمّل القنوات"; return@section }
            live = s.items
            ensureGuide()
            a.ui.removeCallbacks(minute); a.ui.postDelayed(minute, 30_000)
        }
    }

    override fun onHide() { a.ui.removeCallbacks(minute) }

    /** While the page is open: the scores and what has started or ended. */
    private val minute = object : Runnable {
        override fun run() {
            if (home.page !== this@FollowPage) return
            a.ui.postDelayed(this, 60_000)
            if (a.top !== home || loading) return
            a.matchTimes { fresh() }
            Guide.refresh(live) { fresh() }
        }
    }

    /** New matches or scores, without moving the focus. */
    private fun fresh() {
        games = Guide.today
        if (home.page !== this || a.top !== home || carrier.visibility == View.VISIBLE) return
        val lg = league
        when (mode) {
            Mode.LEAGUES -> {
                val g = grouped()
                if (g.size == cards.items.size && g.zip(cards.items).all { it.first.first === it.second.first }) { cards.swap(g); cards.refresh() } else keepPlace { draw() }
            }
            Mode.LEAGUE -> {
                val l = games.filter { it.league == lg }.map { upcoming(it) }
                if (l.size == rows.items.size) { rows.swap(l); rows.refresh() } else keepPlace { draw() }
            }
            else -> {}
        }
    }

    private fun grouped() = games.groupBy { it.league }.toSortedMap(compareBy { it.order }).map { it.key to it.value }

    /** Runs [draw] and puts the focus back on the row it was on. */
    private fun keepPlace(draw: () -> Unit) {
        val f = list.focusedChild?.let { list.getChildAdapterPosition(it) } ?: -1
        draw()
        if (f >= 0) list.settled {
            val n = list.adapter?.itemCount ?: 0
            if (n > 0) { list.scrollToPosition(f.coerceAtMost(n - 1)); list.settled { place(f.coerceAtMost(n - 1)) } }
        }
    }
    private fun place(i: Int) {
        val v = list.layoutManager?.findViewByPosition(i) ?: return
        if (!v.requestFocus()) focusIn()
    }

    private fun ensureGuide() {
        val src = a.source ?: return
        if (src !is Xtream) { msg.visibility = View.VISIBLE; msg.text = "«تابِع» يحتاج اشتراك Xtream: روابط M3U ما فيها جداول نقدر نقرأها"; return }
        if (Guide.loadedAt > 0 && System.currentTimeMillis() - Guide.loadedAt < 3600_000L && !loading) {
            games = Guide.today; draw()
            a.matchTimes { fresh() }
            Guide.refresh(live) { fresh() }
            return
        }
        if (loading) return
        loading = true
        draw()
        Guide.ensureSports(src, live, a.store.favs.toSet(), a.store.recent.toSet(),
            onPart = { d, t -> progress = "$d من $t"; games = Guide.today; if (home.page === this && mode == Mode.LEAGUES) drawThrottled(); a.matchTimes { fresh() } },
            onDone = { loading = false; progress = ""; games = Guide.today; if (home.page === this) keepPlace { draw() }; a.matchTimes { fresh() } })
    }

    private var drawnAt = 0L
    private fun drawThrottled() {
        val now = System.currentTimeMillis()
        if (cards.items.isEmpty() || now - drawnAt > 5000) { drawnAt = now; keepPlace { draw() } }
        else sub.text = "نجيب جداول القنوات الرياضية… $progress"
    }

    override fun focusIn() {
        fun first(v: View): View? = if (v.isFocusable && v.isShown) v
            else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { first(g.getChildAt(it)) } }
        val b = (0 until list.childCount).firstNotNullOfOrNull { first(list.getChildAt(it)) }
        when {
            b != null -> b.requestFocus()
            mode == Mode.SEARCH -> field.requestFocus()
            btnSaved.isShown -> { btnSaved.requestFocus(); if (mode == Mode.LEAGUES) waitKey = a.lastKeyAt }
            else -> home.focusNav()
        }
    }

    override fun onBack(): Boolean {
        if (carrier.visibility == View.VISIBLE) { carrier.visibility = View.GONE; focusIn(); return true }
        if (mode != Mode.LEAGUES) { show(Mode.LEAGUES); return true }
        return false
    }
}

/**
 * The moment card: five minutes before something you asked to be reminded of, a pane of glass
 * slides in over whatever is on screen; OK watches, Back puts it away.
 */
class Moment(private val a: MainActivity) : LinearLayout(a) {
    private val whenText = a.text("", 14f, C.HI, Fonts.uiSemi)
    private val title = a.text("", 20f, C.TXT, Fonts.uiBold, lines = 2)
    private val chan = a.text("", 15f, C.MUTED)
    private val logo = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val watch = button("شاهد الآن")
    private val later = button("لاحقاً")
    private var r: Store.Reminder? = null
    private var before: View? = null

    private fun button(t: String) = a.text(t, 16f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true; isClickable = true
        id = View.generateViewId()
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = a.focusBg(18, rest = C.SURF2)
        setPadding(a.dp(20), a.dp(9), a.dp(20), a.dp(9))
    }

    init {
        orientation = VERTICAL
        panel(28, dark = true)
        setPadding(a.dp(22), a.dp(18), a.dp(22), a.dp(18))
        val top = a.hbox(14)
        top.addView(logo, lp(a.dp(52), a.dp(52)))
        val col = a.vbox(3)
        col.addView(whenText); col.addView(title); col.addView(chan)
        top.addView(col, lp(0, WRAP, 1f))
        addView(top, lp(MATCH, WRAP))
        val btns = a.hbox(10).apply { setPadding(0, a.dp(14), 0, 0); clipChildren = false }
        btns.addView(watch); btns.addView(later)
        addView(btns, lp(WRAP, WRAP))
        // the focus stays on the card while it is up
        for (b in listOf(watch, later)) { b.nextFocusUpId = b.id; b.nextFocusDownId = b.id }
        watch.nextFocusLeftId = later.id; later.nextFocusRightId = watch.id
        watch.nextFocusRightId = watch.id; later.nextFocusLeftId = later.id
        watch.setOnClickListener { val x = r; dismiss(); if (x != null) a.watchKey(x.key) }
        later.setOnClickListener { dismiss() }
        visibility = View.GONE
        layoutDirection = L.dir
    }

    val open get() = visibility == View.VISIBLE
    val showing get() = r

    fun show(rem: Store.Reminder, item: Item?) {
        r = rem
        val mins = ((rem.start - System.currentTimeMillis() / 1000 + 59) / 60).coerceAtLeast(0)
        whenText.text = when {
            mins <= 0 -> "بدأ الحين"
            rem.auto -> "يبدأ بعد ${minutes(mins.toInt())} · بنشغّله لك"
            else -> "يبدأ بعد ${minutes(mins.toInt())}"
        }
        title.text = rem.title
        chan.text = iso(rem.channel)
        Images.load(logo, item?.logo, a.dp(52))
        if (!open) before = a.focused()
        visibility = View.VISIBLE
        alpha = 0f; translationY = a.dpf(30f)
        animate().alpha(1f).translationY(0f).setDuration(220).start()
        watch.requestFocus()
    }

    fun dismiss() {
        r = null
        animate().alpha(0f).setDuration(160).withEndAction { visibility = View.GONE }.start()
        before?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus()
        before = null
    }

    fun onKey(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (e.action == KeyEvent.ACTION_UP) dismiss()
            return true
        }
        return false
    }
}
