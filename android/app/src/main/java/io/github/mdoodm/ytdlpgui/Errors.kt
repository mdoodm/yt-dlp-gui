package io.github.mdoodm.ytdlpgui

/** What kind of problem a yt-dlp error is. Stable names: they are stored in queue.json. */
enum class ErrorKind { SignIn, Private, Unavailable, GeoBlocked, Format, Forbidden, RateLimited, Network, UnsupportedUrl, NoSpace, Extractor, Engine, Other }

/** The one thing the person can do about an error. The screen decides how each is offered. */
enum class ErrorAction {
    /** Nothing in the app fixes it (for example the site isn't supported). Offer Remove. */
    None,
    /** Try the same download again. */
    Retry,
    /** Open Settings › Cookies to import a cookies.txt. */
    ImportCookies,
    /** Update yt-dlp (Downloads.updateNow), then retry. */
    UpdateYtDlp,
    /** Check the phone's connection, then retry. */
    CheckConnection,
    /** Pick a lower quality for this link (Downloads.setChoice), then retry. */
    ChooseLowerQuality,
    /** Free some storage, then retry. */
    FreeSpace,
    /** Start yt-dlp again (Downloads.restartEngine). */
    RestartYtDlp,
}

/**
 * A yt-dlp error in plain words. [title] is one short sentence for the row, [detail] an optional
 * second line, [action] the suggested fix, and [raw] the original text for a "Details" view.
 */
data class Explained(
    val title: String,
    val detail: String? = null,
    val action: ErrorAction = ErrorAction.Retry,
    val raw: String = "",
    val kind: ErrorKind = ErrorKind.Other,
) {
    /** Title and detail on one line, for places with room for a single string. */
    val summary: String get() = if (detail == null) title else "$title $detail"
}

private const val RAW_LIMIT = 4000

/** Longest raw text kept: yt-dlp can print a lot, and the error is at the end. */
internal fun trimRaw(raw: String): String = raw.trim().let { if (it.length > RAW_LIMIT) "…" + it.takeLast(RAW_LIMIT) else it }

/** The lines that carry the error: yt-dlp's `ERROR:` lines, or the last non-blank line when there are none. */
private fun errorLines(raw: String): List<String> {
    val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val errors = lines.filter { it.contains("ERROR:") }
    return errors.ifEmpty { listOfNotNull(lines.lastOrNull()) }
}

private val PREFIX = Regex("""^(?:ERROR:\s*)?(?:\[[^\]]+]\s*(?:[\w-]{1,64}:\s+)?)?""")

/** The error line without `ERROR:`, the `[extractor] id:` prefix and anything after the first sentence. */
internal fun firstSentence(raw: String): String {
    val line = errorLines(raw).lastOrNull()?.replace(PREFIX, "")?.trim().orEmpty()
    if (line.isEmpty()) return ""
    val cut = Regex("""[.!?](\s|$)""").find(line)?.let { line.substring(0, it.range.first + 1) } ?: line
    return if (cut.length > 140) cut.take(139).trimEnd() + "…" else cut
}

private class Rule(val kind: ErrorKind, val action: ErrorAction, val title: String, val detail: String?, val patterns: List<Regex>)

private fun rule(kind: ErrorKind, action: ErrorAction, title: String, detail: String?, vararg p: String) =
    Rule(kind, action, title, detail, p.map { Regex(it, RegexOption.IGNORE_CASE) })

