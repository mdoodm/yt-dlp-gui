package io.github.mdoodm.ytdlpgui

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One saved file. [location] is the folder shown to people, e.g. "Download/yt-dlp GUI". */
data class HistoryEntry(
    val id: Long,
    val url: String,
    val title: String?,
    val thumb: String?,
    val finishedAt: Long,
    val size: Long,
    val name: String,
    val uri: String,
    val location: String,
    val choice: String? = null,
)

/** JSON form of the history file. Pure, so it is covered by JVM tests. */
object HistoryCodec {
    fun encode(list: List<HistoryEntry>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title ?: JSONObject.NULL)
                .put("thumb", it.thumb ?: JSONObject.NULL).put("at", it.finishedAt).put("size", it.size)
                .put("name", it.name).put("uri", it.uri).put("location", it.location).put("choice", it.choice ?: JSONObject.NULL))
        }
        return arr.toString()
    }

    /** Skips entries it can't read instead of losing the whole history. */
    fun decode(text: String): List<HistoryEntry> {
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                HistoryEntry(
                    id = o.getLong("id"), url = o.getString("url"), title = o.str("title"), thumb = o.str("thumb"),
                    finishedAt = o.optLong("at"), size = o.optLong("size"), name = o.getString("name"), uri = o.getString("uri"),
                    location = o.str("location") ?: "Download/yt-dlp GUI", choice = o.str("choice"),
                )
            }.getOrNull()
        }
    }

    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotEmpty() }
}

/** An entry taken out of the list, and where it was, so Undo can put it back in the same place. */
data class Removed(val entry: HistoryEntry, val index: Int)

/** Pure list operations behind remove, clear and their undo. Covered by JVM tests. */
object HistoryOps {
    /** The list without [id], and what was taken out (null when [id] isn't there). */
    fun remove(list: List<HistoryEntry>, id: Long): Pair<List<HistoryEntry>, Removed?> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return list to null
        return (list.take(i) + list.drop(i + 1)) to Removed(list[i], i)
    }

    /**
     * Puts [r] back at its old index (clamped to the list), unless an entry with the same id is already there.
     * Capped at [max] so a restore never grows the list past the limit.
     */
    fun restore(list: List<HistoryEntry>, r: Removed, max: Int = History.MAX): List<HistoryEntry> {
        if (list.any { it.id == r.entry.id }) return list
        val i = r.index.coerceIn(0, list.size)
        return (list.take(i) + r.entry + list.drop(i)).take(max)
    }

    /**
     * Undo for Clear: the cleared entries back, followed by anything added since (newer downloads go first,
     * since the list is newest first), without duplicates.
     */
    fun restoreAll(list: List<HistoryEntry>, cleared: List<HistoryEntry>, max: Int = History.MAX): List<HistoryEntry> {
        val ids = list.map { it.id }.toSet()
        return (list + cleared.filter { it.id !in ids }).take(max)
    }
}

/** Finished downloads, newest first, kept in files/history.json across restarts. */
object History {
    const val MAX = 1000
    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    private var file: File? = null
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    fun init(dir: File) {
        file = File(dir, "history.json")
        _entries.value = file?.takeIf { it.exists() }?.let { f -> runCatching { HistoryCodec.decode(f.readText()) }.getOrNull() } ?: emptyList()
    }

    fun add(e: HistoryEntry) { _entries.update { (listOf(e) + it).take(MAX) }; save() }
    /** Takes [id] out of the list (the file stays) and returns what [restore] needs to undo it. */
    fun remove(id: Long): Removed? {
        var removed: Removed? = null
        _entries.update { l -> HistoryOps.remove(l, id).also { removed = it.second }.first }
        save()
        return removed
    }

    /** Points entries at the place their file is now (see [FolderScan.relink]). */
    fun relink(links: Map<Long, FolderFile>) {
        if (links.isEmpty()) return
        _entries.update { l -> l.map { e -> links[e.id]?.let { e.copy(uri = it.uri, location = it.folder.trim().trimEnd('/')) } ?: e } }
        save()
    }

    /** Undo for [remove]. */
    fun restore(r: Removed) { _entries.update { HistoryOps.restore(it, r) }; save() }

