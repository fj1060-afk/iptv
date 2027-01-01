package com.liteiptv.tv

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * What the home page tells you about today: prayer times for your city (worked out on the device,
 * no internet needed), the day's big matches in the competitions you follow, and the scenes of the
 * Kingdom behind it all.
 */
object Today {
    // ------------------------------------------------------------------ cities
    /** A city: its name, where it is, its time zone, and how its prayers are reckoned. */
    class City(val key: String, val name: String, val lat: Double, val lon: Double, val zone: String,
               val fajr: Double, val isha: Double, val ishaMinutes: Int = 0)

    // Umm al-Qura (Saudi Arabia): Fajr 18.5°, Isha 90 min after Maghrib (120 in Ramadan).
    private fun sa(key: String, name: String, lat: Double, lon: Double) = City(key, name, lat, lon, "Asia/Riyadh", 18.5, 0.0, 90)

    val cities: List<City> = listOf(
        sa("riyadh", "الرياض", 24.7136, 46.6753), sa("jeddah", "جدة", 21.4858, 39.1925), sa("makkah", "مكة المكرمة", 21.4225, 39.8262),
        sa("madinah", "المدينة المنورة", 24.4672, 39.6111), sa("dammam", "الدمام", 26.4207, 50.0888), sa("khobar", "الخبر", 26.2172, 50.1971),
        sa("taif", "الطائف", 21.2703, 40.4158), sa("abha", "أبها", 18.2164, 42.5053), sa("tabuk", "تبوك", 28.3998, 36.5715),
        sa("buraidah", "بريدة", 26.3260, 43.9750), sa("hail", "حائل", 27.5114, 41.7208), sa("jazan", "جازان", 16.8892, 42.5511),
        sa("najran", "نجران", 17.5656, 44.2289), sa("hofuf", "الأحساء", 25.3833, 49.5833), sa("sakaka", "سكاكا", 29.9697, 40.2064),
        sa("yanbu", "ينبع", 24.0895, 38.0618), sa("baha", "الباحة", 20.0129, 41.4677), sa("arar", "عرعر", 30.9753, 41.0381),
        sa("khamis", "خميس مشيط", 18.3000, 42.7333), sa("unaizah", "عنيزة", 26.0844, 43.9935), sa("rass", "الرس", 25.8694, 43.4973),
        sa("jubail", "الجبيل", 27.0174, 49.6225), sa("qatif", "القطيف", 26.5196, 50.0115), sa("dhahran", "الظهران", 26.2361, 50.0393),
        sa("hafar", "حفر الباطن", 28.4328, 45.9708), sa("kharj", "الخرج", 24.1556, 47.3120), sa("majmaah", "المجمعة", 25.9039, 45.3460),
        sa("zulfi", "الزلفي", 26.2994, 44.8154), sa("dawadmi", "الدوادمي", 24.5077, 44.3924), sa("wadi", "وادي الدواسر", 20.4667, 44.7833),
        sa("qurayyat", "القريات", 31.3317, 37.3428), sa("turaif", "طريف", 31.6725, 38.6637), sa("rafha", "رفحاء", 29.6202, 43.4948),
        sa("bisha", "بيشة", 20.0005, 42.6052), sa("rabigh", "رابغ", 22.7986, 39.0349), sa("qunfudhah", "القنفذة", 19.1264, 41.0789),
        sa("sabya", "صبيا", 17.1495, 42.6254), sa("sharurah", "شرورة", 17.4667, 47.1167), sa("alula", "العلا", 26.6085, 37.9232),
        sa("wajh", "الوجه", 26.2455, 36.4525), sa("aflaj", "الأفلاج", 22.2833, 46.7333),
        City("kuwait", "الكويت", 29.3759, 47.9774, "Asia/Kuwait", 18.0, 17.5),
        City("doha", "الدوحة", 25.2854, 51.5310, "Asia/Qatar", 18.0, 0.0, 90),
        City("dubai", "دبي", 25.2048, 55.2708, "Asia/Dubai", 18.2, 18.2),
        City("abudhabi", "أبوظبي", 24.4539, 54.3773, "Asia/Dubai", 18.2, 18.2),
        City("manama", "المنامة", 26.2285, 50.5860, "Asia/Bahrain", 18.5, 0.0, 90),
        City("muscat", "مسقط", 23.5880, 58.3829, "Asia/Muscat", 18.0, 18.0),
        City("cairo", "القاهرة", 30.0444, 31.2357, "Africa/Cairo", 19.5, 17.5),
    )

    fun city(key: String) = cities.firstOrNull { it.key == key } ?: cities[0]

    // ------------------------------------------------------------------ prayer times
    class Prayer(val name: String, val at: Long)            // at: epoch seconds

