package com.liteiptv.tv

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * The provider's lists kept in the app's own storage: opening the app reads them from there in a
 * second or two instead of downloading tens of MB again. Fresh for 12 hours; «حدّث القوائم» drops them.
 */
object Catalog {
    private const val VERSION = 1
    const val FRESH_MS = 12 * 3600_000L

    private fun file(ctx: Context, acct: String, kind: String) = File(ctx.filesDir, "catalog-${sha(acct).take(16)}-$kind.bin")

    /** How old the kept lists are (ms), or null when there are none. */
    fun age(ctx: Context, acct: String, kind: String): Long? =
        file(ctx, acct, kind).takeIf { it.exists() }?.let { System.currentTimeMillis() - it.lastModified() }

    fun load(ctx: Context, acct: String, kind: String, maxAge: Long = FRESH_MS): Section? {
        val f = file(ctx, acct, kind)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > maxAge) return null
        return runCatching {
            DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { d ->
                if (d.readInt() != VERSION) return null
                val cats = List(d.readInt()) { d.readUTF() }
                val n = d.readInt()
                val items = ArrayList<Item>(n)
                val shared = HashMap<String, String>()
                fun pool(x: String): String = if (x.isEmpty()) "" else shared.getOrPut(x) { x }
                repeat(n) { i ->
                    if (i and 1023 == 0) Net.counted = i
                    // text that repeats across items (type, category, rating, year…) is kept once, shared
                    val k = pool(d.readUTF()); val id = d.readUTF(); val name = d.readUTF(); val url = d.readUTF()
                    val cat = pool(d.readUTF()); val logo = d.readUTF(); val num = d.readInt()
                    val rating = pool(d.readUTF()); val year = pool(d.readUTF()); val epg = pool(d.readUTF())
                    val ne = d.readUnsignedByte()
                    val ext: Map<String, String> = if (ne == 0) emptyMap()
                        else if (ne == 1) { val k1 = pool(d.readUTF()); val v1 = d.readUTF(); java.util.Collections.singletonMap(k1, if (k1 == "plot") v1.take(280) else pool(v1)) }
                        else HashMap<String, String>(ne * 2).also { m ->
                        // lists saved before plots were kept short: shortened on the way in
                        repeat(ne) { val k = pool(d.readUTF()); val v = d.readUTF(); m[k] = if (k == "plot" && kind == "series") v.take(280) else v }
                    }
                    items.add(Item(k, id, name, url, cat, logo, num, rating, year, epg, ext))
                }
                Section(cats, items)
            }
        }.getOrNull()
    }

    fun save(ctx: Context, acct: String, kind: String, s: Section) {
        val f = file(ctx, acct, kind)
        val tmp = File(f.path + ".tmp")
        runCatching {
            DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { d ->
                fun w(x: String) = d.writeUTF(if (x.length > 8000) x.take(8000) else x)
                d.writeInt(VERSION)
                d.writeInt(s.cats.size); s.cats.forEach { w(it) }
                d.writeInt(s.items.size)
                for (it in s.items) {
                    w(it.kind); w(it.id); w(it.name); w(it.url); w(it.cat); w(it.logo); d.writeInt(it.num)
                    w(it.rating); w(it.year); w(it.epg)
                    val ext = it.ext.entries.take(255)
                    d.writeByte(ext.size); ext.forEach { (k, v) -> w(k); w(v) }
                }
            }
            tmp.renameTo(f)
        }.onFailure { tmp.delete() }
    }

    /** When the lists on the device were downloaded (ms), or null. */
    fun updatedAt(ctx: Context): Long? = ctx.filesDir.listFiles()?.filter { it.name.startsWith("catalog-") && it.name.endsWith("-live.bin") }
        ?.maxOfOrNull { it.lastModified() }

    fun clear(ctx: Context) {
        ctx.filesDir.listFiles()?.filter { it.name.startsWith("catalog-") }?.forEach { it.delete() }
    }
}
