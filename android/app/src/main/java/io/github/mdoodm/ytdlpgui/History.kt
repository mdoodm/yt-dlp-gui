package io.github.mdoodm.ytdlpgui

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    fun remove(id: Long) { _entries.update { l -> l.filter { it.id != id } }; save() }
    fun clear() { _entries.value = emptyList(); save() }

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

/** True if the saved file can still be read (it may have been moved or deleted in a file manager). */
fun fileExists(ctx: Context, uri: Uri) = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
