package com.liteiptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The fast ways give what the slow ones gave: saved favourites and places are found by these ids. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoadTest {
    private fun slowSha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun idsDidNotChange() {
        for (s in listOf("", "a", "http://h:80/live/u/p/123.ts", "قناة")) assertEquals(slowSha(s), sha(s))
        val it = Item("vod", "77", "x", "http://h/movie/u/p/77.mkv", "c", "http://img/p/a.jpg")
        assertEquals("u:" + slowSha("http://h/movie/u/p/77.mkv").take(24), it.key)
    }

    @Test fun linksComeBackWhole() {
        for ((id, u) in listOf("1" to "http://1.1.1.1/live/1/1/1.ts", "5" to "http://h/x", "" to "http://h/y", "http://h/z" to "http://h/z", "7" to ""))
            assertEquals(u, Item("live", id, "n", u, "c", "").url)
        for (l in listOf("", "a.png", "http://h/a/b.png", "http://h/", "https://h/p?u=http://k/z")) assertEquals(l, Item("live", "1", "n", "u", "c", l).logo)
    }

    @Test fun searchFormDidNotChange() {
        val r = java.util.Random(5)
        val from = (0x20..0x7e).map { it.toChar() } + (0xa0..0x17f).map { it.toChar() } + (0x600..0x6ff).map { it.toChar() } + "ᴴᴰ▸⚽ 　\t①".toList()
        repeat(40_000) {
            val s = CharArray(1 + r.nextInt(14)) { from[r.nextInt(from.size)] }.concatToString()
            assertEquals(s.map { "%04x".format(it.code) }.toString(), Names.normFull(s), Names.norm(s))
        }
        assertEquals("الاهلي hd", Names.norm("  الأهلِي   HD "))
    }

    @Test fun bigListsAreReadyQuickly() {
        val l = List(60_000) { Item("live", "$it", "AR: beIN SPORTS ${10_000 + it / 3} ${listOf("HD", "FHD", "4K")[it % 3]} ᴮᴱ", "http://h/live/u/p/$it.ts", "AR | SPORTS ${it / 900}", "http://img/l/$it.png", it + 1) }
        val t0 = System.nanoTime()
        val m = Merge.variants(l, emptyMap()); m.spread { it.key; for (v in it.variants) v.key }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("LOAD 60,000 channels merged and numbered in $ms ms -> ${m.size}")
        assertTrue("${m.size}", m.size == 20_000 && m.all { it.variants.size == 3 })
        assertTrue("took $ms ms", ms < 15_000)
    }

    @Test fun workIsSharedAndFailuresAreSeen() {
        val n = java.util.concurrent.atomic.AtomicInteger(); List(9000) { it }.spread { n.incrementAndGet() }; assertEquals(9000, n.get())
        assertTrue(runCatching { List(9000) { it }.spread { if (it == 8000) error("x") } }.isFailure)
    }
}
