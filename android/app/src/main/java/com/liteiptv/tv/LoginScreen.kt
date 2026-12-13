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

class LoginScreen(a: MainActivity, prev: JSONObject? = null, error: String? = null) : Screen(a) {
    private var mode = if (prev?.optString("mode") == "m3u") "m3u" else "xtream"
    private val server = field("عنوان السيرفر، أو رابط get.php كامل", "example.com:8080", InputType.TYPE_TEXT_VARIATION_URI)
    private val user = field("اسم المستخدم", "", InputType.TYPE_CLASS_TEXT)
    private val pass = field("كلمة المرور", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val m3u = field("رابط القائمة (M3U)", "http://…/playlist.m3u", InputType.TYPE_TEXT_VARIATION_URI)
    private val status = a.text("", 16f, C.RED, lines = 3)
    private lateinit var go: TextView
    private lateinit var tabX: TextView
    private lateinit var tabM: TextView
    private val xBox = a.vbox(12)
    private val mBox = a.vbox(12)

    override val view: View = FrameLayout(a).apply {
        setBackgroundColor(C.BG)
        val card = a.vbox(14).apply {
            panel(28)
            setPadding(a.dp(34), a.dp(24), a.dp(34), a.dp(24))
        }
        val head = a.hbox(14)
        head.addView(android.widget.ImageView(a).apply { setImageResource(R.mipmap.ic_launcher) }, lp(a.dp(44), a.dp(44)))
        head.addView(a.vbox(2).apply {
            addView(a.text("LiteIPTV", 24f, C.TXT, Fonts.numSemi))
            addView(a.text("سجّل دخولك بمعلومات اشتراكك", 15f, C.MUTED))
        })
        val tabs = a.hbox(6).apply { background = rr(C.SURF2, a.dpf(22f)); setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4)) }
        tabX = tab("Xtream") { setMode("xtream") }
        tabM = tab("رابط M3U") { setMode("m3u") }
        tabs.addView(tabX); tabs.addView(tabM)
        head.addView(android.widget.Space(a), lp(0, 1, 1f))
        head.addView(tabs)
        card.addView(head)
        xBox.addView(server.first)
        xBox.addView(a.hbox(12).apply {
            addView(user.first, lp(0, WRAP, 1f)); addView(pass.first, lp(0, WRAP, 1f))
        })
        mBox.addView(m3u.first)
        card.addView(xBox); card.addView(mBox)
        card.addView(status)
        go = a.button("دخول", primary = true) { submit() }
        card.addView(go, lp(MATCH, WRAP))
        addView(card, flp(a.dp(640), WRAP, Gravity.CENTER))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    init {
        prev?.let {
            server.second.setText(it.optString("server")); user.second.setText(it.optString("user"))
            pass.second.setText(it.optString("pass")); m3u.second.setText(it.optString("m3u"))
        }
        status.text = error ?: ""
        setMode(mode)
    }

    private fun tab(label: String, onClick: () -> Unit) = a.text(label, 16f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true; isClickable = true
        background = a.focusBg(18, active = C.LINE)
        setPadding(a.dp(18), a.dp(7), a.dp(18), a.dp(7))
        setOnClickListener { onClick() }
    }

    private fun field(label: String, hint: String, type: Int): Pair<LinearLayout, EditText> {
        val box = a.vbox(5)
        box.addView(a.text(label, 14f, C.MUTED, Fonts.uiMed))
        val e = EditText(a).apply {
            this.hint = hint
            setHintTextColor(C.DIM)
            setTextColor(C.TXT)
            typeface = Fonts.ui
            textSize = 16f
            inputType = type
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textDirection = View.TEXT_DIRECTION_LTR      // links and passwords read left to right
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), rr(C.SURF2, a.dpf(16f), a.dp(2), C.ACC))
                addState(intArrayOf(), rr(C.SURF2, a.dpf(16f)))
            }
            setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
        }
        box.addView(e, lp(MATCH, WRAP))
        return box to e
    }

    private fun setMode(m: String) {
        mode = m
        tabX.isActivated = m == "xtream"; tabM.isActivated = m == "m3u"
        xBox.visibility = if (m == "xtream") View.VISIBLE else View.GONE
        mBox.visibility = if (m == "m3u") View.VISIBLE else View.GONE
    }

    override fun onShow() {
        view.post { (if (mode == "xtream") server.second else m3u.second).requestFocus() }
    }

    override fun onKey(e: KeyEvent): Boolean {
        // the Fire TV keyboard's «Next» on the last field submits
        if (e.action == KeyEvent.ACTION_UP && e.keyCode == KeyEvent.KEYCODE_ENTER &&
            (a.focused() === pass.second || a.focused() === m3u.second)
        ) {
            submit(); return true
        }
        return false
    }

    private fun submit() {
        val acc = JSONObject()
        if (mode == "xtream") {
            var s = server.second.text.toString().trim()
            var u = user.second.text.toString().trim()
            var p = pass.second.text.toString()
            Xtream.splitLink(s)?.let { (srv, uu, pp) ->
                s = srv; if (u.isEmpty()) u = uu; if (p.isEmpty()) p = pp
                server.second.setText(s); user.second.setText(u); pass.second.setText(p)
            }
            if (s.isEmpty() || u.isEmpty()) {
                status.text = "اكتب عنوان السيرفر واسم المستخدم"; return
            }
            acc.put("mode", "xtream").put("server", s).put("user", u).put("pass", p)
        } else {
            val l = m3u.second.text.toString().trim()
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(l)) {
                status.text = "الرابط لازم يبدأ بـ http:// أو https://"; return
            }
            acc.put("mode", "m3u").put("m3u", l)
        }
        status.setTextColor(C.MUTED)
        status.text = "جاري الاتصال…"
        go.isEnabled = false
        a.connect(acc) { msg ->
            go.isEnabled = true
            status.setTextColor(C.RED)
            status.text = msg
        }
    }
}
