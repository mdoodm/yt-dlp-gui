package io.github.mdoodm.ytdlpgui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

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
)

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
}

/** The queue, the yt-dlp engine and everything that touches them. One instance per process. */
object Downloads {
    private val LINK = Regex("""https?://[^\s<>"']+""")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val metaGate = Semaphore(2)
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    private val _engine = MutableStateFlow("Starting yt-dlp…")
    private val _batchDone = MutableStateFlow(0)
    private lateinit var app: Context
    private var nextId = System.currentTimeMillis()
    @Volatile private var engineReady = false

    lateinit var prefs: Prefs
        private set
    val items: StateFlow<List<Item>> = _items.asStateFlow()
    /** Human-readable engine state ("yt-dlp 2026.x.x", "Updating…", or an error). */
    val engine: StateFlow<String> = _engine.asStateFlow()
    /** Finished downloads in the current batch; reset when the queue goes idle. */
    val batchDone: StateFlow<Int> = _batchDone.asStateFlow()
    private val _hasCookies = MutableStateFlow(false)
    /** An imported cookies.txt is in place and passed to yt-dlp. */
    val hasCookies: StateFlow<Boolean> = _hasCookies.asStateFlow()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = Prefs(app)
        History.init(app.filesDir)
        _hasCookies.value = cookiesFile.exists()
        restore()
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                engineReady = true
                _engine.value = "yt-dlp " + (YoutubeDL.getInstance().version(app) ?: "")
                maybeUpdate()
                pump()
            } catch (e: Exception) {
                _engine.value = "yt-dlp failed to start: ${e.message}"
            }
        }
    }

    fun links(text: String): List<String> = LINK.findAll(text).map { it.value.trimEnd('.', ',', ')') }.distinct().toList()

    fun add(text: String, choice: Choice = prefs.defaultChoice): Int {
        val waiting = _items.value.filter { it.state == State.QUEUED || it.state == State.RUNNING }.map { it.url }.toSet()
        val fresh = links(text).filter { it !in waiting }
        for (url in fresh) {
            val item = Item(id = nextId++, url = url, choice = choice, seen = History.has(url))
            _items.update { it + item }
            scope.launch { fetchMeta(item.id, url) }
        }
        save(); pump()
        return fresh.size
    }

    private suspend fun fetchMeta(id: Long, url: String) {
        if (!engineReady) while (!engineReady) kotlinx.coroutines.delay(500)
        metaGate.withPermit {
            try {
                val req = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addCommands(Args.network(prefs.options(), cookiesFile.takeIf { it.exists() }?.absolutePath))
                }
                val info = YoutubeDL.getInstance().getInfo(req)
                change(id) { it.copy(title = info.title, thumb = info.thumbnail) }
                save()
            } catch (_: Exception) { /* the title is a nicety; the download reports real errors */ }
        }
    }

    private fun change(id: Long, f: (Item) -> Item) = _items.update { l -> l.map { if (it.id == id) f(it) else it } }

    /** Changes what a link downloads, as long as it hasn't started or finished. */
    fun setChoice(id: Long, c: Choice) {
        change(id) { if (it.state == State.RUNNING || it.state == State.DONE) it else it.copy(choice = c) }
        save()
    }

    fun retry(id: Long) { change(id) { it.copy(state = State.QUEUED, progress = 0f, status = "Waiting") }; save(); pump() }
    fun retryAll() {
        _items.update { l -> l.map { if (it.state == State.FAILED || it.state == State.STOPPED) it.copy(state = State.QUEUED, progress = 0f, status = "Waiting") else it } }
        save(); pump()
    }
    fun stop(id: Long) {
        change(id) { if (it.state == State.QUEUED || it.state == State.RUNNING) it.copy(state = State.STOPPED, status = "Stopped") else it }
        runCatching { YoutubeDL.getInstance().destroyProcessById(id.toString()) }
        jobs.remove(id)?.cancel()
        save(); pump()
    }
    fun stopAll() = _items.value.forEach { stop(it.id) }
    fun remove(id: Long) { stop(id); _items.update { l -> l.filter { it.id != id } }; save() }
    fun clearFinished() { _items.update { l -> l.filter { it.state != State.DONE } }; save() }

    private fun onWifi(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    @Synchronized
    private fun pump() {
        if (!engineReady) return
        var running = _items.value.count { it.state == State.RUNNING }
        val queued = _items.value.filter { it.state == State.QUEUED }
        if (queued.isNotEmpty() && prefs.wifiOnly && !onWifi()) {
            queued.forEach { change(it.id) { i -> i.copy(status = "Waiting for Wi‑Fi") } }
            return
        }
        for (item in queued) {
            if (running >= prefs.parallel) break
            running++
            change(item.id) { it.copy(state = State.RUNNING, status = "Starting…", progress = 0f) }
            jobs[item.id] = scope.launch { run(item.id, item.url, item.choice) }
        }
        if (_items.value.any { it.state == State.RUNNING || it.state == State.QUEUED }) {
            ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
        }
    }

    fun resetBatch() { _batchDone.value = 0 }

    private suspend fun run(id: Long, url: String, choice: Choice) {
        val dir = File(app.cacheDir, "dl/$id").apply { deleteRecursively(); mkdirs() }
        try {
            val cookies = cookiesFile.takeIf { it.exists() }?.absolutePath
            val req = YoutubeDLRequest(url).apply { addCommands(Args.build(prefs.options(), choice, dir.absolutePath, cookies)) }
            YoutubeDL.getInstance().execute(req, id.toString()) { pct, eta, line ->
                val status = if (pct >= 0) "%.1f%%  ETA %s".format(pct, fmtEta(eta)) else line.take(60)
                change(id) { if (it.state == State.RUNNING) it.copy(progress = (pct / 100f).coerceIn(0f, 1f), status = status) else it }
            }
            if (_items.value.firstOrNull { it.id == id }?.state != State.RUNNING) return
            change(id) { it.copy(status = "Saving…", progress = 1f) }
            val outs = outputs(dir)
            if (outs.isEmpty()) error("yt-dlp finished but produced no file")
            val item = _items.value.firstOrNull { it.id == id }
            val single = outs.count { it.extension.lowercase() !in SUBS } == 1
            var main: Pair<File, String>? = null
            for (f in outs) {
                // Template folders such as "%(uploader)s/" become folders under Downloads/yt-dlp GUI.
                val sub = f.parentFile!!.relativeTo(dir).path.split('/').filter { it.isNotEmpty() }.joinToString("/") { safeFolder(it) }
                val location = if (sub.isEmpty()) FOLDER else "$FOLDER/$sub"
                val uri = saveToDownloads(f, location)
                if (f.extension.lowercase() in SUBS) continue   // subtitles sit next to the video; history lists the video
                if (main == null || f.length() > main.first.length()) main = f to uri
                History.add(HistoryEntry(id = historyId++, url = url, title = item?.title?.takeIf { single } ?: f.nameWithoutExtension,
                    thumb = item?.thumb?.takeIf { single }, finishedAt = System.currentTimeMillis(), size = f.length(),
                    name = f.name, uri = uri, location = location, choice = choice.encode()))
            }
            change(id) { it.copy(state = State.DONE, status = "Done", savedName = main?.first?.name ?: outs.first().name, savedUri = main?.second, files = outs.size) }
            _batchDone.update { it + 1 }
        } catch (e: Exception) {
            val cur = _items.value.firstOrNull { it.id == id }
            if (cur?.state == State.RUNNING) {
                val msg = (e.message ?: "Download failed").lines().lastOrNull { it.isNotBlank() }?.removePrefix("ERROR: ")?.take(140)
                change(id) { it.copy(state = State.FAILED, status = msg ?: "Download failed") }
            }
        } finally {
            dir.deleteRecursively()
            jobs.remove(id)
            save(); pump()
        }
    }

    /** Finished files yt-dlp left in [dir]: media plus any separate subtitles, without temp files or leftover thumbnails. */
    private fun outputs(dir: File) = dir.walkTopDown().filter { it.isFile && it.extension.lowercase() !in SKIP }.sortedBy { it.path }.toList()

    private const val FOLDER = "Download/yt-dlp GUI"
    private var historyId = System.currentTimeMillis()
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

    fun updateNow() = scope.launch { doUpdate() }

    private fun maybeUpdate() {
        if (prefs.autoUpdate && System.currentTimeMillis() - prefs.lastUpdate >= prefs.updateEveryMs) doUpdate()
    }

    private fun doUpdate() {
        _engine.value = "Updating yt-dlp…"
        try {
            YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
            prefs.lastUpdate = System.currentTimeMillis()
        } catch (e: Exception) {
            _engine.value = "Could not update yt-dlp: ${e.message?.take(80)}"
            return
        }
        _engine.value = "yt-dlp " + (YoutubeDL.getInstance().version(app) ?: "")
    }

    // ---- persistence: waiting and interrupted links come back as stopped rows ----

    private fun save() {
        val arr = JSONArray()
        _items.value.forEach {
            arr.put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("thumb", it.thumb)
                .put("state", it.state.name).put("name", it.savedName).put("uri", it.savedUri)
                .put("choice", it.choice.encode()).put("seen", it.seen).put("files", it.files))
        }
        runCatching { File(app.filesDir, "queue.json").writeText(arr.toString()) }
    }

    private fun restore() {
        val f = File(app.filesDir, "queue.json")
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            _items.value = (0 until arr.length()).map { arr.getJSONObject(it) }.map { o ->
                val st = State.valueOf(o.getString("state"))
                val done = st == State.DONE
                Item(
                    id = o.getLong("id"), url = o.getString("url"),
                    title = o.optString("title").takeIf { it.isNotEmpty() && it != "null" },
                    thumb = o.optString("thumb").takeIf { it.isNotEmpty() && it != "null" },
                    state = if (done || st == State.FAILED) st else State.STOPPED,
                    status = if (done) "Done" else if (st == State.FAILED) "Failed" else "Stopped",
                    progress = if (done) 1f else 0f,
                    savedName = o.optString("name").takeIf { it.isNotEmpty() && it != "null" },
                    savedUri = o.optString("uri").takeIf { it.isNotEmpty() && it != "null" },
                    choice = Choice.decode(o.optString("choice")) ?: prefs.defaultChoice,
                    seen = o.optBoolean("seen"),
                    files = o.optInt("files"),
                )
            }
            nextId = maxOf(nextId, (_items.value.maxOfOrNull { it.id } ?: 0L) + 1)
        }
    }
}
