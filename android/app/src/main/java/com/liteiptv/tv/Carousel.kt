package com.liteiptv.tv

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Changing channel without leaving the picture: a row of glass cards that turn toward the middle,
 * over the lower part of the video. Left/right move (left is next, as Arabic reads), up/down
 * change the list, OK plays the middle card.
 */
class Carousel(private val a: MainActivity) : FrameLayout(a) {
    class Source(val label: String, val items: List<Item>)

    private var sources: List<Source> = emptyList()
    private var which = 0
    private val items get() = sources.getOrNull(which)?.items.orEmpty()
    var index = 0; private set
    private var pos = 0f
    private var anim: ValueAnimator? = null
    private val logos = HashMap<String, Bitmap?>()

    private val chips = a.hbox(8)
    private val name = a.text("", 24f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val now = a.text("", 16f, C.MUTED, lines = 1).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val stage = Stage()

    init {
        // shade the lower half so the cards read on any picture
        background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xF207090D.toInt(), 0xB307090D.toInt(), 0x0007090D)
        )
        val col = a.vbox(10).apply { gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(chips, lp(WRAP, WRAP))
        col.addView(stage, lp(MATCH, a.dp(190)))
        col.addView(name, lp(MATCH, WRAP))
        col.addView(now, lp(MATCH, WRAP).apply { setMargins(a.dp(120), 0, a.dp(120), 0) })
        col.addView(a.text("يسار ويمين: القنوات   ·   أعلى وأسفل: القائمة   ·   ${iso("OK")} شغّل   ·   رجوع: إغلاق", 13f, C.DIM).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, lp(MATCH, WRAP).apply { topMargin = a.dp(6) })
        addView(col, flp(MATCH, WRAP, Gravity.BOTTOM).apply { bottomMargin = a.dp(26) })
        visibility = View.GONE
        layoutDirection = L.dir
    }

    val open get() = visibility == View.VISIBLE
    val current: Item? get() = items.getOrNull(index)

    fun show(srcs: List<Source>, playing: Item) {
        sources = srcs.filter { it.items.isNotEmpty() }
        which = sources.indexOfFirst { s -> s.items.any { it.key == playing.key } }.coerceAtLeast(0)
        index = items.indexOfFirst { it.key == playing.key }.coerceAtLeast(0)
        pos = index.toFloat()
        bindChips(); bindText()
        visibility = View.VISIBLE
        alpha = 0f; translationY = a.dpf(40f)
        animate().alpha(1f).translationY(0f).setDuration(200).start()
        stage.invalidate()
    }

    fun close() {
        animate().alpha(0f).translationY(a.dpf(30f)).setDuration(160).withEndAction { visibility = View.GONE }.start()
    }

    fun move(step: Int) {
        if (items.isEmpty()) return
        index = (index + step).coerceIn(0, items.size - 1)
        anim?.cancel()
        anim = ValueAnimator.ofFloat(pos, index.toFloat()).apply {
            duration = 220; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { pos = it.animatedValue as Float; stage.invalidate() }
            start()
        }
        bindText()
    }

    fun switchList(step: Int) {
        if (sources.size < 2) return
        val key = current?.key
        which = (which + step + sources.size) % sources.size
        index = items.indexOfFirst { it.key == key }.coerceAtLeast(0)
        pos = index.toFloat()
        bindChips(); bindText(); stage.invalidate()
    }

    private fun bindChips() {
        chips.removeAllViews()
        sources.forEachIndexed { i, s ->
            chips.addView(a.text("${s.label}  ${s.items.size}", 15f, if (i == which) C.ON_ACC else C.TXT, Fonts.uiSemi).apply {
                background = if (i == which) rr(C.ACC, a.dpf(16f)) else a.glass(16, Glass.DARK)
                setPadding(a.dp(16), a.dp(6), a.dp(16), a.dp(7))
            })
        }
    }

    private fun bindText() {
        val it = current ?: return
        name.text = "${iso(it.num.toString())}  ${iso(it.title)}"
        val t = System.currentTimeMillis() / 1000
        val p = a.epg[it.key]?.second?.firstOrNull { p -> p.start <= t && p.stop > t }
        now.text = p?.let { "الحين: ${it.title}" } ?: iso(it.cat)
        if (p == null) {
            val src = a.source ?: return
            val asked = it
            if (a.epg.containsKey(asked.key)) return
            a.epg[asked.key] = t to emptyList()
            a.io({ src.shortEpg(asked) }) { r -> if (r != null) { a.epg[asked.key] = t to r; if (current === asked) bindText() } }
        }
    }

