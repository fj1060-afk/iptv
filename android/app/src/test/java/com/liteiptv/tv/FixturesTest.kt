package com.liteiptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The table of real times: reading it, finding a guide's match in it, telling a repeat from the match. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FixturesTest {
    private val now = System.currentTimeMillis() / 1000

    private fun iso(t: Long) = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(t * 1000))

    private fun event(id: Int, league: Int, home: String, away: String, start: Long, state: String, name: String = "STATUS_X", score: Pair<Int, Int> = 0 to 0) =
        """{"id":"$id","uid":"s:600~l:$league~e:$id","date":"${iso(start)}","links":[{"x":[1,{"id":"no"}]}],"competitions":[{"venue":{"id":"9"},"competitors":[
           {"homeAway":"home","score":"${score.first}","team":{"id":"1","displayName":"$home","shortDisplayName":"$home"}},
           {"homeAway":"away","score":"${score.second}","team":{"id":"2","displayName":"$away"}}]}],
           "status":{"displayClock":"67'","type":{"name":"$name","state":"$state"}}}"""

    private fun table(vararg e: String) = Fixtures.Table(Fixtures.parse("""{"leagues":[{"id":"1"}],"events":[${e.joinToString(",")},{"id":"bad"}]}""".reader()), now)

    @Before fun clean() { Guide.clear(); Guide.dropTimes() }
    @org.junit.After fun leave() = clean()

    @Test fun readsTheTable() {
        val t = table(event(1, 700, "Arsenal", "Chelsea", now - 4000, "in", score = 2 to 1), event(2, 21231, "Al Hilal", "Al Nassr", now + 7200, "pre"),
            event(3, 999, "A", "B", now, "pre", "STATUS_POSTPONED"))
        assertEquals(listOf("epl", "sa", "other"), t.rows.map { it.league })
        assertEquals(listOf("in", "pre", "off"), t.rows.map { it.state })
        assertEquals("2", t.rows[0].homeGoals); assertEquals("67'", t.rows[0].clock)
        assertTrue(kotlin.math.abs(t.rows[1].start - now - 7200) < 60)
    }

    @Test fun findsTeamsHoweverWritten() {
        val t = table(event(1, 21231, "Al Hilal", "Al Nassr", now, "pre"), event(2, 720, "Bayern Munich", "Borussia Dortmund", now, "pre"),
            event(3, 700, "Manchester United", "Manchester City", now, "pre"))
        assertEquals("1", t.find("الهلال", "النصر").single().first.id)
        assertTrue("the guest first", t.find("النصر", "الهلال").single().second)
        assertEquals("2", t.find("بايرن", "دورتموند").single().first.id)
        assertEquals("3", t.find("Man Utd", "Man City").single().first.id)
        assertTrue(t.find("الهلال", "الأهلي").isEmpty())
        assertTrue("another age", t.find("Al Hilal U19", "Al Nassr U19").isEmpty())
        assertFalse(Fixtures.sameTeam("Manchester United", "Manchester City"))
        for (n in listOf("Nottingham", "Nottingham F", "Nottm Forest", "نوتنغهام فورست")) assertTrue(n, Fixtures.sameTeam(n, "Nottingham Forest"))
        val u = table(event(4, 700, "Newcastle Jets", "Sydney", now, "pre"))
        assertFalse("another Newcastle plays about then: still a repeat", u.maybe("Newcastle", "Nottingham", now))
    }

    @Test fun repeatsAreNotMatches() {
        val t = table(event(1, 700, "Arsenal", "Chelsea", now - 1800, "in"))
        assertTrue(Fixtures.airing(t.find("Arsenal", "Chelsea"), now - 1800) != null)
        assertTrue("its repeat tonight", Fixtures.airing(t.find("Arsenal", "Chelsea"), now + 5 * 3600) == null)
        assertTrue("an old one", Fixtures.surelyRepeat("Everton", "Man City") || Fixtures.surelyRepeat("Arsenal", "Man City"))
        assertFalse(Fixtures.surelyRepeat("Kazma", "Al Arabi Kuwait"))
    }

    private fun load(chans: List<Item>, progs: Map<String, List<Prog>>, t: Fixtures.Table?) {
        fun set(n: String, v: Any?) = Guide::class.java.getDeclaredField(n).apply { isAccessible = true }.set(Guide, v)
        Guide::class.java.getDeclaredMethod("merge", Map::class.java).apply { isAccessible = true }.invoke(Guide, progs)
        set("table", t); set("sportsMap", chans.associateBy { it.epg })
    }

    /** What the box showed on 1 January: an old match "live", and one real match three times. */
    @Test fun theDayIsTheRealDay() {
        val chans = (1..3).map { Item("live", "$it", "AR: beIN SPORTS $it", "http://x/$it.ts", "AR | BEIN", "", it, epg = "b$it") }
        val twin = Item("live", "9", "AR: beIN SPORTS 1 VIP", "http://x/9.ts", "VIP", "", 9, epg = "b1")
        val p = mapOf(
            "b1" to listOf(Prog("Premier League: Arsenal v Man City", "", now - 600, now + 5000), Prog("Premier League: Leeds v Everton", "", now + 5400, now + 12000)),
            "b2" to listOf(Prog("ليدز × إيفرتون", "", now + 1800, now + 9000), Prog("Leeds v Everton", "", now + 20000, now + 27000)),
            "b3" to listOf(Prog("Kazma v Al Salmiya", "", now + 900, now + 8000), Prog("Kazma v Al Salmiya", "", now + 30000, now + 37000)))
        load(chans + twin, p, null)
        assertTrue("the guide alone: repeats and all", Guide.games(chans + twin, now).size >= 5)
        load(chans + twin, p, table(event(7, 700, "Leeds United", "Everton", now + 3600, "pre")))
        val g = Guide.games(chans + twin, now)
        assertEquals(g.joinToString { it.title }, 2, g.size)
        val leeds = g.first { it.fx != null }
        assertTrue("its real time", kotlin.math.abs(leeds.start - now - 3600) < 60)
        assertEquals("epl", leeds.league.key)
        assertEquals("every channel that carries it, the same one in another package too", setOf("1", "2", "9"), leeds.rows.map { it.first.id }.toSet())
        assertFalse(leeds.on(now))
        assertTrue("the guide's own, once", g.first { it.fx == null }.guess)
        assertTrue("reminders go to the real time", Guide.moved.isNotEmpty())
        val s = Guide.search(chans, listOf("Man City"), now = now).single()
        assertTrue("a search says it is a repeat", s.repeat)
    }

    /** What the box showed at 01:21 on 2 January: four old matches, two of them «live», with every real one over. */
    @Test fun oldMatchesAreNeverLive() {
        val c = (1..5).map { Item("live", "$it", "beIN SPORTS $it", "http://x/$it.ts", "AR | BEIN", "", it, epg = "b$it") }
        val p = mapOf("b1" to listOf(Prog("La Liga: Getafe v Levante", "", now - 3900, now + 3000)), "b2" to listOf(Prog("Deportivo v Real Madrid", "", now - 1200, now + 6000)),
            "b3" to listOf(Prog("UEFA Champions League: REAL MADRID v PSV", "", now + 2400, now + 9000)), "b4" to listOf(Prog("Leeds United v Everton", "", now - 9000, now + 600)),
            "b5" to listOf(Prog("Kazma v Al Salmiya", "", now - 600, now + 6000)))
        load(c, p, table(event(1, 700, "Leeds United", "Everton", now - 9000, "post", score = 1 to 1), event(2, 740, "Real Madrid", "Sevilla", now + 20 * 3600, "pre")))
        val g = Guide.games(c, now)
        assertEquals("only the one the table cannot know", listOf("Kazma × Al Salmiya"), g.map { it.title })
        assertFalse("and it is not called live", g.single().on(now)); assertTrue(g.single().showing(now))
        load(c, p, null)
        assertTrue("no table: nothing is called live", Guide.games(c, now).none { it.on(now) })
    }

    @Test fun anUnknownSpellingIsNotThrownAway() {
        val c = Item("live", "1", "beIN SPORTS 1", "http://x/1.ts", "AR | BEIN", "", 1, epg = "b1")
        load(listOf(c), mapOf("b1" to listOf(Prog("La Liga: Real Madrid v Dep. La Coruna", "", now + 3600, now + 10800))), table(event(1, 740, "Real Madrid", "Deportivo", now + 3600, "pre")))
        assertEquals(1, Guide.games(listOf(c), now).size)
    }

    @Test fun anOldAnswerIsNotLive() {
        val f = table(event(1, 740, "Real Madrid", "Sevilla", now - 6000, "in")).rows[0]
        assertTrue(Fixtures.isLive(f, now - 60, now)); assertFalse(Fixtures.isLive(f, now - 600, now))
    }

    @Test fun scoreInTheTitlesOrder() {
        val f = table(event(1, 21231, "Al Hilal", "Al Nassr", now - 3000, "in", score = 2 to 1)).rows[0]
        val g = Game("النصر", "الهلال", "", now, now + 7200).apply { fx = f; turned = true; asked = now }
        assertEquals("1 - 2", g.score); assertTrue(g.on(now))
    }

    @Test fun daysAreNewYorks() {
        val t = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(2027, 0, 2, 3, 0) }.timeInMillis / 1000
        assertEquals(listOf("20270101", "20270102"), Fixtures.daysFor(t, t + 10 * 3600))
    }
}
