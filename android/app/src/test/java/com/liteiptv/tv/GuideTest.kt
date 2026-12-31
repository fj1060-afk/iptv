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
        var shortCalls = 0; var fullCalls = 0
        val src = object : Source {
            override val kind = "xtream"
            override fun auth() = emptyMap<String, String>()
            override fun section(kind: String) = Section(emptyList(), emptyList())
            override fun shortEpg(item: Item, limit: Int): List<Prog> {
                shortCalls++
                return listOf(Prog("الاستوديو التحليلي", "", now - 600, now + 1200), Prog("أخبار رياضية", "", now + 1200, now + 3000))
            }
            override fun schedule(item: Item): List<Prog> {
                fullCalls++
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
        assertTrue("the full day was asked for capped channels", fullCalls == chans.size)
        assertTrue("tonight's matches found: ${games.map { it.title }}", games.any { it.title.contains("الهلال") } && games.any { it.title.contains("Arsenal") })
        assertTrue("the same match on six channels is one game", games.size == 2)
        assertTrue("the report says what was found", report.contains("مباريات تعرّفنا عليها: 2") && report.contains("أخذنا اليوم كامل: 6"))
    }
}
