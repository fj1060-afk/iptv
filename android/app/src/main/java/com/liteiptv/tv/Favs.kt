package com.liteiptv.tv

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * «المفضلة» (V3): channels, films and series you starred, in your order. A card opens; under the
 * cards «إزالة من المفضلة» (asks first) and «تغيير الترتيب» (left/right move the card, OK or Back
 * ends). Films and series come from their small saved record, so no library has to load.
 */
class FavPage(home: HomeScreen) : Page(home) {
    private val tabs = listOf("live" to "القنوات", "vod" to "الأفلام", "series" to "المسلسلات")
    private var kind = "live"
    private var items: List<Item> = emptyList()
    private var picked = 0
    private var moving = false

    private val title = a.text("المفضلة", 32f, C.TXT, Fonts.uiBold)
    private val chips = a.hbox(6)
    private val grid = TvList(a)
    private val note = a.text("", 14f, C.MUTED)
    private val actions = a.hbox(10).apply { clipChildren = false; clipToPadding = false; setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4)) }
    private val removeBtn = a.button("إزالة من المفضلة") { removePicked() }
    private val orderBtn = a.button("تغيير الترتيب") { startMoving() }
    private val emptyBox = a.vbox(10).apply { gravity = Gravity.CENTER; visibility = View.GONE }

    private val cards = Rows<Item>({
        FrameLayout(a).apply {
            isFocusable = true; isClickable = true
            layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(128)).apply { setMargins(a.dp(7), a.dp(7), a.dp(7), a.dp(7)) }
            background = rr(C.SURF2, a.dpf(14f))
            foreground = a.ringBg(14)
            clipToOutline = true
            addView(ImageView(a), flp(MATCH, MATCH))
            addView(View(a).apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(0xD909090B.toInt(), 0x0009090B))
            }, flp(MATCH, a.dp(56), Gravity.BOTTOM))
            addView(a.text("", 15f, C.TXT, Fonts.uiSemi).apply { setPadding(a.dp(12), 0, a.dp(12), a.dp(9)) }, flp(MATCH, WRAP, Gravity.BOTTOM))
            scaleOnFocus(1.05f)
        }
    }) { v, it, pos ->
        v as FrameLayout
        val img = v.getChildAt(0) as ImageView
        val live = it.kind == "live"
        img.scaleType = if (live) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        if (live) img.setPadding(a.dp(44), a.dp(18), a.dp(44), a.dp(34)) else img.setPadding(0, 0, 0, 0)
        Images.load(img, it.logo, a.dp(if (live) 96 else 240))
        (v.getChildAt(2) as TextView).text = iso(it.title)
        v.isActivated = moving && pos == picked
        v.setOnClickListener { _ -> if (moving) stopMoving() else open(it) }
        v.setOnFocusChangeListener { x, has -> if (has) { picked = pos; note.text = noteFor(it) } }
    }

    override val view: View = a.vbox(10).apply {
        addView(title, lp(MATCH, WRAP))
        for ((k, label) in tabs) chips.addView(a.text(label, 16f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
            isFocusable = true; isClickable = true; tag = k
            background = a.focusBg(20)
            setPadding(a.dp(18), a.dp(7), a.dp(18), a.dp(8))
            setOnClickListener { show(k); grid.settled { focusIn() } }
            setOnFocusChangeListener { _, has -> if (has && kind != k) show(k) }
        })
        addView(chips, lp(WRAP, WRAP))
        val box = FrameLayout(a)
        grid.layoutManager = GridLayoutManager(a, 4)
        grid.adapter = cards
        grid.itemAnimator = null
        grid.clipToPadding = false
        box.addView(grid, flp(MATCH, MATCH))
        box.addView(emptyBox, flp(MATCH, MATCH))
        addView(box, lp(MATCH, 0, 1f))
        addView(note, lp(MATCH, WRAP))
        actions.addView(removeBtn); actions.addView(orderBtn)
        addView(actions, lp(WRAP, WRAP))
        layoutDirection = L.dir
    }

    private fun noteFor(it: Item): String =
        if (moving) "يمين / يسار: انقل «${iso(it.title)}»     ·     OK: تم"
        else listOf(iso(it.title), iso(it.cat), it.year).filter { s -> s.isNotEmpty() }.joinToString("   •   ")

    private fun load(k: String): List<Item> = when (k) {
        "live" -> a.store.favs.mapNotNull { a.liveIndex[it] }
        else -> a.store.favItems(k)
    }

    private fun show(k: String) {
        kind = k
        for (i in 0 until chips.childCount) chips.getChildAt(i).isActivated = chips.getChildAt(i).tag == k
        items = load(k)
        picked = picked.coerceIn(0, maxOf(0, items.size - 1))
        cards.items = items
        val empty = items.isEmpty()
        emptyBox.visibility = if (empty) View.VISIBLE else View.GONE
        grid.visibility = if (empty) View.GONE else View.VISIBLE
        actions.visibility = if (empty) View.GONE else View.VISIBLE
        note.text = if (empty) "" else noteFor(items[picked])
        if (empty) buildEmpty()
    }

    /** V3 «المفضلة فارغة»: what to do, and a way there. */
    private fun buildEmpty() {
        emptyBox.removeAllViews()
        val (what, where, page) = when (kind) {
            "live" -> Triple("اختر نجمة المفضلة من المشغّل أو اضغط ☰ على أي قناة لتجد قنواتك هنا.", "تصفّح القنوات", "live")
            "vod" -> Triple("افتح أي فيلم واضغط «إضافة للمفضلة» ليظهر هنا.", "تصفّح الأفلام", "vod")
            else -> Triple("افتح أي مسلسل واضغط «إضافة للمفضلة» ليظهر هنا.", "تصفّح المسلسلات", "series")
        }
        emptyBox.addView(a.text("المفضلة فارغة", 22f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
        emptyBox.addView(a.text(what, 15f, C.MUTED, lines = 2).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
        emptyBox.addView(a.button(where, primary = true) { home.show(page, focus = true) }, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
    }

    private fun open(it: Item) {
        when (it.kind) {
            "live" -> { if (a.current?.key != it.key || a.playError != null) a.play(it); a.push(PlayerScreen(a, it, items)) }
            else -> a.push(DetailScreen(a, it))
        }
    }

    private fun removePicked() {
        val it = items.getOrNull(picked) ?: return
        val what = when (it.kind) { "live" -> "القناة"; "vod" -> "الفيلم"; else -> "المسلسل" }
        a.ask("", "إزالة $what من المفضلة؟", "ستبقى «${it.title}» متاحة ضمن ${if (it.kind == "live") "كل القنوات" else "المكتبة"}.",
            "إزالة" to {
                a.store.toggleFav(it)
                a.toast("✓  انشالت «${it.title}» من المفضلة")
                show(kind)
                if (items.isEmpty()) emptyBox.post { (emptyBox.getChildAt(2))?.requestFocus() } else focusIn()
            }, "إلغاء" to {})
    }

    private fun startMoving() {
        if (items.size < 2) { a.toast("تحتاج عنصرين على الأقل لتغيير الترتيب"); return }
        moving = true
        cards.refresh()
        note.text = noteFor(items[picked])
        focusIn()
    }

    private fun stopMoving() {
        moving = false
        cards.refresh()
        a.toast("✓  حفظنا الترتيب")
        items.getOrNull(picked)?.let { note.text = noteFor(it) }
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (!moving || e.action != KeyEvent.ACTION_DOWN) return false
        // towards the start is earlier in the order: right in Arabic, left in English
        val back = if (L.en) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val d = when (e.keyCode) { back -> -1; KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            KeyEvent.KEYCODE_DPAD_UP -> -4; KeyEvent.KEYCODE_DPAD_DOWN -> 4; else -> return false }
        val sel = items.getOrNull(picked) ?: return true
        // one place at a time (up/down = a whole row), each saved
        repeat(kotlin.math.abs(d)) {
            val keys = items.map { x -> x.key }
            if (keys.indexOf(sel.key) + Integer.signum(d) in keys.indices) { a.store.moveFav(sel.key, keys, Integer.signum(d)); items = load(kind) }
        }
        val j = items.indexOfFirst { x -> x.key == sel.key }
        picked = j
        cards.items = items
        grid.settled { (grid.layoutManager as GridLayoutManager).findViewByPosition(picked)?.requestFocus() ?: grid.scrollToPosition(picked) }
        note.text = noteFor(sel)
        return true
    }

    override fun onBack(): Boolean {
        if (moving) { stopMoving(); return true }
        return false
    }

    override fun onShow() {
        a.hideVideo(); home.backdrop(null)
        if (a.sections["live"] == null) a.section("live") { _, _ -> if (home.page === this) show(kind) }
        show(kind)
    }

    override fun focusIn() {
        val lm = grid.layoutManager as GridLayoutManager
        if (items.isEmpty()) { chips.getChildAt(tabs.indexOfFirst { it.first == kind }).requestFocus(); return }
        lm.findViewByPosition(picked)?.requestFocus() ?: run { grid.scrollToPosition(picked); grid.settled { lm.findViewByPosition(picked)?.requestFocus() } }
    }
}