// Order matters: the first match wins, so specific messages come before the general ones they contain
// ("Private video. Sign in if…", "Video unavailable. … not available in your country", "Unable to download webpage: HTTP Error 429").
private val RULES = listOf(
    rule(ErrorKind.NoSpace, ErrorAction.FreeSpace, "Your phone is out of storage space.", "Free some space, then try again.",
        """No space left on device""", """Errno 28\b""", """ENOSPC""", """Disk quota exceeded"""),
    rule(ErrorKind.RateLimited, ErrorAction.Retry, "The site is limiting downloads right now.", "Wait a while, then try again. Importing cookies can also help.",
        """HTTP Error 429""", """Too Many Requests""", """rate-limited""", """try again later"""),
    rule(ErrorKind.GeoBlocked, ErrorAction.None, "This video isn't available in your country.", "A proxy in Settings › Advanced may help.",
        """not (?:made this video )?available in your country""", """geo[ -]?restrict""", """not available from your location""",
        """blocked it in your country""", """in your country on copyright grounds"""),
    rule(ErrorKind.Private, ErrorAction.ImportCookies, "This video is private.", "If your account can see it, import cookies and try again.",
        """Private video""", """This video is private"""),
    rule(ErrorKind.SignIn, ErrorAction.ImportCookies, "The site wants you signed in for this video.", "Import cookies from a browser where you're signed in, then try again.",
        """Sign in to confirm""", """confirm your age""", """age[- ]restricted""", """inappropriate for some users""",
        """members[- ]only""", """Join this channel""", """available to this channel's members""", """login required""",
        """requires? (?:a )?log ?in""", """log in to""", """--cookies"""),
    rule(ErrorKind.Format, ErrorAction.ChooseLowerQuality, "This quality isn't available for this video.", "Choose a lower quality, then try again.",
        """Requested format is not available""", """requested format not available"""),
    rule(ErrorKind.Forbidden, ErrorAction.UpdateYtDlp, "The site refused the download.", "Update yt-dlp, then try again.",
        """HTTP Error 403""", """403: Forbidden"""),
    rule(ErrorKind.Unavailable, ErrorAction.None, "This video is no longer available.", "It may have been removed or made private.",
        """Video unavailable""", """has been removed""", """no longer available""", """account associated with this video has been terminated""",
        """This video does not exist""", """HTTP Error 404""", """404: Not Found""", """content isn't available"""),
    rule(ErrorKind.UnsupportedUrl, ErrorAction.None, "yt-dlp doesn't support this site.", null,
        """Unsupported URL""", """is not a valid URL""", """no suitable InfoExtractor"""),
    rule(ErrorKind.Network, ErrorAction.CheckConnection, "Couldn't reach the site.", "Check your connection, then try again.",
        """Unable to download webpage""", """Failed to resolve""", """Name or service not known""", """No address associated with hostname""",
        """Temporary failure in name resolution""", """getaddrinfo failed""", """Network is unreachable""", """timed out""",
        """Connection (?:reset|refused|aborted)""", """Remote end closed connection""", """Unable to connect to proxy""",
        """SSL: """, """CERTIFICATE_VERIFY_FAILED""", """IncompleteRead""", """urlopen error""", """TransportError"""),
    rule(ErrorKind.Extractor, ErrorAction.UpdateYtDlp, "yt-dlp couldn't read this page.", "The site may have changed. Update yt-dlp, then try again.",
        """Unable to extract""", """please report this issue""", """Signature extraction failed""", """nsig extraction failed""",
        """No video formats found""", """ExtractorError""", """yt-dlp -U""", """KeyError\(""", """Failed to parse JSON"""),
)

/**
 * Turns yt-dlp's error output into plain words and a suggested fix. Pure and Android-free.
 * Only the `ERROR:` lines are looked at when there are any, so warnings printed earlier don't
 * decide the answer. Never suggests desktop-only flags such as --cookies-from-browser.
 */
fun explain(rawError: String): Explained {
    val raw = trimRaw(rawError)
    val focus = errorLines(raw).joinToString("\n")
    val hit = RULES.firstOrNull { r -> r.patterns.any { it.containsMatchIn(focus) } }
    if (hit != null) return Explained(hit.title, hit.detail, hit.action, raw, hit.kind)
    val first = firstSentence(raw)
    return Explained(first.ifEmpty { "The download failed." }, null, ErrorAction.Retry, raw, ErrorKind.Other)
}

/** Explains a failure of yt-dlp itself to start, which blocks every download until it is restarted. */
fun explainEngine(rawError: String): Explained {
    val inner = explain(rawError)
    if (inner.kind == ErrorKind.NoSpace) return inner.copy(title = "yt-dlp couldn't start: your phone is out of storage space.", kind = ErrorKind.Engine)
    // The download rules don't fit here (an "unable to extract" while unpacking isn't a site problem), so show yt-dlp's own words.
    return Explained("yt-dlp couldn't start.", firstSentence(inner.raw).ifEmpty { null }, ErrorAction.RestartYtDlp, inner.raw, ErrorKind.Engine)
}

/** Rebuilds a stored explanation from its raw text and kind (see [Item.failure]). */
fun explainStored(raw: String, kind: ErrorKind?): Explained = if (kind == ErrorKind.Engine) explainEngine(raw) else explain(raw)
