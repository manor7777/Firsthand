package app.firsthand.data

import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * "Everywhere": keyword search across publishers worldwide, in the user's language, using the RSS feeds Google News and Bing News
 * publish for any search. Pure parsing and address building here; the requests (spaced and backed off) are in [Repository].
 * Results carry the publisher's name in [Story.source], so a publisher can be blocked like a writer or keyword.
 */
object Everywhere {
    const val GOOGLE_HOST = "news.google.com"
    const val BING_HOST = "www.bing.com"

    /** Gentle on purpose: these are the hosts most likely to answer an app with a block. */
    fun policy(host: String): HostPolicy = when {
        host == GOOGLE_HOST -> HostPolicy(minGapMs = 2_000)
        host.endsWith("bing.com") -> HostPolicy(minGapMs = 1_500)
        else -> HostPolicy()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Google News search feed for the user's language and country ("en-GB", "GB:en"). */
    fun googleUrl(term: String, locale: Locale = Locale.getDefault()): String {
        val lang = locale.language.ifEmpty { "en" }
        val country = locale.country.ifEmpty { "US" }
        return "https://$GOOGLE_HOST/rss/search?q=${enc(term)}&hl=$lang-$country&gl=$country&ceid=$country:$lang"
    }

    /** Google News top stories for the user's language and country: the "selection" shown on the home page. */
    fun googleTopUrl(locale: Locale = Locale.getDefault()): String {
        val lang = locale.language.ifEmpty { "en" }
        val country = locale.country.ifEmpty { "US" }
        return "https://$GOOGLE_HOST/rss?hl=$lang-$country&gl=$country&ceid=$country:$lang"
    }

    /** Bing News search feed, newest first, for the user's market ("en-GB"). */
    fun bingUrl(term: String, locale: Locale = Locale.getDefault()): String {
        val lang = locale.language.ifEmpty { "en" }
        val country = locale.country.ifEmpty { "US" }
        return "https://$BING_HOST/news/search?q=${enc(term)}&format=rss&setmkt=$lang-$country&setlang=$lang&qft=sortbydate%3d%221%22"
    }

    private fun doc(xml: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }.newDocumentBuilder().parse(ByteArrayInputStream(xml.trimStart('﻿', ' ', '\n', '\r', '\t').toByteArray()))

    private fun Element.child(tag: String): Element? {
        var n = firstChild
        while (n != null) { if (n is Element && n.tagName == tag) return n; n = n.nextSibling }
        return null
    }
    private fun Element.text(tag: String) = child(tag)?.textContent?.trim().orEmpty()

    private fun plain(s: String) =
        s.replace(Regex("<[^>]*>"), " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    private fun items(xml: String): List<Element> {
        val list = doc(xml).getElementsByTagName("item")
        return (0 until list.length).map { list.item(it) as Element }
    }

    /** Google News items: the title ends " - Publisher", `<source>` names it, and the link is a news.google.com wrapper (see [resolveOffline]). */
    fun parseGoogle(xml: String): List<Story> = items(xml).mapNotNull { e ->
        val link = e.text("link").takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val publisher = plain(e.text("source")).ifEmpty { null }
        var title = plain(e.text("title"))
        if (publisher != null && title.endsWith(" - $publisher")) title = title.removeSuffix(" - $publisher").trim()
        if (title.isEmpty()) return@mapNotNull null
        val url = resolveOffline(link) ?: link
        Story(url, title, "", url, null, "", RssParser.parseDate(e.text("pubDate")), source = publisher ?: hostName(url))
    }

    /** Bing News items: the link wraps the real address in its `url=` parameter; items bring a summary, image and publisher. */
    fun parseBing(xml: String): List<Story> = items(xml).mapNotNull { e ->
        val url = unwrapBing(e.text("link")).takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val title = plain(e.text("title")).ifEmpty { return@mapNotNull null }
        val publisher = plain(e.text("News:Source")).ifEmpty { null }
        val image = e.text("News:Image").takeIf { it.startsWith("http") }?.let { if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it }
        Story(url, title, plain(e.text("description")), url, image, "", RssParser.parseDate(e.text("pubDate")), source = publisher ?: hostName(url))
    }

    /** `https://www.bing.com/news/apiclick.aspx?...&url=https%3a%2f%2f...` -> the publisher's address. Anything else is returned as is. */
    fun unwrapBing(link: String): String {
        if ("bing.com/news/apiclick" !in link) return link
        val raw = link.substringAfter('?', "").split('&').firstOrNull { it.startsWith("url=") }?.removePrefix("url=") ?: return link
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(link)
    }

    /** The article id in a news.google.com/rss/articles/<id>?... link, or null if it isn't one. */
    fun googleArticleId(link: String): String? =
        Regex("^https://news\\.google\\.com/(?:rss/)?(?:articles|read)/([A-Za-z0-9_-]+)").find(link)?.groupValues?.get(1)

    /**
     * Older Google News ids are just the publisher's address, base64-wrapped, so they can be read with no request.
     * Newer ones are opaque (they need [Repository.resolveGoogleLink]); those return null here.
     */
    fun resolveOffline(link: String): String? {
        val id = googleArticleId(link) ?: return null
        val b = runCatching { Base64.getUrlDecoder().decode(id) }.getOrNull() ?: return null
        if (b.size < 5 || b[0] != 0x08.toByte() || b[1] != 0x13.toByte() || b[2] != 0x22.toByte()) return null
        var i = 3
        var len = b[i++].toInt() and 0xff
        if (len >= 0x80) { if (i >= b.size) return null; len = (len and 0x7f) or ((b[i++].toInt() and 0xff) shl 7) }
        if (len <= 0 || i + len > b.size) return null
        return String(b, i, len, Charsets.UTF_8).takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    /** Whether this story still points at a Google wrapper (so it may be worth resolving). */
    fun needsResolving(s: Story) = googleArticleId(s.url) != null

    fun hostName(url: String): String? = runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()

    /** Collapses a headline to its letters so the same story from both engines (or reworded by a trailing " - Publisher") counts once. */
    fun titleKey(title: String) = title.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Joins the engines' results: Bing's come first (their links are already the publisher's), a Google story is dropped when Bing
     * has the same headline or address, and the rest is newest first.
     */
    fun merge(vararg lists: List<Story>): List<Story> {
        val seenUrl = HashSet<String>(); val seenTitle = HashSet<String>()
        return lists.flatMap { it }.filter { seenUrl.add(it.url) && seenTitle.add(titleKey(it.title)) }.sortedByDescending { it.publishedMillis }
    }

    // Google's own reader address for the online decode (see Repository.resolveGoogleLink).
    fun googleArticlePage(id: String) = "https://$GOOGLE_HOST/rss/articles/$id"
}

/** Stored form and matching for blocked publishers ("Sky News", "dailymail.co.uk"): by name or by website, ignoring case, "www." and "The ". */
object BlockedPublishers {
    fun clean(raw: String): String? {
        val t = raw.trim().replace(Regex("\\s+"), " ")
        return t.takeIf { it.length in 2..80 && '\n' !in it && it.any(Char::isLetterOrDigit) }
    }

    fun key(name: String) = name.lowercase().trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").removeSuffix("/")
        .removePrefix("the ").filter { it.isLetterOrDigit() || it == '.' }

    /** True if the story's publisher name, or its website, is one of the blocked entries. */
    fun hides(s: Story, blocked: Set<String>): Boolean {
        if (blocked.isEmpty()) return false
        if (key(s.sourceName) in blocked) return true
        val host = Everywhere.hostName(s.url) ?: return false
        return blocked.any { b -> '.' in b && (host == b || host.endsWith(".$b")) }
    }
}
