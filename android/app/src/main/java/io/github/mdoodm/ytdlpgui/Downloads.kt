package io.github.mdoodm.ytdlpgui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class State { QUEUED, RUNNING, DONE, FAILED, STOPPED }

data class Item(
    val id: Long,
    val url: String,
    val title: String? = null,
    val thumb: String? = null,
    val state: State = State.QUEUED,
    val progress: Float = 0f,
    val status: String = "Waiting",
    val savedName: String? = null,
    val savedUri: String? = null,
    /** What to download for this link; chosen when it is added and changeable until it starts. */
    val choice: Choice = Choice(),
    /** The same video is already in the download history (a warning, not a block). */
    val seen: Boolean = false,
    /** Files saved for this link (more than one for playlists or separate subtitles). */
    val files: Int = 0,
    /** Why a FAILED item failed, in plain words with a suggested fix; null for other states. */
    val failure: Explained? = null,
    /** Why a QUEUED item hasn't started yet; null for other states. */
    val wait: Wait? = null,
    /** One-shot "download now on mobile data" override for Wi-Fi only mode; cleared when the item is retried. */
    val mobileDataOk: Boolean = false,
    /** Play the first playable file as soon as this link is saved ("Play when it's done"); kept in queue.json. */
    val playWhenDone: Boolean = false,
)

/** Why a queued item is waiting. */
enum class Wait {
    /** yt-dlp is still starting (or restarting after a failure). */
    ENGINE,
    /** Wi-Fi only is on and the phone is on a metered network. */
    WIFI,
    /** All parallel download slots are busy. */
    TURN,
}

/** State of the yt-dlp engine, for the Queue's status strip. */
sealed interface EngineState {
    /** Extracting Python, yt-dlp and FFmpeg; takes a few seconds on first launch. */
    data object Starting : EngineState
    /** Ready to download. [updateError] is set when the last yt-dlp update failed (the old version still works). */
    data class Ready(val version: String, val updateError: Explained? = null) : EngineState
    /** Downloading a newer yt-dlp. Downloads keep working with [version] meanwhile. */
    data class Updating(val version: String) : EngineState
    /** yt-dlp could not start; nothing can download until [Downloads.restartEngine] succeeds. */
    data class Failed(val error: Explained) : EngineState
}

class Prefs(ctx: Context) {
    private val D = DlOptions()
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** Default quality for new links. Falls back to the 1.1.0 "preset" key so upgrades keep their choice. */
    var defaultChoice: Choice
        get() = Choice.decode(sp.getString("choice", null)) ?: Choice.decode(sp.getString("preset", null)) ?: Choice()
        set(v) = sp.edit().putString("choice", v.encode()).apply()

    // Download options (see DlOptions for the defaults, which match the desktop app)
    var subs: Boolean
        get() = sp.getBoolean("subs", D.subs)
        set(v) = sp.edit().putBoolean("subs", v).apply()
    var autoSubs: Boolean
        get() = sp.getBoolean("auto_subs", D.autoSubs)
        set(v) = sp.edit().putBoolean("auto_subs", v).apply()
    var subLangs: String
        get() = sp.getString("sub_langs", null) ?: D.subLangs
        set(v) = sp.edit().putString("sub_langs", v).apply()
    var embedSubs: Boolean
        get() = sp.getBoolean("embed_subs", D.embedSubs)
        set(v) = sp.edit().putBoolean("embed_subs", v).apply()
    var subFormat: String
        get() = sp.getString("sub_format", null)?.takeIf { f -> SUB_FORMATS.any { it.first == f } } ?: D.subFormat
        set(v) = sp.edit().putString("sub_format", v).apply()
    var embedMetadata: Boolean
        get() = sp.getBoolean("embed_metadata", D.embedMetadata)
        set(v) = sp.edit().putBoolean("embed_metadata", v).apply()
    var embedThumbnail: Boolean
        get() = sp.getBoolean("embed_thumbnail", D.embedThumbnail)
        set(v) = sp.edit().putBoolean("embed_thumbnail", v).apply()
    var sponsor: SponsorMode
        get() = runCatching { SponsorMode.valueOf(sp.getString("sponsor", null)!!) }.getOrDefault(D.sponsor)
        set(v) = sp.edit().putString("sponsor", v.name).apply()
    var sponsorCats: Set<String>
        get() = sp.getStringSet("sponsor_cats", null)?.toSet() ?: D.sponsorCats
        set(v) = sp.edit().putStringSet("sponsor_cats", v).apply()
    var playlist: PlaylistMode
        get() = runCatching { PlaylistMode.valueOf(sp.getString("playlist", null)!!) }.getOrDefault(D.playlist)
        set(v) = sp.edit().putString("playlist", v.name).apply()
    var template: String
        get() = sp.getString("template", null) ?: D.template
        set(v) = sp.edit().putString("template", v).apply()
    var rateLimit: String
        get() = sp.getString("rate_limit", null) ?: D.rateLimit
        set(v) = sp.edit().putString("rate_limit", v).apply()
    var retries: String
        get() = sp.getString("retries", null) ?: D.retries
        set(v) = sp.edit().putString("retries", v).apply()
    var fragments: Int
        get() = sp.getInt("fragments", D.fragments).coerceIn(1, 8)
        set(v) = sp.edit().putInt("fragments", v).apply()
    var proxy: String
        get() = sp.getString("proxy", null) ?: D.proxy
        set(v) = sp.edit().putString("proxy", v).apply()
    var extraArgs: String
        get() = sp.getString("extra_args", null) ?: D.extraArgs
        set(v) = sp.edit().putString("extra_args", v).apply()

