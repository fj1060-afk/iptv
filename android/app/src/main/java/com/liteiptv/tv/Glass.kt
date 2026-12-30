package com.liteiptv.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Liquid glass, drawn: a pane that lets the colour behind it through, lit from the top edge,
 * with a bright rim that fades down the sides. TVs cannot blur what is behind a view (and never
 * the video), so the colour comes from the ambient backdrop, which is blurred ahead of time.
 */
class Glass(private val radius: Float, private val tone: Int = LIGHT, private val density: Float) : Drawable() {
    companion object {
        const val LIGHT = 0      // panels on the backdrop
        const val RAISED = 1     // the current choice in a list, chips at rest
        const val DARK = 2       // anything over the picture: needs contrast without blur
        const val CLEAR = 3      // just the rim (focus ring around posters)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r = RectF()

    override fun onBoundsChange(b: Rect) {
        r.set(b.left + 0.75f, b.top + 0.75f, b.right - 0.75f, b.bottom - 0.75f)
        val (top, bottom) = when (tone) {
            RAISED -> 0x5CFFFFFF to 0x2EFFFFFF
            DARK -> 0xF01A1D26.toInt() to 0xF50B0D12.toInt()
            CLEAR -> 0 to 0
            else -> 0x17FFFFFF to 0x0AFFFFFF          // V3: quieter panels
        }
        fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, top, bottom, Shader.TileMode.CLAMP)
        sheen.shader = RadialGradient(
            r.left + r.width() * 0.22f, r.top, (r.width() * 0.75f).coerceAtLeast(1f),
            if (tone == DARK) 0x14FFFFFF else 0x1CFFFFFF, 0, Shader.TileMode.CLAMP
        )
        rim.strokeWidth = 1.2f * density
        rim.shader = LinearGradient(
            0f, r.top, 0f, r.bottom,
            intArrayOf(if (tone == DARK) 0x4DFFFFFF else 0x73FFFFFF, 0x12FFFFFF, 0x26FFFFFF),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun draw(c: Canvas) {
        if (tone != CLEAR) {
            c.drawRoundRect(r, radius, radius, fill)
            c.drawRoundRect(r, radius, radius, sheen)
        }
        c.drawRoundRect(r, radius, radius, rim)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun Context.glass(radius: Int, tone: Int = Glass.LIGHT) = Glass(dpf(radius.toFloat()), tone, resources.displayMetrics.density)

/** Rows and chips: white when focused, raised glass when chosen, see-through at rest. */
fun Context.glassState(radius: Int = 16, rest: Int = -1, focusWhite: Boolean = true): Drawable = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused),
        if (focusWhite) rr(C.ACC, dpf(radius.toFloat())) else glass(radius, Glass.RAISED))
    addState(intArrayOf(android.R.attr.state_activated), glass(radius, Glass.RAISED))
    addState(intArrayOf(), if (rest >= 0) glass(radius, rest) else rr(Color.TRANSPARENT, 0f))
}

/**
 * Smooth full-screen gradients painted once into a bitmap a quarter of the size and stretched:
 * one textured quad per frame instead of several full-screen gradient fills (which weak TV GPUs
 * pay for on every frame, even when nothing behind them changed).
 */
class Baked(private val paint: (Canvas, Float, Float) -> Unit) : android.graphics.drawable.Drawable() {
    private var bmp: android.graphics.Bitmap? = null
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val dst = android.graphics.RectF()

    override fun onBoundsChange(b: android.graphics.Rect) {
        bmp?.recycle(); bmp = null
        if (b.width() <= 0 || b.height() <= 0) return
        val w = (b.width() / 4).coerceAtLeast(1); val h = (b.height() / 4).coerceAtLeast(1)
        bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also {
            paint(Canvas(it), w.toFloat(), h.toFloat())
        }
    }

    override fun draw(c: Canvas) { bmp?.let { dst.set(bounds); c.drawBitmap(it, null, dst, p) } }
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * The colour behind the glass: two soft lights on near-black, plus a blurred picture of what you
 * are looking at (a poster, a channel logo) that cross-fades as the focus moves.
 */
class Ambient(ctx: Context) : FrameLayout(ctx) {
    private val a = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private val b = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private var front = a
    private var url: String? = null
    private val PICTURES = false
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrim = Paint()

    init {
        // the near-black, the two soft glows and the scrim, painted once (see Baked)
        background = Baked { c, w, h ->
            c.drawColor(C.BG)
            light.shader = RadialGradient(w * 0.08f, h * 0.0f, w * 0.6f, 0x3A3A4A66, 0, Shader.TileMode.CLAMP)   // V3: one soft glow, top corner
            c.drawRect(0f, 0f, w, h, light)
            light.shader = RadialGradient(w * 0.9f, h * 1.0f, w * 0.5f, 0x14223355, 0, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, light)
            if (!PICTURES) {
                scrim.shader = LinearGradient(0f, 0f, 0f, h, 0x6609090B, 0xB309090B.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, scrim)
            }
        }
        addView(a, flp(MATCH, MATCH)); addView(b, flp(MATCH, MATCH))
        // with pictures behind, the scrim must sit over them, so it stays a view of its own
        if (PICTURES) addView(object : View(ctx) {
            override fun onDraw(c: Canvas) {
                scrim.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), 0x6609090B, 0xB309090B.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
            }
        }, flp(MATCH, MATCH))
    }

    fun show(u0: String?) {
        // a still backdrop: a picture that changed with every move was busy to look at and cost a
        // decode on each focus change on slow TV boxes
        val u: String? = if (PICTURES) u0 else null
        if (u == url) return
        url = u
        if (u.isNullOrBlank()) {
            front.animate().alpha(0f).setDuration(400).start(); return
        }
        Images.get(u, 96) { bmp ->
            if (url != u || bmp == null) return@get
            val back = if (front === a) b else a
            back.setImageDrawable(BitmapDrawable(resources, blur(bmp)).apply { isFilterBitmap = true })
            back.animate().alpha(1f).setDuration(500).start()
            front.animate().alpha(0f).setDuration(500).start()
            front = back
        }
    }

    /** Shrink, box-blur twice, let the GPU's filtering do the rest: a soft wash of the picture's colours. */
    private fun blur(src: Bitmap): Bitmap {
        val w = 24; val h = (24f * src.height / src.width).toInt().coerceIn(12, 48)
        val s = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        repeat(2) { boxBlur(px, w, h, 3) }
        s.setPixels(px, 0, w, 0, 0, w, h)
        return s
    }

    private fun boxBlur(p: IntArray, w: Int, h: Int, rad: Int) {
        val tmp = IntArray(p.size)
        for (pass in 0..1) {
            val (src, dst) = if (pass == 0) p to tmp else tmp to p
            for (y in 0 until h) for (x in 0 until w) {
                var rr = 0; var gg = 0; var bb = 0; var n = 0
                for (k in -rad..rad) {
                    val xx = if (pass == 0) (x + k).coerceIn(0, w - 1) else x
                    val yy = if (pass == 1) (y + k).coerceIn(0, h - 1) else y
                    val c = src[yy * w + xx]
                    rr += (c shr 16) and 255; gg += (c shr 8) and 255; bb += c and 255; n++
                }
                dst[y * w + x] = Color.rgb(rr / n, gg / n, bb / n)
            }
        }
    }
}
