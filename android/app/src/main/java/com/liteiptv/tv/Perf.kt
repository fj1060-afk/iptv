package com.liteiptv.tv

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * How much the device can carry, decided once at start, so the same app runs on a 1 GB stick and
 * on a strong box: each heavy feature asks here.
 *
 *  - LIGHT  (≤ ~1.2 GB, a low-RAM device, 2 cores or fewer, or Android older than 7): no channel
 *           preview behind the list, no full-screen pictures, no focus animations, small caches.
 *  - MEDIUM (most sticks and boxes): everything, at half resolution, the preview after a longer stop.
 *  - FULL   (≥ 2.5 GB with 4+ cores and a large heap): everything.
 *
 * «الإعدادات ← المظهر ← وضع الأداء» can set it by hand.
 */
object Perf {
    const val LIGHT = 0; const val MEDIUM = 1; const val FULL = 2
    @Volatile var tier = MEDIUM; private set
    var detected = MEDIUM; private set
    /** What was measured, for the settings and the problem log. */
    var summary = ""; private set

    fun init(ctx: Context, choice: Int) {
        detected = runCatching { detect(ctx) }.getOrDefault(MEDIUM)
        tier = if (choice in LIGHT..FULL) choice else detected
        apply()
    }

    fun set(choice: Int) { tier = if (choice in LIGHT..FULL) choice else detected; apply() }

    private fun detect(ctx: Context): Int {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = mi.totalMem / 1e9
        val heap = am.largeMemoryClass
        val cores = Runtime.getRuntime().availableProcessors()
        summary = String.format(java.util.Locale.US, "%.1f GB · %d cores · heap %d MB · Android %s", gb, cores, heap, Build.VERSION.RELEASE)
        // Amazon's sticks: a slow CPU and GPU whatever their memory says; the 4K Max and the Cube are stronger
        val model = Build.MODEL.orEmpty().uppercase()
        val strongAmazon = listOf("AFTKA", "AFTKRT", "AFTKM", "AFTR", "AFTGAZL").any { model.startsWith(it) }
        if (Build.MANUFACTURER.equals("Amazon", true) && model.startsWith("AFT") && !strongAmazon) { summary += " · Fire TV Stick"; return LIGHT }
        return when {
            am.isLowRamDevice || (gb > 0 && gb < 1.2) || cores <= 2 || (gb > 0 && heap < 192) || Build.VERSION.SDK_INT < 24 -> LIGHT
            gb >= 2.5 && cores >= 4 && heap >= 384 -> FULL
            else -> MEDIUM
        }
    }

    private fun apply() {
        Images.resize(imageCacheMb shl 20)
        Motion.auto = tier == LIGHT
    }

    val name: String get() = names[tier]
    val names = listOf("خفيف", "متوسط", "كامل")

    // ------------------------------------------------------------------ what each feature uses
    /** The channel you stop on plays behind the list after this long; 0 = only when OK is pressed. */
    val previewMs: Long get() = when (tier) { LIGHT -> 0; MEDIUM -> 1400; else -> 900 }
    /** Full-screen pictures (the home page, a film's page): decoded this wide, or none. */
    fun backdropPx(ctx: Context): Int { val d = ctx.resources.displayMetrics.density; return when (tier) { LIGHT -> 0; MEDIUM -> (640 * d).toInt(); else -> (960 * d).toInt() } }
    val imageCacheMb: Int get() = when (tier) { LIGHT -> 16; MEDIUM -> 32; else -> 48 }
    val imageThreads: Int get() = if (tier == LIGHT) 2 else 4
    val guideThreads: Int get() = if (tier == LIGHT) 2 else 4
    /** Sports channels whose schedules are fetched for «تابِع» and the home page. */
    val sportsChannels: Int get() = if (tier == LIGHT) 160 else 400
    val playerBufferMb: Int get() = when (tier) { LIGHT -> 12; MEDIUM -> 24; else -> 32 }
    val playerBufferMs: Int get() = when (tier) { LIGHT -> 20_000; else -> 30_000 }
    val gridPool: Int get() = if (tier == LIGHT) 30 else 60
    /** Lists are refreshed behind the app while something plays only above LIGHT (there: when nothing plays). */
    val refreshWhilePlaying: Boolean get() = tier != LIGHT
}
