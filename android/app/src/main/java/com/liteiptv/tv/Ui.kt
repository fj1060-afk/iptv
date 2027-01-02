package com.liteiptv.tv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** «زجاج» V3 on a TV: the picture first, near-black around it, white for the focused thing. */
object C {
    const val BG = 0xFF09090B.toInt()
    const val SURF = 0xFF16171C.toInt()
    const val SURF2 = 0xFF22242C.toInt()
    const val LINE = 0xFF34353F.toInt()
    const val TXT = 0xFFF4F5F7.toInt()
    const val MUTED = 0xFFC6C8D0.toInt()
    const val DIM = 0xFF9A9CA6.toInt()
    const val ACC = 0xFFFFFFFF.toInt()
    const val ON_ACC = 0xFF09090B.toInt()
    const val ON_ACC_MUTED = 0xFF3A3F4B.toInt()
    const val HI = 0xFF8AD4FF.toInt()
    const val RED = 0xFFFF545D.toInt()
    const val GOLD = 0xFFFFC14D.toInt()
    const val GREEN = 0xFF34C38F.toInt()
}

object Fonts {
    lateinit var ui: Typeface
    lateinit var uiMed: Typeface
    lateinit var uiSemi: Typeface
    lateinit var uiBold: Typeface
    lateinit var num: Typeface
    lateinit var numSemi: Typeface

    fun load(ctx: Context) {
        if (::ui.isInitialized) return
        fun f(n: String) = try {
            Typeface.createFromAsset(ctx.assets, "fonts/$n.ttf")
        } catch (e: Exception) {
            Typeface.DEFAULT
        }
        // V3: IBM Plex Sans Arabic (SIL OFL), Inter for numbers and Latin
        ui = f("IBMPlexSansArabic-Regular"); uiMed = f("IBMPlexSansArabic-Regular")
        uiSemi = f("IBMPlexSansArabic-SemiBold"); uiBold = f("IBMPlexSansArabic-Bold")
        num = f("Inter-Regular"); numSemi = f("Inter-SemiBold")
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density
fun View.dp(v: Int): Int = context.dp(v)

fun rr(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color); cornerRadius = radius
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

/** focused: white pill · activated (current choice): raised graphite · else: plain. */
fun Context.focusBg(radius: Int = 14, rest: Int = Color.TRANSPARENT, active: Int = C.SURF2): Drawable =
    StateListDrawable().apply {
        val r = dpf(radius.toFloat())
        addState(intArrayOf(android.R.attr.state_focused), rr(C.ACC, r))
        addState(intArrayOf(android.R.attr.state_activated),
            if (active == C.SURF2) glass(radius, Glass.RAISED) else rr(active, r))
        addState(intArrayOf(), if (rest == C.SURF2) glass(radius, Glass.LIGHT) else rr(rest, r))
    }

/** A focus ring for pictures: the poster stays visible, a white frame shows where you are. */
fun Context.ringBg(radius: Int = 16): Drawable = StateListDrawable().apply {
    val r = dpf(radius.toFloat())
    addState(intArrayOf(android.R.attr.state_focused), rr(Color.TRANSPARENT, r, dp(3), C.ACC))
    addState(intArrayOf(), glass(radius, Glass.CLEAR))
}

fun focusText(normal: Int = C.TXT, focused: Int = C.ON_ACC) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, normal)
)

fun Context.text(
    s: CharSequence = "", size: Float = 16f, color: Int = C.TXT, font: Typeface = Fonts.ui,
    lines: Int = 1, focusAware: Boolean = false, focusedColor: Int = C.ON_ACC
): TextView = TrText(this).apply {
    text = s
    typeface = font
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    setTextColor(if (focusAware) focusText(color, focusedColor) else ColorStateList.valueOf(color))
    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    includeFontPadding = false
    if (lines != 1) setLineSpacing(0f, 1.12f)     // Arabic glyphs are already tall: single lines stay tight
    if (lines > 0) {
        maxLines = lines; ellipsize = TextUtils.TruncateAt.END
        if (lines == 1) isSingleLine = true
    }
}

/** A label inside a focusable row: it turns dark when the row turns white. */
fun <T : View> T.inRow(): T = apply { isDuplicateParentStateEnabled = true }

fun Context.vbox(gap: Int = 0) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    if (gap > 0) {
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(1, dp(gap)); setColor(Color.TRANSPARENT) }
    }
}

