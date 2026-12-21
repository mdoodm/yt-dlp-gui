package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkCleanTest {
    private fun same(url: String) = assertEquals(url, cleanLink(url))

    @Test fun youtuBeShareLinkLosesSi() {
        assertEquals("https://youtu.be/dQw4w9WgXcQ", cleanLink("https://youtu.be/dQw4w9WgXcQ?si=AbCdEf123_-x"))
    }

    @Test fun youtuBeKeepsTimestamp() {
        assertEquals("https://youtu.be/abc?t=42", cleanLink("https://youtu.be/abc?si=XYZ&t=42"))
    }

    @Test fun watchKeepsVAndT() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc&t=90s",
            cleanLink("https://www.youtube.com/watch?v=abc&si=XYZ&t=90s"),
        )
    }

    @Test fun playlistKeepsListAndIndex() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc&list=PL123&index=4",
            cleanLink("https://www.youtube.com/watch?v=abc&list=PL123&si=XYZ&index=4"),
        )
        assertEquals(
            "https://www.youtube.com/playlist?list=PL123",
            cleanLink("https://www.youtube.com/playlist?list=PL123&si=XYZ"),
        )
    }

    @Test fun shortsLoseSi() {
        assertEquals("https://youtube.com/shorts/abc123", cleanLink("https://youtube.com/shorts/abc123?si=XYZ"))
    }

    @Test fun youtubeMusic() {
        assertEquals(
            "https://music.youtube.com/watch?v=abc&list=RDAMVM",
            cleanLink("https://music.youtube.com/watch?v=abc&si=XYZ&list=RDAMVM&feature=share"),
        )
    }

    @Test fun mobileYoutube() {
        assertEquals(
            "https://m.youtube.com/watch?v=abc",
            cleanLink("https://m.youtube.com/watch?v=abc&pp=ygUEdGVzdA%3D%3D&feature=youtu.be"),
        )
    }

    @Test fun otherYoutubeTrackersAndKeptParams() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc&start=10&end=20&time_continue=5&app=desktop",
            cleanLink(
                "https://www.youtube.com/watch?v=abc&ab_channel=Chan&start=10&embeds_referring_euri=x" +
                    "&end=20&embeds_referring_origin=y&time_continue=5&source_ve_path=z&app=desktop",
            ),
        )
    }

    @Test fun mixedCaseHostAndNocookie() {
        assertEquals("https://WWW.YouTube.COM/watch?v=abc", cleanLink("https://WWW.YouTube.COM/watch?v=abc&si=1"))
        assertEquals(
            "https://www.youtube-nocookie.com/embed/abc?start=3",
            cleanLink("https://www.youtube-nocookie.com/embed/abc?si=1&start=3"),
        )
        assertEquals("HTTPS://youtu.be/abc", cleanLink("HTTPS://youtu.be/abc?si=1"))
    }

    @Test fun youtubeOnlyParamsStayOnOtherHosts() {
        same("https://example.com/page?si=1&feature=x&pp=2")
    }

    @Test fun utmOnRandomSite() {
        assertEquals(
            "https://example.org/article?id=7&page=2",
            cleanLink("https://example.org/article?utm_source=news&id=7&utm_medium=email&page=2&UTM_Campaign=x&utm_whatever=1"),
        )
    }

    @Test fun fbclidAndOtherGlobalTrackers() {
        assertEquals("https://vimeo.com/123", cleanLink("https://vimeo.com/123?fbclid=IwAR0abc"))
        assertEquals(
            "https://example.com/a?keep=1",
            cleanLink(
                "https://example.com/a?gclid=1&dclid=2&gbraid=3&wbraid=4&msclkid=5&mc_cid=6&mc_eid=7&igshid=8" +
                    "&igsh=9&keep=1&ref_src=10&ref_url=11&share_id=12&_branch_match_id=13",
            ),
        )
        assertEquals(
            "https://www.instagram.com/reel/Cxyz/",
            cleanLink("https://www.instagram.com/reel/Cxyz/?igsh=MWQ1ZGUxMzBkMA=="),
        )
    }

    @Test fun xAndTwitterLoseSAndT() {
        assertEquals("https://x.com/user/status/123", cleanLink("https://x.com/user/status/123?s=20&t=AbCdEf"))
        assertEquals(
            "https://twitter.com/user/status/123",
            cleanLink("https://twitter.com/user/status/123?t=AbC&s=46"),
        )
        assertEquals(
            "https://mobile.twitter.com/user/status/123",
            cleanLink("https://mobile.twitter.com/user/status/123?s=19"),
        )
    }

    @Test fun tOnlyRemovedOnTwitterHosts() {
        assertEquals("https://youtu.be/abc?t=30&s=1", cleanLink("https://youtu.be/abc?t=30&s=1&si=x"))
        same("https://example.com/v?t=30&s=1")
        same("https://notx.com/a?t=1&s=2")
    }

    @Test fun tiktokShareLinkKeepsVideoPath() {
        assertEquals(
            "https://www.tiktok.com/@some.user/video/7301234567890123456",
            cleanLink(
                "https://www.tiktok.com/@some.user/video/7301234567890123456?_r=1&_t=8hXyZ&is_from_webapp=1" +
                    "&sender_device=pc&web_id=7301111111111111111",
            ),
        )
        assertEquals("https://vm.tiktok.com/ZMabc123/", cleanLink("https://vm.tiktok.com/ZMabc123/?_r=1&_t=x"))
        same("https://www.tiktok.com/@some.user/video/1?lang=en")
    }

    @Test fun onlyTrackersGivesBareUrl() {
        assertEquals("https://youtu.be/abc", cleanLink("https://youtu.be/abc?si=x&feature=shared"))
        assertEquals("https://example.com/", cleanLink("https://example.com/?utm_source=a"))
        assertEquals("https://example.com", cleanLink("https://example.com?fbclid=1"))
    }

    @Test fun noQueryOrNoTrackersIsUnchanged() {
        same("https://www.youtube.com/watch?v=abc")
        same("https://example.com/path/to/file.mp4")
        same("https://example.com/?a=1&&b=2")
        same("https://example.com/?")
    }

    @Test fun multipleLinksInText() {
        val text = "Watch https://youtu.be/abc?si=one and also (https://www.youtube.com/watch?v=def&si=two&t=5), " +
            "then https://example.com/x?utm_source=y. Thanks!\nhttps://vimeo.com/1"
        assertEquals(
            "Watch https://youtu.be/abc and also (https://www.youtube.com/watch?v=def&t=5), " +
                "then https://example.com/x. Thanks!\nhttps://vimeo.com/1",
            cleanLinks(text),
        )
        val r = LinkClean.cleanText(text)
        assertEquals(3, r.linksCleaned)
        assertEquals(listOf("si", "si", "utm_source"), r.removed)
        assertTrue(r.changed)
    }

    @Test fun linkWithParenthesesInPathKeepsThem() {
        assertEquals(
            "see https://en.wikipedia.org/wiki/Foo_(bar) now",
            cleanLinks("see https://en.wikipedia.org/wiki/Foo_(bar) now"),
        )
    }

    @Test fun nonUrlTextUnchanged() {
        val text = "no links here, just si=abc and utm_source=x and www.youtube.com?si=1"
        assertEquals(text, cleanLinks(text))
        assertEquals(text, cleanLink(text))
        same("ftp://example.com/file?utm_source=x")
        same("")
        same("youtu.be/abc?si=x")
    }

    @Test fun malformedUrlUnchanged() {
        same("https://")
        same("https://?si=x")
        same("https://www.youtube.com:abc/watch?v=a&si=x")
        same("https://[::1/watch?si=x")
        same("https://bad host/watch?si=x")
        same("https://..youtube.com/watch?si=x")
        same("http//youtu.be/abc?si=x")
    }

    @Test fun userInfoAndPortHandled() {
        assertEquals("https://u@youtube.com:443/watch?v=a", cleanLink("https://u@youtube.com:443/watch?v=a&si=x"))
    }

    @Test fun encodedCharactersPreserved() {
        assertEquals(
            "https://example.com/search?q=a%20b%26c+d&x=%E2%9C%93",
            cleanLink("https://example.com/search?q=a%20b%26c+d&utm_source=x&x=%E2%9C%93"),
        )
        // An encoded tracker name is still recognised.
        assertEquals("https://example.com/a?b=1", cleanLink("https://example.com/a?utm%5Fsource=x&b=1"))
        // A broken escape doesn't throw.
        assertEquals("https://example.com/a?%zz=1", cleanLink("https://example.com/a?%zz=1&fbclid=2"))
    }

    @Test fun fragmentPreserved() {
        assertEquals("https://example.com/page?a=1#section-2", cleanLink("https://example.com/page?a=1&utm_source=x#section-2"))
        assertEquals("https://www.youtube.com/watch?v=abc#t=1m30s", cleanLink("https://www.youtube.com/watch?v=abc&si=x#t=1m30s"))
        assertEquals("https://youtu.be/abc#t=10", cleanLink("https://youtu.be/abc?si=x#t=10"))
        same("https://example.com/page#frag?si=x&utm_source=y")
    }

    @Test fun removedNamesReported() {
        val c = LinkClean.clean("https://www.youtube.com/watch?v=a&si=x&utm_medium=y&t=3")
        assertEquals("https://www.youtube.com/watch?v=a&t=3", c.url)
        assertEquals(listOf("si", "utm_medium"), c.removed)
        assertTrue(c.changed)
        assertFalse(LinkClean.clean("https://www.youtube.com/watch?v=a").changed)
    }

    @Test fun trackersRemovedHelper() {
        val before = "https://youtu.be/abc?si=x"
        assertTrue(trackersRemoved(before, cleanLink(before)))
        val plain = "https://youtu.be/abc"
        assertFalse(trackersRemoved(plain, cleanLink(plain)))
    }

    @Test fun idempotent() {
        val once = cleanLink("https://www.youtube.com/watch?v=abc&si=x&list=L&utm_source=y#t=3")
        assertEquals(once, cleanLink(once))
    }
}
