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
        layoutDirection = L.dir
    }

    override fun onShow() { row.post { row.getChildAt(0)?.requestFocus() } }

    /** The Back key is the card's own «رجوع»: a film that did not play left a black screen behind it. */
    override fun onBack(): Boolean {
        val b = actions.firstOrNull { it.first == "رجوع" } ?: return false
        a.pop(); b.second(); return true
    }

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

    private val sections = listOf("المظهر", "الرئيسية", "التشغيل", "الصوت", "الترجمة", "الاتصال", "الحساب", "سجل المشاكل", "تحديث التطبيق")
    private var section = 0
    private val side = a.vbox(2)
    private val headT = a.text("", 20f, C.TXT, Fonts.uiBold)
    private val rowsBox = a.vbox(6)
    private val note = a.text("", 13f, C.DIM, lines = 3)
    private var probe = ""

    override val view: View = a.vbox(12).apply {
        addView(a.text("الإعدادات", 32f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        val row = a.hbox(20).apply { gravity = Gravity.TOP }
        side.panel(22); side.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8))
        for ((i, s) in sections.withIndex()) {
            side.addView(a.hbox(12).apply {
                isFocusable = true; isClickable = true
                background = a.focusBg(14)
                setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
                addView(a.text(s, 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
                // built when the focus stops on a section, not on every section it passes
                setOnFocusChangeListener { _, has -> if (has && section != i) { section = i; a.ui.removeCallbacks(redraw); a.ui.postDelayed(redraw, 140) } }
                setOnClickListener { enterRows() }
            }, lp(MATCH, WRAP))
        }
        // every section shows; if a large font needs more room the list scrolls with the focus
        row.addView(android.widget.ScrollView(a).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; addView(side, FrameLayout.LayoutParams(MATCH, WRAP))
        }, lp(a.dp(270), WRAP))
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
        layoutDirection = L.dir
    }

    private var drawn = -1
    private val redraw = Runnable { draw() }

    /** Into the section's first row; its rows first, if the focus has only just stopped on it. */
    private fun enterRows() {
        if (drawn != section) { a.ui.removeCallbacks(redraw); draw() }
        rowsBox.getChildAt(0)?.requestFocus()
    }

    /**
     * Between the two columns by hand: the nearest view sideways was another section (and opened it), or
     * the last row («تسجيل الخروج») from «الحساب»; and down from the last row went to another section.
     */
    override fun onKey(e: KeyEvent): Boolean {
        val k = e.keyCode
        if (k != KeyEvent.KEYCODE_DPAD_LEFT && k != KeyEvent.KEYCODE_DPAD_RIGHT && k != KeyEvent.KEYCODE_DPAD_DOWN) return false
        val inRows = rowsBox.hasFocus()
        if (!inRows && !side.hasFocus()) return false
        if (e.action != KeyEvent.ACTION_DOWN) return k != KeyEvent.KEYCODE_DPAD_DOWN
        if (k == KeyEvent.KEYCODE_DPAD_DOWN) return inRows && rowsBox.indexOfChild(rowsBox.focusedChild) == rowsBox.childCount - 1
        val inward = (k == KeyEvent.KEYCODE_DPAD_LEFT) != L.en
        if (inward && !inRows) enterRows() else if (!inward && inRows) side.getChildAt(section)?.requestFocus()
        return true
    }

    private fun rowView(r: Row): View = a.hbox(10).apply {
        isFocusable = true; isClickable = true
        background = a.focusBg(13, rest = C.SURF2)
        setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
        addView(a.text(r.label, 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
        addView(a.text(r.value, 14f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow().apply { maxWidth = a.dp(290) })
        setOnClickListener {
            val i = rowsBox.indexOfChild(this)
            r.run(); draw()
            rowsBox.getChildAt(i)?.requestFocus()
            opened = if (a.top !== home) i else -1
            // a question over the page comes back to this row, drawn again since
            a.top?.let { if (it.overlay) { it.under = rowsBox.getChildAt(i); opened = -1 } }
        }
    }

    /** The row that opened a page of its own: Back from there returns to it. */
    private var opened = -1

    private fun draw() {
        side.let { for (i in 0 until it.childCount) it.getChildAt(i).isActivated = i == section }
        headT.text = sections[section]; drawn = section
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
                Row("اللغة", if (L.en) "English" else "العربية") {
                    // the whole interface is built again in the other language (and direction)
                    st.lang = if (L.en) "ar" else "en"
                    a.recreate()
                },
            ) to "جهازك: ${Perf.summary.ifEmpty { "—" }} (التلقائي: ${Perf.names[Perf.detected]}). الوضع الخفيف يطفي المعاينة خلف القائمة والصور الكبيرة والحركة، للأجهزة الضعيفة."
            1 -> {
                val c = Today.city(st.prayerCity)
                val n = st.followPicks.size
                listOf(
                    Row("مدينة مواقيت الصلاة", c.name) {
                        a.push(PickerScreen(a, "مدينة مواقيت الصلاة", Today.cities.map { it.key to it.name }, setOf(st.prayerCity), multi = false) { sel ->
                            sel.firstOrNull()?.let { st.prayerCity = it }
                        })
                    },
                    Row("البطولات اللي تتابعها", "$n من ${Today.picks.size}") {
                        a.push(PickerScreen(a, "البطولات اللي تتابعها", Today.picks.map { it.key to it.name }, st.followPicks, multi = true) { sel ->
                            st.followPicks = sel; Guide.picks = sel
                            a.sections["live"]?.items?.let { l -> Guide.refresh(l) {} }
                        })
                    },
                    Row("صور معالم المملكة", if (st.scenes) "مفعّلة" else "مطفّاة") { st.scenes = !st.scenes },
                    Row("توقيت المباريات الحقيقي", if (st.realTimes) "مفعّل" else "مطفّى") {
                        st.realTimes = !st.realTimes
                        if (!st.realTimes) Guide.dropTimes()
                        a.sections["live"]?.items?.let { l -> Guide.refresh(l) {} }
                    },
                ) to "مواقيت الصلاة بتقويم أم القرى، تنحسب في الجهاز بدون إنترنت. «أهم مباريات اليوم» في الرئيسية تعرض البطولات اللي تختارها، السعودية أول."
            }
            2 -> listOf(
                Row("نسبة الأبعاد", a.ASPECT_NAMES[st.aspect.coerceIn(0, 2)]) { a.setAspect((st.aspect + 1) % 3) },
                Row("ترتيب القنوات", if (st.sportsFirst) "الرياضية العربية أولاً" else "مثل الاشتراك") {
                    st.sportsFirst = !st.sportsFirst
                    // the list is ordered when it is prepared: prepare it again
                    a.sections.remove("live"); a.listGen["live"] = (a.listGen["live"] ?: 0) + 1
                    a.toast(if (st.sportsFirst) "الرياضية العربية أول: beIN ثم ثمانية ثم الباقي" else "القنوات بترتيب اشتراكك")
                },
                Row("يفتح التطبيق على", if (st.startPage == "live") "مباشر" else "الرئيسية") { st.startPage = if (st.startPage == "live") "home" else "live" },
                Row("مؤقت النوم", if (a.sleepAt > 0) "شغّال" else "مطفّى") { a.setSleep(if (a.sleepAt > 0) 0 else 60); a.toast(if (a.sleepAt > 0) "بنوقف التشغيل بعد 60 دقيقة" else "طفّينا مؤقت النوم") },
            ) to "القناة اللي تشغّلها تتذكر نسختها وأبعادها."
            3 -> listOf(
                Row("اللغة المفضّلة", when (st.audioLang) { "ar" -> "العربية"; "en" -> "English"; else -> "لغة البث الأصلية" }) {
                    st.audioLang = when (st.audioLang) { "ar" -> "en"; "en" -> ""; else -> "ar" }; a.applyTrackPrefs()
                },
            ) to "لو البث فيه أكثر من صوت، يختار هذي اللغة أول. وتقدر تغيّرها من زر «الصوت» في المشغّل."
            4 -> listOf(
                Row("إظهار الترجمة", if (st.subsOn) "مفعّلة" else "مطفّاة") { st.subsOn = !st.subsOn; a.applyTrackPrefs() },
                Row("اللغة", if (st.subsLang == "ar") "العربية" else "English") { st.subsLang = if (st.subsLang == "ar") "en" else "ar"; a.applyTrackPrefs() },
            ) to "هذا يبدأ من البث الجاي. أغلب القنوات المباشرة ما فيها ترجمة."
            5 -> listOf(
                Row("حالة الشبكة", if (online()) "متصل" else "غير متصل") {},
                Row("آخر تحديث للقوائم", Catalog.updatedAt(a)?.let { hhmm(it / 1000) } ?: "—") {},
                Row("فحص الاتصال", probe.ifEmpty { "اضغط للفحص" }) { check() },
                Row("حدّث القوائم الحين", "") {
                    a.stop(); a.sections.clear(); Catalog.clear(a)
                    a.resetTo(SyncScreen(a) { a.resetTo(HomeScreen(a)); a.startRefresh() })
                },
            ) to "القوائم تتحدّث لحالها في الخلفية كل 12 ساعة، وبهدوء وأنت تشاهد."
            6 -> accountRows()
            7 -> logRows()
            else -> updateRows()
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
        l.add(Row("إدارة الاشتراكات", "${st.accounts().size.coerceAtLeast(1)}") { a.push(SubsScreen(a)) })
        l.add(Row("أضف اشتراك", "رمز QR أو يدوياً") { a.push(LoginScreen(a)) })
        l.add(Row("تسجيل الخروج", "") {
            a.ask("⎋", "تسجّل خروج؟", "بنرجع لشاشة الدخول، واشتراكك يبقى محفوظ في «بدّل إلى».",
                "سجّل خروج" to { a.logout() }, "رجوع" to {})
        })
        return l to "يمكنك تغيير قائمة القنوات أو إضافة اشتراك آخر من «إدارة الاشتراكات»."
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

    private var looked = ""
    private fun updateRows(): Pair<List<Row>, String> {
        val n = Updates.found
        return listOf(
            if (n != null) Row("حدّث إلى ${n.name}", "نسخة جديدة") { a.push(UpdateScreen(a, n)) }
            else Row("ابحث عن تحديث", looked.ifEmpty { "اضغط للفحص" }) {
                if (looked == "نفحص…") return@Row
                looked = "نفحص…"
                a.lookForUpdate { err -> looked = err ?: if (Updates.found == null) "عندك آخر نسخة  ✓" else ""; onUpdate() }
            },
            Row("النسخة الحالية", Updates.myName(a)) {},
        ) to (n?.notes?.ifEmpty { null } ?: "التطبيق يفحص لحاله وينبّهك لما تنزل نسخة جديدة. اشتراكك ومفضلتك يبقون بعد التحديث.")
    }

    override fun onUpdate() {
        if (home.page !== this || section != 8 || drawn != 8) return
        val f = rowsBox.indexOfChild(a.focused()); draw(); rowsBox.getChildAt(f)?.requestFocus()
    }

    private fun label(o: JSONObject): String = subLabel(o)
    private fun oldLabel(o: JSONObject): String =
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
            if (home.page === this && section == 5) { val f = rowsBox.indexOfChild(a.focused()); draw(); rowsBox.getChildAt(f)?.requestFocus() }
        }
    }

    override fun onShow() { a.hideVideo(); home.backdrop(null); draw() }

    override fun focusIn() {
        val row = rowsBox.getChildAt(opened); opened = -1
        (row ?: side.getChildAt(section))?.requestFocus()
    }
}


/** A subscription's name: the one given when adding it, else its user and server, or the M3U host. */
fun subLabel(o: JSONObject): String = o.optString("name").ifEmpty {
    if (o.optString("mode") == "m3u") Regex("^https?://([^/?#:]+).*").replace(o.optString("m3u"), "$1")
    else "${o.optString("user")} @ ${Regex("^https?://").replace(o.optString("server"), "").substringBefore('/')}"
}

/**
 * «إدارة الاشتراكات» (V3): your subscriptions on the start side (the one in use marked «نشط ✓»),
 * «＋ إضافة اشتراك» under them; beside, a card for the one in focus: when it ends, when it was last
 * updated, and what can be done with it.
 */
class SubsScreen(a: MainActivity) : Screen(a) {
    private val list = a.vbox(6)
    private val card = a.vbox(10).apply { panel(22); setPadding(a.dp(22), a.dp(20), a.dp(22), a.dp(18)) }
    private var focusAt = 0

    override val view: View = a.vbox(14).apply {
        setPadding(a.dp(56), a.dp(36), a.dp(56), a.dp(30))
        addView(a.text("إدارة الاشتراكات", 32f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        val row = a.hbox(28).apply { gravity = Gravity.TOP }
        row.addView(list, lp(a.dp(420), WRAP))
        row.addView(card, lp(a.dp(400), WRAP))
        addView(row, lp(MATCH, 0, 1f))
        layoutDirection = L.dir
    }

    private fun active(o: JSONObject) = a.store.accountId(o) == a.store.accountId(a.store.account ?: JSONObject())

    private fun draw() {
        list.removeAllViews()
        val st = a.store
        val subs = st.accounts().ifEmpty { listOfNotNull(st.account) }.sortedByDescending { active(it) }
        subs.forEachIndexed { i, o ->
            val on = active(o)
            list.addView(a.hbox(10).apply {
                isFocusable = true; isClickable = true
                background = a.focusBg(13, rest = C.SURF2)
                setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
                addView(a.text(subLabel(o), 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
                addView(a.text(if (on) "نشط  ✓" else "غير نشط", 14f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
                setOnFocusChangeListener { _, has -> if (has) { focusAt = i; showCard(o) } }
                setOnClickListener { cardFirst() }
            }, lp(MATCH, WRAP))
        }
        list.addView(a.hbox(10).apply {
            isFocusable = true; isClickable = true
            background = a.focusBg(13, rest = C.SURF2)
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
            addView(a.text("إضافة اشتراك", 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
            addView(a.text("＋", 16f, C.MUTED, focusAware = true, focusedColor = C.ON_ACC_MUTED).inRow())
            setOnFocusChangeListener { _, has -> if (has) card.visibility = View.INVISIBLE }
            setOnClickListener { a.push(LoginScreen(a)) }
        }, lp(MATCH, WRAP))
        list.post { list.getChildAt(focusAt.coerceIn(0, list.childCount - 1))?.requestFocus() }
    }

    private fun date(sec: Long) = java.text.SimpleDateFormat("d MMMM yyyy", (if (L.en) java.util.Locale.US else java.util.Locale.forLanguageTag("ar-u-nu-latn"))).format(java.util.Date(sec * 1000))
        .let { iso(it) }

    private fun showCard(o: JSONObject) {
        card.visibility = View.VISIBLE
        card.removeAllViews()
        val on = active(o)
        card.addView(a.text(subLabel(o), 22f, C.TXT, Fonts.uiBold))
        val exp = (if (on) a.accountInfo["exp"] else o.optString("exp"))?.toLongOrNull() ?: 0
        card.addView(a.text(if (exp > 0) "ينتهي في ${date(exp)}" else if (o.optString("mode") == "m3u") "رابط M3U" else "تاريخ الانتهاء غير معروف", 15f, C.MUTED))
        val seen = if (on) Catalog.updatedAt(a) else o.optLong("seen").takeIf { it > 0 }
        if (seen != null) card.addView(a.text("آخر تحديث ${dayWord(seen)}، ${hhmm(seen / 1000)}", 15f, C.MUTED))
        if (on && !a.accountInfo["max"].isNullOrBlank()) card.addView(a.text("الأجهزة: ${a.accountInfo["active"] ?: "0"} من ${a.accountInfo["max"]}", 15f, C.MUTED))
        val btns = a.hbox(10).apply { clipChildren = false; clipToPadding = false; setPadding(a.dp(4), a.dp(8), a.dp(4), a.dp(4)) }
        if (!on) btns.addView(a.button("تفعيل", primary = true) {
            a.ask("", "تبدّل الاشتراك؟", "بنشغّل «${subLabel(o)}» بدل الحالي.", "تفعيل" to { a.stop(); a.connect(o) }, "إلغاء" to {})
        })
        btns.addView(a.button("تعديل البيانات", primary = on) { a.push(LoginScreen(a, o, manual = true)) })
        btns.addView(a.button("إزالة") {
            if (on) a.ask("", "تزيل الاشتراك النشط؟", "بنرجع لشاشة الدخول، وتقدر تضيفه مرة ثانية.",
                "إزالة" to { a.store.forgetAccount(o); a.logout() }, "إلغاء" to {})
            else a.ask("", "تزيل «${subLabel(o)}»؟", "ينشال من القائمة، وتقدر تضيفه مرة ثانية.",
                "إزالة" to { a.store.forgetAccount(o); focusAt = 0; draw() }, "إلغاء" to {})
        })
        card.addView(btns, lp(WRAP, WRAP))
    }

    private fun dayWord(ms: Long): String {
        val d = (java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR) -
            java.util.Calendar.getInstance().apply { timeInMillis = ms }.get(java.util.Calendar.DAY_OF_YEAR))
        return when (d) { 0 -> "اليوم"; 1 -> "أمس"; else -> iso(java.text.SimpleDateFormat("d/M", java.util.Locale.US).format(java.util.Date(ms))) }
    }

    private fun cardFirst() {
        fun first(v: View): View? = if (v.isFocusable && v.isShown) v
            else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { first(g.getChildAt(it)) } }
        first(card)?.requestFocus()
    }

    override fun onShow() { a.hideVideo(); draw() }
}


/**
 * A list to choose from (one, or several with a check each), as a screen of its own: the city of
 * the prayer times, the competitions followed. Back saves.
 */
class PickerScreen(a: MainActivity, private val title: String, private val options: List<Pair<String, String>>,
                   chosen: Set<String>, private val multi: Boolean, private val done: (Set<String>) -> Unit) : Screen(a) {
    private val sel = LinkedHashSet(chosen)
    private val list = a.vbox(6)

    override val view: View = a.vbox(14).apply {
        setPadding(a.dp(56), a.dp(36), a.dp(56), a.dp(24))
        addView(a.text(title, 30f, C.TXT, Fonts.uiBold), lp(MATCH, WRAP))
        addView(a.text(if (multi) "OK يختار أو يشيل. رجوع يحفظ." else "اختر وحدة.", 14f, C.MUTED), lp(MATCH, WRAP))
        addView(android.widget.ScrollView(a).apply {
            isVerticalScrollBarEnabled = false; clipToPadding = false; isFocusable = false
            addView(list, FrameLayout.LayoutParams(MATCH, WRAP))
        }, lp(a.dp(620), 0, 1f))
        layoutDirection = L.dir
    }

    private fun draw(focus: Int) {
        list.removeAllViews()
        options.forEachIndexed { i, (key, name) ->
            list.addView(a.hbox(10).apply {
                isFocusable = true; isClickable = true
                background = a.focusBg(13, rest = C.SURF2)
                setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
                addView(a.text(name, 16f, C.TXT, Fonts.uiSemi, focusAware = true).inRow(), lp(0, WRAP, 1f))
                if (key in sel) addView(a.text("✓", 16f, C.MUTED, Fonts.uiBold, focusAware = true, focusedColor = C.ON_ACC).inRow())
                setOnClickListener {
                    if (multi) { if (!sel.remove(key)) sel.add(key); draw(i) }
                    else { sel.clear(); sel.add(key); done(sel); a.pop() }
                }
            }, lp(MATCH, WRAP))
        }
        list.post { list.getChildAt(focus.coerceIn(0, list.childCount - 1))?.requestFocus() }
    }

    override fun onShow() { draw(options.indexOfFirst { it.first in sel }.coerceAtLeast(0)) }
    override fun onBack(): Boolean { if (multi) done(sel); return false }
}
