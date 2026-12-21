package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** explain() against real yt-dlp error output (as youtubedl-android passes it on: all of stderr). */
class ErrorsTest {
    private fun check(raw: String, kind: ErrorKind, action: ErrorAction): Explained {
        val e = explain(raw)
        assertEquals(raw, kind, e.kind)
        assertEquals(raw, action, e.action)
        assertEquals(raw.trim(), e.raw)
        // The phone has no browser to read cookies from: never pass on yt-dlp's desktop advice.
        assertFalse(e.summary.contains("cookies-from-browser"))
        assertFalse(e.summary.contains("--"))
        return e
    }

    @Test fun botCheck() {
        val e = check("ERROR: [youtube] dQw4w9WgXcQ: Sign in to confirm you’re not a bot. Use --cookies-from-browser or --cookies for the " +
            "authentication. See  https://github.com/yt-dlp/yt-dlp/wiki/FAQ#how-do-i-pass-cookies-to-yt-dlp  for how to manually pass cookies. " +
            "Also see  https://github.com/yt-dlp/yt-dlp/wiki/Extractors#exporting-youtube-cookies  for tips on effectively exporting YouTube cookies",
            ErrorKind.SignIn, ErrorAction.ImportCookies)
        assertEquals("The site wants you signed in for this video.", e.title)
    }

    @Test fun ageCheck() {
        check("ERROR: [youtube] 07FYdnEawAQ: Sign in to confirm your age. This video may be inappropriate for some users. " +
            "Use --cookies-from-browser or --cookies for the authentication.", ErrorKind.SignIn, ErrorAction.ImportCookies)
        check("ERROR: [youtube] abc: This video is age-restricted and only available on YouTube.", ErrorKind.SignIn, ErrorAction.ImportCookies)
    }

    @Test fun membersOnly() {
        check("ERROR: [youtube] Tq92D6wQ1mg: Join this channel to get access to members-only content like this video, and other exclusive perks.",
            ErrorKind.SignIn, ErrorAction.ImportCookies)
        check("ERROR: [youtube] Tq92D6wQ1mg: This video is available to this channel's members on level: Tier 1 (or any higher level). " +
            "Join this channel to get access to members-only content and other exclusive perks.", ErrorKind.SignIn, ErrorAction.ImportCookies)
    }

    @Test fun loginRequiredElsewhere() {
        check("ERROR: [Instagram] C1a2b3: Requested content is not available, rate-limit reached or login required. Use --cookies, " +
            "--cookies-from-browser, --username and --password, --netrc-cmd, or --netrc (instagram) to provide account credentials",
            ErrorKind.SignIn, ErrorAction.ImportCookies)
    }

    @Test fun privateVideo() {
        val e = check("ERROR: [youtube] 5bL5Lm8wP1E: Private video. Sign in if you've been granted access to this video. " +
            "Use --cookies-from-browser or --cookies for the authentication.", ErrorKind.Private, ErrorAction.ImportCookies)
        assertEquals("This video is private.", e.title)
    }

    @Test fun unavailableOrRemoved() {
        check("ERROR: [youtube] aaaaaaaaaaa: Video unavailable", ErrorKind.Unavailable, ErrorAction.None)
        check("ERROR: [youtube] bbbbbbbbbbb: Video unavailable. This video has been removed by the uploader", ErrorKind.Unavailable, ErrorAction.None)
        check("ERROR: [youtube] ccccccccccc: Video unavailable. This video is no longer available because the YouTube account " +
            "associated with this video has been terminated.", ErrorKind.Unavailable, ErrorAction.None)
        check("ERROR: [vimeo] 12345: Unable to download webpage: HTTP Error 404: Not Found (caused by <HTTPError 404: Not Found>)",
            ErrorKind.Unavailable, ErrorAction.None)
    }

    @Test fun geoBlocked() {
        check("ERROR: [youtube] ddddddddddd: Video unavailable. The uploader has not made this video available in your country",
            ErrorKind.GeoBlocked, ErrorAction.None)
        check("ERROR: [BBC] p0abc: This video is not available from your location due to geo restriction. " +
            "You might want to use a VPN or a proxy server (with --proxy) to workaround.", ErrorKind.GeoBlocked, ErrorAction.None)
    }

    @Test fun formatNotAvailable() {
        val e = check("ERROR: [youtube] dQw4w9WgXcQ: Requested format is not available. Use --list-formats for a list of available formats",
            ErrorKind.Format, ErrorAction.ChooseLowerQuality)
        assertEquals("This quality isn't available for this video.", e.title)
    }

    @Test fun forbidden() {
        check("ERROR: unable to download video data: HTTP Error 403: Forbidden", ErrorKind.Forbidden, ErrorAction.UpdateYtDlp)
        check("[download] Got error: HTTP Error 403: Forbidden\nERROR: fragment 1 not found, unable to continue\n" +
            "ERROR: unable to download video data: HTTP Error 403: Forbidden", ErrorKind.Forbidden, ErrorAction.UpdateYtDlp)
    }

