package com.liteiptv.tv

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * «دليل البرامج» (V3): channels down the side, the next two hours across, each programme as wide
 * as it is long. Up/down change channel, left/right move along the time; the line under the grid
 * names the programme in focus. OK on what is on now plays it; on a later one it saves a reminder.
 * Programmes are fetched only for the rows on screen, a few at a time, newest request first.
 */
class GuidePage(home: HomeScreen) : Page(home) {
    private val span = 120 * 60L                                   // two hours
    private var start = 0L
    private var channels: List<Item> = emptyList()
    private val title = a.text("دليل البرامج", 32f, C.TXT, Fonts.uiBold)
    private val times = a.hbox(0)
    private val list = TvList(a)
    private val line = a.text("", 15f, C.MUTED)
    private val msg = a.text("", 17f, C.MUTED).apply { gravity = Gravity.CENTER }
    private val nameW get() = a.dp(190)

    // ------------------------------------------------------------------ fetching, a few at a time
    private val waiting = ArrayDeque<Item>()
    private val asked = HashSet<String>()
    private var inFlight = 0

    private fun want(it: Item) {
        val c = a.epg[it.key]
        if (c != null && System.currentTimeMillis() / 1000 - c.first < 900) return
        if (!asked.add(it.key)) return
        waiting.addFirst(it)                                        // what was just scrolled to goes first
        pump()
    }

    private fun pump() {
        val src = a.source ?: return
        while (inFlight < 3 && waiting.isNotEmpty()) {
            val it = waiting.removeFirst()
            if (channels.isNotEmpty() && !isVisible(it)) { asked.remove(it.key); continue }   // scrolled past
            inFlight++
            a.io({ src.shortEpg(it, 8) }) { r ->
                inFlight--
                a.epg[it.key] = System.currentTimeMillis() / 1000 to (r ?: emptyList())
                val pos = channels.indexOfFirst { c -> c.key == it.key }
                if (pos >= 0) rows.notifyItemChanged(pos)
                pump()
            }
        }
    }

    private fun isVisible(it: Item): Boolean {
        val lm = list.layoutManager as LinearLayoutManager
        val i = channels.indexOf(it)
        return i in (lm.findFirstVisibleItemPosition() - 2)..(lm.findLastVisibleItemPosition() + 2)
    }

