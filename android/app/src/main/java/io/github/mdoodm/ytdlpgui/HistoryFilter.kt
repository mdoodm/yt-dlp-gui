package io.github.mdoodm.ytdlpgui

/** The filter chips above History. */
enum class KindFilter(val label: String) { All("All"), Audio("Audio"), Video("Video") }

/** Search and filter for History and the folder list. Pure, so it is covered by JVM tests. */
object HistoryFilter {
    /** True when [query] or [kind] narrows the list. */
    fun active(query: String, kind: KindFilter) = query.isNotBlank() || kind != KindFilter.All

    /**
     * The entries whose title or file name contains [query] (ignoring case and surrounding spaces) and whose file is
     * of [kind]. Keeps the list order.
     */
    fun apply(entries: List<HistoryEntry>, query: String, kind: KindFilter): List<HistoryEntry> {
        val q = query.trim()
        if (q.isEmpty() && kind == KindFilter.All) return entries
        return entries.filter { e ->
            val kindOk = when (kind) {
                KindFilter.All -> true
                KindFilter.Audio -> MediaKind.isAudio(e.name)
                KindFilter.Video -> MediaKind.isVideo(e.name)
            }
            kindOk && (q.isEmpty() || e.title?.contains(q, ignoreCase = true) == true || e.name.contains(q, ignoreCase = true))
        }
    }
}