    /** Empties the list (files stay) and returns the old list for [restoreAll]. */
    fun clear(): List<HistoryEntry> {
        // In one step, so a download finishing at the same moment is either cleared (and in the Undo list) or kept.
        val old = _entries.getAndUpdate { emptyList() }
        save()
        return old
    }

    /** Undo for [clear]. */
    fun restoreAll(cleared: List<HistoryEntry>) { _entries.update { HistoryOps.restoreAll(it, cleared) }; save() }

    /** True when the same video (see [linkKey]) was downloaded before. */
    fun has(url: String): Boolean { val k = linkKey(url); return _entries.value.any { linkKey(it.url) == k } }

    @Synchronized
    private fun save() {
        val f = file ?: return
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(HistoryCodec.encode(_entries.value))
            tmp.renameTo(f)
        }
    }
}

/** Whether a saved file can be read: [Denied] means it is there but Android refuses it, [Gone] that it was moved or deleted. */
enum class FileState { Ok, Denied, Gone }

fun fileState(ctx: Context, uri: Uri): FileState = try {
    if (ctx.contentResolver.openFileDescriptor(uri, "r")?.use { true } == true) FileState.Ok else FileState.Gone
} catch (_: SecurityException) {
    FileState.Denied   // MediaStore looks the file up first, so a missing one is a FileNotFoundException instead
} catch (_: Exception) {
    FileState.Gone
}

/** True if the saved file can still be read. */
fun fileExists(ctx: Context, uri: Uri) = fileState(ctx, uri) == FileState.Ok

/** Day headers and the metadata line for History rows. Pure (java.time only), so it is covered by JVM tests. */
object HistoryFormat {
    private fun day(at: Long, zone: java.time.ZoneId) = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** "Today", "Yesterday", "14 Dec", or "14 Dec 2025" for another year. */
    fun dayLabel(at: Long, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val d = day(at, zone); val today = day(now, zone)
        return when {
            d == today -> "Today"
            d == today.minusDays(1) -> "Yesterday"
            d.year == today.year -> java.time.format.DateTimeFormatter.ofPattern("d MMM", locale).format(d)
            else -> java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", locale).format(d)
        }
    }

    /** Clock time of the download, "14:02" (or "2:02 PM", as the locale prefers). */
    fun time(at: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), locale: java.util.Locale = java.util.Locale.getDefault()): String =
        java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(locale)
            .format(java.time.Instant.ofEpochMilli(at).atZone(zone))

    /** "412 MB, 720p, 14:02": size (when known), quality (when known) and time. */
    fun meta(e: HistoryEntry, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), locale: java.util.Locale = java.util.Locale.getDefault()): String =
        listOfNotNull(e.size.takeIf { it > 0 }?.let(::fmtSize), Choice.decode(e.choice)?.label, time(e.finishedAt, zone, locale)).joinToString(", ")

    /**
     * "412 MB, Playlist, 14 Dec" for a file found in the download folder: size (when known), its subfolder (when it
     * isn't the top folder) and the day it was last changed.
     */
    fun folderMeta(e: HistoryEntry, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
                   locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val loc = e.location.trim('/')
        val sub = when {
            loc == FolderScan.ROOT -> null
            loc.startsWith(FolderScan.ROOT + "/") -> loc.removePrefix(FolderScan.ROOT + "/")
            else -> ("Downloads" + loc.removePrefix(FolderScan.DOWNLOADS)).replace("/", " \u203a ")
        }
        return listOfNotNull(e.size.takeIf { it > 0 }?.let(::fmtSize), sub, dayLabel(e.finishedAt, now, zone, locale)).joinToString(", ")
    }

    /** Consecutive entries grouped under their day label, keeping the list order (newest first). */
    fun groupByDay(list: List<HistoryEntry>, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
                   locale: java.util.Locale = java.util.Locale.getDefault()): List<Pair<String, List<HistoryEntry>>> {
        val out = mutableListOf<Pair<String, MutableList<HistoryEntry>>>()
        list.forEach { e ->
            val label = dayLabel(e.finishedAt, now, zone, locale)
            if (out.lastOrNull()?.first == label) out.last().second += e else out += label to mutableListOf(e)
        }
        return out
    }
}
