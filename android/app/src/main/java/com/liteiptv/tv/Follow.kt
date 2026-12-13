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
class Upcoming(val title: String, val sub: String, val start: Long, val stop: Long, val channels: List<Item>) {
    val channel get() = channels.first()
}

/**
 * «تابِع»: today's and tomorrow's matches from the guide, or what a search finds, with
 * watch now / remind me / play it for me. Searches can be saved as follows.
 */
class FollowPage(home: HomeScreen) : Page(home) {
    private var live: List<Item> = emptyList()
    private var shown: List<Upcoming> = emptyList()
    private var loading = false
    private val list = RecyclerView(a)
    private val msg = a.text("", 18f, C.MUTED, lines = 4).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val head = a.text("", 16f, C.MUTED, Fonts.uiSemi)
    private val field = EditText(a).apply {
        hint = "تابِع فريق أو برنامج… مثل: الهلال / Al Hilal"
        setHintTextColor(C.DIM); setTextColor(C.TXT); typeface = Fonts.ui; textSize = 18f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rr(0x33FFFFFF, a.dpf(24f), a.dp(2), C.ACC))
            addState(intArrayOf(), a.glass(24, Glass.RAISED))
        }
        setPadding(a.dp(22), a.dp(12), a.dp(22), a.dp(12))
        setOnEditorActionListener { _, _, _ -> run(); false }
    }
    private lateinit var save: TextView
    private val chipRow = a.hbox(8).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(4)) }
    private val chips = HorizontalScrollView(a).apply {
        isHorizontalScrollBarEnabled = false; isFocusable = false; isFillViewport = true; clipToPadding = false
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(chipRow, FrameLayout.LayoutParams(WRAP, MATCH))
    }

    private val rows = Rows<Upcoming>({
        a.hbox(14).apply {
            background = a.glass(18)
            setPadding(a.dp(18), a.dp(10), a.dp(14), a.dp(10))
            layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(88)).apply { bottomMargin = a.dp(8) }
            val time = a.vbox(2)
            time.addView(a.text("", 13f, C.MUTED))
            time.addView(a.text("", 19f, C.TXT, Fonts.numSemi))
            addView(time, lp(a.dp(96), WRAP))
            addView(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, lp(a.dp(40), a.dp(40)))
            val col = a.vbox(4)
            col.addView(a.text("", 18f, C.TXT, Fonts.uiBold))
            col.addView(a.text("", 13f, C.MUTED))
            addView(col, lp(0, WRAP, 1f))
            val acts = a.hbox(8)
            repeat(2) { acts.addView(action()) }
            addView(acts)
        }
    }) { v, u, _ -> bind(v as LinearLayout, u) }

    private fun action() = a.text("", 15f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true; isClickable = true
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = a.focusBg(18, rest = C.SURF2)
        setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8))
        scaleOnFocus(1.05f)
    }

    override val view: View = a.vbox(10).apply {
        setPadding(a.dp(60), a.dp(4), a.dp(60), a.dp(16))
        val top = a.hbox(12)
        top.addView(field, lp(0, WRAP, 1f))
        save = action().apply { text = "احفظها"; setOnClickListener { saveFollow() } }
        top.addView(save)
        addView(top, lp(MATCH, WRAP))
        addView(chips, lp(MATCH, WRAP))
        addView(head, lp(MATCH, WRAP).apply { marginStart = a.dp(8) })
        val box = FrameLayout(a)
        list.layoutManager = LinearLayoutManager(a); list.adapter = rows; list.itemAnimator = null
        list.clipToPadding = false
        box.addView(list, flp(MATCH, MATCH)); box.addView(msg, flp(MATCH, WRAP, Gravity.CENTER))
        addView(box, lp(MATCH, 0, 1f))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun bind(v: LinearLayout, u: Upcoming) {
        val now = System.currentTimeMillis() / 1000
        val time = v.getChildAt(0) as LinearLayout
        val on = u.start <= now && u.stop > now
        (time.getChildAt(0) as TextView).text = if (on) "الحين" else dayName(u.start)
        (time.getChildAt(0) as TextView).setTextColor(if (on) C.RED else C.MUTED)
        (time.getChildAt(1) as TextView).text = hhmm(u.start)
        Images.load(v.getChildAt(1) as ImageView, u.channel.logo, a.dp(40))
        val col = v.getChildAt(2) as LinearLayout
        (col.getChildAt(0) as TextView).text = u.title
        (col.getChildAt(1) as TextView).text = u.sub
        val acts = v.getChildAt(3) as LinearLayout
        val b1 = acts.getChildAt(0) as TextView
        val b2 = acts.getChildAt(1) as TextView
        if (on) {
            b1.text = "شاهد الآن"; b1.setOnClickListener { a.watch(u.channel, u.channels) }
            b2.visibility = View.GONE
            return
        }
        val r = a.store.reminder(u.channel.key, u.start)
        b1.text = if (r != null) "✓ منبّه" else "نبّهني"
        b1.setOnClickListener { remind(u, auto = false) }
        b2.visibility = View.VISIBLE
        b2.text = if (r?.auto == true) "✓ يشتغل تلقائياً" else "شغّله لي"
        b2.setOnClickListener { remind(u, auto = true) }
    }

    private fun remind(u: Upcoming, auto: Boolean) {
        val l = a.store.reminders()
        val cur = l.firstOrNull { it.key == u.channel.key && it.start == u.start }
        when {
            cur == null -> {
                l.add(Store.Reminder(u.channel.key, u.start, u.stop, u.title, u.channel.title, auto))
                a.toast(if (auto) "بنشغّل ${u.title} أول ما يبدأ" else "بننبهك قبل ${u.title} بخمس دقائق")
            }
            auto && !cur.auto -> { cur.auto = true; a.toast("بنشغّل ${u.title} أول ما يبدأ") }
            auto -> { cur.auto = false; a.toast("بننبهك بس، بدون تشغيل تلقائي") }
            else -> { l.remove(cur); a.toast("شلنا التنبيه") }
        }
        a.store.setReminders(l)
        rows.refresh()
    }

    private fun dayName(ts: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ts * 1000 }
        val t = java.util.Calendar.getInstance()
        return when (c.get(java.util.Calendar.DAY_OF_YEAR) - t.get(java.util.Calendar.DAY_OF_YEAR) +
            365 * (c.get(java.util.Calendar.YEAR) - t.get(java.util.Calendar.YEAR))) {
            0 -> "اليوم"; 1 -> "بكرة"; else -> String.format(java.util.Locale.US, "%d/%d", c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1)
        }
    }

    private fun bindChips() {
        chipRow.removeAllViews()
        val fs = a.store.follows
        chips.visibility = if (fs.isEmpty()) View.GONE else View.VISIBLE
        for (f in fs.asReversed()) {
            chipRow.addView(action().apply {
                text = f
                setOnClickListener { field.setText(f); run() }
                setOnLongClickListener { a.store.follows = a.store.follows - f; a.toast("ما عاد نتابع «$f»"); bindChips(); true }
            })
        }
        chips.post { chips.scrollTo(chipRow.width, 0) }
    }

    private fun saveFollow() {
        val q = field.text.toString().trim()
        if (q.isEmpty()) { a.toast("اكتب اسم الفريق أو البرنامج أول"); return }
        a.store.follows = listOf(q) + a.store.follows.filter { Names.norm(it) != Names.norm(q) }
        a.toast("حفظنا «$q». اضغط عليها مطولاً لو تبي تشيلها")
        bindChips()
    }

    override fun onShow() {
        bindChips()
        a.hideVideo()
        a.section("live") { s, err ->
            if (s == null) { msg.text = err ?: "ما قدرنا نحمّل القنوات"; return@section }
            live = s.items
            ensureGuide()
        }
    }

    private fun ensureGuide() {
        val src = a.source ?: return
        val url = src.guideUrl()
        if (url == null) {
            msg.text = "«تابِع» يحتاج دليل البرامج الكامل (XMLTV)، وهذا متوفر لاشتراكات Xtream"
            return
        }
        if (Guide.loadedAt > 0 && System.currentTimeMillis() - Guide.loadedAt < 6 * 3600_000L) { run(); return }
        if (loading) return
        loading = true
        msg.visibility = View.VISIBLE
        msg.text = "نحمّل دليل البرامج…\nأول مرة ممكن ياخذ دقيقة مع المزوّدين الكبار"
        val ids = HashSet<String>()
        for (it in live) { if (it.epg.isNotEmpty()) ids.add(it.epg); it.variants.forEach { v -> if (v.epg.isNotEmpty()) ids.add(v.epg) } }
        a.ioResult({ Guide.load(url, ids) }) { err ->
            loading = false
            if (err != null) { msg.text = "ما قدرنا نحمّل دليل البرامج.\n$err"; return@ioResult }
            run()
        }
    }

    private fun run() {
        val q = field.text.toString().trim()
        if (Guide.loadedAt == 0L) return
        shown = if (q.isEmpty()) Guide.games(live).map { g ->
            val names = g.rows.map { it.first.title }
            Upcoming(g.title, listOf(g.comp, if (names.size > 1) "على ${names.size} قنوات" else iso(names[0]))
                .filter { it.isNotEmpty() }.joinToString("  ·  "), g.start, g.stop, g.rows.map { it.first })
        } else Guide.search(live, Guide.terms(q)).map { (it, p) ->
            Upcoming(p.title, iso(it.title), p.start, p.stop, listOf(it))
        }
        val inList = list.hasFocus()
        rows.items = shown
        list.scrollToPosition(0)
        if (inList) list.post { focusIn() }        // the old rows are gone: keep the focus on the page
        head.text = if (q.isEmpty()) "مباريات اليوم وبكرة  ·  ${shown.size}" else "«$q» في الدليل  ·  ${shown.size}"
        msg.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        msg.text = if (q.isEmpty()) "ما لقينا مباريات في دليل البرامج لليوم وبكرة.\nاكتب اسم فريق أو برنامج تبي تتابعه"
        else "ما لقينا «$q» في دليل اليومين الجايين"
    }

    override fun focusIn() {
        val first = list.layoutManager?.findViewByPosition(0) as? LinearLayout
        val b = (first?.getChildAt(3) as? LinearLayout)?.getChildAt(0)
        if (b != null) b.requestFocus() else field.requestFocus()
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
        layoutDirection = View.LAYOUT_DIRECTION_RTL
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