    fun options() = DlOptions(
        subs = subs, autoSubs = autoSubs, subLangs = subLangs, embedSubs = embedSubs, subFormat = subFormat,
        embedMetadata = embedMetadata, embedThumbnail = embedThumbnail, sponsor = sponsor, sponsorCats = sponsorCats,
        playlist = playlist, template = template, rateLimit = rateLimit, retries = retries, fragments = fragments,
        proxy = proxy, extraArgs = extraArgs,
    )

    /** Back to the defaults for the download options only (not updates, notifications or cookies). */
    fun resetDownloadOptions() = sp.edit().apply {
        listOf("choice", "preset", "subs", "auto_subs", "sub_langs", "embed_subs", "sub_format", "embed_metadata", "embed_thumbnail",
            "sponsor", "sponsor_cats", "playlist", "template", "rate_limit", "retries", "fragments", "proxy", "extra_args").forEach { remove(it) }
    }.apply()

    var parallel: Int
        get() = sp.getInt("parallel", 2).coerceIn(1, 3)
        set(v) = sp.edit().putInt("parallel", v).apply()
    var autoUpdate: Boolean
        get() = sp.getBoolean("auto_update", true)
        set(v) = sp.edit().putBoolean("auto_update", v).apply()
    var notify: Boolean
        get() = sp.getBoolean("notify", true)
        set(v) = sp.edit().putBoolean("notify", v).apply()
    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", false)
        set(v) = sp.edit().putBoolean("wifi_only", v).apply()
    /** How often the automatic update checks run, in hours (0 = every start). */
    var updateEveryHours: Int
        get() = sp.getInt("update_every_hours", 24)
        set(v) = sp.edit().putInt("update_every_hours", v).apply()
    val updateEveryMs: Long get() = updateEveryHours * 3600_000L
    var appAutoUpdate: Boolean
        get() = sp.getBoolean("app_auto_update", true)
        set(v) = sp.edit().putBoolean("app_auto_update", v).apply()
    var lastAppCheck: Long
        get() = sp.getLong("last_app_check", 0)
        set(v) = sp.edit().putLong("last_app_check", v).apply()
    var lastUpdate: Long
        get() = sp.getLong("last_update", 0)
        set(v) = sp.edit().putLong("last_update", v).apply()
    /** Sharing a link shows the quality sheet; when off, the link is added with [defaultChoice] at once. Settings shows the switch. */
    var askOnShare: Boolean
        get() = sp.getBoolean("ask_on_share", true)
        set(v) = sp.edit().putBoolean("ask_on_share", v).apply()
    /** Strip tracking parameters (si=, utm_ and the like, see [LinkClean]) from links before they are queued. */
    var cleanLinks: Boolean
        get() = sp.getBoolean("clean_links", true)
        set(v) = sp.edit().putBoolean("clean_links", v).apply()
    /** Downloads counted in the "Downloads finished" notification that is still showing (0 once seen or dismissed). */
    var finishedUnseen: Int
        get() = sp.getInt("finished_unseen", 0)
        set(v) = sp.edit().putInt("finished_unseen", v).apply()
    /** The share sheet's "Play when it's done" switch, remembered for the next share. */
    var playWhenDone: Boolean
        get() = sp.getBoolean("play_when_done", false)
        set(v) = sp.edit().putBoolean("play_when_done", v).apply()
    /** The share sheet has already asked for the notification permission once, so it doesn't ask on every share. */
    var notifyAsked: Boolean
        get() = sp.getBoolean("notify_asked", false)
        set(v) = sp.edit().putBoolean("notify_asked", v).apply()
}