    private fun logo(it: Item): Bitmap? {
        if (logos.containsKey(it.key)) return logos[it.key]
        logos[it.key] = null
        Images.get(it.logo, a.dp(120)) { b -> logos[it.key] = b; if (b != null) stage.invalidate() }
        return null
    }

    private inner class Stage : View(a) {
        private val m = Matrix()
        private val src = FloatArray(8)
        private val dst = FloatArray(8)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val base = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val txt = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.uiSemi; textAlign = Paint.Align.CENTER }
        private val num = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.numSemi; textAlign = Paint.Align.CENTER }
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val list = items
            if (list.isEmpty()) return
            val cw = a.dpf(150f); val ch = a.dpf(150f)
            val gap = a.dpf(150f)
            val cx = width / 2f; val cy = height / 2f
            val first = (pos - 5).toInt().coerceAtLeast(0)
            val last = (pos + 5).toInt().coerceAtMost(list.size - 1)
            // far cards first, the middle one last so it sits on top
            val order = (first..last).sortedByDescending { abs(it - pos) }
            for (i in order) {
                val d = if (L.en) pos - i else i - pos
                val ad = abs(d)
                if (ad > 4.6f) continue
                val scale = (1f - 0.16f * ad).coerceAtLeast(0.45f)
                // next is to the left in Arabic, to the right in English
                val x = cx - d * gap * (1f - 0.08f * ad.coerceAtMost(3f))
                c.save()
                // turn the card toward the middle: its far edge gets shorter (a plain perspective map)
                val t = (d * 0.42f).coerceIn(-0.9f, 0.9f)          // ~ sin of the angle
                val w = cw * (1f - 0.35f * abs(t))
                val shrink = ch * 0.16f * abs(t)
                val farLeft = t < 0                                  // cards on the right face left
                src[0] = 0f; src[1] = 0f; src[2] = cw; src[3] = 0f; src[4] = cw; src[5] = ch; src[6] = 0f; src[7] = ch
                val l = -w / 2; val rr = w / 2
                val ly0 = -ch / 2 + (if (!farLeft) shrink else 0f); val ly1 = ch / 2 - (if (!farLeft) shrink else 0f)
                val ry0 = -ch / 2 + (if (farLeft) shrink else 0f); val ry1 = ch / 2 - (if (farLeft) shrink else 0f)
                dst[0] = l; dst[1] = ly0; dst[2] = rr; dst[3] = ry0; dst[4] = rr; dst[5] = ry1; dst[6] = l; dst[7] = ly1
                m.setPolyToPoly(src, 0, dst, 0, 4)
                m.postScale(scale, scale)
                m.postTranslate(x, cy)
                c.concat(m)
                val alpha = ((1f - 0.2f * ad) * 255).roundToInt().coerceIn(40, 255)
                r.set(0f, 0f, cw, ch)
                val rad = a.dpf(26f)
                fill.shader = LinearGradient(0f, 0f, 0f, ch, 0x33FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP)
                fill.alpha = alpha
                base.color = 0xCC12141A.toInt(); base.alpha = (alpha * 0.85f).toInt()
                c.drawRoundRect(r, rad, rad, base)
                c.drawRoundRect(r, rad, rad, fill)
                val mid = ad < 0.5f
                rim.strokeWidth = if (mid) a.dpf(3f) else a.dpf(1.2f)
                rim.shader = if (mid) null else LinearGradient(0f, 0f, 0f, ch, 0x80FFFFFF.toInt(), 0x1AFFFFFF, Shader.TileMode.CLAMP)
                rim.color = if (mid) C.ACC else 0xFFFFFFFF.toInt()
                rim.alpha = alpha
                c.drawRoundRect(r, rad, rad, rim)
                val it = list[i]
                val b = logo(it)
                val box = RectF(cw * 0.2f, ch * 0.14f, cw * 0.8f, ch * 0.7f)
                if (b != null) {
                    val s = minOf(box.width() / b.width, box.height() / b.height)
                    val w = b.width * s; val h = b.height * s
                    bmp.alpha = alpha
                    c.drawBitmap(b, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), bmp)
                } else {
                    txt.textSize = a.dpf(17f); txt.color = C.TXT; txt.alpha = alpha
                    val t = TextUtils.ellipsize(it.title, txt, cw * 0.84f, TextUtils.TruncateAt.END).toString()
                    c.drawText(t, cw / 2, box.centerY() + txt.textSize / 3, txt)
                }
                num.textSize = a.dpf(17f); num.color = if (mid) C.TXT else C.MUTED; num.alpha = alpha
                c.drawText(it.num.toString(), cw / 2, ch - a.dpf(16f), num)
                c.restore()
            }
        }
    }
}
