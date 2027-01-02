package com.liteiptv.tv

import android.app.Activity
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject

abstract class Screen(val a: MainActivity) {
    abstract val view: View
    /** Shown over the screen below without hiding or pausing it (dialogs). */
    open val overlay = false
    var under: View? = null
    open fun onShow() {}
    open fun onHide() {}
    /** true when the key was used. Back arrives here first too. */
    open fun onKey(e: KeyEvent): Boolean = false
    open fun onBack(): Boolean = false
    open fun onPlayer(state: Int, error: String?) {}
}

class MainActivity : Activity() {
    lateinit var root: FrameLayout
    lateinit var content: FrameLayout
    lateinit var playerView: PlayerView
    lateinit var ambient: Ambient
    lateinit var moment: Moment
    /** Live channels by key, made once in the background (looked up by favourites, recents, the carousel). */
    @Volatile var liveIndex: Map<String, Item> = emptyMap()
    lateinit var player: ExoPlayer
    lateinit var store: Store
    private lateinit var toastView: TextView
    val ui = Handler(Looper.getMainLooper())
    /** A failure inside a background job is reported, never allowed to close the app. */
    val scope: CoroutineScope = MainScope() + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        Crash.note(this, e)
        toast("صار خطأ: ${e.javaClass.simpleName}. سجّلناه، وتقدر تكمل")
    }
    private val stack = ArrayList<Screen>()
    val top: Screen? get() = stack.lastOrNull()

    var source: Source? = null
    var accountInfo: Map<String, String> = emptyMap()
    val sections = HashMap<String, Section>()
    val epg = HashMap<String, Pair<Long, List<Prog>>>()   // channel key -> (fetched at, programmes)
    private val loading = HashMap<String, MutableList<(Section?, String?) -> Unit>>()
    private var loadingFor: Source? = null
    var current: Item? = null
        private set
    /** The copy actually playing (the channel itself when it has no copies). */
    var stream: Item? = null
        private set
    private val tried = HashSet<String>()
    var playError: String? = null
        private set
    private var retried = false

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Crash.install(this)
        Fonts.load(this)
        store = Store(this)
        Images.assets = assets
        val app = applicationContext
        Guide.favs = store.favs.toSet(); Guide.picks = store.followPicks
        Guide.log = { Crash.event(app, "تشخيص تابِع", it) }
        L.en = store.lang == "en"
        Perf.init(this, store.perfChoice)
        Motion.chosen = store.reduceMotion
        root = FrameLayout(this).apply {
            setBackgroundColor(C.BG)
            layoutDirection = L.dir
        }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
        // the TV's own decoders first; FFmpeg for audio they refuse (AC3, E-AC3, DTS, MP2 on many boxes)
        val renderers = androidx.media3.exoplayer.DefaultRenderersFactory(this)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(minOf(15000, Perf.playerBufferMs), Perf.playerBufferMs, 1500, 3000)
                .setTargetBufferBytes(Perf.playerBufferMb shl 20).setPrioritizeTimeOverSizeThresholds(false).build())
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { Net.streaming = isPlaying }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    retried = false; playError = null
                }
                top?.onPlayer(state, playError)
            }

            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                val s = stream ?: return
                if (size.height <= 0 || s.kind != "live") return
                val fps = player.videoFormat?.frameRate?.takeIf { it > 0 }?.let { Math.round(it) } ?: 0
                store.setMeasured(s.key, size.height, fps)
                top?.onPlayer(-1, null)
            }

            override fun onPlayerError(error: PlaybackException) {
                val it = current
                val s = stream
                // a live stream that fell behind or dropped once: reconnect quietly, once
                if (it != null && s != null && it.kind == "live" && !retried) {
                    retried = true
                    ui.postDelayed({ if (stream === s) startMedia(s, 0) }, 1500)
                    return
                }
                // that copy does not play: try the next copy of the channel
                if (it != null && s != null && it.variants.size > 1) {
                    tried.add(s.key)
                    val next = it.variants.firstOrNull { v -> v.key !in tried }
                    if (next != null) {
                        toast("نسخة ${Merge.variantLabel(s)} ما اشتغلت، نجرب ${Merge.variantLabel(next)}")
                        retried = false
                        stream = next
                        startMedia(next, 0)
                        return
                    }
                }
                playError = playMessage(error)
                // what failed and how, without the link (it carries the account)
                Crash.event(this@MainActivity, "تشغيل", "${it?.kind ?: "?"} «${it?.title ?: ""}» ${s?.let { v -> Merge.variantLabel(v) } ?: ""}\n" +
                    "${error.errorCodeName} (${error.errorCode})\n$playError\n" + (error.cause?.let { c -> "${c.javaClass.simpleName}: ${c.message?.replace(Regex("https?://\\S+"), "<link>")?.take(300)}" } ?: ""))
                top?.onPlayer(Player.STATE_IDLE, playError)
            }
        })
        playerView = PlayerView(this).apply {
            useController = false
            player = this@MainActivity.player
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(false)
            resizeMode = ASPECTS[store.aspect.coerceIn(0, 2)]
            isFocusable = false
            visibility = View.INVISIBLE
        }
        ambient = Ambient(this)
        root.addView(ambient, flp(MATCH, MATCH))
        root.addView(playerView, flp(0, 0))
        content = FrameLayout(this)
        root.addView(content, flp(MATCH, MATCH))
        toastView = text("", 16f, C.TXT, Fonts.uiSemi, lines = 2).apply {
            background = rr(0xF222242C.toInt(), dpf(22f), dp(1), 0x26FFFFFF)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            visibility = View.GONE
            elevation = dpf(12f)
        }
        moment = Moment(this)
        root.addView(moment, flp(dp(460), WRAP, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(36), 0, dp(36), dp(36)) })
        root.addView(toastView, flp(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(36) })
        ui.postDelayed(reminderRun, 5000)
        if (Updates.auto) ui.postDelayed(updateRun, 12_000)
        setContentView(root)

        // the key store can take seconds on a busy TV (just after an update): never wait for it here
        val ready = store.accountReady
        if (!ready) push(SplashScreen(this))
        Thread({
            runCatching { store.warm() }
            if (!ready) ui.post { if (!isDestroyed) begin() }
            runCatching { store.lockAccounts() }
        }, "accounts").start()
        if (ready) begin()
    }

    /** The first page: the home of the subscription in use, or signing in. */
    private fun begin() {
        val acc = store.account
        val k = Kept
        if (acc != null && k.source != null && k.acct == acctKey(acc)) {
            // the process outlived the screen: everything is still in memory, nothing to load
            source = k.source; accountInfo = k.info; sections.putAll(k.sections); liveIndex = k.liveIndex
            listGen.putAll(k.listGen); epg.putAll(k.epg)
            resetTo(HomeScreen(this)); showProblem(); startRefresh()
        } else if (acc == null) { resetTo(LoginScreen(this)); showProblem() } else connect(acc, auto = true)
    }

    /** What outlives the activity while the process lives. */
    private object Kept {
        var acct = ""; var source: Source? = null; var info: Map<String, String> = emptyMap()
        var sections: Map<String, Section> = emptyMap(); var liveIndex: Map<String, Item> = emptyMap()
        var listGen: Map<String, Int> = emptyMap(); var epg: Map<String, Pair<Long, List<Prog>>> = emptyMap()
    }

    /** Last time's crash or freeze, once, over whatever screen came up. */
    fun showProblem() {
        val r = Crash.pending(this) ?: return
        if (top !is CrashScreen) push(CrashScreen(this, r))
    }

    override fun onDestroy() {
        if (source != null) Kept.apply {
            acct = acctKey(); source = this@MainActivity.source; info = accountInfo; sections = HashMap(this@MainActivity.sections)
            liveIndex = this@MainActivity.liveIndex; listGen = HashMap(this@MainActivity.listGen); epg = HashMap(this@MainActivity.epg)
        } else Kept.source = null
        scope.cancel()
        player.release()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        (top as? PlayerScreen)?.savePosition()
        player.pause()
        releaseHidden()
    }

    /** Android asks for memory back: the same, sooner. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseHidden()
    }

    /**
     * Pictures in memory, and the films and series lists when their page is not the one on screen:
     * a smaller app is the one Android keeps alive in the background, and they come back from the
     * device in a second when opened.
     */
    fun releaseHidden() {
        Images.trim()
        releaseLists()
    }

    fun releaseLists() {
        val home = stack.filterIsInstance<HomeScreen>().firstOrNull()
        for (kind in listOf("vod", "series")) {
            if (home?.pageKeyNow == kind || stack.any { it is DetailScreen }) continue
            if (sections.remove(kind) != null) home?.dropPage(kind)
        }
    }

    override fun onResume() {
        super.onResume()
        (top as? UpdateScreen)?.resumed()
    }

    override fun onStart() {
        super.onStart()
        if (::player.isInitialized && current != null && player.playbackState != Player.STATE_IDLE) {
            if (current?.kind == "live" && stream != null) startMedia(stream!!, 0) else player.play()
        }
    }

    // ------------------------------------------------------------------ screens
    fun push(s: Screen) {
        val prev = top
        stack.add(s)                    // first, so the screen being covered knows what covers it
        if (s.overlay) s.under = focused() else prev?.let { it.onHide(); it.view.visibility = View.GONE }
        if (s.view.parent == null) content.addView(s.view, flp(MATCH, MATCH))
        s.view.visibility = View.VISIBLE
        s.onShow()
    }

    fun pop() {
        val s = stack.removeLastOrNull() ?: return
        s.onHide()
        content.removeView(s.view)
        if (s.overlay) { s.under?.takeIf { it.isAttachedToWindow }?.requestFocus(); return }
        top?.let { it.view.visibility = View.VISIBLE; it.onShow() }
    }

    fun resetTo(s: Screen) {
        while (stack.isNotEmpty()) {
            val x = stack.removeAt(stack.size - 1); x.onHide(); content.removeView(x.view)
        }
        push(s)
    }

    fun focused(): View? = window.decorView.findFocus()

    private var backAt = 0L
    /** When a key was last pressed: focus that moves without one (a list redrawn) is not the user's. */
    var lastKeyAt = 0L; private set

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) lastKeyAt = android.os.SystemClock.uptimeMillis()
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && !Motion.reduced &&
            (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER)) pressed(focused())
        val t = top ?: return super.dispatchKeyEvent(e)
        if (moment.open) return moment.onKey(e) || super.dispatchKeyEvent(e)   // the card has the keys while it is up
        if (t.onKey(e)) return true
        if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (e.action == KeyEvent.ACTION_UP) {
                if (t.onBack()) return true
                if (stack.size > 1) pop()
                else if (System.currentTimeMillis() - backAt < 2500) moveTaskToBack(true)
                else {
                    backAt = System.currentTimeMillis(); toast("اضغط رجوع مرة ثانية للخروج")
                }
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    /** V3: a pressed button shrinks 2 % for 90 ms and comes back. */
    private fun pressed(v: View?) {
        if (v == null || v.width == 0) return
        val sx = v.scaleX; val sy = v.scaleY
        v.animate().scaleX(sx * 0.98f).scaleY(sy * 0.98f).setDuration(90).withEndAction {
            v.animate().scaleX(sx).scaleY(sy).setDuration(90).start()
        }.start()
    }

    @Deprecated("Back is handled in dispatchKeyEvent")
    override fun onBackPressed() {
    }

    private val hideToast = Runnable { toastView.animate().alpha(0f).setDuration(200).withEndAction { toastView.visibility = View.GONE }.start() }
    fun toast(msg: String) {
        toastView.text = msg
        toastView.alpha = 0f
        toastView.visibility = View.VISIBLE
        toastView.animate().alpha(1f).setDuration(150).start()
        ui.removeCallbacks(hideToast)
        ui.postDelayed(hideToast, 2600)
    }

    // ------------------------------------------------------------------ account
    fun makeSource(acc: JSONObject): Source =
        if (acc.optString("mode") == "m3u") M3u(acc.optString("m3u"))
        else Xtream(acc.optString("server"), acc.optString("user"), acc.optString("pass"))

    fun connect(acc: JSONObject, auto: Boolean = false, onOk: (() -> Unit)? = null, onError: ((String) -> Unit)? = null) {
        Private.keep(acc)
        Home.provider = Home.hostOf(acc.optString("server").ifEmpty { acc.optString("m3u") })
        val src = makeSource(acc)
        // the lists are on the device: open on them at once and sign in behind
        if (auto && hasLibrary(acc)) {
            source = src; sections.clear(); Guide.clear()
            resetTo(HomeScreen(this)); showProblem()
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { src.auth() } }
                if (src !== source) return@launch
                r.onSuccess {
                    accountInfo = it; startRefresh()
                    withContext(Dispatchers.IO) { store.rememberAccount(JSONObject(acc.toString()).put("exp", it["exp"] ?: "").put("seen", System.currentTimeMillis())) }
                }
                    .onFailure { e ->
                        Crash.event(this@MainActivity, "الاتصال", "عند الفتح\n${Net.human(e)}\n${e.javaClass.simpleName}")
                        if (e is ExpiredError) { expired(acc); return@onFailure }
                        ask("", "تعذّر الاتصال بالمزوّد", Net.human(e) + "\nتقدر تتصفح القوائم المحفوظة، والتشغيل يحتاج اتصال.",
                            "حاول مرة ثانية" to { connect(acc, auto = true) },
                            "بيانات الاشتراك" to { stop(); resetTo(LoginScreen(this@MainActivity, acc, Net.human(e))) })
                    }
            }
            return
        }
        if (auto && top !is SplashScreen) push(SplashScreen(this))
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { src.auth() } }
            r.onSuccess {
                withContext(Dispatchers.IO) {        // locked with the TV's key store: not on the screen's thread
                    store.account = acc
                    store.rememberAccount(JSONObject(acc.toString()).put("exp", it["exp"] ?: "").put("seen", System.currentTimeMillis()))
                }
                source = src; accountInfo = it
                sections.clear()
                Guide.clear()
                onOk?.invoke()
                stop()
                // the first time: the whole library, with how far it has got; after that it opens at once
                if (hasLibrary(acc)) { resetTo(HomeScreen(this@MainActivity)); startRefresh() }
                else resetTo(SyncScreen(this@MainActivity) { resetTo(HomeScreen(this@MainActivity)); startRefresh() })
                showProblem()
            }.onFailure {
                val msg = Net.human(it)
                Crash.event(this@MainActivity, "الاتصال", "تسجيل الدخول\n$msg\n${it.javaClass.simpleName}")
                if (auto) {
                    resetTo(LoginScreen(this@MainActivity, acc, msg))
                    showProblem()
                } else onError?.invoke(msg)
                if (it is ExpiredError) expired(acc)
            }
        }
    }

    /** V3 «انتهى الاشتراك»: who to ask, and a way to another subscription. */
    fun expired(acc: JSONObject) {
        val who = acc.optString("name").ifEmpty { if (acc.optString("mode") == "m3u") "هذا الرابط" else acc.optString("user") }
        ask("", "انتهى الاشتراك", "تواصل مع مزوّد الخدمة لتجديد اشتراك «$who».",
            "تغيير الاشتراك" to { stop(); if (top !is LoginScreen) push(LoginScreen(this, manual = true)) }, "رجوع" to {})
    }

    /** V3 «أكمل من حيث توقفت؟»: for a film or episode left half way, before it plays. */
    fun resumeOrPlay(item: Item, list: List<Item> = emptyList()) {
        val p = store.position(item.key)
        if (p <= 0) { push(PlayerScreen(this, item, list, 0)); return }
        val min = (p / 60000).coerceAtLeast(1)
        ask("", "أكمل من حيث توقفت؟", "توقفت عند الدقيقة $min   •   ${item.title}",
            "متابعة المشاهدة" to { push(PlayerScreen(this, item, list, p)) },
            "من البداية" to { push(PlayerScreen(this, item, list, 0)) })
    }

    fun acctKey(acc: JSONObject? = store.account) = acc?.let { "${it.optString("server")}|${it.optString("user")}|${it.optString("m3u")}" } ?: ""

    /** What a subscription has: films and series come with Xtream only. */
    fun kinds(acc: JSONObject? = store.account) = if (acc?.optString("mode") == "m3u") listOf("live") else listOf("live", "vod", "series")

    fun hasLibrary(acc: JSONObject) = kinds(acc).all { Catalog.age(this, acctKey(acc), it) != null }

    fun logout() {
        refreshJob?.cancel()
        stop()
        Catalog.clear(this)
        Guide.clear()
        store.logout()
        source = null; sections.clear()
        resetTo(LoginScreen(this))
    }

    /** Sections load once per session; callers that ask while it loads all get the one result. */
    fun section(kind: String, cb: (Section?, String?) -> Unit) {
        sections[kind]?.let { cb(it, null); return }
        val src = source ?: return
        // what was loading for another subscription is not coming: waiting for it never ended
        if (loadingFor !== src) { loading.clear(); loadingFor = src }
        val waiting = loading[kind]
        if (waiting != null) {
            waiting.add(cb); return
        }
        loading[kind] = mutableListOf(cb)
        scope.launch {
            val acct = acctKey()
            // the copy on the device, however old: the refresh behind the app keeps it current
            val r = withContext(Dispatchers.IO) {
                // prepared before the others stop waiting: a second caller meanwhile would load it all again
                runCatching { prepare(kind, Catalog.load(this@MainActivity, acct, kind, Long.MAX_VALUE) ?: download(src, acct, kind)) }
            }
            if (src !== source) return@launch
            val cbs = loading.remove(kind) ?: return@launch
            r.onSuccess { s -> sections[kind] = s; cbs.forEach { it(s, null) } }
                .onFailure { e -> val m = Net.human(e); Crash.event(this@MainActivity, "تحميل القوائم", "$kind\n$m\n${e.javaClass.simpleName}"); cbs.forEach { it(null, m) } }
        }
    }

    /**
     * For «نجهّز مكتبتك»: the channels are loaded as usual; films and series are only downloaded
     * to the device (their page reads them from there when opened). Gives the count, or an error.
     */
    fun fetch(kind: String, cb: (Int?, String?) -> Unit) {
        if (kind == "live") { section(kind) { s, e -> cb(s?.items?.size, e) }; return }
        val src = source ?: return
        val acct = acctKey()
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { if (Catalog.age(this@MainActivity, acct, kind) != null) -1 else download(src, acct, kind).items.size }
            }
            if (src !== source) return@launch
            r.onSuccess { cb(it, null) }.onFailure { e ->
                Crash.event(this@MainActivity, "تحميل القوائم", "$kind (أول مرة)\n${Net.human(e)}\n${e.javaClass.simpleName}"); cb(null, Net.human(e))
            }
        }
    }

    /** Downloaded and kept on the device (before merging changes it). */
    private fun download(src: Source, acct: String, kind: String): Section {
        Net.resetProgress()
        return src.section(kind).also { Catalog.save(this, acct, kind, it) }
    }

    private suspend fun prepare(kind: String, s0: Section, on: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default): Section = withContext(on) {
        val x = if (kind == "live") mergeLive(s0) else s0
        // ids are a hash of the link, made the first time they are asked: make them here,
        // not on the main thread (80k of them froze the films page for seconds on a TV)
        x.items.spread { it.key; it.title; for (v in it.variants) v.key }
        if (kind == "live") liveIndex = x.items.associateBy { it.key }
        x
    }

    // ------------------------------------------------------------------ the lists, kept current behind the app
    /** One low-priority thread: reads gently and never competes with the screen or the picture. */
    private val quiet by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                Net.quiet.set(true); r.run()
            }, "lists-refresh")
        }.asCoroutineDispatcher()
    }
    /** Bumped when a list is replaced; a page built on an older one is rebuilt the next time it shows. */
    val listGen = HashMap<String, Int>()
    private var refreshJob: kotlinx.coroutines.Job? = null

    /** Every 30 minutes, each list older than [Catalog.FRESH_MS] is downloaded again behind the app. */
    /** Wakes a running refresh to look at the lists now instead of at its next half hour. */
    private val nudge = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var refreshFor: Source? = null

    fun startRefresh() {
        val src = source ?: return
        // one refresh at a time: cancelling one mid-download left its list saved but never loaded;
        // asking again only makes the running one look now
        if (refreshJob?.isActive == true && refreshFor === src) { nudge.trySend(Unit); return }
        refreshJob?.cancel()
        refreshFor = src
        refreshJob = scope.launch {
            kotlinx.coroutines.withTimeoutOrNull(20_000) { nudge.receive() }    // after the first screen has settled
            while (src === source) {
                val acct = acctKey()
                for (kind in kinds()) {
                    val age = Catalog.age(this@MainActivity, acct, kind) ?: Long.MAX_VALUE
                    if (age < Catalog.FRESH_MS) continue
                    // a light device downloads only while nothing plays
                    while (!Perf.refreshWhilePlaying && Net.streaming && src === source) delay(60_000)
                    val inMemory = sections.containsKey(kind)
                    val r = withContext(quiet) {
                        runCatching {
                            src.forget()
                            val s0 = src.section(kind)
                            Catalog.save(this@MainActivity, acct, kind, s0)
                            if (inMemory) prepare(kind, s0, quiet) else null
                        }
                    }
                    if (src !== source) return@launch
                    r.onFailure { e -> Crash.event(this@MainActivity, "تحديث القوائم", "$kind (في الخلفية)\n${Net.human(e)}\n${e.javaClass.simpleName}") }
                    r.onSuccess { s ->
                        if (s != null && sections.containsKey(kind)) sections[kind] = s
                        listGen[kind] = (listGen[kind] ?: 0) + 1
                        stack.filterIsInstance<HomeScreen>().forEach { it.dropStale() }
                    }
                }
                kotlinx.coroutines.withTimeoutOrNull(30 * 60_000L) { nudge.receive() }
            }
        }
    }
    /** Copies of a channel become one row; categories that differ only by tags become one. */
    private fun mergeLive(s: Section): Section {
        val merged = Merge.variants(s.items, store.measured())
        val (order, cmap) = Merge.categories(s.cats)
        for (it in merged) cmap[it.cat]?.let { c -> it.cat = c }
        merged.forEachIndexed { i, it -> if (it.num <= 0) it.num = i + 1 }
        // the subscription's own order; Arabic sports first only when chosen in the settings
        if (!store.sportsFirst) return Section(order, merged)
        val items = Sports.sortItems(merged)
        return Section(Sports.sortCats(order, items), items)
    }

    /** Background work whose failure the user should read: done(null) on success, else the reason. */
    fun ioResult(work: () -> Unit, done: (String?) -> Unit) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work) }
            done(r.exceptionOrNull()?.let { Net.human(it) })
        }
    }

    // ------------------------------------------------------------------ films half watched
    private var halfFor: Pair<String, Set<String>>? = null
    private var half: List<Item> = emptyList()

    /** The films with a saved place, for the home page: read from the device without keeping the whole library. */
    fun halfWatched(cb: (List<Item>) -> Unit) {
        val pos = store.positionKeys()
        val k = acctKey() to pos
        if (pos.isEmpty() || source !is Xtream) { cb(emptyList()); return }
        if (halfFor == k) { cb(half); return }
        sections["vod"]?.let { s -> halfFor = k; half = s.items.filter { it.key in pos }.take(12); cb(half); return }
        bg({ Catalog.load(this, k.first, "vod", Long.MAX_VALUE)?.items?.filter { it.key in pos }?.take(12) }) { l ->
            if (acctKey() != k.first) return@bg
            if (l != null) { halfFor = k; half = l }
            cb(l ?: emptyList())
        }
    }

    // ------------------------------------------------------------------ the day's matches
    /** The real times, when they are due and wanted; then what the pages show is up to date. */
    fun matchTimes(done: () -> Unit) {
        val live = sections["live"]?.items ?: return
        Guide.favs = store.favs.toSet(); Guide.picks = store.followPicks
        if (store.realTimes && source is Xtream && Guide.loadedAt > 0) Guide.refreshTimes(live) { moveReminders(); done() }
    }

    /** Reminders made from the guide's time go to the real kick-off. */
    private fun moveReminders() {
        val m = Guide.moved.associateBy({ it.first to it.second }, { it.third })
        if (m.isEmpty()) return
        val l = store.reminders(); var n = 0
        val out = l.map { r -> m[r.key to r.start]?.let { s -> n++; Store.Reminder(r.key, s, maxOf(r.stop, s + 7200), r.title, r.channel, r.auto) } ?: r }
        if (n > 0) store.setReminders(out.distinctBy { it.id })
    }

    // ------------------------------------------------------------------ a newer version of the app
    private var lookedAt = 0L

    /** Every few hours asks whether there is one; then offers it on a quiet moment in the pages. */
    private val updateRun = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 15_000)
            val now = System.currentTimeMillis()
            if (now - lookedAt > Updates.EVERY_MS || now < lookedAt) { lookedAt = now; lookForUpdate { if (it != null) lookedAt = now - Updates.EVERY_MS + 1800_000L } }
            offerUpdate()
        }
    }

    /** done(null) when the answer came (Updates.found has it), else why not. */
    fun lookForUpdate(done: (String?) -> Unit = {}) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Updates.look(this@MainActivity); Updates.tidy(this@MainActivity) } }
            (top as? HomeScreen)?.updateKnown()
            done(r.exceptionOrNull()?.let { if (it is UserError || it is org.json.JSONException) "ما قدرنا نقرأ صفحة التحديث. جرّب بعد شوي" else "ما قدرنا نفحص التحديث. تأكد من الإنترنت" })
        }
    }

    /** Never over a film, a question or a search, nor under a finger: an OK on its way would accept it. */
    private fun offerUpdate() {
        val n = Updates.found ?: return
        val home = top as? HomeScreen ?: return
        if (moment.open || home.pageKeyNow == "search" || android.os.SystemClock.uptimeMillis() - lastKeyAt < 4000) return
        val (code, at) = store.updateOffered.split("|").let { (it[0].toLongOrNull() ?: 0) to (it.getOrNull(1)?.toLongOrNull() ?: 0) }
        if (code == n.code && System.currentTimeMillis() - at in 0..86_400_000L) return
        store.updateOffered = "${n.code}|${System.currentTimeMillis()}"
        ask("", "نسخة جديدة: LiteIPTV ${n.name}", n.notes.ifEmpty { "اشتراكك ومفضلتك يبقون." }, "حدّث الآن" to { push(UpdateScreen(this, n)) }, "لاحقاً" to {})
    }

    // ------------------------------------------------------------------ «تابِع»: reminders
    private val momentShown = HashSet<String>()
    private val autoPlayed = HashSet<String>()
    private val reminderRun = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 15000)
            if (source == null) return
            val now = System.currentTimeMillis() / 1000
            val rs = store.reminders()
            for (r in rs) {
                if (r.auto && now >= r.start && r.id !in autoPlayed) {
                    autoPlayed.add(r.id)
                    if (moment.showing?.id == r.id) moment.dismiss()
                    watchKey(r.key)
                    continue
                }
                if (r.start - now in -120..300 && r.id !in momentShown && !moment.open) {
                    momentShown.add(r.id)
                    moment.show(r, sections["live"]?.items?.firstOrNull { it.key == r.key })
                }
            }
        }
    }

    /** Full screen on a channel, from wherever you are. */
    fun watch(item: Item, list: List<Item> = emptyList()) {
        while (top is PlayerScreen || top is ScheduleScreen) pop()
        play(item)
        push(PlayerScreen(this, item, list))
    }

    fun watchKey(key: String) {
        section("live") { s, _ ->
            val it = s?.items?.firstOrNull { it.key == key } ?: run { toast("ما لقينا القناة في قائمتك"); return@section }
            watch(it)
        }
    }

    fun <T> io(work: () -> T, done: (T?) -> Unit) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work).getOrNull() }
            done(r)
        }
    }

    /** Heavy work on a background thread, the result back on the main thread. */
    fun <T> bg(work: () -> T, done: (T) -> Unit) {
        scope.launch { done(withContext(Dispatchers.Default) { work() }) }
    }

    // ------------------------------------------------------------------ playback
    /** How many streams were started (tests check fast zapping opens few). */
    var plays = 0; private set

    /** A channel you chose to watch (the preview behind the list is not one): «شاهدتها مؤخراً». */
    fun watched(item: Item) { if (item.kind == "live") { store.touchRecent(item); store.lastChannel = item.key } }

    fun play(item: Item, startMs: Long = 0, variant: Item? = null, preview: Boolean = false) {
        plays++
        current = item
        retried = false
        playError = null
        tried.clear()
        if (!preview) watched(item)
        val s = variant ?: pickVariant(item)
        stream = s
        startMedia(s, startMs)
    }

    fun pickVariant(item: Item): Item {
        if (item.variants.isEmpty()) return item
        val pref = store.preferred(item.key)
        return item.variants.firstOrNull { it.key == pref } ?: item.variants[0]
    }

    /** The settings' audio and subtitle choices, for every stream. */
    fun applyTrackPrefs() {
        val b = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(store.audioLang.ifEmpty { null })
            .setPreferredTextLanguage(store.subsLang)
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, !store.subsOn)
        player.trackSelectionParameters = b.build()
    }

    private fun startMedia(item: Item, startMs: Long) {
        applyTrackPrefs()
        player.setMediaItem(MediaItem.fromUri(item.url), startMs)
        player.prepare()
        player.playWhenReady = true
        top?.onPlayer(Player.STATE_BUFFERING, null)
    }

    // ------------------------------------------------------------------ picture and sleep
    val ASPECTS = intArrayOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
    val ASPECT_NAMES = listOf("الأصلي", "ملء الشاشة", "تكبير")

    fun setAspect(i: Int) {
        store.aspect = i
        playerView.resizeMode = ASPECTS[i]
    }

    /** When the sleep timer stops playback (ms since boot clock), 0 when off. */
    var sleepAt = 0L; private set
    private val sleepRun = Runnable {
        sleepAt = 0
        (top as? PlayerScreen)?.savePosition()
        stop()
        while (stack.size > 1) pop()
        toast("انتهى مؤقت النوم، وقّفنا التشغيل")
    }

    fun setSleep(minutes: Int) {
        ui.removeCallbacks(sleepRun)
        sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0
        if (minutes > 0) ui.postDelayed(sleepRun, minutes * 60_000L)
    }

    fun stop() {
        current = null
        stream = null
        player.stop()
        player.clearMediaItems()
        hideVideo()
    }

    /** Put the picture inside `target` (a transparent hole in the page), or fill the screen. */
    fun showVideo(target: View?) {
        val lp = playerView.layoutParams as FrameLayout.LayoutParams
        if (target == null) {
            lp.width = MATCH; lp.height = MATCH; lp.leftMargin = 0; lp.topMargin = 0
        } else {
            val r = Rect()
            val loc = IntArray(2); val base = IntArray(2)
            target.getLocationInWindow(loc); root.getLocationInWindow(base)
            r.set(loc[0] - base[0], loc[1] - base[1], loc[0] - base[0] + target.width, loc[1] - base[1] + target.height)
            if (r.width() <= 0) return
            lp.width = r.width(); lp.height = r.height(); lp.leftMargin = r.left; lp.topMargin = r.top
            lp.gravity = Gravity.TOP or Gravity.LEFT
        }
        playerView.layoutParams = lp
        playerView.visibility = View.VISIBLE
    }

    fun hideVideo() {
        playerView.visibility = View.INVISIBLE
    }

    private fun playMessage(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
            val c = (e.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
            when (c) {
                401, 403 -> "السيرفر رفض التشغيل ($c). ممكن الاشتراك وصل حد الأجهزة المسموح"
                404 -> "القناة أو الملف مو موجود عند المزوّد (404)"
                else -> "السيرفر رد بخطأ${if (c != null) " ($c)" else ""}"
            }
        }
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "ما قدرنا نوصل للبث. تأكد من الإنترنت"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "البث نفسه فيه مشكلة أو بصيغة ما يدعمها الجهاز"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "جهازك ما يقدر يشغّل جودة أو ترميز هذا البث. جرّب نسخة أقل جودة"
        else -> "ما اشتغل البث (${e.errorCodeName.removePrefix("ERROR_CODE_")})"
    }
}

