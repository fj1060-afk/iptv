package com.liteiptv.tv

import android.os.Looper
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * A provider whose short schedule gives only what is on and next (many cap it so): tonight's
 * matches are in the channel's full day only. The sports pass must still find them, and say what it
 * found in its report.
 */
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34])
class GuideTest {
    @Test
    fun cappedShortSchedule() {
        val now = System.currentTimeMillis() / 1000
        val chans = (1..6).map { i -> Item("live", "$i", "AR: beIN SPORTS $i HD", "http://x/$i.ts", "AR | SPORTS", "", i, epg = "bein$i.ar") }
        val shortCalls = java.util.concurrent.atomic.AtomicInteger(); val fullCalls = java.util.concurrent.atomic.AtomicInteger()   // asked from several threads
        val src = object : Source {
            override val kind = "xtream"
            override fun auth() = emptyMap<String, String>()
            override fun section(kind: String) = Section(emptyList(), emptyList())
            override fun shortEpg(item: Item, limit: Int): List<Prog> {
                shortCalls.incrementAndGet()
                return listOf(Prog("الاستوديو التحليلي", "", now - 600, now + 1200), Prog("أخبار رياضية", "", now + 1200, now + 3000))
            }
            override fun schedule(item: Item): List<Prog> {
                fullCalls.incrementAndGet()
                val n = item.id.toInt()
                return listOf(
                    Prog("الاستوديو التحليلي", "", now - 600, now + 1200),
                    Prog("دوري روشن: الهلال × النصر", "", now + 3 * 3600 + n * 60, now + 5 * 3600),
                    Prog("Premier League: Arsenal v Chelsea", "", now + 6 * 3600 + n * 60, now + 8 * 3600),
                    Prog("برنامج صباحي", "", now + 10 * 3600, now + 11 * 3600),
                )
            }
        }
        var report = ""
        Guide.clear()
        Guide.log = { report = it }
        var done = false
        Guide.ensureSports(src, chans, emptySet(), emptySet(), { _, _ -> }) { done = true }
        val end = System.currentTimeMillis() + 20_000
        while (!done && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        val games = Guide.games(chans)
        println("GUIDE short calls $shortCalls, full calls $fullCalls, games ${games.map { "${it.title} [${it.league.key}] x${it.rows.size}" }}")
        println("GUIDE report: " + report.replace("\n", " | "))
        assertTrue("the pass finished", done)
        assertTrue("the full day was asked for capped channels", fullCalls.get() == chans.size)
        assertTrue("tonight's matches found: ${games.map { it.title }}", games.any { it.title.contains("الهلال") } && games.any { it.title.contains("Arsenal") })
        assertTrue("the same match on six channels is one game", games.size == 2)
        assertTrue("the report says what was found", report.contains("مباريات تعرّفنا عليها: 2") && report.contains("أخذنا اليوم كامل: 6"))
    }

    private fun sides(t: String) = Guide.match(t)?.let { it.a to it.b }

    @Test
    fun titlesThatAreMatches() {
        for ((t, want) in listOf(
            "Baltimore Ravens @ Cicinnati Bengals - NFL -National Football League - 2026/27" to ("Baltimore Ravens" to "Cicinnati Bengals"),
            "San Francisco 49ers at Kansas City Chiefs - NFL 2026/27" to ("San Francisco 49ers" to "Kansas City Chiefs"),
            "Al Nassr-Al Hilal" to ("Al Nassr" to "Al Hilal"),
            "Nogomet - Saudijska liga: Nassr - Hilal" to ("Nassr" to "Hilal"),
            "Al Nassr Club (KSA) vs Al Wasl FC (UAE) - AFC Champions League Elite 2026/2027 - MD 3" to ("Al Nassr Club" to "Al Wasl FC"),
        )) assertTrue("$t: ${sides(t)}", sides(t) == want)
    }

    @Test
    fun titlesThatAreNot() {
        for (t in listOf("Dog Park S1 - E2", "EPL Netbusters - 2026/2027 EP 17", "Special Interview - 1/01/27", "Kiku at the Home",
            "NFL Giants @ Lions Highlights", "Formula Regional: Race 1 - Zandvoort", "Paris Saint-Germain",
            "Ski skokovi: Svetski kup (4 skakaonice) - Oberstdorf (M): HS137")) assertTrue("$t: ${sides(t)}", sides(t) == null)
    }

    @Test
    fun leaguesAndTeams() {
        fun lg(t: String) = Guide.match(t)!!.let { Leagues.of(it.a, it.b, it.comp, t).key }
        assertTrue(lg("Al Ittihad vs Al Ain - AFC Champions League Elite 2026/2027 - MD 4") == "afc")
        assertTrue(lg("Pyramids (EGY) vs MAS De Fes (MAR) - CAF Champions League 2026/27 MD1") == "caf")
        assertTrue(lg("Arsenal vs Inter - UEFA Champions League") == "ucl")
        assertTrue(lg("TATA Indian Premier League 2026: M03: Rajasthan Royals vs Chennai Super Kings") != "epl")
        assertTrue(lg("Al-Hilal vs Al-Nassr") == "sa")
        assertTrue(Leagues.teamKey("Al-Hilal") == Leagues.teamKey("Al Hilal FC"))
        fun ch(n: String) = Item("live", n, n, "http://x/$n", "AR | BEIN", "", 0, "", "", "", HashMap())
        assertTrue(Guide.isSport(ch("beIN SPORTS 1 HD")) && !Guide.isSport(ch("beIN MOVIES 1 HD")))
    }

    @Test
    fun aMatchShownAgainIsOneTile() {
        fun g(a: String, b: String, start: Long, n: Int) = Game(a, b, "", start, start + 7200).apply {
            repeat(n) { rows.add(Item("live", "$it", "c$it", "http://x/$it", "AR", "", 0, "", "", "", HashMap()) to Prog("$a × $b", "", start, start + 7200)) }
        }
        val now = 1_000_000L
        val l = listOf(g("Al Nassr", "Al Hilal", now + 60, 1), g("Al-Hilal", "Al-Nassr", now + 3600, 3), g("Nassr", "Hilal", now + 30000, 1))
        assertTrue(Today.bigMatches(l, setOf("sa"), now).map { it.start - now } == listOf(3600L))
    }
}