private val LINK = Regex("""https?://[^\s<>"']+""")

/** Links in shared or pasted text, in order, without duplicates or trailing punctuation. Pure. */
fun findLinks(text: String): List<String> =
    LINK.findAll(text).map { it.value.trimEnd('.', ',', ')') }.distinct().toList()

/** One link to add: what goes in the queue, and whether tracking parameters were taken out of it. */
data class NewLink(val url: String, val cleaned: Boolean)

/** The links in [text] to add, without duplicates, cleaned of tracking parameters when [clean] is on. Pure. */
fun linksToAdd(text: String, clean: Boolean): List<NewLink> =
    findLinks(text).map { url -> if (clean) LinkClean.clean(url).let { NewLink(it.url, it.changed) } else NewLink(url, false) }
        .distinctBy { it.url }

/** What [Downloads.add] did: how many links it queued, and how many of those had tracking removed. */
data class Added(val count: Int, val cleaned: Int)

/**
 * True while the download service has work: something running, or waiting for a turn or for yt-dlp. Rows waiting
 * only for Wi-Fi don't count, so the service stops instead of sitting in the foreground until Android ends it. Pure.
 */
fun serviceNeeded(items: List<Item>): Boolean =
    items.any { it.state == State.RUNNING || (it.state == State.QUEUED && (it.wait != Wait.WIFI || it.mobileDataOk)) }

/** The first id for new history entries: after every id already used, so two runs can never collide. Pure. */
/**
 * A value yt-dlp wrote with --print-to-file (one line per video). Null when nothing was written, the field was
 * missing ("NA"), or several videos were saved (a playlist row keeps its own name).
 */
internal fun printedValue(text: String?): String? =
    text?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.singleOrNull()?.takeIf { it != "NA" }

/** The entry "Play when it's done" plays: the first playable file in download order (added so it ends up on top). */
internal fun firstPlayable(entries: List<HistoryEntry>): HistoryEntry? = entries.firstOrNull { MediaKind.playable(it.name) }

fun firstHistoryId(now: Long, existing: List<HistoryEntry>): Long = maxOf(now, (existing.maxOfOrNull { it.id } ?: 0L) + 1)

/** Writes [text] to [file] through a temporary file and a rename, so a crash mid-write never leaves half a file. */
internal fun writeAtomically(file: File, text: String) {
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) { tmp.delete(); error("Could not replace ${file.name}") }
}

/** Rows taken out of the queue, with where they were, so Undo can put them back. */
data class Removal(val entries: List<Pair<Int, Item>>) {
    val size: Int get() = entries.size
    fun isEmpty() = entries.isEmpty()
}

/** Pure list edits behind Remove, Clear finished and Undo. */
object QueueEdit {
    /** Splits [list] into what stays and a [Removal] of the rows matching [drop]. */
    fun take(list: List<Item>, drop: (Item) -> Boolean): Pair<List<Item>, Removal> {
        val gone = list.withIndex().filter { drop(it.value) }.map { it.index to it.value }
        return list.filterNot(drop) to Removal(gone)
    }

    /**
     * Puts removed rows back at their old positions (clamped to the list), skipping any id already present.
     * [revive] adjusts a row as it comes back (a row removed while running can't resume mid-way).
     */
    fun putBack(list: List<Item>, removal: Removal, revive: (Item) -> Item = { it }): List<Item> {
        val out = list.toMutableList()
        val ids = list.mapTo(HashSet()) { it.id }
        for ((index, item) in removal.entries.sortedBy { it.first }) {
            if (item.id in ids) continue
            out.add(index.coerceIn(0, out.size), revive(item))
            ids += item.id
        }
        return out
    }
}

