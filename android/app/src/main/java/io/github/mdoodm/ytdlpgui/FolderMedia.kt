package io.github.mdoodm.ytdlpgui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** A file MediaStore lists in Downloads. [mediaId] is its MediaStore id; [folder] its relative path. */
data class FolderFile(val mediaId: Long, val name: String, val folder: String, val size: Long, val modified: Long, val uri: String)

/** Pure part of [FolderMedia], covered by JVM tests. */
object FolderScan {
    /** Where this app saves, and the only folder (with its subfolders) whose files are listed. */
    const val ROOT = "Download/yt-dlp GUI"
    /** What the scan covers: all of Downloads, but files outside [ROOT] only serve to find moved ones ([relink]). */
    const val DOWNLOADS = "Download"

    /** True for [ROOT] and its subfolders. MediaStore keeps the folder's case, which shared storage ignores. */
    fun inRoot(folder: String) = (folder.trim().trim('/') + "/").startsWith("$ROOT/", ignoreCase = true)

    /** What the media permissions add up to. [selected] is Android 14's "limited access" to picked videos. */
    fun access(audio: Boolean, video: Boolean, selected: Boolean): MediaAccess = when {
        audio && video -> MediaAccess.Full
        selected && !video -> MediaAccess.Limited
        else -> MediaAccess.None
    }

    /**
     * Where the files of history entries may be now, by history id, for entries whose file the scan didn't list: a
     * file manager moved it within Downloads, or Android indexed it again under a new id. A file with the same name in
     * the same folder counts, or else the only one with the same name and size. Files that another entry already points
     * at are never taken. The caller checks that the old URI is really gone.
     */
    fun relink(files: List<FolderFile>, history: List<HistoryEntry>, gone: Set<Long> = emptySet()): Map<Long, FolderFile> {
        val listed = files.map { it.mediaId }.toSet()
        val known = history.mapNotNull { mediaId(it.uri) }.toSet()
        val free = files.filter { it.mediaId !in known && it.mediaId !in gone }.distinctBy { it.mediaId }.groupBy { it.name }
        val taken = HashSet<Long>()
        val out = LinkedHashMap<Long, FolderFile>()
        for (e in history) {
            if (mediaId(e.uri) in listed) continue
            val same = free[e.name].orEmpty().filter { it.mediaId !in taken }
            val hit = same.firstOrNull { it.folder.trim('/') == e.location.trim('/') }
                ?: same.filter { e.size > 0 && it.size == e.size }.singleOrNull() ?: continue
            taken += hit.mediaId
            out[e.id] = hit
        }
        return out
    }

    /** Entries for files in the folder are the only ones with negative ids (history ids are clock times). */
    fun isFolderEntry(e: HistoryEntry) = e.id < 0

    /** The MediaStore id at the end of a content URI, or null. */
    fun mediaId(uri: String): Long? = uri.substringAfterLast('/').toLongOrNull()

    /**
     * Audio and video files in [ROOT] that History doesn't already list, newest first, as entries the player and History rows can use.
     * A file and its history entry share the MediaStore id at the end of the URI, whichever collection the URI names.
     * Files whose id is in [gone] (deleted by this app) are left out, in case a scan still sees them.
     */
    fun entries(files: List<FolderFile>, history: List<HistoryEntry>, gone: Set<Long> = emptySet()): List<HistoryEntry> {
        val known = history.mapNotNull { mediaId(it.uri) }.toSet()
        return files.asSequence()
            .filter { inRoot(it.folder) && it.mediaId > 0 && it.mediaId !in known && it.mediaId !in gone && MediaKind.isMedia(it.name) }
            .distinctBy { it.mediaId }
            .sortedWith(compareByDescending<FolderFile> { it.modified }.thenBy { it.name.lowercase() })
            .map {
                HistoryEntry(id = -it.mediaId, url = "", title = null, thumb = null, finishedAt = it.modified, size = it.size,
                    name = it.name, uri = it.uri, location = it.folder.trim().trimEnd('/'))
            }.toList()
    }

    /** [list] without the file at [uri], matched by URI or by MediaStore id (the same file in another collection). */
    fun without(list: List<HistoryEntry>, uri: String): List<HistoryEntry> {
        val id = mediaId(uri)
        return list.filterNot { it.uri == uri || (id != null && mediaId(it.uri) == id) }
    }
}

/** How much of other apps' audio and video this app may see. */
enum class MediaAccess { Full, Limited, None }

/**
 * Audio and video in Downloads › yt-dlp GUI (and its subfolders) that aren't in History: files whose history entry was
 * removed, and files other apps put there. Without the media read permission MediaStore only shows this app's own files.
 */
