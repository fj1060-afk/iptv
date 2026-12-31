package com.liteiptv.tv

import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Adding a subscription (V3): first a QR code to fill it in from the phone, with
 * «إدخال البيانات يدويًا» for the remote; then «بيانات الاشتراك», four rows with their label inside.
 * One «رابط الخادم» row takes a server address, a full get.php link or an M3U link.
 */
class LoginScreen(a: MainActivity, private val prev: JSONObject? = null, error: String? = null,
                  manual: Boolean = false) : Screen(a) {
    private var onForm = manual || prev != null || error != null
    private val qr = QrCard(a, bare = true)
    private val waitText = a.text("بانتظار الربط…", 16f, C.MUTED)

    private val name = field("اسم القائمة", "اشتراكي", InputType.TYPE_CLASS_TEXT, rtl = true)
    private val server = field("رابط الخادم", "https://example.com:8080", InputType.TYPE_TEXT_VARIATION_URI)
    private val user = field("اسم المستخدم", "", InputType.TYPE_CLASS_TEXT)
    private val pass = field("كلمة المرور", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val status = a.text("أدخل البيانات التي استلمتها من مزوّد الخدمة.", 15f, C.MUTED, lines = 3)
    private lateinit var go: TextView
    private val qrStage = FrameLayout(a)
    private val formStage = FrameLayout(a)

    override val view: View = FrameLayout(a).apply {
        setBackgroundColor(0)
        // top: the wordmark on the start side, where you are on the end side
        val top = a.hbox(10).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(android.widget.ImageView(a).apply { setImageResource(R.mipmap.ic_launcher) }, lp(a.dp(28), a.dp(28)))
        top.addView(a.text("LiteIPTV", 19f, C.TXT, Fonts.numSemi))
        top.addView(android.widget.Space(a), lp(0, 1, 1f))
        top.addView(a.text("إضافة اشتراك", 15f, C.MUTED))
        addView(top, flp(MATCH, WRAP, Gravity.TOP).apply { setMargins(a.dp(56), a.dp(30), a.dp(56), 0) })

        // stage 1: the code
        val words = a.vbox(12).apply { gravity = Gravity.START }
        words.addView(a.text("أضف اشتراكك", 34f, C.TXT, Fonts.uiBold))
        words.addView(a.text("امسح الرمز بكاميرا الجوال، ثم أدخل بيانات اشتراكك على الهاتف.", 16f, C.MUTED, lines = 2))
        words.addView(waitText)
        words.addView(a.hbox(0).apply {
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4)); clipChildren = false; clipToPadding = false
            addView(a.button("إدخال البيانات يدويًا", primary = true) { showForm() })
        }, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
        val row1 = a.hbox(80).apply { gravity = Gravity.CENTER_VERTICAL }
        row1.addView(words, lp(0, WRAP, 1f))
        row1.addView(qr, lp(a.dp(260), WRAP))
        qrStage.addView(row1, flp(MATCH, WRAP, Gravity.CENTER).apply { setMargins(a.dp(96), 0, a.dp(96), 0) })
        addView(qrStage, flp(MATCH, MATCH))

        // stage 2: the form
        val form = a.vbox(8)
        form.addView(a.text("بيانات الاشتراك", 24f, C.TXT, Fonts.uiBold).apply { setPadding(0, 0, 0, a.dp(8)) })
        for (f in listOf(name, server, user, pass)) form.addView(f.first, lp(MATCH, a.dp(48)))
        form.addView(status, lp(MATCH, WRAP).apply { topMargin = a.dp(4) })
        go = a.button("إضافة الاشتراك", primary = true) { submit() }
        form.addView(a.hbox(0).apply {
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4)); clipChildren = false; clipToPadding = false; addView(go)
        }, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
        formStage.addView(form, flp(a.dp(560), WRAP, Gravity.CENTER))
        addView(formStage, flp(MATCH, MATCH))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    init {
        prev?.let {
            name.second.setText(it.optString("name"))
            server.second.setText(if (it.optString("mode") == "m3u") it.optString("m3u") else it.optString("server"))
            user.second.setText(it.optString("user")); pass.second.setText(it.optString("pass"))
        }
        if (error != null) { status.setTextColor(C.RED); status.text = error }
        qr.onExpired = {
            waitText.text = "انتهت صلاحية الرمز"
            if (a.top === this && !onForm) a.ask("", "انتهت صلاحية الرمز", "أنشئ رمزًا جديدًا لمتابعة الربط من جوالك.",
                "تحديث الرمز" to { waitText.text = "بانتظار الربط…"; qr.start() }, "رجوع" to {})
        }
        stage()
    }

    /** A row with its label inside, on the start side; the value on the end side (left to right). */
    private fun field(label: String, hint: String, type: Int, rtl: Boolean = false): Pair<LinearLayout, EditText> {
        val lab = a.text(label, 15f, C.TXT, Fonts.uiSemi)
        val e = EditText(a).apply {
            this.hint = hint
            setHintTextColor(C.DIM); setTextColor(C.MUTED)
            textSize = 15f
            inputType = type
            typeface = Fonts.ui        // after inputType: a password type would switch to monospace
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            if (!rtl) textDirection = View.TEXT_DIRECTION_LTR          // links and passwords read left to right
            textAlignment = View.TEXT_ALIGNMENT_VIEW_END
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            background = null
            setPadding(0, 0, 0, 0)
        }
        val box = a.hbox(12).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), 0)
            background = rr(C.SURF2, a.dpf(13f))
            addView(lab)
            addView(e, lp(0, MATCH, 1f))
        }
        // V3: the row in focus turns white with dark text
        e.setOnFocusChangeListener { _, has ->
            box.background = if (has) rr(C.TXT, a.dpf(13f)) else rr(C.SURF2, a.dpf(13f))
            lab.setTextColor(if (has) C.ON_ACC else C.TXT)
            e.setTextColor(if (has) C.ON_ACC else C.MUTED)
            e.setHintTextColor(if (has) 0x8009090B.toInt() else C.DIM)
        }
        return box to e
    }

    private fun stage() {
        qrStage.visibility = if (onForm) View.GONE else View.VISIBLE
        formStage.visibility = if (onForm) View.VISIBLE else View.GONE
    }

    private fun showForm() {
        onForm = true; stage()
        view.post { (if (server.second.text.isEmpty()) server.second else name.second).requestFocus() }
    }

    override fun onBack(): Boolean {
        // from the form back to the code, unless this screen was opened for the form
        if (onForm && prev == null) { onForm = false; stage(); view.post { focusFirst(qrStage) }; return true }
        return false
    }

    private fun focusFirst(v: View) {
        fun first(x: View): View? = if (x.isFocusable && x.isShown) x
            else (x as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { first(g.getChildAt(it)) } }
        first(v)?.requestFocus()
    }

    override fun onHide() { qr.stop(delayed = true) }

    override fun onShow() {
        qr.start()
        view.post { if (onForm) showForm() else focusFirst(qrStage) }
    }

    override fun onKey(e: KeyEvent): Boolean {
        // the Fire TV keyboard's «Next» on the last row submits
        if (e.action == KeyEvent.ACTION_UP && e.keyCode == KeyEvent.KEYCODE_ENTER && a.focused() === pass.second) { submit(); return true }
        return false
    }

    private fun submit() {
        val acc = JSONObject()
        var s = server.second.text.toString().trim()
        var u = user.second.text.toString().trim()
        var p = pass.second.text.toString()
        val label = name.second.text.toString().trim()
        val isM3u = Regex("(?i)type=m3u|\\.m3u8?(\\?|$)").containsMatchIn(s) ||
            (u.isEmpty() && Regex("(?i)^https?://[^/]+/.+").containsMatchIn(s) && Xtream.splitLink(s) == null)
        if (isM3u) {
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(s)) { fail("الرابط لازم يبدأ بـ http:// أو https://"); return }
            acc.put("mode", "m3u").put("m3u", s)
        } else {
            Xtream.splitLink(s)?.let { (srv, uu, pp) ->
                s = srv; if (u.isEmpty()) u = uu; if (p.isEmpty()) p = pp
                server.second.setText(s); user.second.setText(u); pass.second.setText(p)
            }
            if (s.isEmpty() || u.isEmpty()) { fail("اكتب رابط الخادم واسم المستخدم"); return }
            acc.put("mode", "xtream").put("server", s).put("user", u).put("pass", p)
        }
        if (label.isNotEmpty()) acc.put("name", label)
        status.setTextColor(C.MUTED)
        status.text = "جاري الاتصال…"
        go.isEnabled = false
        a.connect(acc) { msg -> go.isEnabled = true; fail(msg) }
    }

    private fun fail(msg: String) { status.setTextColor(C.RED); status.text = msg }
}
