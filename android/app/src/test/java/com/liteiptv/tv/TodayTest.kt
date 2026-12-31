package com.liteiptv.tv

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TodayTest {
    private fun hm(c: Today.City, at: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone(c.zone) }.format(java.util.Date(at * 1000))

    /** Published Umm al-Qura times, minutes apart at most. */
    private fun near(got: String, want: String, tol: Int = 3): Boolean {
        fun m(s: String) = s.substring(0, 2).toInt() * 60 + s.substring(3).toInt()
        return kotlin.math.abs(m(got) - m(want)) <= tol
    }

    @Test
    fun prayerTimes() {
        // 15 June 2026 and 31 December 2026, noon in Riyadh
        val june = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("Asia/Riyadh")).apply { set(2026, 5, 15, 12, 0, 0) }.timeInMillis
        val dec = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("Asia/Riyadh")).apply { set(2026, 11, 31, 12, 0, 0) }.timeInMillis
        for ((label, ms) in listOf("June" to june, "December" to dec)) for (key in listOf("riyadh", "jeddah", "kuwait")) {
            val c = Today.city(key)
            println("PRAY $label ${c.name}: " + Today.prayers(c, ms, ramadan = false).joinToString("  ") { "${it.name} ${hm(c, it.at)}" })
        }
        // reference: api.aladhan.com, method 4 (Umm al-Qura) for Riyadh, method 9 (Kuwait) for Kuwait
        fun check(key: String, ms: Long, want: List<String>) {
            val c = Today.city(key)
            val got = Today.prayers(c, ms, ramadan = false).map { hm(c, it.at) }
            assertTrue("$key: $got vs $want", got.zip(want).all { (g, w) -> near(g, w, 2) })
        }
        check("riyadh", dec, listOf("05:14", "06:37", "11:56", "14:55", "17:15", "18:45"))
        check("riyadh", june, listOf("03:32", "05:04", "11:54", "15:15", "18:44", "20:14"))
        check("kuwait", dec, listOf("05:17", "06:42", "11:51", "14:41", "17:00", "18:22"))
        println("PRAY hijri: ${Today.hijri(dec)}  line: ${Today.dateLine(dec)}")
    }
}
