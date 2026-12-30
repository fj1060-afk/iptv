package com.liteiptv.tv

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * A dialog (V3): a dark glass card in the middle, an icon, a title, a line, and buttons. It
 * stands over the screen below without stopping it; Back closes it.
 */
class DialogScreen(a: MainActivity, icon: String, title: String, body: String,
                   private val actions: List<Pair<String, () -> Unit>>) : Screen(a) {
    override val overlay = true
    private val row = a.hbox(10).apply { gravity = Gravity.CENTER; clipChildren = false; clipToPadding = false; setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6)) }

    override val view: View = FrameLayout(a).apply {
        setBackgroundColor(0x9909090B.toInt())
        isClickable = true
        val card = a.vbox(8).apply {
            panel(22, dark = true)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(a.dp(30), a.dp(22), a.dp(30), a.dp(20))
        }
        card.addView(a.text(title, 22f, C.TXT, Fonts.uiBold).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
        card.addView(a.text(body, 15f, C.MUTED, lines = 3).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP))
        for ((i, x) in actions.withIndex()) row.addView(a.button(x.first, primary = i == 0) { a.pop(); x.second() })
        card.addView(row, lp(WRAP, WRAP).apply { topMargin = a.dp(8) })
        addView(card, flp(a.dp(440), WRAP, Gravity.CENTER))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    override fun onShow() { row.post { row.getChildAt(0)?.requestFocus() } }

    override fun onKey(e: KeyEvent): Boolean {
        // the focus stays on the card
        if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return true
        return false
    }
}

fun MainActivity.ask(icon: String, title: String, body: String, vararg actions: Pair<String, () -> Unit>) =
    push(DialogScreen(this, icon, title, body, actions.toList()))

/**
 * «الحساب» / الإعدادات (V3): sections on the start side, the chosen one's rows next to it.
 * Every row says its value; OK changes it or opens it.
 */
class SettingsPage(home: HomeScreen) : Page(home) {
    private class Row(val label: String, val value: String, val run: () -> Unit)

    private val sections = listOf("المظهر", "التشغيل", "الصوت", "الترجمة", "الاتصال", "الحساب", "سجل المشاكل")
    private var section = 0
    private val side = a.vbox(4)
    private val headT = a.text("", 20f, C.TXT, Fonts.uiBold)
    private val rowsBox = a.vbox(6)
    private val note = a.text("", 13f, C.DIM, lines = 3)
    private var probe = ""

