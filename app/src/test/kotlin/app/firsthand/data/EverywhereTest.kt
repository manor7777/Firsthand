package app.firsthand.data

import java.util.Base64
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class EverywhereTest {
    private val google = """<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel><title>"bieber" - Google News</title>
        <item><title>Bieber announces tour - Sky News</title><link>https://example.org/plain</link><pubDate>Mon, 30 Nov 2026 10:00:00 GMT</pubDate>
        <description>&lt;a href="x"&gt;Bieber announces tour&lt;/a&gt;&amp;nbsp;&lt;font&gt;Sky News&lt;/font&gt;</description><source url="https://news.sky.com">Sky News</source></item>
        <item><title>No publisher suffix here</title><link>https://example.org/b</link><pubDate>Mon, 30 Nov 2026 09:00:00 GMT</pubDate></item>
        </channel></rss>"""

    private val bing = """<?xml version="1.0" encoding="utf-8" ?><rss version="2.0" xmlns:News="https://www.bing.com/news/search?q=x&amp;format=rss"><channel><title>bieber</title>
        <item><title>Bieber announces tour</title><link>http://www.bing.com/news/apiclick.aspx?ref=FexRss&amp;aid=&amp;tid=1&amp;url=https%3a%2f%2fnews.sky.com%2fstory%2fbieber-1&amp;c=2&amp;mkt=en-gb</link>
        <description>The singer said so.</description><pubDate>Mon, 30 Nov 2026 10:05:00 GMT</pubDate><News:Source>Sky News</News:Source><News:Image>http://www.bing.com/th?id=x</News:Image></item></channel></rss>"""

    @Test fun addressesFollowTheLocale() {
        val u = Everywhere.googleUrl("Justin Bieber", Locale("en", "GB"))
        assertTrue(u, "q=Justin+Bieber&hl=en-GB&gl=GB&ceid=GB:en" in u)
        val b = Everywhere.bingUrl("a&b", Locale("fr", "FR"))
        assertTrue(b, "q=a%26b" in b && "setmkt=fr-FR" in b && "format=rss" in b)
    }

    @Test fun googleItemsDropThePublisherSuffix() {
        val l = Everywhere.parseGoogle(google)
        assertEquals(2, l.size)
        assertEquals("Bieber announces tour", l[0].title)
        assertEquals("Sky News", l[0].source)
        assertTrue(l[0].publishedMillis > 0)
        assertEquals("No publisher suffix here", l[1].title)
        assertEquals("example.org", l[1].source) // no <source>: falls back to the site
    }

    @Test fun bingLinksAreUnwrapped() {
        val l = Everywhere.parseBing(bing).single()
        assertEquals("https://news.sky.com/story/bieber-1", l.url)
        assertEquals("Sky News", l.source); assertEquals("The singer said so.", l.summary)
        assertEquals("https://www.bing.com/th?id=x", l.imageUrl)
    }

    @Test fun oldGoogleIdsDecodeWithoutARequest() {
        val target = "https://example.com/news/story-1"
        val bytes = byteArrayOf(0x08, 0x13, 0x22, target.length.toByte()) + target.toByteArray() + byteArrayOf(0xd2.toByte(), 0x01, 0x00)
        val id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val link = "https://news.google.com/rss/articles/$id?oc=5"
        assertEquals(target, Everywhere.resolveOffline(link))
        assertNull(Everywhere.resolveOffline("https://news.google.com/rss/articles/AU_yqLabcdefghijkl?oc=5")) // new opaque format
        assertNull(Everywhere.resolveOffline("https://example.com/x"))
        assertTrue(Everywhere.needsResolving(Story("u", "t", "", "https://news.google.com/rss/articles/AU_yqLabc", null, "", 0)))
    }

    @Test fun enginesAreMergedWithoutDuplicates() {
        val m = Everywhere.merge(Everywhere.parseBing(bing), Everywhere.parseGoogle(google))
        assertEquals(2, m.size) // the Sky story appears once (Bing's, with the real link)
        assertEquals("https://news.sky.com/story/bieber-1", m[0].url)
    }

    @Test fun blockedPublishersMatchNameOrSite() {
        val blocked = setOf(BlockedPublishers.key("Sky News"), BlockedPublishers.key("dailymail.co.uk"))
        fun st(src: String?, url: String) = Story(url, "t", "", url, null, "", 0, source = src)
        assertTrue(BlockedPublishers.hides(st("Sky News", "https://news.sky.com/a"), blocked))
        assertTrue(BlockedPublishers.hides(st("sky news", "https://x.com/a"), blocked))
        assertTrue(BlockedPublishers.hides(st("Mail", "https://www.dailymail.co.uk/news/a"), blocked))
        assertFalse(BlockedPublishers.hides(st("Mirror", "https://www.mirror.co.uk/a"), blocked))
        assertTrue(BlockedPublishers.hides(st(null, "https://www.bbc.co.uk/news/a"), setOf(BlockedPublishers.key("BBC News"))))
        assertEquals(BlockedPublishers.key("The Guardian"), BlockedPublishers.key("guardian"))
        assertNull(BlockedPublishers.clean(" "))
    }

    @Test fun everywhereFollowsAreTheirOwnKind() {
        val f = Categories.everywhereFollow("  Justin   Bieber ")
        assertEquals("ew:justin bieber", f)
        assertTrue(Categories.isEverywhere(f)); assertFalse(Categories.isKeyword(f)); assertFalse(Categories.isBbc(f))
        assertTrue(Categories.isValid(f)); assertFalse(Categories.isValid("ew:x"))
        assertEquals("justin bieber", Categories.everywhereTerm(f))
        assertEquals("\u201Cjustin bieber\u201D \u00B7 Everywhere", Categories.label(f))
        assertEquals(f, Categories.normalize(f)) // never turned into a BBC topic
        assertEquals("Everywhere", Categories.publisherOf(f))
    }

    @Test fun topFeedAddressUsesTheLocale() {
        assertEquals("https://news.google.com/rss?hl=en-GB&gl=GB&ceid=GB:en", Everywhere.googleTopUrl(Locale("en", "GB")))
    }
}