fun Context.hbox(gap: Int = 0) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    if (gap > 0) {
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(dp(gap), 1); setColor(Color.TRANSPARENT) }
    }
}

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
fun flp(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY) = FrameLayout.LayoutParams(w, h, gravity)

fun View.pad(all: Int) = setPadding(dp(all), dp(all), dp(all), dp(all))
fun View.pad(h: Int, v: Int) = setPadding(dp(h), dp(v), dp(h), dp(v))

/** A glass pane; [dark] for anything that sits over the picture. */
fun View.panel(radius: Int = 24, dark: Boolean = false) {
    background = context.glass(radius, if (dark) Glass.DARK else Glass.LIGHT)
}

/** A pill button: white when focused, else a quiet surface. */
fun Context.button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView =
    text(label, 17f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true
        isClickable = true
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = focusBg(22, rest = C.SURF2)
        setPadding(dp(26), dp(11), dp(26), dp(11))
        setOnClickListener { onClick() }
        scaleOnFocus(1.04f)
    }

/** «تقليل الحركة» in the settings: focus shows without things growing. */
object Motion {
    /** The user's switch in the settings. */
    @JvmStatic var chosen = false
    /** Set on light devices (see Perf). */
    @JvmStatic var auto = false
    val reduced: Boolean get() = chosen || auto
}

fun View.scaleOnFocus(scale: Float = 1.05f) {
    val prev = onFocusChangeListener
    setOnFocusChangeListener { v, has ->
        prev?.onFocusChange(v, has)
        if (Motion.reduced) return@setOnFocusChangeListener
        v.animate().scaleX(if (has) scale else 1f).scaleY(if (has) scale else 1f).setDuration(140).start()
    }
}

fun hhmm(ts: Long): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ts * 1000 }
    return String.format(java.util.Locale.US, "%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
}

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec)
    else String.format(java.util.Locale.US, "%d:%02d", m, sec)
}

/** Keep Latin names and numbers from jumping around inside Arabic text. */
fun iso(s: String) = if (s.isEmpty()) "" else "\u2068$s\u2069"

/** Arabic counts: دقيقة، دقيقتين، 3 دقائق، 15 دقيقة */
fun minutes(n: Int) = when {
    n == 1 -> "دقيقة"
    n == 2 -> "دقيقتين"
    n in 3..10 -> "$n دقائق"
    else -> "$n دقيقة"
}


/**
 * A list for the remote. While there is more of the list in the direction pressed, the focus does
 * not leave it: when keys come faster than a slow TV lays out the next rows, Android would otherwise
 * find the nearest thing on screen (the tabs at the top) and the focus would jump out. It leaves
 * only at the real start or end of the list. Left/right on a vertical list leave it only for
 * something beside it.
 */
class TvList(ctx: android.content.Context) : androidx.recyclerview.widget.RecyclerView(ctx) {
    private var lastPos = NO_POSITION
    private var holding = false

    /**
     * Runs [f] once what the list shows is what it was last given. Straight after a change the old rows are
     * still there: a focus put on one of them went with it, to the tabs.
     */
    fun settled(f: () -> Unit) { post {
        if (!isShown || !(isLayoutRequested || hasPendingAdapterUpdates())) { f(); return@post }
        var done = false
        val l = object : OnLayoutChangeListener {
            override fun onLayoutChange(v: View, a: Int, b: Int, c: Int, d: Int, e: Int, g: Int, h: Int, i: Int) { go() }
            fun go() { if (!done) { done = true; removeOnLayoutChangeListener(this); post { f() } } }
        }
        addOnLayoutChangeListener(l)
        postDelayed({ l.go() }, 400)
    } }

    override fun requestChildFocus(child: View, focused: View?) {
        super.requestChildFocus(child, focused)
        getChildAdapterPosition(child).takeIf { it != NO_POSITION }?.let { lastPos = it }
    }