/** A plain list adapter for RecyclerView: make a row, bind an item to it. */
class Rows<T>(private val make: (ViewGroup) -> View, private val bind: (View, T, Int) -> Unit) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var items: List<T> = emptyList()
        set(v) {
            field = v; if (!same) notifyDataSetChanged()
        }

    /** The same number of items with newer contents; [refresh] then shows them. */
    fun swap(l: List<T>) { same = true; items = l; same = false }
    private var same = false

    /** Rebind what is on screen without recreating rows, so the focused row keeps the focus. */
    fun refresh() = notifyItemRangeChanged(0, items.size)

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        object : RecyclerView.ViewHolder(make(parent)) {}

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) =
        bind(holder.itemView, items[position], position)
}

class SplashScreen(a: MainActivity) : Screen(a) {
    override val view: View = a.vbox(18).apply {
        gravity = Gravity.CENTER
        addView(LogoMark(a), lp(a.dp(72), a.dp(72)))
        addView(a.text("LiteIPTV", 26f, C.TXT, Fonts.numSemi).apply { gravity = Gravity.CENTER; fadeInAfterMark() })
        addView(a.text("جاري الاتصال بالمزوّد…", 17f, C.MUTED).apply { gravity = Gravity.CENTER; fadeInAfterMark() })
    }
}
