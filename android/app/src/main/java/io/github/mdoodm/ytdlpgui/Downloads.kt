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
)

enum class Preset(val label: String) {
    BEST("Best video"), P1080("1080p"), P720("720p"), MP3("MP3 audio"), M4A("M4A audio");

    fun args(): List<String> = when (this) {
        BEST -> listOf("-S", "vcodec:h264,res,acodec:m4a", "--merge-output-format", "mp4")
        P1080 -> listOf("-S", "res:1080,vcodec:h264,acodec:m4a", "--merge-output-format", "mp4")
        P720 -> listOf("-S", "res:720,vcodec:h264,acodec:m4a", "--merge-output-format", "mp4")
        MP3 -> listOf("-x", "--audio-format", "mp3", "--audio-quality", "0")
        M4A -> listOf("-x", "--audio-format", "m4a")
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var preset: Preset
        get() = runCatching { Preset.valueOf(sp.getString("preset", null)!!) }.getOrDefault(Preset.BEST)
        set(v) = sp.edit().putString("preset", v.name).apply()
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

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = Prefs(app)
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

    fun add(text: String): Int {
        val waiting = _items.value.filter { it.state == State.QUEUED || it.state == State.RUNNING }.map { it.url }.toSet()
        val fresh = links(text).filter { it !in waiting }
        for (url in fresh) {
            val item = Item(id = nextId++, url = url)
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
                val info = YoutubeDL.getInstance().getInfo(YoutubeDLRequest(url).apply { addOption("--no-playlist") })
                change(id) { it.copy(title = info.title, thumb = info.thumbnail) }
                save()
            } catch (_: Exception) { /* the title is a nicety; the download reports real errors */ }
        }
    }

    private fun change(id: Long, f: (Item) -> Item) = _items.update { l -> l.map { if (it.id == id) f(it) else it } }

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
            jobs[item.id] = scope.launch { run(item.id, item.url) }
        }
        if (_items.value.any { it.state == State.RUNNING || it.state == State.QUEUED }) {
            ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
        }
    }

    fun resetBatch() { _batchDone.value = 0 }

    private suspend fun run(id: Long, url: String) {
        val dir = File(app.cacheDir, "dl/$id").apply { deleteRecursively(); mkdirs() }
        try {
            val req = YoutubeDLRequest(url).apply {
                addOption("-o", File(dir, "%(title).150B [%(id)s].%(ext)s").absolutePath)
                addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--embed-metadata")
                addOption("--newline")
                val a = prefs.preset.args()
                var i = 0
                while (i < a.size) {
                    if (i + 1 < a.size && !a[i + 1].startsWith("-")) { addOption(a[i], a[i + 1]); i += 2 } else { addOption(a[i]); i++ }
                }
            }
            YoutubeDL.getInstance().execute(req, id.toString()) { pct, eta, line ->
                val status = if (pct >= 0) "%.1f%%  ETA %s".format(pct, fmtEta(eta)) else line.take(60)
                change(id) { if (it.state == State.RUNNING) it.copy(progress = (pct / 100f).coerceIn(0f, 1f), status = status) else it }
            }
            if (_items.value.firstOrNull { it.id == id }?.state != State.RUNNING) return
            change(id) { it.copy(status = "Saving…", progress = 1f) }
            val out = dir.walkTopDown().filter { it.isFile && it.extension.lowercase() !in SKIP }.maxByOrNull { it.length() }
                ?: error("yt-dlp finished but produced no file")
            val uri = saveToDownloads(out)
            change(id) { it.copy(state = State.DONE, status = "Done", savedName = out.name, savedUri = uri) }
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

    private val SKIP = setOf("part", "ytdl", "jpg", "jpeg", "webp", "png", "json", "temp")

    private fun fmtEta(s: Long) = if (s < 0) "--:--" else "%02d:%02d".format(s / 60, s % 60)

    /** Copies the file into Downloads/yt-dlp GUI through MediaStore (no storage permission needed). */
    private fun saveToDownloads(src: File): String {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(src.extension.lowercase()) ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, src.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/yt-dlp GUI")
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
                .put("state", it.state.name).put("name", it.savedName).put("uri", it.savedUri))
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
                )
            }
            nextId = maxOf(nextId, (_items.value.maxOfOrNull { it.id } ?: 0L) + 1)
        }
    }
}