object FolderMedia {
    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    /** Everything the player can queue: History first (newest first), then the other files in the folder. */
    fun all(): List<HistoryEntry> = History.entries.value + _entries.value

    fun find(id: Long?): HistoryEntry? = id?.let { i -> History.entries.value.firstOrNull { it.id == i } ?: _entries.value.firstOrNull { it.id == i } }

    /** The permissions that let MediaStore show audio and video other apps saved. */
    val permissions: Array<String> = if (Build.VERSION.SDK_INT >= 34)
        arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    else if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun access(ctx: Context): MediaAccess {
        fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT < 33) return has(Manifest.permission.READ_EXTERNAL_STORAGE).let { FolderScan.access(it, it, false) }
        return FolderScan.access(has(Manifest.permission.READ_MEDIA_AUDIO), has(Manifest.permission.READ_MEDIA_VIDEO),
            Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    }

    /**
     * [e] as it can be played now, with the state of its file. When the file isn't where it was, the folder is scanned
     * again and the entry followed to its new place. Blocking.
     */
    fun locate(ctx: Context, e: HistoryEntry): Pair<HistoryEntry, FileState> {
        val state = fileState(ctx, Uri.parse(e.uri))
        if (state != FileState.Gone) return e to state
        refreshNow(ctx)
        val moved = find(e.id)?.takeIf { it.uri != e.uri }
            ?: _entries.value.firstOrNull { FolderScan.isFolderEntry(e) && it.id != e.id && it.name == e.name && it.location == e.location }
            ?: return e to state
        return moved to fileState(ctx, Uri.parse(moved.uri))
    }

    /** Bumped by every refresh and delete; a scan publishes only if nothing newer started meanwhile. */
    private val generation = AtomicLong()
    private val scanning = Mutex()
    /** MediaStore ids of files this app deleted (ids never repeat), kept out even if a scan still lists them. */
    private val gone = HashSet<Long>()

    /** Rescans the folder. Latest wins: a scan that a newer refresh or a delete overtook throws its result away. */
    suspend fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        val gen = generation.incrementAndGet()
        scanning.withLock {
            if (gen != generation.get()) return  // a newer refresh is queued behind this one
            withContext(Dispatchers.IO) { scanAndPublish(app, gen) }
        }
    }

    /** Blocking scan, for the playback service when it starts with nothing loaded (e.g. a headset Play after a restart). */
    fun refreshNow(ctx: Context) {
        val gen = generation.incrementAndGet()
        scanAndPublish(ctx.applicationContext, gen)
    }

    /** The file at [uri] was deleted: take it off the list now, and stop scans already running from putting it back. */
    fun drop(uri: String) = synchronized(this) {
        generation.incrementAndGet()
        FolderScan.mediaId(uri)?.let { gone += it }
        _entries.value = FolderScan.without(_entries.value, uri)
    }

    private fun scanAndPublish(ctx: Context, gen: Long) {
        val files = scan(ctx)
        val history = History.entries.value
        val deleted = synchronized(this) { gone.toSet() }
        val uris = history.associate { it.id to it.uri }
        val links = FolderScan.relink(files, history, deleted).filterKeys { fileState(ctx, Uri.parse(uris.getValue(it))) == FileState.Gone }
        publish(gen, files, links)
    }

    private fun publish(gen: Long, files: List<FolderFile>, links: Map<Long, FolderFile>) = synchronized(this) {
        if (gen != generation.get()) return@synchronized
        if (links.isNotEmpty()) {
            val old = History.entries.value.associate { it.id to it.uri }
            History.relink(links)
            Downloads.relink(links.mapNotNull { (id, f) -> old[id]?.let { it to f.uri } }.toMap())
        }
        _entries.value = FolderScan.entries(files, History.entries.value, gone)
    }

    /**
     * Downloads holds this app's own files of any type; the Audio and Video collections add other apps' files when
     * the permission is granted. Rows are the same table, so the same id can come back more than once.
     */
    private fun scan(ctx: Context): List<FolderFile> {
        val out = ArrayList<FolderFile>()
        listOf(MediaStore.Downloads.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            .forEach { col -> runCatching { query(ctx, col, out) } }
        return out
    }

    private fun query(ctx: Context, col: Uri, out: MutableList<FolderFile>) {
        val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val where = "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?) AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        ctx.contentResolver.query(col, proj, where, arrayOf("${FolderScan.DOWNLOADS}/", "${FolderScan.DOWNLOADS}/%"), null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                out += FolderFile(id, name, c.getString(2) ?: FolderScan.ROOT, c.getLong(3), c.getLong(4) * 1000,
                    ContentUris.withAppendedId(col, id).toString())
            }
        }
    }
}