/** The queue, the yt-dlp engine and everything that touches them. One instance per process. */
object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val metaGate = Semaphore(2)
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    private val _engine = MutableStateFlow("Starting yt-dlp…")
    private val _engineState = MutableStateFlow<EngineState>(EngineState.Starting)
    private val _batchDone = MutableStateFlow(0)
    private lateinit var app: Context
    private val nextId = AtomicLong(System.currentTimeMillis())
    @Volatile private var engineReady = false
    @Volatile private var engineVersion = ""
    private val starting = AtomicBoolean(false)
    private val updating = AtomicBoolean(false)

    lateinit var prefs: Prefs
        private set
    val items: StateFlow<List<Item>> = _items.asStateFlow()
    /** Human-readable engine state ("yt-dlp 2026.x.x", "Updating…", or an error). Kept for older screens; prefer [engineState]. */
    val engine: StateFlow<String> = _engine.asStateFlow()
    /** The yt-dlp engine's state: starting, ready, updating, or failed with an explained reason. */
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()
    /** How many queued items are held back by Wi-Fi only (for a "N waiting for Wi-Fi" strip). */
    val waitingForWifi: StateFlow<Int> = _items.map { l -> l.count { it.state == State.QUEUED && it.wait == Wait.WIFI } }
        .stateIn(scope, SharingStarted.Eagerly, 0)
    /** Finished downloads in the current batch; reset when the queue goes idle. */
    val batchDone: StateFlow<Int> = _batchDone.asStateFlow()
    private val _hasCookies = MutableStateFlow(false)
    /** An imported cookies.txt is in place and passed to yt-dlp. */
    val hasCookies: StateFlow<Boolean> = _hasCookies.asStateFlow()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = Prefs(app)
        History.init(app.filesDir)
        historyId.set(firstHistoryId(System.currentTimeMillis(), History.entries.value))
        _hasCookies.value = cookiesFile.exists()
        restore()
        watchNetwork()
        startEngine()
    }

    // ---- yt-dlp engine start-up ----

    private fun setEngine(s: EngineState) {
        _engineState.value = s
        _engine.value = when (s) {
            EngineState.Starting -> "Starting yt-dlp…"
            is EngineState.Updating -> "Updating yt-dlp…"
            is EngineState.Ready -> s.updateError?.let { "Could not update yt-dlp: ${firstSentence(it.raw).take(80)}" } ?: "yt-dlp ${s.version}"
            is EngineState.Failed -> "yt-dlp failed to start: ${s.error.detail ?: s.error.title}"
        }
    }

    /** Every message in an exception's cause chain, so the real reason isn't hidden behind "failed to initialize". */
    private fun describe(e: Throwable): String =
        generateSequence(e) { it.cause }.take(5).map { it.message ?: it.javaClass.simpleName }.distinct().joinToString("\n")

    private fun startEngine() {
        if (!starting.compareAndSet(false, true)) return
        engineReady = false
        setEngine(EngineState.Starting)
        // Rows that failed only because yt-dlp couldn't start go back to waiting for it.
        _items.update { l -> l.map { if (it.state == State.FAILED && it.failure?.kind == ErrorKind.Engine) requeued(it) else it } }
        pump()
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                engineVersion = YoutubeDL.getInstance().version(app).orEmpty()
                engineReady = true
                setEngine(EngineState.Ready(engineVersion))
                maybeUpdate()
            } catch (e: Exception) {
                engineFailed(e)
            } catch (e: LinkageError) { // a native library that won't load
                engineFailed(e)
            } finally {
                starting.set(false)
            }
            save(); pump()
        }
    }

    private fun engineFailed(e: Throwable) {
        engineReady = false
        setEngine(EngineState.Failed(explainEngine(describe(e))))
    }

    /** Tries to start yt-dlp again after it failed (the Queue strip's "Try again"). Does nothing otherwise. */
    fun restartEngine() { if (_engineState.value is EngineState.Failed) startEngine() }

    /** The links in [text] as they would be queued (cleaned when "Remove tracking from links" is on). */
    fun links(text: String): List<String> = linksToAdd(text, prefs.cleanLinks).map { it.url }

    /**
     * Queues every link in [text] that isn't already waiting or running. The row, its title and yt-dlp get the cleaned
     * link. [playWhenDone] marks the rows to play as soon as they are saved (see [PlayWhenDone]).
     */
    fun add(text: String, choice: Choice = prefs.defaultChoice, playWhenDone: Boolean = false): Added {
        val waiting = _items.value.filter { it.state == State.QUEUED || it.state == State.RUNNING }.map { it.url }.toSet()
        val fresh = linksToAdd(text, prefs.cleanLinks).filter { it.url !in waiting }
        for (link in fresh) {
            val item = Item(id = nextId.getAndIncrement(), url = link.url, choice = choice, seen = History.has(link.url), playWhenDone = playWhenDone)
            _items.update { it + item }
            scope.launch { fetchMeta(item.id, link.url) }
        }
        save(); kick()
        return Added(fresh.size, fresh.count { it.cleaned })
    }

    /** Starts what can start; if yt-dlp had failed, new or retried rows try starting it again rather than failing at once. */
    private fun kick() { if (_engineState.value is EngineState.Failed) restartEngine() else pump() }

    /**
     * The row's title and thumbnail. It waits until yt-dlp is ready and not updating: right after a cold start
     * [engineReady] is set before the start-up update replaces yt-dlp, and a fetch run then failed and was never
     * tried again. A failed fetch is retried once; the download also records them (see [run]) in case both fail.
     */
    private suspend fun fetchMeta(id: Long, url: String) {
        repeat(META_TRIES) { attempt ->
            while (!engineReady || _engineState.value !is EngineState.Ready) kotlinx.coroutines.delay(500)
            val row = _items.value.firstOrNull { it.id == id } ?: return
            if (row.title != null && row.thumb != null) return
            val ok = metaGate.withPermit {
                try {
                    val req = YoutubeDLRequest(url).apply {
                        addOption("--no-playlist")
                        addCommands(Args.network(prefs.options(), cookiesFile.takeIf { it.exists() }?.absolutePath))
                    }
                    val info = YoutubeDL.getInstance().getInfo(req)
                    change(id) { it.copy(title = info.title ?: it.title, thumb = info.thumbnail ?: it.thumb) }
                    save()
                    true
                } catch (_: Exception) { false /* the title is a nicety; the download reports real errors */ }
            }
            if (ok) return
            if (attempt < META_TRIES - 1) kotlinx.coroutines.delay(META_RETRY_MS)
        }
    }

    private const val META_TRIES = 2
    private const val META_RETRY_MS = 3_000L

    private fun change(id: Long, f: (Item) -> Item) = _items.update { l -> l.map { if (it.id == id) f(it) else it } }

    private fun requeued(it: Item) = it.copy(state = State.QUEUED, progress = 0f, status = "Waiting", failure = null, wait = null, mobileDataOk = false)
    private fun failed(it: Item, why: Explained) = it.copy(state = State.FAILED, status = why.summary, failure = why, wait = null)

    /** Done rows follow files that moved; [moved] maps old URIs to new ones. */
    fun relink(moved: Map<String, String>) {
        if (_items.value.none { it.savedUri in moved }) return
        _items.update { l -> l.map { i -> moved[i.savedUri]?.let { i.copy(savedUri = it) } ?: i } }
        save()
    }

    /** Changes what a link downloads, as long as it hasn't started or finished. */
    fun setChoice(id: Long, c: Choice) {
        change(id) { if (it.state == State.RUNNING || it.state == State.DONE) it else it.copy(choice = c) }
        save()
    }

    fun retry(id: Long) { change(id) { requeued(it) }; save(); kick() }
    fun retryAll() {
        _items.update { l -> l.map { if (it.state == State.FAILED || it.state == State.STOPPED) requeued(it) else it } }
        save(); kick()
    }
    fun stop(id: Long) {
        change(id) { if (it.state == State.QUEUED || it.state == State.RUNNING) it.copy(state = State.STOPPED, status = "Stopped", wait = null) else it }
        runCatching { YoutubeDL.getInstance().destroyProcessById(id.toString()) }
        jobs.remove(id)?.cancel()
        save(); pump()
    }
    fun stopAll() = _items.value.forEach { stop(it.id) }
    /** Removes a row (stopping it first if it runs) and returns what Undo needs to put it back. */
    fun remove(id: Long): Removal {
        val before = _items.value.firstOrNull { it.id == id } ?: return Removal(emptyList())
        stop(id)
        var removal = Removal(emptyList())
        _items.update { l -> QueueEdit.take(l) { it.id == id }.also { removal = it.second }.first }
        save()
        // Keep the row as it was before Stop, so Undo can tell a waiting or running row from a stopped one.
        return Removal(removal.entries.map { (i, _) -> i to before })
    }

    /** Removes every finished row and returns them for Undo. */
    fun clearFinished(): Removal {
        var removal = Removal(emptyList())
        _items.update { l -> QueueEdit.take(l) { it.state == State.DONE }.also { removal = it.second }.first }
        save()
        return removal
    }

    /**
     * Undo for [remove] and [clearFinished]: the rows come back where they were with the same state and choice.
     * A row that was waiting or running goes back in line (a stopped download can't resume mid-file).
     */
    fun undoRemove(removal: Removal) {
        if (removal.isEmpty()) return
        _items.update { l ->
            QueueEdit.putBack(l, removal) { if (it.state == State.RUNNING || it.state == State.QUEUED) requeued(it) else it }
        }
        save(); kick()
    }

    // ---- Wi-Fi only ----

    private fun onWifi(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Resumes rows waiting for Wi-Fi when the phone joins an unmetered network. */
    private fun watchNetwork() {
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && _items.value.any { it.wait == Wait.WIFI }) pump()
                }
            })
        }
    }

    /** Turns Wi-Fi only on or off and applies it to the queue straight away. */
    fun setWifiOnly(on: Boolean) { prefs.wifiOnly = on; pump() }

    /**
     * One-shot "Download now on mobile data": the rows waiting now start despite Wi-Fi only.
     * Links added later still wait, and the override is dropped when a row is retried.
     */
    fun downloadNowOnMobileData() {
        _items.update { l -> l.map { if (it.state == State.QUEUED) it.copy(mobileDataOk = true) else it } }
        pump()
    }

    /** The same override for a single row. */
    fun downloadNowOnMobileData(id: Long) {
        change(id) { if (it.state == State.QUEUED) it.copy(mobileDataOk = true) else it }
        pump()
    }

    @Synchronized
    private fun pump() {
        when (val e = _engineState.value) {
            is EngineState.Failed -> {
                // Nothing can download: say so on every waiting row instead of leaving it "Waiting" forever.
                if (_items.value.any { it.state == State.QUEUED }) {
                    _items.update { l -> l.map { if (it.state == State.QUEUED) failed(it, e.error) else it } }
                    save()
                }
                return
            }
            EngineState.Starting -> {
                _items.update { l -> l.map { if (it.state == State.QUEUED) it.copy(status = "Waiting for yt-dlp", wait = Wait.ENGINE) else it } }
                return
            }
            else -> Unit
        }
        if (!engineReady) return
        var running = _items.value.count { it.state == State.RUNNING }
        val queued = _items.value.filter { it.state == State.QUEUED }
        val held = queued.isNotEmpty() && prefs.wifiOnly && queued.any { !it.mobileDataOk } && !onWifi()
        val ready = queued.filter { !held || it.mobileDataOk }
        // Downloads only run inside the foreground service. Android 12+ refuses to start it while the app is in the
        // background (Wi-Fi coming back with the app closed), so then nothing starts here: the rows keep waiting, and
        // start when the app is next in the foreground (see onForeground).
        if (ready.isNotEmpty() && running < prefs.parallel && !ensureService()) return
        for (item in queued) {
            if (held && !item.mobileDataOk) {
                change(item.id) { it.copy(status = "Waiting for Wi‑Fi", wait = Wait.WIFI) }
            } else if (running >= prefs.parallel) {
                change(item.id) { it.copy(status = "Waiting", wait = Wait.TURN) }
            } else {
                running++
                change(item.id) { it.copy(state = State.RUNNING, status = "Starting…", progress = 0f, wait = null) }
                jobs[item.id] = scope.launch { run(item.id, item.url, item.choice) }
            }
        }
    }

    /** Starts [DownloadService] unless it already runs. False when Android won't let the app start it now. */
    private fun ensureService(): Boolean {
        if (DownloadService.running) return true
        return try {
            ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
            true
        } catch (_: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (Android 12+) is an IllegalStateException; so is a background
            // start refused on older versions.
            false
        }
    }

    /** The app is in the foreground again: start whatever couldn't start while it was in the background. */
    fun onForeground() { if (::prefs.isInitialized) pump() }

    /** The downloads finished in this batch, and a new batch starts, in one step so none is missed. */
    fun takeBatch(): Int = _batchDone.getAndUpdate { 0 }

    private suspend fun run(id: Long, url: String, choice: Choice) {
        val dir = File(app.cacheDir, "dl/$id").apply { deleteRecursively(); mkdirs() }
        // yt-dlp's own title and thumbnail, written beside (not in) the folder whose files are saved.
        val titleFile = File(app.cacheDir, "dl/$id.title").apply { delete() }
        val thumbFile = File(app.cacheDir, "dl/$id.thumb").apply { delete() }
        try {
            val cookies = cookiesFile.takeIf { it.exists() }?.absolutePath
            val req = YoutubeDLRequest(url).apply {
                addCommands(Args.build(prefs.options(), choice, dir.absolutePath, cookies))
                addCommands(listOf("--print-to-file", "%(title)s", titleFile.absolutePath, "--print-to-file", "%(thumbnail)s", thumbFile.absolutePath))
            }
            YoutubeDL.getInstance().execute(req, id.toString()) { pct, eta, line ->
                val status = if (pct >= 0) "%.1f%%  ETA %s".format(pct, fmtEta(eta)) else line.take(60)
                change(id) { if (it.state == State.RUNNING) it.copy(progress = (pct / 100f).coerceIn(0f, 1f), status = status) else it }
            }
            if (_items.value.firstOrNull { it.id == id }?.state != State.RUNNING) return
            change(id) { it.copy(status = "Saving…", progress = 1f) }
            val outs = outputs(dir)
            if (outs.isEmpty()) error("yt-dlp finished but produced no file")
            // The info fetch may not have finished (or may have failed); fall back to what yt-dlp printed.
            change(id) { it.copy(title = it.title ?: printedValue(readOrNull(titleFile)), thumb = it.thumb ?: printedValue(readOrNull(thumbFile))) }
            val item = _items.value.firstOrNull { it.id == id }
            val single = outs.count { it.extension.lowercase() !in SUBS } == 1
            var main: Pair<File, String>? = null
            val added = mutableListOf<HistoryEntry>()
            for (f in outs) {
                // Template folders such as "%(uploader)s/" become folders under Downloads/yt-dlp GUI.
                val sub = f.parentFile!!.relativeTo(dir).path.split('/').filter { it.isNotEmpty() }.joinToString("/") { safeFolder(it) }
                val location = if (sub.isEmpty()) FOLDER else "$FOLDER/$sub"
                val uri = saveToDownloads(f, location)
                if (f.extension.lowercase() in SUBS) continue   // subtitles sit next to the video; history lists the video
                if (main == null || f.length() > main.first.length()) main = f to uri
                val entry = HistoryEntry(id = historyId.getAndIncrement(), url = url, title = item?.title?.takeIf { single } ?: f.nameWithoutExtension,
                    thumb = item?.thumb?.takeIf { single }, finishedAt = System.currentTimeMillis(), size = f.length(),
                    name = f.name, uri = uri, location = location, choice = choice.encode())
                added += entry
            }
            // History.add puts each entry on top, so add them last to first: the first file (a playlist's first
            // item) ends up on top, and it is the one "Play when it's done" plays.
            added.asReversed().forEach { History.add(it) }
            val firstPlayable = firstPlayable(added)
            // The flag is used up here, so the row can't play a second time.
            change(id) { it.copy(state = State.DONE, status = "Done", savedName = main?.first?.name ?: outs.first().name, savedUri = main?.second,
                files = outs.size, playWhenDone = false) }
            _batchDone.update { it + 1 }
            if (item?.playWhenDone == true) PlayWhenDone.finished(app, firstPlayable)
        } catch (e: Exception) {
            val cur = _items.value.firstOrNull { it.id == id }
            if (cur?.state == State.RUNNING) {
                val why = explain(e.message ?: "Download failed")
                change(id) { failed(it, why) }
            }
        } finally {
            dir.deleteRecursively()
            titleFile.delete(); thumbFile.delete()
            jobs.remove(id)
            save(); pump()
        }
    }

    private fun readOrNull(f: File): String? = runCatching { f.readText() }.getOrNull()

    /** Finished files yt-dlp left in [dir]: media plus any separate subtitles, without temp files or leftover thumbnails. */
    private fun outputs(dir: File) = dir.walkTopDown().filter { it.isFile && it.extension.lowercase() !in SKIP }.sortedBy { it.path }.toList()

    private const val FOLDER = "Download/yt-dlp GUI"
    /** Ids for new history entries; also media ids, resume keys and list keys, so they must never repeat. */
    private val historyId = AtomicLong(System.currentTimeMillis())
    private val SKIP = setOf("part", "ytdl", "jpg", "jpeg", "webp", "png", "json", "temp", "tmp")
    private val SUBS = setOf("srt", "vtt", "ass", "ssa", "lrc", "ttml", "srv1", "srv2", "srv3", "json3")
    private val UNSAFE = Regex("""[\\:*?"<>|\u0000-\u001f]""")
    private fun safeFolder(s: String) = s.replace(UNSAFE, "_").trim().trimStart('.').ifEmpty { "_" }.take(120)

    private fun fmtEta(s: Long) = if (s < 0) "--:--" else "%02d:%02d".format(s / 60, s % 60)

    /** Copies the file into [relPath] (under the shared storage root) through MediaStore; no storage permission needed. */
    private fun saveToDownloads(src: File, relPath: String): String {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(src.extension.lowercase()) ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, src.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val res = app.contentResolver
        val uri = res.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Could not create the file in Downloads")
        try {
            res.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
            res.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            res.delete(uri, null, null); throw e
        }
        return uri.toString()
    }

    // ---- cookies: a private copy of the picked cookies.txt, passed with --cookies ----

    private val cookiesFile get() = File(app.filesDir, "cookies.txt")
    private const val MAX_COOKIES = 5 * 1024 * 1024

    /** Copies a cookies.txt picked with the system file picker. Returns an error message, or null on success. */
    fun importCookies(uri: android.net.Uri): String? {
        val text = try {
            val bytes = app.contentResolver.openInputStream(uri)?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (out.size() <= MAX_COOKIES) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                out.toByteArray()
            } ?: return "Could not open the file"
            if (bytes.size > MAX_COOKIES) return "That file is too large to be a cookies.txt"
            String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            return "Could not read the file: ${e.message?.take(80)}"
        }
        if (!Args.looksLikeCookies(text)) return "This isn't a Netscape cookies.txt file"
        val tmp = File(app.filesDir, "cookies.txt.tmp")
        if (runCatching { tmp.writeText(text) }.isFailure || !tmp.renameTo(cookiesFile)) { tmp.delete(); return "Could not save the cookies" }
        _hasCookies.value = true
        return null
    }

    fun removeCookies() { cookiesFile.delete(); _hasCookies.value = false }

    // ---- yt-dlp updates ----

    /** Updates yt-dlp now. If yt-dlp failed to start, tries starting it again instead. */
    fun updateNow() = scope.launch {
        if (_engineState.value is EngineState.Failed) restartEngine() else if (engineReady) doUpdate()
    }

    private fun maybeUpdate() {
        if (prefs.autoUpdate && System.currentTimeMillis() - prefs.lastUpdate >= prefs.updateEveryMs) doUpdate()
    }

    private fun doUpdate() {
        if (!updating.compareAndSet(false, true)) return
        try {
            setEngine(EngineState.Updating(engineVersion))
            try {
                YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
                prefs.lastUpdate = System.currentTimeMillis()
            } catch (e: Exception) {
                // The installed yt-dlp still works, so the engine stays ready and only reports the failed update.
                setEngine(EngineState.Ready(engineVersion, explain(describe(e))))
                return
            }
            engineVersion = YoutubeDL.getInstance().version(app) ?: engineVersion
            setEngine(EngineState.Ready(engineVersion))
        } finally {
            updating.set(false)
        }
    }

    // ---- persistence: waiting and interrupted links come back as stopped rows ----

    private val saveLock = Any()

    /** One writer at a time, each writing the newest list, through a temporary file (see [writeAtomically]). */
    private fun save() = synchronized(saveLock) {
        val arr = JSONArray()
        _items.value.forEach {
            arr.put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("thumb", it.thumb)
                .put("state", it.state.name).put("name", it.savedName).put("uri", it.savedUri)
                .put("choice", it.choice.encode()).put("seen", it.seen).put("files", it.files)
                .put("error", it.failure?.raw).put("errorKind", it.failure?.kind?.name).put(PlayWhenDone.JSON_KEY, it.playWhenDone))
        }
        runCatching { writeAtomically(File(app.filesDir, "queue.json"), arr.toString()) }
        Unit
    }

    private fun restore() {
        val f = File(app.filesDir, "queue.json")
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            _items.value = (0 until arr.length()).map { arr.getJSONObject(it) }.map { o ->
                val stored = State.valueOf(o.getString("state"))
                val kind = runCatching { ErrorKind.valueOf(o.optString("errorKind")) }.getOrNull()
                // A row that failed only because yt-dlp couldn't start never really ran: bring it back as stopped.
                val st = if (stored == State.FAILED && kind == ErrorKind.Engine) State.STOPPED else stored
                val done = st == State.DONE
                val failure = if (st == State.FAILED) o.optString("error").takeIf { it.isNotEmpty() && it != "null" }?.let { explainStored(it, kind) } else null
                Item(
                    // Rows saved before link cleaning existed (or while it was off) lose their tracking parameters too.
                    id = o.getLong("id"), url = o.getString("url").let { if (prefs.cleanLinks) cleanLink(it) else it },
                    title = o.optString("title").takeIf { it.isNotEmpty() && it != "null" },
                    thumb = o.optString("thumb").takeIf { it.isNotEmpty() && it != "null" },
                    state = if (done || st == State.FAILED) st else State.STOPPED,
                    status = if (done) "Done" else if (st == State.FAILED) failure?.summary ?: "Failed" else "Stopped",
                    progress = if (done) 1f else 0f,
                    savedName = o.optString("name").takeIf { it.isNotEmpty() && it != "null" },
                    savedUri = o.optString("uri").takeIf { it.isNotEmpty() && it != "null" },
                    choice = Choice.decode(o.optString("choice")) ?: prefs.defaultChoice,
                    seen = o.optBoolean("seen"),
                    files = o.optInt("files"),
                    failure = failure,
                    playWhenDone = PlayWhenDone.read(o),
                )
            }
            nextId.updateAndGet { maxOf(it, (_items.value.maxOfOrNull { i -> i.id } ?: 0L) + 1) }
        }
    }
}