    private fun dsin(d: Double) = sin(Math.toRadians(d))
    private fun dcos(d: Double) = cos(Math.toRadians(d))
    private fun dtan(d: Double) = tan(Math.toRadians(d))
    private fun darcsin(x: Double) = Math.toDegrees(asin(x))
    private fun darccos(x: Double) = Math.toDegrees(acos(x.coerceIn(-1.0, 1.0)))
    private fun darctan2(y: Double, x: Double) = Math.toDegrees(atan2(y, x))
    private fun darccot(x: Double) = Math.toDegrees(atan(1 / x))
    private fun fix(a: Double, b: Double) = (a - b * floor(a / b)).let { if (it < 0) it + b else it }

    /** Sun's declination and the equation of time at Julian day [jd]. */
    private fun sun(jd: Double): Pair<Double, Double> {
        val d = jd - 2451545.0
        val g = fix(357.529 + 0.98560028 * d, 360.0)
        val q = fix(280.459 + 0.98564736 * d, 360.0)
        val l = fix(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g), 360.0)
        val e = 23.439 - 0.00000036 * d
        val ra = fix(darctan2(dcos(e) * dsin(l), dcos(l)) / 15, 24.0)
        return darcsin(dsin(e) * dsin(l)) to (q / 15 - ra)
    }

    /**
     * The day's prayers in [c] (the PrayTimes.org method): Fajr, sunrise, Dhuhr, Asr (standard),
     * Maghrib, Isha. [ramadan] lengthens a fixed Isha by 30 minutes, as Umm al-Qura does.
     */
    fun prayers(c: City, dayMs: Long = System.currentTimeMillis(), ramadan: Boolean = isRamadan(dayMs)): List<Prayer> {
        val tz = java.util.TimeZone.getTimeZone(c.zone)
        val cal = java.util.Calendar.getInstance(tz).apply { timeInMillis = dayMs }
        val y = cal.get(java.util.Calendar.YEAR); var m = cal.get(java.util.Calendar.MONTH) + 1; val dd = cal.get(java.util.Calendar.DAY_OF_MONTH)
        var yy = y
        if (m <= 2) { yy -= 1; m += 12 }
        val a = floor(yy / 100.0); val b = 2 - a + floor(a / 4)
        val jd0 = floor(365.25 * (yy + 4716)) + floor(30.6001 * (m + 1)) + dd + b - 1524.5
        val jd = jd0 - c.lon / (15 * 24.0)
        fun noon(t: Double) = fix(12 - sun(jd + t).second, 24.0)
        fun angleTime(angle: Double, t: Double, before: Boolean): Double {
            val decl = sun(jd + t).first
            val n = noon(t)
            val x = darccos((-dsin(angle) - dsin(decl) * dsin(c.lat)) / (dcos(decl) * dcos(c.lat))) / 15
            return n + if (before) -x else x
        }
        fun asr(t: Double): Double {
            val decl = sun(jd + t).first
            return angleTime(-darccot(1 + dtan(abs(c.lat - decl))), t, false)
        }
        val fajr = angleTime(c.fajr, 5 / 24.0, true)
        val rise = angleTime(0.833, 6 / 24.0, true)
        val dhuhr = noon(12 / 24.0)
        val asrT = asr(13 / 24.0)
        val magh = angleTime(0.833, 18 / 24.0, false)
        val isha = if (c.ishaMinutes > 0) magh + (c.ishaMinutes + if (ramadan) 30 else 0) / 60.0 else angleTime(c.isha, 18 / 24.0, false)
        // hours from local midnight: the times above are in solar hours at longitude 0 shifted by lon
        val midnight = java.util.Calendar.getInstance(tz).apply {
            timeInMillis = dayMs; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis / 1000
        val offset = tz.getOffset(dayMs) / 3600000.0
        fun at(h: Double, plusMin: Int = 0): Long = midnight + ((h + offset - c.lon / 15) * 3600).toLong() + plusMin * 60L
        return listOf(Prayer("الفجر", at(fajr)), Prayer("الشروق", at(rise)), Prayer("الظهر", at(dhuhr, 1)),
            Prayer("العصر", at(asrT)), Prayer("المغرب", at(magh, 1)), Prayer("العشاء", at(isha)))
    }

    /** The next prayer from now (sunrise is not one), possibly tomorrow's Fajr. */
    fun next(c: City, now: Long = System.currentTimeMillis() / 1000): Prayer {
        val today = prayers(c).filter { it.name != "الشروق" }
        return today.firstOrNull { it.at > now } ?: prayers(c, System.currentTimeMillis() + 86_400_000L)[0]
    }

    fun isRamadan(ms: Long): Boolean = hijri(ms)?.second == 9

    /** (day, month 1-12, year) in the Umm al-Qura calendar; null before Android 7. */
    fun hijri(ms: Long = System.currentTimeMillis()): Triple<Int, Int, Int>? {
        if (android.os.Build.VERSION.SDK_INT < 24) return null
        return runCatching {
            val cal = android.icu.util.IslamicCalendar()
            cal.calculationType = android.icu.util.IslamicCalendar.CalculationType.ISLAMIC_UMALQURA
            cal.timeInMillis = ms
            Triple(cal.get(android.icu.util.Calendar.DAY_OF_MONTH), cal.get(android.icu.util.Calendar.MONTH) + 1, cal.get(android.icu.util.Calendar.YEAR))
        }.getOrNull()
    }

    private val hijriMonths = listOf("محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
        "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة")
    private val hijriMonthsEn = listOf("Muharram", "Safar", "Rabi I", "Rabi II", "Jumada I", "Jumada II",
        "Rajab", "Sha'ban", "Ramadan", "Shawwal", "Dhu al-Qa'dah", "Dhu al-Hijjah")

    /** «الأربعاء 31 ديسمبر  ·  11 رجب 1448» (Western digits, as everywhere in the app). */
    fun dateLine(ms: Long = System.currentTimeMillis()): String {
        val loc = if (L.en) java.util.Locale.US else java.util.Locale.forLanguageTag("ar-u-nu-latn")
        val g = java.text.SimpleDateFormat("EEEE d MMMM", loc).format(java.util.Date(ms))
        val h = hijri(ms) ?: return g
        val month = if (L.en) hijriMonthsEn[h.second - 1] else hijriMonths[h.second - 1]
        return "$g   ·   ${h.first} $month ${h.third}"
    }

    fun greeting(hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) =
        if (hour in 4..11) "صباح الخير" else "مساء الخير"

    // ------------------------------------------------------------------ competitions you follow
    /** A choice in the settings and the league keys (Leagues.kt) it covers. */
    class Pick(val key: String, val name: String, val leagues: Set<String>)

    val picks: List<Pick> = listOf(
        Pick("sa", "السعودية: دوري روشن وكأس الملك", setOf("sa", "sa_cup")),
        Pick("europe", "البطولات الأوروبية: الأبطال والدوري الأوروبي", setOf("ucl", "uel")),
        Pick("eng", "إنجلترا", setOf("epl")), Pick("esp", "إسبانيا", setOf("laliga")), Pick("ita", "إيطاليا", setOf("seriea")),
        Pick("ger", "ألمانيا", setOf("bund")), Pick("fra", "فرنسا", setOf("ligue1")),
        Pick("intl", "المنتخبات والبطولات الدولية", setOf("intl")), Pick("asia", "آسيا: دوري أبطال آسيا", setOf("afc")),
        Pick("africa", "أفريقيا: دوري أبطال أفريقيا", setOf("caf")),
        Pick("qa", "قطر", setOf("qa")), Pick("ae", "الإمارات", setOf("ae")), Pick("eg", "مصر", setOf("eg")),
    )
    val defaultPicks = setOf("sa", "europe", "eng", "esp", "ita", "ger", "fra", "intl", "asia", "africa")

    /** Saudi first, then Europe, then the rest of what you follow (each: what is on now, then by time). */
    private val rank = listOf("sa", "sa_cup", "ucl", "epl", "laliga", "seriea", "bund", "ligue1", "uel", "intl", "afc", "caf", "qa", "ae", "eg")

    fun bigMatches(games: List<Game>, chosen: Set<String>, now: Long = System.currentTimeMillis() / 1000, max: Int = 10): List<Game> {
        val keys = picks.filter { it.key in chosen }.flatMap { it.leagues }.toSet()
        return games.filter { it.league.key in keys && it.rows.isNotEmpty() && it.start < now + 30 * 3600 }
            // channels show a match again through the night: the real one is on the most channels, else the first
            .groupBy { listOf(Leagues.teamKey(it.a), Leagues.teamKey(it.b)).sorted() }
            .map { (_, l) -> l.sortedWith(compareBy({ -it.rows.size }, { it.start })).first() }
            .sortedWith(compareBy({ rank.indexOf(it.league.key).let { r -> if (r < 0) 99 else r } / 2 }, { if (it.start <= now) 0 else 1 }, { it.start }))
            .take(max)
    }

    // ------------------------------------------------------------------ the scenes
    class Scene(val file: String, val place: String, val sight: String)

    val scenes = listOf(
        Scene("ksa/jeddah.jpg", "جدة", "نافورة الملك فهد"), Scene("ksa/makkah.jpg", "مكة المكرمة", "المسجد الحرام"),
        Scene("ksa/madinah.jpg", "المدينة المنورة", "المسجد النبوي"), Scene("ksa/riyadh.jpg", "الرياض", "برج المملكة"),
        Scene("ksa/albalad.jpg", "جدة التاريخية", "رواشين البلد"), Scene("ksa/alula.jpg", "العُلا", "قصر الفريد في الحِجر"),
        Scene("ksa/asir.jpg", "عسير", "قرية رجال ألمع"), Scene("ksa/redsea.jpg", "البحر الأحمر", "الشعاب المرجانية"),
    )
}
