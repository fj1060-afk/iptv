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
    private val list = TvList(a)
    private val resultsHead = a.text("نتائج البحث", 18f, C.TXT, Fonts.uiBold)
    private val msgBox = a.vbox(8).apply { gravity = Gravity.CENTER }
    private val msgTitle = a.text("", 20f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val msg = a.text("اكتب اسم قناة أو فيلم أو مسلسل", 15f, C.MUTED, lines = 3).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    private val fixBtn = a.button("تعديل البحث") { focusKeys() }
    /** What is typed; the on-screen keys write here (the device keyboard and voice can too). */
    private val field = EditText(a).apply {
        hint = L.t("ابحث عن قناة أو فيلم أو مسلسل")
        setHintTextColor(C.DIM); setTextColor(C.TXT); typeface = Fonts.ui; textSize = 18f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        showSoftInputOnFocus = false
        isFocusable = false
        background = rr(C.SURF2, a.dpf(14f), a.dp(1), 0x1FFFFFFF)
        setPadding(a.dp(20), a.dp(12), a.dp(20), a.dp(12))
    }
    private val keys = a.vbox(8)
    private var mode = if (L.en) "en" else "ar"

    private val rows = Rows<Item>({
        a.hbox(14).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(14)
            setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
            layoutParams = RecyclerView.LayoutParams(MATCH, a.dp(66)).apply { bottomMargin = a.dp(4) }
            addView(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = rr(C.SURF2, a.dpf(8f)) },
                lp(a.dp(72), a.dp(48)))
            val col = a.vbox(3)
            col.addView(a.text("", 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow())
            col.addView(a.text("", 13f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
            addView(col.inRow(), lp(0, WRAP, 1f))
        }
    }) { v, it, _ ->
        v as LinearLayout
        val img = v.getChildAt(0) as ImageView
        img.scaleType = if (it.kind == "live") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        Images.load(img, it.logo, a.dp(72))
        val col = v.getChildAt(1) as LinearLayout
        (col.getChildAt(0) as TextView).text = iso(it.title)
        val kind = when (it.kind) { "live" -> "قناة"; "vod" -> "فيلم"; else -> "مسلسل" }
        (col.getChildAt(1) as TextView).text = "$kind  ·  ${iso(it.cat)}"
        v.setOnClickListener { _ -> open(it) }
    }

    override val view: View = a.vbox(12).apply {
        addView(a.text("البحث", 32f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        addView(field, lp(MATCH, WRAP))
        val body = a.hbox(28)
        body.addView(keys, lp(a.dp(430), WRAP))
        val right = a.vbox(8)
        right.addView(resultsHead)
        val box = FrameLayout(a)
        list.layoutManager = LinearLayoutManager(a)
        list.adapter = rows
        box.addView(list, flp(MATCH, MATCH))
        msgBox.addView(msgTitle, lp(MATCH, WRAP)); msgBox.addView(msg, lp(MATCH, WRAP)); msgBox.addView(fixBtn, lp(WRAP, WRAP))
        box.addView(msgBox, flp(MATCH, WRAP, Gravity.CENTER))
        right.addView(box, lp(MATCH, 0, 1f))
        body.addView(right, lp(0, MATCH, 1f))
        addView(body, lp(MATCH, 0, 1f))
        layoutDirection = L.dir
    }

    // ------------------------------------------------------------------ the keys
    private val layouts = mapOf(
        "ar" to listOf("ا ب ت ث ج ح خ", "د ذ ر ز س ش ص", "ض ط ظ ع غ ف ق", "ك ل م ن ه و ي", "ة ى ء أ إ ئ ؤ"),
        "en" to listOf("a b c d e f g", "h i j k l m n", "o p q r s t u", "v w x y z - .", "+ & ' : / ( )"),
        "num" to listOf("1 2 3 4 5 6 7", "8 9 0 - + . /", "# & ( ) : ' ,"),
    )

    private fun key(label: String, weight: Float = 1f, run: () -> Unit) = a.text(label, 17f, C.TXT, Fonts.uiSemi, focusAware = true).apply {
        isFocusable = true; isClickable = true
        gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = a.focusBg(12, rest = 0x12FFFFFF)
        setOnClickListener { run() }
        layoutParams = LinearLayout.LayoutParams(0, a.dp(46), weight).apply { marginEnd = a.dp(6) }
    }

    private fun buildKeys() {
        keys.removeAllViews()
        for (line in layouts[mode]!!) {
            val row = a.hbox(0)
            // the keyboard reads in its own order: left to right for English and numbers
            if (mode != "ar") row.layoutDirection = View.LAYOUT_DIRECTION_LTR
            for (k in line.split(" ")) row.addView(key(k) { type(k) })
            keys.addView(row, lp(MATCH, WRAP))
        }
        val bottom = a.hbox(0)
        bottom.addView(key(if (mode == "ar") "EN" else "ع", 1.2f) { mode = if (mode == "ar") "en" else "ar"; buildKeys(); focusKeys() })
        bottom.addView(key("123", 1.2f) { mode = if (mode == "num") "ar" else "num"; buildKeys(); focusKeys() })
        bottom.addView(key("مسافة", 2.4f) { type(" ") })
        bottom.addView(key("حذف", 1.4f) { field.text.let { t -> if (t.isNotEmpty()) t.delete(t.length - 1, t.length) } })
        // the device's own keyboard, for voice search on the remote
        bottom.addView(key("⌨", 0.9f) {
            field.isFocusable = true; field.isFocusableInTouchMode = true; field.showSoftInputOnFocus = true
            field.requestFocus()
            (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(field, 0)
        })
        keys.addView(bottom, lp(MATCH, WRAP))
    }

    private fun type(s: String) { field.append(s) }

    private fun focusKeys() { (keys.getChildAt(0) as? LinearLayout)?.getChildAt(0)?.requestFocus() }

    private val run = Runnable { search() }

    init {
        buildKeys()
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                a.ui.removeCallbacks(run); a.ui.postDelayed(run, 300)
            }
        })
        field.setOnEditorActionListener { _, _, _ -> field.isFocusable = false; focusKeys(); false }
        state(empty = true, typed = false)
    }

    override fun onShow() {
        a.hideVideo(); home.backdrop(null)
        // films and series are only fetched when needed; search needs them
        for (k in listOf("live", "vod", "series")) a.section(k) { _, _ -> if (field.text.isNotEmpty()) search() }
    }

    override fun onBack(): Boolean {
        if (field.isFocused) { field.isFocusable = false; focusKeys(); return true }
        return false
    }

    /** What the results side shows: the list, or a short message (V3 «لم نجد نتائج» with «تعديل البحث»). */
    private fun state(empty: Boolean, typed: Boolean, loading: Boolean = false) {
        msgBox.visibility = if (empty) View.VISIBLE else View.GONE
        list.visibility = if (empty) View.GONE else View.VISIBLE
        resultsHead.visibility = if (empty) View.GONE else View.VISIBLE
        fixBtn.visibility = if (empty && typed && !loading) View.VISIBLE else View.GONE
        msgTitle.visibility = fixBtn.visibility
        when {
            !typed -> msg.text = "اكتب اسم قناة أو فيلم أو مسلسل"
            loading -> msg.text = "نحمّل القوائم عشان نبحث فيها…"
            else -> { msgTitle.text = "لم نجد نتائج"; msg.text = "جرّب كتابة اسم القناة أو جزء من عنوان البرنامج." }
        }
    }

    @Volatile private var asked = 0

    /** Looks through every list off the screen's thread: two hundred thousand names froze the remote here. */
    private fun search() {
        val q = Names.norm(field.text.toString())
        val mine = ++asked
        if (q.isEmpty()) { results = emptyList(); rows.items = results; state(empty = true, typed = false); return }
        val lists = listOf("live", "vod", "series").map { it to a.sections[it]?.items }
        val loading = lists.any { it.second == null }
        a.bg({ find(q, lists.mapNotNull { (k, l) -> l?.let { k to it } }) { mine == asked } }) { out ->
            if (mine != asked) return@bg                     // typed on since
            results = out; opened = -1
            rows.items = out
            resultsHead.text = "نتائج البحث  ·  ${out.size}"
            state(empty = out.isEmpty(), typed = true, loading = loading && out.isEmpty())
        }
    }

    /** At most a hundred of each kind, so a word found in every channel does not hide the films. */
    private fun find(q: String, lists: List<Pair<String, List<Item>>>, wanted: () -> Boolean): List<Item> {
        val out = ArrayList<Item>(); val buf = StringBuilder(80)
        val digits = q.all { it.isDigit() }
        for ((k, l) in lists) {
            var n = 0
            for ((i, it) in l.withIndex()) {
                if (i and 2047 == 0 && !wanted()) return out
                val number = digits && k == "live" && it.num.toString() == q
                if (!number) { if (n >= 100) { if (digits && k == "live") continue else break }; Names.normInto(it.name, buf) }
                if (number || buf.indexOf(q) >= 0) { out.add(it); n++ }
            }
        }
        if (digits) out.sortBy { if (it.kind == "live" && it.num.toString() == q) 0 else 1 }
        return out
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
        if (v != null) v.requestFocus() else focusKeys()
    }

    /** For tests and the device keyboard: put text in the box. */
    fun typeText(s: String) { field.setText(s) }
}

class AccountPage(home: HomeScreen) : Page(home) {
    private val box = a.vbox(10)
    override val view: View = FrameLayout(a).apply {
        box.panel(28)
        box.setPadding(a.dp(36), a.dp(22), a.dp(36), a.dp(22))
        addView(box, flp(a.dp(620), WRAP, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = a.dp(6) })
        layoutDirection = L.dir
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
