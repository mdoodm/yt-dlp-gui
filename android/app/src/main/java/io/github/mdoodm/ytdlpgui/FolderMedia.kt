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

/** A file MediaStore lists in the download folder. [mediaId] is its MediaStore id; [folder] its relative path. */
data class FolderFile(val mediaId: Long, val name: String, val folder: String, val size: Long, val modified: Long, val uri: String)

/** Pure part of [FolderMedia], covered by JVM tests. */
object FolderScan {
    const val ROOT = "Download/yt-dlp GUI"

    /** Entries for files in the folder are the only ones with negative ids (history ids are clock times). */
    fun isFolderEntry(e: HistoryEntry) = e.id < 0

    /** The MediaStore id at the end of a content URI, or null. */
    fun mediaId(uri: String): Long? = uri.substringAfterLast('/').toLongOrNull()

    /**
     * Playable files that History doesn't already list, newest first, as entries the player and History rows can use.
     * A file and its history entry share the MediaStore id at the end of the URI, whichever collection the URI names.
     * Files whose id is in [gone] (deleted by this app) are left out, in case a scan still sees them.
     */
    fun entries(files: List<FolderFile>, history: List<HistoryEntry>, gone: Set<Long> = emptySet()): List<HistoryEntry> {
        val known = history.mapNotNull { mediaId(it.uri) }.toSet()
        return files.asSequence()
            .filter { it.mediaId > 0 && it.mediaId !in known && it.mediaId !in gone && MediaKind.playable(it.name) }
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
    val permissions: Array<String> = if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun canSeeOthers(ctx: Context) = permissions.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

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
            val files = withContext(Dispatchers.IO) { scan(app) }
            publish(gen, files)
        }
    }

    /** Blocking scan, for the playback service when it starts with nothing loaded (e.g. a headset Play after a restart). */
    fun refreshNow(ctx: Context) {
        val gen = generation.incrementAndGet()
        publish(gen, scan(ctx.applicationContext))
    }

    /** The file at [uri] was deleted: take it off the list now, and stop scans already running from putting it back. */
    fun drop(uri: String) = synchronized(this) {
        generation.incrementAndGet()
        FolderScan.mediaId(uri)?.let { gone += it }
        _entries.value = FolderScan.without(_entries.value, uri)
    }

    private fun publish(gen: Long, files: List<FolderFile>) = synchronized(this) {
        if (gen == generation.get()) _entries.value = FolderScan.entries(files, History.entries.value, gone)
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
        ctx.contentResolver.query(col, proj, where, arrayOf("${FolderScan.ROOT}/", "${FolderScan.ROOT}/%"), null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                out += FolderFile(id, name, c.getString(2) ?: FolderScan.ROOT, c.getLong(3), c.getLong(4) * 1000,
                    ContentUris.withAppendedId(col, id).toString())
            }
        }
    }
}
