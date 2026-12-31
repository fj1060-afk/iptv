package com.liteiptv.tv

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C as MC
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

/**
 * The player's menu (☰): a pane of dark glass at the start side. The first level lists what can
 * be changed with its current value; OK opens the choices in place, Back returns.
 */
class PlayerMenu(private val a: MainActivity, private val host: PlayerScreen) : FrameLayout(a) {
    private class Entry(val label: String, val value: String = "", val chosen: Boolean = false, val run: () -> Unit)

    private val title = a.text("", 21f, C.TXT, Fonts.uiBold)
    private val list = a.vbox(6)
    /** V3: one quiet line under the choices that says what they do. */
    private val note = a.text("", 13f, C.MUTED, lines = 2)
    private val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; isFocusable = false; addView(list) }
    private var level: String? = null
    private var lastTop = 0

    init {
        // V3: a compact panel at the top of the start side, the picture open around it
        val pane = a.vbox(10).apply {
            panel(24, dark = true)
            setPadding(a.dp(14), a.dp(18), a.dp(14), a.dp(16))
            addView(title, lp(MATCH, WRAP).apply { marginStart = a.dp(8); bottomMargin = a.dp(4) })
            addView(scroll, lp(MATCH, WRAP))
            addView(note, lp(MATCH, WRAP).apply { marginStart = a.dp(8); marginEnd = a.dp(8); topMargin = a.dp(4) })
        }
        addView(pane, flp(a.dp(360), WRAP, Gravity.START or Gravity.TOP).apply { setMargins(a.dp(40), a.dp(48), a.dp(40), a.dp(40)) })
        visibility = View.GONE
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    val open get() = visibility == View.VISIBLE

    fun show() {
        direct = false
        visibility = View.VISIBLE
        alpha = 0f; translationX = a.dpf(40f)
        animate().alpha(1f).translationX(0f).setDuration(180).start()
        top()
    }

    fun close() {
        level = null
        animate().alpha(0f).setDuration(140).withEndAction { visibility = View.GONE }.start()
    }

    private var direct = false

    /** Back inside the menu: from choices to the list, from the list to the picture. */
    fun back() = if (level != null && !direct) top(lastTop) else close()

    /** Straight to one list, from the player's buttons. */
    fun openAt(which: String) {
        show(); direct = true
        when (which) {
            "quality" -> quality(); "audio" -> audio(); "subs" -> subs(); "aspect" -> aspect(); "sleep" -> sleep(); "more" -> more()
            else -> { direct = false }
        }
    }

    private fun fill(head: String, entries: List<Entry>, focus: Int, hint: String = "") {
        title.text = head
        note.text = hint; note.visibility = if (hint.isEmpty()) View.GONE else View.VISIBLE
        // the sheet holds at most eight rows; more scroll inside it
        (scroll.layoutParams as LinearLayout.LayoutParams).height = if (entries.size > 8) a.dp(8 * 52) else LinearLayout.LayoutParams.WRAP_CONTENT
        scroll.requestLayout()
        list.removeAllViews()
        for (e in entries) {
            val row = a.hbox(10).apply {
                isFocusable = true; isClickable = true
                background = a.focusBg(13, rest = 0x12FFFFFF)
                setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
                addView(a.text(e.label, 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
                if (e.value.isNotEmpty()) addView(a.text(e.value, 14f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
                if (e.chosen) addView(a.text("✓", 15f, C.MUTED, Fonts.uiBold, focusAware = true, focusedColor = C.ON_ACC).inRow())
                setOnClickListener { e.run() }
            }
            list.addView(row, lp(MATCH, WRAP))
        }
        list.post { list.getChildAt(focus.coerceIn(0, (list.childCount - 1).coerceAtLeast(0)))?.requestFocus() }
    }

    // ------------------------------------------------------------------ first level
    private fun top(focus: Int = 0) {
        level = null
        val item = host.item
        val live = item.kind == "live"
        val e = ArrayList<Entry>()
        e.add(Entry("الجودة", qualityNow()) { quality() })
        val audio = tracks(MC.TRACK_TYPE_AUDIO)
        e.add(Entry("الصوت", audio.firstOrNull { it.third }?.let { name(it.first.getTrackFormat(it.second), 0) } ?: "") { audio() })
        val text = tracks(MC.TRACK_TYPE_TEXT)
        e.add(Entry("الترجمة", text.firstOrNull { it.third }?.let { name(it.first.getTrackFormat(it.second), 0) } ?: "بدون") { subs() })
        e.add(Entry("أبعاد الصورة", a.ASPECT_NAMES[a.store.aspect.coerceIn(0, 2)]) { aspect() })
        e.add(Entry("مؤقت النوم", sleepText()) { sleep() })
        if (live) {
            e.add(Entry(if (a.store.isFav(item)) "شيلها من المفضلة" else "أضفها للمفضلة", "") {
                val on = a.store.toggleFav(item)
                a.toast(if (on) "✓  أُضيفت ${item.title} إلى المفضلة" else "✓  أُزيلت ${item.title} من المفضلة")
                top(lastTop)
            })
            if (a.source is Xtream) e.add(Entry("جدول البرامج", if ((a.stream ?: item).ext["archive"] != null) "فيه إعادة" else "") {
                close(); a.push(ScheduleScreen(a, item))
            })
        }
        e.forEachIndexed { i, x -> val r = x.run; e[i] = Entry(x.label, x.value, x.chosen) { lastTop = i; r() } }
        fill(if (live) iso(item.title) else "خيارات التشغيل", e, focus)
    }

    /** «المزيد»: the schedule, the picture's shape, the sleep timer, closing the player. */
    private fun more() {
        level = "more"; direct = false
        val item = host.item
        val e = ArrayList<Entry>()
        if (item.kind == "live" && a.source is Xtream) e.add(Entry("دليل البرامج", "", false) { close(); a.push(ScheduleScreen(a, item)) })
        e.add(Entry("نسبة الأبعاد", a.ASPECT_NAMES[a.store.aspect.coerceIn(0, 2)], false) { direct = true; aspect() })
        e.add(Entry("مؤقت النوم", sleepText(), false) { direct = true; sleep() })
        e.add(Entry("إغلاق المشغّل", "", false) { close(); a.pop() })
        fill("المزيد", e, 0, "اضغط رجوع لاستئناف المشاهدة.")
    }

    private fun sleepText(): String {
        if (a.sleepAt == 0L) return "مطفي"
        val m = ((a.sleepAt - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
        return "باقي ${minutes(m.toInt())}"
    }

    // ------------------------------------------------------------------ choices
    fun qualityNow(): String {
        val h = a.player.videoSize.height
        val auto = !a.player.trackSelectionParameters.overrides.keys.any { it.type == MC.TRACK_TYPE_VIDEO }
        return (if (h > 0) "${h}p" else "") + if (auto && tracks(MC.TRACK_TYPE_VIDEO).size > 1) " · تلقائي" else ""
    }

    /** The resolutions the stream offers (adaptive streams), then the channel's other copies. */
    private fun quality() {
        level = "quality"
        val e = ArrayList<Entry>()
        val video = tracks(MC.TRACK_TYPE_VIDEO)
        val overridden = a.player.trackSelectionParameters.overrides.keys.any { it.type == MC.TRACK_TYPE_VIDEO }
        if (video.size > 1) {
            e.add(Entry("تلقائي", "حسب سرعة الإنترنت", !overridden) {
                a.player.trackSelectionParameters = a.player.trackSelectionParameters.buildUpon().clearOverridesOfType(MC.TRACK_TYPE_VIDEO).build()
                close()
            })
            for (t in video.sortedByDescending { it.first.getTrackFormat(it.second).height }.distinctBy { it.first.getTrackFormat(it.second).height }) {
                val f = t.first.getTrackFormat(t.second)
                val rate = if (f.bitrate > 0) String.format(java.util.Locale.US, "%.1f Mb", f.bitrate / 1e6) else ""
                e.add(Entry(if (f.height > 0) "${f.height}p" else "مسار", rate, overridden && t.third) {
                    a.player.trackSelectionParameters = a.player.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(t.first.mediaTrackGroup, t.second)).build()
                    close()
                })
            }
        }
        val item = host.item
        if (item.variants.size > 1) {
            val cur = a.stream?.key
            val m = a.store.measured()
            for (v in item.variants) {
                val seen = m[v.key]?.let { (h, fps) -> "شغّلناها ${h}p" + if (fps > 0) " · $fps" else "" } ?: "نسخة ثانية من القناة"
                e.add(Entry("نسخة ${Merge.variantLabel(v)}", seen, v.key == cur) {
                    a.store.setPreferred(item.key, v.key)
                    a.play(item, 0, v)
                    a.toast("نشغّل نسخة ${Merge.variantLabel(v)}، وبنتذكرها لهذي القناة")
                    close()
                })
            }
        }
        if (e.isEmpty()) e.add(Entry("هذا البث بجودة وحدة", qualityNow().ifEmpty { "ما يعرض المزوّد غيرها" }, true) { close() })
        val now = qualityNow()
        fill("الجودة", e, e.indexOfFirst { it.chosen }.coerceAtLeast(0),
            (if (now.isNotEmpty()) "الصورة الحالية: $now. " else "") + if (video.size > 1) "اختر دقة ثابتة عند الحاجة." else "النسخ الثانية من نفس القناة، الأفضل أول.")
    }

    private fun copies() {
        level = "copies"
        val item = host.item
        val cur = a.stream?.key
        val m = a.store.measured()
        fill("النسخة", item.variants.map { v ->
            val seen = m[v.key]?.let { (h, fps) -> "شغّلناها ${h}p" + if (fps > 0) " · $fps" else "" } ?: ""
            Entry(Merge.variantLabel(v), seen, v.key == cur) {
                a.store.setPreferred(item.key, v.key)
                a.play(item, 0, v)
                a.toast("نشغّل نسخة ${Merge.variantLabel(v)}، وبنتذكرها لهذي القناة")
                close()
            }
        }, item.variants.indexOfFirst { it.key == cur }.coerceAtLeast(0))
    }

    /** (group, index in group, selected) for the playable tracks of one type. */
    private fun tracks(type: Int): List<Triple<Tracks.Group, Int, Boolean>> {
        val out = ArrayList<Triple<Tracks.Group, Int, Boolean>>()
        for (g in a.player.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) if (g.isTrackSupported(i)) out.add(Triple(g, i, g.isTrackSelected(i)))
        }
        return out
    }

    private fun name(f: Format, n: Int): String {
        val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let {
            Locale.forLanguageTag(it).getDisplayLanguage(Locale("ar")).takeIf { d -> d.isNotBlank() && d != it }
        }
        val base = f.label?.takeIf { it.isNotBlank() } ?: lang ?: "مسار ${n + 1}"
        val ch = when (f.channelCount) { 1 -> " · أحادي"; 6 -> " · 5.1"; 8 -> " · 7.1"; else -> "" }
        return base + ch
    }

    private fun select(type: Int, t: Triple<Tracks.Group, Int, Boolean>?) {
        val b = a.player.trackSelectionParameters.buildUpon()
        if (t == null) b.setTrackTypeDisabled(type, true)
        else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(t.first.mediaTrackGroup, t.second))
        a.player.trackSelectionParameters = b.build()
    }

    private fun audio() {
        level = "audio"
        val ts = tracks(MC.TRACK_TYPE_AUDIO)
        if (ts.size <= 1) {
            fill("الصوت", listOf(Entry(ts.firstOrNull()?.let { name(it.first.getTrackFormat(it.second), 0) } ?: "الصوت الأصلي", "", true) { close() }), 0,
                "هذا البث فيه مسار صوت واحد.")
            return
        }
        fill("الصوت", ts.mapIndexed { i, t ->
            Entry(name(t.first.getTrackFormat(t.second), i), "", t.third) { select(MC.TRACK_TYPE_AUDIO, t); close() }
        }, ts.indexOfFirst { it.third }.coerceAtLeast(0), "تختلف المسارات حسب البث المتاح.")
    }

    private fun subs() {
        level = "subs"
        val ts = tracks(MC.TRACK_TYPE_TEXT)
        if (ts.isEmpty()) {
            fill("الترجمة", listOf(Entry("إيقاف", "", true) { close() }), 0, "لا توجد ترجمة في هذا البث.")
            return
        }
        val off = a.player.trackSelectionParameters.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT) || ts.none { it.third }
        val e = arrayListOf(Entry("إيقاف", "", off) { select(MC.TRACK_TYPE_TEXT, null); close() })
        ts.forEachIndexed { i, t ->
            e.add(Entry(name(t.first.getTrackFormat(t.second), i), "", t.third && !off) { select(MC.TRACK_TYPE_TEXT, t); close() })
        }
        fill("الترجمة", e, e.indexOfFirst { it.chosen }.coerceAtLeast(0), if (off) "الترجمة مطفأة على هذا البث." else "اختر «إيقاف» لإطفاء الترجمة على هذا البث.")
    }

    private fun aspect() {
        level = "aspect"
        val cur = a.store.aspect.coerceIn(0, 2)
        val hints = listOf("الصورة كاملة بدون قص", "تمتد على الشاشة كلها", "تملأ الشاشة وتقص الأطراف")
        fill("أبعاد الصورة", a.ASPECT_NAMES.mapIndexed { i, n ->
            Entry(n, "", i == cur) { a.setAspect(i); aspect() }
        }, cur, hints[cur] + ".")
    }

    private fun sleep() {
        level = "sleep"
        val opts = listOf(0, 15, 30, 60, 90, 120)
        val on = a.sleepAt > 0
        fill("مؤقت النوم", opts.map { m ->
            Entry(if (m == 0) "إيقاف" else "بعد $m دقيقة", "", if (m == 0) !on else false) {
                a.setSleep(m)
                a.toast(if (m == 0) "طفّينا مؤقت النوم" else "بنوقف التشغيل بعد $m دقيقة")
                close()
            }
        }, 0, if (on) "التشغيل يتوقف تلقائياً في الوقت المحدد." else "يوقف التشغيل بعد المدة اللي تختارها.")
    }
}

/** What's on a channel today and tomorrow; past programmes play again when the provider keeps them. */
class ScheduleScreen(a: MainActivity, private val item: Item) : Screen(a) {
    private val stream = a.stream?.takeIf { s -> item.variants.any { it.key == s.key } || s.key == item.key } ?: a.pickVariant(item)
    private var progs: List<Prog> = emptyList()
    private val list = TvList(a)
    private val msg = a.text("نجيب الجدول…", 17f, C.MUTED, lines = 3).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val head = a.text("", 15f, C.MUTED)

    private val rows = Rows<Prog>({
        a.hbox(16).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(16)
            setPadding(a.dp(18), a.dp(10), a.dp(18), a.dp(10))
            layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(66)).apply { bottomMargin = a.dp(2) }
            addView(a.text("", 16f, C.MUTED, Fonts.num, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow(), lp(a.dp(120), WRAP))
            addView(a.text("", 17f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
            addView(a.text("", 13f, C.ON_ACC, Fonts.uiBold).apply { setPadding(a.dp(10), a.dp(3), a.dp(10), a.dp(4)) })
        }
    }) { v, p, _ ->
        v as LinearLayout
        val now = System.currentTimeMillis() / 1000
        (v.getChildAt(0) as TextView).text = iso("${day(p.start)} ${hhmm(p.start)}")
        (v.getChildAt(1) as TextView).text = p.title
        val badge = v.getChildAt(2) as TextView
        val live = p.start <= now && p.stop > now
        val again = p.stop <= now && a.source?.catchup(stream, p) != null
        badge.visibility = if (live || again) View.VISIBLE else View.GONE
        badge.text = if (live) "الحين" else "شاهد"
        badge.background = rr(if (live) C.RED else C.HI, a.dpf(9f))
        v.alpha = if (p.stop <= now && !again) 0.55f else 1f
        v.setOnClickListener { _ -> open(p) }
    }

    override val view: View = FrameLayout(a).apply {
        val pane = a.vbox(10).apply {
            panel(28)
            setPadding(a.dp(18), a.dp(20), a.dp(18), a.dp(14))
            addView(a.text("جدول ${iso(item.title)}", 22f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP).apply { marginStart = a.dp(12) })
            addView(head, lp(MATCH, WRAP).apply { marginStart = a.dp(12) })
            val box = FrameLayout(a)
            list.layoutManager = LinearLayoutManager(a); list.adapter = rows; list.itemAnimator = null
            box.addView(list, flp(MATCH, MATCH)); box.addView(msg, flp(MATCH, WRAP, Gravity.CENTER))
            addView(box, lp(MATCH, 0, 1f))
        }
        addView(pane, flp(a.dp(760), MATCH, Gravity.CENTER_HORIZONTAL).apply { setMargins(0, a.dp(28), 0, a.dp(28)) })
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun day(ts: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ts * 1000 }
        val t = java.util.Calendar.getInstance()
        val d = (c.get(java.util.Calendar.YEAR) * 400 + c.get(java.util.Calendar.DAY_OF_YEAR)) -
            (t.get(java.util.Calendar.YEAR) * 400 + t.get(java.util.Calendar.DAY_OF_YEAR))
        return when (d) { 0 -> ""; -1 -> "أمس"; 1 -> "بكرة"; else -> String.format(Locale.US, "%d/%d", c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1) }
    }

    override fun onShow() {
        a.hideVideo()
        a.ambient.show(item.logo)
        if (progs.isNotEmpty()) { focusNow(); return }
        val src = a.source ?: return
        a.io({ src.schedule(stream) }) { r ->
            progs = r.orEmpty()
            rows.items = progs
            if (progs.isEmpty()) { msg.text = "المزوّد ما عطانا جدول لهذي القناة"; return@io }
            msg.visibility = View.GONE
            val days = stream.ext["archive"]?.toIntOrNull()
            head.text = if (days != null) "البرامج اللي خلصت تقدر تشوفها من جديد (آخر $days يوم)" else "هذي القناة ما فيها إعادة عند المزوّد"
            focusNow()
        }
    }

    private fun focusNow() {
        val now = System.currentTimeMillis() / 1000
        val i = progs.indexOfFirst { it.stop > now }.coerceAtLeast(0)
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(i, a.dp(140))
        list.post { list.layoutManager?.findViewByPosition(i)?.requestFocus() ?: list.getChildAt(0)?.requestFocus() }
    }

    private fun open(p: Prog) {
        val now = System.currentTimeMillis() / 1000
        when {
            p.start <= now && p.stop > now -> { a.play(item); a.pop() }
            p.start > now -> a.toast("يبدأ ${day(p.start).ifEmpty { "اليوم" }} الساعة ${hhmm(p.start)}")
            else -> {
                val u = a.source?.catchup(stream, p)
                if (u == null) { a.toast("المزوّد ما يحتفظ بهذا البرنامج"); return }
                val c = Item("catchup", "${stream.id}@${p.start}", "${item.title} · ${p.title}", u, item.title, item.logo)
                a.push(PlayerScreen(a, c, emptyList()))
            }
        }
    }

    override fun onKey(e: KeyEvent) = false
}
