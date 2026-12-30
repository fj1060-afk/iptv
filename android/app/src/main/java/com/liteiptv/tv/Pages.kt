package com.liteiptv.tv

import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class SearchPage(home: HomeScreen) : Page(home) {
    private var results: List<Item> = emptyList()
    private val list = RecyclerView(a)
    private val msg = a.text("اكتب اسم قناة أو فيلم أو مسلسل", 18f, C.MUTED, lines = 3).apply {
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
    }
    private val field = EditText(a).apply {
        hint = "ابحث…"
        setHintTextColor(C.DIM); setTextColor(C.TXT); typeface = Fonts.ui; textSize = 19f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rr(0x33FFFFFF, a.dpf(26f), a.dp(2), C.ACC))
            addState(intArrayOf(), a.glass(26, Glass.RAISED))
        }
        setPadding(a.dp(24), a.dp(14), a.dp(24), a.dp(14))
    }

    private val rows = Rows<Item>({
        a.hbox(14).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(14)
            setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
            layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(70)).apply { bottomMargin = a.dp(2) }
            addView(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, lp(a.dp(48), a.dp(48)))
            val col = a.vbox(3)
            col.addView(a.text("", 17f, C.TXT, Fonts.uiSemi, focusAware = true).inRow())
            col.addView(a.text("", 13f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
            addView(col.inRow(), lp(0, WRAP, 1f))
        }
    }) { v, it, _ ->
        v as LinearLayout
        Images.load(v.getChildAt(0) as ImageView, it.logo, a.dp(48))
        val col = v.getChildAt(1) as LinearLayout
        (col.getChildAt(0) as TextView).text = iso(it.title)
        val kind = when (it.kind) { "live" -> "قناة"; "vod" -> "فيلم"; else -> "مسلسل" }
        (col.getChildAt(1) as TextView).text = "$kind  ·  ${iso(it.cat)}"
        v.setOnClickListener { _ -> open(it) }
    }

    override val view: View = a.vbox(14).apply {
        setPadding(a.dp(72), 0, a.dp(72), 0)
        addView(field, lp(MATCH, WRAP))
        val box = FrameLayout(a)
        list.layoutManager = LinearLayoutManager(a)
        list.adapter = rows
        box.addView(list, flp(MATCH, MATCH))
        box.addView(msg, flp(MATCH, WRAP, Gravity.CENTER))
        addView(box, lp(MATCH, 0, 1f))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private val run = Runnable { search() }

    init {
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                a.ui.removeCallbacks(run); a.ui.postDelayed(run, 300)
            }
        })
    }

    override fun onShow() {
        // films and series are only fetched when needed; search needs them
        for (k in listOf("live", "vod", "series")) a.section(k) { _, _ -> if (field.text.isNotEmpty()) search() }
    }

    private fun search() {
        val q = Names.norm(field.text.toString())
        if (q.isEmpty()) {
            results = emptyList(); rows.items = results
            msg.text = "اكتب اسم قناة أو فيلم أو مسلسل"; msg.visibility = View.VISIBLE
            return
        }
        val out = ArrayList<Item>()
        val digits = q.all { it.isDigit() }
        for (k in listOf("live", "vod", "series")) {
            val s = a.sections[k] ?: continue
            for (it in s.items) {
                if ((digits && k == "live" && it.num.toString() == q) || it.norm.contains(q)) {
                    out.add(it); if (out.size >= 300) break
                }
            }
        }
        if (digits) out.sortBy { if (it.kind == "live" && it.num.toString() == q) 0 else 1 }
        results = out
        rows.items = out
        val loading = listOf("live", "vod", "series").any { a.sections[it] == null }
        msg.visibility = if (out.isEmpty()) View.VISIBLE else View.GONE
        msg.text = if (loading) "نحمّل القوائم عشان نبحث فيها…" else "ما لقينا شي باسم «${field.text}»"
    }

    private var opened = -1
    private fun open(it: Item) {
        opened = results.indexOf(it)
        if (it.kind == "live") a.push(PlayerScreen(a, it, results.filter { r -> r.kind == "live" }))
        else a.push(DetailScreen(a, it))
    }

    override fun focusIn() {
        val lm = list.layoutManager as LinearLayoutManager
        val v = if (opened >= 0) lm.findViewByPosition(opened) else null
        if (v != null) v.requestFocus() else field.requestFocus()
    }
}

class AccountPage(home: HomeScreen) : Page(home) {
    private val box = a.vbox(10)
    override val view: View = FrameLayout(a).apply {
        box.panel(28)
        box.setPadding(a.dp(36), a.dp(22), a.dp(36), a.dp(22))
        addView(box, flp(a.dp(620), WRAP, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = a.dp(6) })
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }
    private var first: View? = null

    override fun onShow() {
        box.removeAllViews()
        box.addView(a.text("الحساب", 26f, C.TXT, Fonts.uiBold))
        val acc = a.store.account
        val i = a.accountInfo
        fun row(k: String, v: String) {
            if (v.isBlank()) return
            box.addView(a.hbox(16).apply {
                addView(a.text(k, 16f, C.MUTED), lp(a.dp(170), WRAP))
                addView(a.text(iso(v), 17f, C.TXT, Fonts.uiMed), lp(0, WRAP, 1f))
            })
        }
        if (acc?.optString("mode") == "m3u") {
            row("النوع", "رابط M3U")
            row("الرابط", Regex("^(https?://[^/?#]+).*").replace(acc.optString("m3u"), "$1/…"))
        } else if (acc != null) {
            row("النوع", "Xtream")
            row("السيرفر", acc.optString("server"))
            row("المستخدم", acc.optString("user"))
            val exp = i["exp"]?.toLongOrNull() ?: 0
            if (exp > 0) {
                val days = (exp - System.currentTimeMillis() / 1000) / 86400
                val d = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(exp * 1000))
                row("ينتهي الاشتراك", "$d  ·  باقي $days يوم")
            } else row("ينتهي الاشتراك", "غير محدد")
            if (!i["max"].isNullOrBlank()) row("الأجهزة", "${i["active"] ?: "0"} من ${i["max"]} متصلة الحين")
        }
        val btns = a.hbox(12).apply { setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(4)); clipToPadding = false; clipChildren = false }
        first = a.button("حدّث القوائم") {
            a.stop(); a.sections.clear(); Catalog.clear(a)
            a.toast("تنحدّث القوائم أول ما تفتحها")
            a.resetTo(HomeScreen(a))
        }
        btns.addView(first)
        btns.addView(a.button("غيّر الاشتراك بالجوال") { a.push(PhoneScreen(a)) })
        btns.addView(a.button("تسجيل خروج") { a.logout() })
        box.addView(btns, lp(WRAP, WRAP).apply { topMargin = a.dp(6) })
        val v = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull() ?: ""
        box.addView(a.text("LiteIPTV $v  ·  يشغّل اشتراكك فقط، ما فيه محتوى من عندنا", 13f, C.DIM))
    }

    override fun focusIn() {
        first?.requestFocus()
    }
}