    // ------------------------------------------------------------------ rows
    private val rows = Rows<Item>({
        a.hbox(6).apply {
            layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(50)).apply { bottomMargin = a.dp(6) }
            clipChildren = false; clipToPadding = false
            addView(a.text("", 15f, C.TXT, Fonts.uiSemi).apply {
                background = rr(C.SURF, a.dpf(12f)); gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(a.dp(14), 0, a.dp(14), 0)
            }, lp(nameW, MATCH))
            addView(a.hbox(6).apply { clipChildren = false; clipToPadding = false }, lp(0, MATCH, 1f))
        }
    }) { v, ch, _ ->
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = iso(ch.title)
        val cells = v.getChildAt(1) as LinearLayout
        cells.removeAllViews()
        val progs = a.epg[ch.key]?.second
        if (progs == null) { want(ch); cells.addView(cell(ch, null, "…", false), lp(0, MATCH, 1f)); return@Rows }
        val end = start + span
        var at = start
        val shown = progs.filter { it.stop > start && it.start < end }.sortedBy { it.start }
        if (shown.isEmpty()) { cells.addView(cell(ch, null, "لا يوجد جدول", false), lp(0, MATCH, 1f)); return@Rows }
        for (p in shown) {
            val s = maxOf(p.start, start); val e = minOf(p.stop, end)
            if (s > at) cells.addView(View(a), lp(0, MATCH, (s - at).toFloat()))           // a gap
            cells.addView(cell(ch, p, p.title, true), lp(0, MATCH, (e - s).toFloat()))
            at = e
        }
        if (at < end) cells.addView(View(a), lp(0, MATCH, (end - at).toFloat()))
    }

    private fun cell(ch: Item, p: Prog?, text: String, focusable: Boolean) = a.text(text, 14f, C.TXT, Fonts.uiMed, focusAware = true).apply {
        isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setPadding(a.dp(12), 0, a.dp(12), 0)
        background = a.focusBg(12, rest = C.SURF2)
        isFocusable = focusable; isClickable = focusable
        if (p == null) { setTextColor(C.DIM); return@apply }
        val now = System.currentTimeMillis() / 1000
        // dark on the white of the focus; at rest, what is on now reads brighter than the rest
        val rest = if (p.start <= now && p.stop > now) C.TXT else C.MUTED
        setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(C.ON_ACC, rest)))
        setOnFocusChangeListener { _, has -> if (has) line.text = describe(ch, p) }
        setOnClickListener { pick(ch, p) }
    }

    private fun describe(ch: Item, p: Prog): String {
        val now = System.currentTimeMillis() / 1000
        val whenText = if (p.start <= now && p.stop > now) "يُعرض الآن" else if (p.stop <= now) "انتهى" else "${hhmm(p.start)} – ${hhmm(p.stop)}"
        return "${p.title}   •   ${iso(ch.title)}   •   $whenText"
    }

    private fun pick(ch: Item, p: Prog) {
        val now = System.currentTimeMillis() / 1000
        when {
            p.start <= now && p.stop > now -> { a.play(ch); a.push(PlayerScreen(a, ch, channels)) }
            p.start > now -> {
                val l = a.store.reminders()
                if (l.none { it.key == ch.key && it.start == p.start }) {
                    l.add(Store.Reminder(ch.key, p.start, p.stop, p.title, ch.title, false)); a.store.setReminders(l)
                    a.toast("✓  بننبهك قبل «${p.title}» بخمس دقائق")
                } else a.toast("محفوظة من قبل في «تابِع ← محفوظاتي»")
            }
            else -> a.toast("انتهى هذا البرنامج")
        }
    }

    override val view: View = a.vbox(8).apply {
        addView(title, lp(MATCH, WRAP))
        addView(times, lp(MATCH, a.dp(28)))
        val box = android.widget.FrameLayout(a)
        list.layoutManager = LinearLayoutManager(a)
        list.adapter = rows
        list.itemAnimator = null
        list.clipToPadding = false
        box.addView(list, flp(MATCH, MATCH))
        box.addView(msg, flp(MATCH, WRAP, Gravity.CENTER))
        addView(box, lp(MATCH, 0, 1f))
        addView(line, lp(MATCH, WRAP))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun buildTimes() {
        times.removeAllViews()
        times.addView(a.text("اليوم", 14f, C.MUTED, Fonts.uiSemi).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; setPadding(a.dp(14), 0, 0, 0) },
            lp(nameW + a.dp(6), MATCH))
        for (i in 0 until 4) times.addView(a.text(hhmm(start + i * 1800), 14f, C.MUTED, Fonts.num).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START; setPadding(a.dp(12), 0, 0, 0)
        }, lp(0, MATCH, 1f))
    }

    override fun onShow() {
        a.hideVideo(); home.backdrop(null)
        val now = System.currentTimeMillis() / 1000
        start = now - now % 1800
        buildTimes()
        if (a.source !is Xtream) { msg.text = "دليل البرامج يحتاج اشتراك Xtream"; msg.visibility = View.VISIBLE; return }
        msg.text = "جاري التحميل…"; msg.visibility = View.VISIBLE
        a.section("live") { s, err ->
            if (s == null) { msg.text = err ?: ""; return@section }
            // your channels first, then everything in the usual order (Arabic sports at the top)
            val favs = a.store.favs.mapNotNull { a.liveIndex[it] }
            val seen = favs.map { it.key }.toHashSet()
            channels = favs + s.items.filter { it.key !in seen && it.epg.isNotEmpty() }
            rows.items = channels
            msg.visibility = if (channels.isEmpty()) View.VISIBLE else View.GONE
            if (channels.isEmpty()) msg.text = "قنواتك ما فيها جداول برامج"
            if (home.page === this) list.post { focusIn() }
        }
    }

    override fun focusIn() {
        fun first(v: View): View? = if (v.isFocusable && v.isShown) v
            else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { first(g.getChildAt(it)) } }
        (0 until list.childCount).firstNotNullOfOrNull { first(list.getChildAt(it)) }?.requestFocus() ?: home.focusNav()
    }
}