    @Test fun rateLimited() {
        check("ERROR: [youtube] dQw4w9WgXcQ: Unable to download API page: HTTP Error 429: Too Many Requests " +
            "(caused by <HTTPError 429: Too Many Requests>)", ErrorKind.RateLimited, ErrorAction.Retry)
        check("ERROR: [youtube] dQw4w9WgXcQ: This content isn't available, try again later. " +
            "The current session has been rate-limited by YouTube for up to an hour.", ErrorKind.RateLimited, ErrorAction.Retry)
    }

    @Test fun network() {
        check("ERROR: [youtube] dQw4w9WgXcQ: Unable to download webpage: <urlopen error [Errno 7] No address associated with hostname> " +
            "(caused by TransportError('<urlopen error [Errno 7] No address associated with hostname>'))", ErrorKind.Network, ErrorAction.CheckConnection)
        check("ERROR: [generic] Unable to download webpage: Failed to resolve 'example.com' ([Errno 7] No address associated with hostname) " +
            "(caused by TransportError(...))", ErrorKind.Network, ErrorAction.CheckConnection)
        check("ERROR: [download] Got error: The read operation timed out", ErrorKind.Network, ErrorAction.CheckConnection)
        check("ERROR: [youtube] x: Unable to download webpage: [Errno 101] Network is unreachable", ErrorKind.Network, ErrorAction.CheckConnection)
        check("ERROR: unable to download video data: ('Connection aborted.', ConnectionResetError(104, 'Connection reset by peer'))",
            ErrorKind.Network, ErrorAction.CheckConnection)
    }

    @Test fun unsupportedUrl() {
        val e = check("ERROR: Unsupported URL: https://example.com/page", ErrorKind.UnsupportedUrl, ErrorAction.None)
        assertNull(e.detail)
    }

    @Test fun noSpace() {
        check("ERROR: unable to write data: [Errno 28] No space left on device", ErrorKind.NoSpace, ErrorAction.FreeSpace)
        check("write failed: ENOSPC (No space left on device)", ErrorKind.NoSpace, ErrorAction.FreeSpace)
    }

    @Test fun extractorNeedsUpdate() {
        check("ERROR: [youtube] dQw4w9WgXcQ: Unable to extract uploader id; please report this issue on  " +
            "https://github.com/yt-dlp/yt-dlp/issues?q= , filling out the appropriate issue template. " +
            "Confirm you are on the latest version using  yt-dlp -U", ErrorKind.Extractor, ErrorAction.UpdateYtDlp)
        check("ERROR: [youtube] dQw4w9WgXcQ: No video formats found!; please report this issue on  https://github.com/yt-dlp/yt-dlp/issues?q= ",
            ErrorKind.Extractor, ErrorAction.UpdateYtDlp)
    }

    @Test fun warningsDontDecide() {
        // An earlier extractor warning must not hide the real (format) error.
        check("WARNING: [youtube] nsig extraction failed: Some formats may be missing; please report this issue on https://github.com/yt-dlp/yt-dlp/issues\n" +
            "ERROR: [youtube] dQw4w9WgXcQ: Requested format is not available. Use --list-formats for a list of available formats",
            ErrorKind.Format, ErrorAction.ChooseLowerQuality)
    }

    @Test fun genericFallback() {
        val e = check("[ffmpeg] Merging formats\nERROR: Postprocessing: Conversion failed! Something odd happened.",
            ErrorKind.Other, ErrorAction.Retry)
        assertEquals("Postprocessing: Conversion failed!", e.title)
        assertEquals("yt-dlp finished but produced no file", explain("yt-dlp finished but produced no file").title)
        assertEquals("The download failed.", explain("").title)
        assertEquals("The download failed.", explain("   \n ").title)
    }

    @Test fun firstSentenceDropsPrefixes() {
        assertEquals("Something broke.", firstSentence("ERROR: [site] id-1: Something broke. More text"))
        assertEquals("Unsupported URL: https://x.y/", firstSentence("ERROR: Unsupported URL: https://x.y/"))
        assertTrue(firstSentence("ERROR: " + "a".repeat(300)).length <= 140)
    }

    @Test fun longRawIsTrimmedFromTheStart() {
        val raw = "x".repeat(10_000) + "\nERROR: Unsupported URL: https://example.com/"
        val e = explain(raw)
        assertEquals(ErrorKind.UnsupportedUrl, e.kind)
        assertTrue(e.raw.length <= 4001)
        assertTrue(e.raw.endsWith("https://example.com/"))
    }

    @Test fun engineFailures() {
        val e = explainEngine("failed to initialize\njava.io.IOException: write failed: ENOSPC (No space left on device)")
        assertEquals(ErrorKind.Engine, e.kind)
        assertEquals(ErrorAction.FreeSpace, e.action)
        val other = explainEngine("failed to initialize\nunable to extract python.zip. Cleaning up")
        assertEquals(ErrorKind.Engine, other.kind)
        assertEquals(ErrorAction.RestartYtDlp, other.action)
        assertEquals("yt-dlp couldn't start.", other.title)
        assertEquals("unable to extract python.zip.", other.detail)
        // Stored failures come back the same way.
        assertEquals(other, explainStored(other.raw, ErrorKind.Engine))
        val dl = explain("ERROR: Unsupported URL: https://example.com/")
        assertEquals(dl, explainStored(dl.raw, dl.kind))
        assertEquals(dl, explainStored(dl.raw, null))
    }
}