    override val view: View = a.vbox(12).apply {
        addView(a.text("الإعدادات", 32f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        val row = a.hbox(20).apply { gravity = Gravity.TOP }
        side.panel(22); side.setPadding(a.dp(10), a.dp(12), a.dp(10), a.dp(12))
        for ((i, s) in sections.withIndex()) {
            side.addView(a.hbox(12).apply {
                isFocusable = true; isClickable = true
                background = a.focusBg(14)
                setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
                addView(a.text(s, 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
                // built when the focus stops on a section, not on every section it passes
                setOnFocusChangeListener { _, has -> if (has && section != i) { section = i; a.ui.removeCallbacks(redraw); a.ui.postDelayed(redraw, 140) } }
                setOnClickListener { rowsBox.getChildAt(0)?.requestFocus() }
            }, lp(MATCH, WRAP))
        }
        row.addView(side, lp(a.dp(270), WRAP))
        val content = a.vbox(8).apply { panel(22); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16)) }
        content.addView(headT)
        content.addView(android.widget.ScrollView(a).apply {
            isVerticalScrollBarEnabled = false; clipToPadding = false; isFocusable = false
            addView(rowsBox, FrameLayout.LayoutParams(MATCH, WRAP))
        }, lp(MATCH, 0, 1f))
        content.addView(View(a).apply { setBackgroundColor(0x1FFFFFFF) }, lp(MATCH, a.dp(1)).apply { topMargin = a.dp(6) })
        content.addView(note, lp(MATCH, WRAP))
        row.addView(content, lp(0, MATCH, 1f))
        addView(row, lp(MATCH, 0, 1f))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private val redraw = Runnable { draw() }

    private fun rowView(r: Row): View = a.hbox(10).apply {
        isFocusable = true; isClickable = true
        background = a.focusBg(13, rest = C.SURF2)
        setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
        addView(a.text(r.label, 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
        addView(a.text(r.value, 14f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
        setOnClickListener {
            val i = rowsBox.indexOfChild(this)
            r.run(); draw()
            rowsBox.getChildAt(i)?.requestFocus()
        }
    }

    private fun draw() {
        side.let { for (i in 0 until it.childCount) it.getChildAt(i).isActivated = i == section }
        headT.text = sections[section]
        rowsBox.removeAllViews()
        val st = a.store
        val (rows, n) = when (section) {
            0 -> listOf(
                Row("وضع الأداء", (if (st.perfChoice < 0) "تلقائي · " else "") + Perf.name) {
                    // automatic → light → medium → full → automatic
                    st.perfChoice = when (st.perfChoice) { -1 -> Perf.LIGHT; Perf.LIGHT -> Perf.MEDIUM; Perf.MEDIUM -> Perf.FULL; else -> -1 }
                    Perf.set(st.perfChoice)
                },
                Row("تقليل الحركة", if (Motion.reduced) (if (Motion.chosen) "مفعّل" else "مفعّل (وضع خفيف)") else "مطفّى") {
                    st.reduceMotion = !st.reduceMotion; Motion.chosen = st.reduceMotion
                },
                Row("اللغة", "العربية") { a.toast("الواجهة بالعربي") },
            ) to "جهازك: ${Perf.summary.ifEmpty { "—" }} (التلقائي: ${Perf.names[Perf.detected]}). الوضع الخفيف يطفي المعاينة خلف القائمة والصور الكبيرة والحركة، للأجهزة الضعيفة."
            1 -> listOf(
                Row("نسبة الأبعاد", a.ASPECT_NAMES[st.aspect.coerceIn(0, 2)]) { a.setAspect((st.aspect + 1) % 3) },
                Row("يفتح التطبيق على", if (st.startPage == "live") "مباشر" else "الرئيسية") { st.startPage = if (st.startPage == "live") "home" else "live" },
                Row("مؤقت النوم", if (a.sleepAt > 0) "شغّال" else "مطفّى") { a.setSleep(if (a.sleepAt > 0) 0 else 60); a.toast(if (a.sleepAt > 0) "بنوقف التشغيل بعد 60 دقيقة" else "طفّينا مؤقت النوم") },
            ) to "القناة اللي تشغّلها تتذكر نسختها وأبعادها."
            2 -> listOf(
                Row("اللغة المفضّلة", when (st.audioLang) { "ar" -> "العربية"; "en" -> "English"; else -> "لغة البث الأصلية" }) {
                    st.audioLang = when (st.audioLang) { "ar" -> "en"; "en" -> ""; else -> "ar" }; a.applyTrackPrefs()
                },
            ) to "لو البث فيه أكثر من صوت، يختار هذي اللغة أول. وتقدر تغيّرها من زر «الصوت» في المشغّل."
            3 -> listOf(
                Row("إظهار الترجمة", if (st.subsOn) "مفعّلة" else "مطفّاة") { st.subsOn = !st.subsOn; a.applyTrackPrefs() },
                Row("اللغة", if (st.subsLang == "ar") "العربية" else "English") { st.subsLang = if (st.subsLang == "ar") "en" else "ar"; a.applyTrackPrefs() },
            ) to "هذا يبدأ من البث الجاي. أغلب القنوات المباشرة ما فيها ترجمة."
            4 -> listOf(
                Row("حالة الشبكة", if (online()) "متصل" else "غير متصل") {},
                Row("آخر تحديث للقوائم", Catalog.updatedAt(a)?.let { hhmm(it / 1000) } ?: "—") {},
                Row("فحص الاتصال", probe.ifEmpty { "اضغط للفحص" }) { check() },
                Row("حدّث القوائم الحين", "") {
                    a.stop(); a.sections.clear(); Catalog.clear(a)
                    a.resetTo(SyncScreen(a) { a.resetTo(HomeScreen(a)); a.startRefresh() })
                },
            ) to "القوائم تتحدّث لحالها في الخلفية كل 12 ساعة، وبهدوء وأنت تشاهد."
            5 -> accountRows()
            else -> logRows()
        }
        for (r in rows) rowsBox.addView(rowView(r), lp(MATCH, WRAP))
        note.text = n
    }

    private fun accountRows(): Pair<List<Row>, String> {
        val st = a.store
        val acc = st.account ?: JSONObject()
        val i = a.accountInfo
        val l = ArrayList<Row>()
        val exp = i["exp"]?.toLongOrNull() ?: 0
        l.add(Row("الاشتراك الحالي", label(acc) + if (exp > 0) "  ·  ينتهي ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(exp * 1000))}" else "") {})
        if (!i["max"].isNullOrBlank()) l.add(Row("الأجهزة", "${i["active"] ?: "0"} من ${i["max"]} متصلة الحين") {})
        for (o in st.accounts().filter { st.accountId(it) != st.accountId(acc) }) {
            l.add(Row("بدّل إلى: ${label(o)}", "☰ إزالة") {
                a.ask("◯", "تبدّل الاشتراك؟", "بنشغّل اشتراك «${label(o)}» بدل الحالي.",
                    "بدّل" to { a.stop(); a.connect(o) }, "رجوع" to {})
            })
        }
        l.add(Row("أضف اشتراك من الجوال", "رمز QR") { a.push(PhoneScreen(a)) })
        l.add(Row("أضف اشتراك يدوياً", "") { a.push(LoginScreen(a)) })
        l.add(Row("تسجيل الخروج", "") {
            a.ask("⎋", "تسجّل خروج؟", "بنرجع لشاشة الدخول، واشتراكك يبقى محفوظ في «بدّل إلى».",
                "سجّل خروج" to { a.logout() }, "رجوع" to {})
        })
        return l to "يمكنك تغيير قائمة القنوات أو إضافة اشتراك آخر. ${if (st.accounts().size > 1) "زر القائمة ☰ يشيل الاشتراك من القائمة." else ""}"
    }

    /** «سجل المشاكل»: each problem with its time; OK shows it with a QR code to send. */
    private fun logRows(): Pair<List<Row>, String> {
        val h = Crash.history(a)
        val l = ArrayList<Row>()
        for (e in h) {
            val time = e.take(16)
            val kind = e.substringAfter(" · ").substringBefore(" ·")
            val detail = e.lines().getOrNull(1)?.take(60) ?: ""
            l.add(Row("$kind  ·  ${time.drop(5)}", detail) { a.push(CrashScreen(a, e, fromLog = true)) })
        }
        if (h.isNotEmpty()) l.add(Row("مسح السجل", "${h.size}") {
            a.ask("", "تمسح السجل؟", "تنشال كل المشاكل المحفوظة من هذا الجهاز.", "مسح" to { Crash.clearHistory(a); draw() }, "رجوع" to {})
        })
        return l to if (h.isEmpty()) "ما فيه مشاكل محفوظة." else "يحفظ آخر 40 مشكلة: الإغلاق المفاجئ، التعليق، والقنوات والقوائم اللي ما اشتغلت. اضغط على أي وحدة وصوّر الرمز وأرسله."
    }

    private fun label(o: JSONObject): String =
        if (o.optString("mode") == "m3u") Regex("^https?://([^/?#:]+).*").replace(o.optString("m3u"), "$1")
        else "${o.optString("user")} @ ${Regex("^https?://").replace(o.optString("server"), "").substringBefore('/')}"

    private var onlineAt = 0L; private var onlineWas = true
    private fun online(): Boolean {
        if (System.currentTimeMillis() - onlineAt < 5000) return onlineWas
        onlineAt = System.currentTimeMillis(); onlineWas = onlineNow(); return onlineWas
    }

    private fun onlineNow(): Boolean = runCatching {
        val cm = a.getSystemService(android.net.ConnectivityManager::class.java)
        cm.activeNetwork != null
    }.getOrDefault(true)

    private fun check() {
        val src = a.source ?: return
        probe = "نفحص…"
        val t0 = System.currentTimeMillis()
        a.ioResult({ src.auth() }) { err ->
            probe = if (err == null) "متصل  ·  ${System.currentTimeMillis() - t0} ms" else "ما ردّ: $err"
            if (home.page === this && section == 4) { val f = rowsBox.indexOfChild(a.focused()); draw(); rowsBox.getChildAt(f)?.requestFocus() }
        }
    }

    override fun onShow() { a.hideVideo(); home.backdrop(null); draw() }

    override fun onKey(e: KeyEvent): Boolean {
        // ☰ on a saved subscription forgets it
        if (e.action == KeyEvent.ACTION_DOWN && (e.keyCode == KeyEvent.KEYCODE_MENU || e.keyCode == KeyEvent.KEYCODE_BOOKMARK) && section == 5) {
            val f = a.focused() ?: return false
            val i = rowsBox.indexOfChild(f)
            val st = a.store
            val others = st.accounts().filter { st.accountId(it) != st.accountId(st.account ?: JSONObject()) }
            val k = i - (if (a.accountInfo["max"].isNullOrBlank()) 1 else 2)
            if (k in others.indices) {
                val o = others[k]
                a.ask("◯", "تشيل الاشتراك؟", "«${label(o)}» ينشال من القائمة. تقدر تضيفه مرة ثانية.",
                    "إزالة" to { st.forgetAccount(o); draw() }, "رجوع" to {})
                return true
            }
        }
        return false
    }

    override fun focusIn() { side.getChildAt(section)?.requestFocus() }
}