    /**
     * A layout can recycle the focused row itself (seen under a run of fast keys): its focus is then
     * cleared and Android gives it to the first thing on screen, the tabs. The list takes the focus
     * for that moment instead, and hands it back to the row at the same place once laid out.
     */
    override fun removeDetachedView(child: View, animate: Boolean) {
        if (child.hasFocus() && !holding) {
            holding = true
            val d = descendantFocusability
            isFocusable = true
            descendantFocusability = FOCUS_BEFORE_DESCENDANTS
            requestFocus()
            descendantFocusability = d
        }
        super.removeDetachedView(child, animate)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!holding) return
        holding = false
        if (isFocused) {
            val lm = layoutManager
            val n = adapter?.itemCount ?: 0
            val v = lm?.findViewByPosition(lastPos.coerceIn(0, maxOf(0, n - 1)))
                ?: (0 until childCount).map { getChildAt(it) }.firstOrNull { it.isFocusable }
            v?.requestFocus()
        }
        isFocusable = false
    }

    override fun focusSearch(focused: View, direction: Int): View? {
        val found = super.focusSearch(focused, direction)
        if (found != null && generateSequence(found.parent) { it.parent }.any { it === this }) return found
        val lm = layoutManager ?: return found
        val vertical = lm.canScrollVertically()
        val along = if (vertical) direction == View.FOCUS_DOWN || direction == View.FOCUS_UP
            else direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT
        if (!along) {
            // across a vertical list (left/right): only to something beside it at the same height;
            // with nothing there Android picks the tabs at the top, and a stray key loses your place
            if (!vertical || found == null) return found ?: focused
            val r1 = android.graphics.Rect(); val r2 = android.graphics.Rect()
            focused.getGlobalVisibleRect(r1); found.getGlobalVisibleRect(r2)
            return if (minOf(r1.bottom, r2.bottom) - maxOf(r1.top, r2.top) > 0) found else focused
        }
        val item = findContainingItemView(focused) ?: return found
        val more = if (vertical) canScrollVertically(if (direction == View.FOCUS_DOWN) 1 else -1)
            else canScrollHorizontally(if (direction == View.FOCUS_RIGHT) 1 else -1)
        if (!more) return found
        // more of the list that way: bring the next row in and move to it. (Scrolling while keeping
        // the focus where it was let a run of fast keys scroll the focused card off the screen; the
        // list recycled it and the focus fell to the tabs.)
        val pos = getChildAdapterPosition(item)
        val n = adapter?.itemCount ?: 0
        if (pos == NO_POSITION || n == 0) return focused
        val span = (lm as? androidx.recyclerview.widget.GridLayoutManager)?.spanCount ?: 1
        val forward = if (vertical) direction == View.FOCUS_DOWN
            else (direction == View.FOCUS_LEFT) == (layoutDirection == L.dir)
        val target = (pos + (if (vertical) span else 1) * (if (forward) 1 else -1)).coerceIn(0, n - 1)
        if (target == pos) return focused
        val step = if (vertical) item.height else item.width
        lm.findViewByPosition(target)?.let { return it }
        if (vertical) scrollBy(0, if (forward) step else -step)
        else scrollBy(if (direction == View.FOCUS_RIGHT) step else -step, 0)
        return lm.findViewByPosition(target) ?: focused
    }
}


/**
 * The LiteIPTV mark (three rising bars on a white tile), drawn so it can appear the V3 way: the
 * bars one after another in 480 ms. With reduced motion it is simply there.
 */
class LogoMark(ctx: android.content.Context, animate: Boolean = true) : View(ctx) {
    private val tile = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F5F7.toInt() }
    private val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = C.BG }
    private val grow = floatArrayOf(1f, 1f, 1f)

    init {
        if (animate && !Motion.reduced) {
            for (i in 0..2) {
                grow[i] = 0f
                android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 200; startDelay = i * 140L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { v -> grow[i] = v.animatedValue as Float; invalidate() }
                    start()
                }
            }
        }
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, w * 0.22f, w * 0.22f, tile)
        val bw = w * 0.14f; val gap = w * 0.07f; val base = h * 0.76f
        val heights = floatArrayOf(0.22f, 0.36f, 0.52f)
        val x0 = (w - (3 * bw + 2 * gap)) / 2
        for (i in 0..2) {
            val bh = h * heights[i] * grow[i]
            val x = x0 + i * (bw + gap)
            c.drawRoundRect(x, base - bh, x + bw, base, bw / 2, bw / 2, bar)
        }
    }
}

/** The name after the mark: fades in over 240 ms once the bars are up. */
fun View.fadeInAfterMark() {
    if (Motion.reduced) return
    alpha = 0f
    animate().alpha(1f).setStartDelay(480).setDuration(240).start()
}
