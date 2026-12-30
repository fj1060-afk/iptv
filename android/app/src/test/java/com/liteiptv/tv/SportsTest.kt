package com.liteiptv.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class SportsTest {
    private fun item(name: String, cat: String) = Item("live", name, name, "http://x/$name", cat, "", 0, "", "", "", HashMap())

    @Test
    fun order() {
        val names = listOf(
            "MBC 1" to "AR | MBC", "Thmanyah 2" to "AR | SPORTS", "FR: beIN SPORTS 1" to "FRANCE",
            "SSC 1 HD" to "AR | SPORTS", "beIN SPORTS 2 HD" to "AR | BEIN SPORTS", "AD Sports 1" to "AR | SPORTS",
            "beIN SPORTS MAX 1" to "AR | BEIN SPORTS", "Thmanyah 1" to "AR | SPORTS", "beIN SPORTS 1 4K" to "AR | BEIN SPORTS",
            "beIN SPORTS 10 HD" to "AR | BEIN SPORTS", "Sky Sports Main Event" to "UK | SPORTS", "Al Jazeera" to "AR | NEWS",
            "beIN SPORTS News" to "AR | BEIN SPORTS", "Dubai Sports 1" to "AR | SPORTS", "قناة ثمانية 3" to "AR | SPORTS",
        )
        val items = names.map { item(it.first, it.second) }
        val sorted = Sports.sortItems(items).map { it.name }
        println("channels: $sorted")
        assertEquals(listOf("beIN SPORTS 1 4K", "beIN SPORTS 2 HD", "beIN SPORTS 10 HD", "beIN SPORTS MAX 1", "beIN SPORTS News",
            "Thmanyah 1", "Thmanyah 2", "قناة ثمانية 3", "SSC 1 HD", "AD Sports 1", "Dubai Sports 1"), sorted.take(11))
        val cats = Sports.sortCats(listOf("AR | MBC", "FRANCE", "UK | SPORTS", "AR | NEWS", "AR | SPORTS", "AR | BEIN SPORTS"), items)
        println("categories: $cats")
        assertEquals(listOf("AR | BEIN SPORTS", "AR | SPORTS", "AR | MBC", "FRANCE", "UK | SPORTS", "AR | NEWS"), cats)
    }
}
