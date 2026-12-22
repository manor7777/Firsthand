package app.firsthand.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import app.firsthand.platform.WebFetch

/** Fetches feeds/pages with a tiny disk cache so the app works offline (stale content shown on failure). */
class Repository(ctx: Context) {
    companion object {
        /** Bylines of articles read this session (url -> story, writers), so author pages include them instantly. */
        private val read = java.util.concurrent.ConcurrentHashMap<String, Pair<Story, List<Author>>>()
        private val resolvedLinks = java.util.concurrent.ConcurrentHashMap<String, String>()
    }

    private val client = OkHttpClient()
    private val dir = File(ctx.cacheDir, "http").apply { mkdirs() }
    private val ua = "Mozilla/5.0 (Android) Firsthand/personal"
    private val appCtx = ctx.applicationContext
    /** What a mainstream mobile browser sends (with our name on the end). Some publishers refuse unknown agents. */
    private val browserUa = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36 Firsthand/personal"

    /** Spaces requests per host and backs off when a host says "slow down" (the app talks to publishers straight from the phone). */
    private val limiter = RateLimiter(Everywhere::policy)
    private val everywhereCache = TtlCache<List<Story>>(5 * 60_000)

    /** Pages kept for favourites, in app storage (unlike the cache, Android never clears it), so saved stories open offline. */
    private val savedDir = File(ctx.filesDir, "saved")

    /** When a page or feed last came through, and last didn't (so a refresh can say it failed even though saved copies are showing). */
    @Volatile var lastOkAt = 0L; private set
    @Volatile var lastFailAt = 0L; private set

    /** [ttlMs] > 0 serves a copy fetched that recently from disk without asking again (used for searches). */
    private suspend fun get(url: String, agent: String = ua, referer: String? = null, ttlMs: Long = 0): String = withContext(Dispatchers.IO) {
        val f = File(dir, cacheName(url))
        if (ttlMs > 0 && f.exists() && System.currentTimeMillis() - f.lastModified() < ttlMs) return@withContext f.readText()
        try {
            fetch(url, agent, referer).also { writeAtomically(f, it); lastOkAt = System.currentTimeMillis() }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            lastFailAt = System.currentTimeMillis()
            val kept = File(savedDir, cacheName(url))
            when {
                f.exists() -> f.readText()
                kept.exists() -> kept.readText()
                else -> throw e
            }
        }
    }

    /**
     * Keeps a favourite's page in app storage so it opens offline later (cache files can be cleared by Android at any time).
     * Uses the copy already fetched when there is one. Best effort: a page that can't be fetched now just isn't kept.
     */
    suspend fun keepOffline(story: Story) = withContext(Dispatchers.IO) {
        runCatching {
            savedDir.mkdirs()
            val name = cacheName(story.url)
            if (story.contentHtml != null && ExternalArticle.readable(ExternalArticle.blocks(story.contentHtml, story.url))) return@runCatching // the story carries its own text
            val page = File(dir, name).takeIf { it.exists() }?.readText()
                ?: get(story.url, if (story.source != null) browserUa else ua, googleRef(story))
            writeAtomically(File(savedDir, name), page)
            renderedFile(story.url).takeIf { it.exists() }?.let { writeAtomically(File(savedDir, "$name.web"), it.readText()) }
        }
        Unit
    }

    /** Forgets a favourite's offline copy. */
    fun dropOffline(url: String) {
        val name = cacheName(url)
        File(savedDir, name).delete(); File(savedDir, "$name.web").delete()
    }

    /**
     * Cache file name for an address: a SHA-1 of it. (A 32-bit hash code let two addresses share a file, so one page could
     * be served as another.)
     */
    private fun cacheName(url: String): String =
        java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Writes through a temporary file and renames it, so a reader never sees a half-written page when two loads overlap. */
    private fun writeAtomically(f: File, text: String) {
        val tmp = File(f.parentFile, "${f.name}.${Thread.currentThread().id}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) tmp.delete() }
    }

    /** One request, through the limiter. A site that answers 401/403/406 to our own agent is asked again as a browser would (feeds included). */
    private suspend fun fetch(url: String, agent: String, referer: String? = null): String {
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        limiter.acquire(host)
        val req = Request.Builder().url(url).header("User-Agent", agent).apply { referer?.let { header("Referer", it) } }.build()
        val (code, body, retryAfter) = client.newCall(req).execute().use { r ->
            Triple(r.code, if (r.isSuccessful) r.body!!.string() else null, r.header("Retry-After")?.trim()?.toLongOrNull())
        }
        limiter.report(host, code, retryAfter)
        if (body == null) {
            if (code in setOf(401, 403, 406) && agent == ua) return fetch(url, browserUa, referer)
            error("HTTP $code")
        }
        return body
    }

    suspend fun category(name: String): List<Story> =
        runCatching { RssParser.parse(get(Categories.feeds.getValue(name)), name) }.cancellable().getOrDefault(emptyList())

    suspend fun top(): List<Story> =
        runCatching { RssParser.parse(get(Categories.TOP), "Top") }.cancellable().getOrDefault(emptyList())

    /** Homepage JSON first; falls back to RSS if the undocumented format has changed. */
    suspend fun home(): HomeData {
        val parsed = runCatching { HomepageParser.parse(get(Categories.HOMEPAGE)) }.cancellable().getOrDefault(HomeData(emptyList(), emptyList()))
        if (parsed.breaking.isNotEmpty() && parsed.mostRead.isNotEmpty()) return parsed
        val top = top()
        return HomeData(
            breaking = parsed.breaking.ifEmpty { top.take(6) },
            mostRead = parsed.mostRead.ifEmpty { top.drop(6).take(10) },
        )
    }

    /** Live BBC search as a feed: two pages of results, newest first. Used for keyword follows. */
    suspend fun search(term: String): List<Story> = coroutineScope {
        val q = java.net.URLEncoder.encode(term, "UTF-8")
        listOf(1, 2).map { page ->
            async { runCatching { SearchParser.parse(get("https://www.bbc.co.uk/search?q=$q&d=NEWS_GNL" + if (page > 1) "&page=$page" else "")) }.cancellable().getOrDefault(emptyList()) }
        }.flatMap { it.await() }.distinctBy { it.url }.sortedByDescending { it.publishedMillis }
    }

    /**
     * Keyword search across publishers worldwide (Google News and Bing News feeds, in the phone's language), newest first.
     * Each engine is spaced and backed off by the limiter and results are kept 5 minutes, so searching again costs nothing.
     * An engine that is cooling down or fails just contributes nothing.
     */
    suspend fun everywhere(term: String): List<Story> {
        val key = term.trim().lowercase()
        everywhereCache.get(key)?.let { return it }
        val found = coroutineScope {
            val bing = async { runCatching { Everywhere.parseBing(get(Everywhere.bingUrl(term), browserUa, ttlMs = 5 * 60_000)) }.cancellable().getOrDefault(emptyList()) }
            val google = async { runCatching { Everywhere.parseGoogle(get(Everywhere.googleUrl(term), browserUa, ttlMs = 5 * 60_000)) }.cancellable().getOrDefault(emptyList()) }
            Everywhere.merge(bing.await(), google.await())
        }
        if (found.isNotEmpty()) everywhereCache.put(key, found)
        return found.map(::withResolved)
    }

    /** Top stories across publishers (Google News front page for the phone's region), kept 15 minutes, for the home page. */
    suspend fun everywhereTop(): List<Story> {
        everywhereCache.get("\u0000top")?.let { return it.map(::withResolved) }
        val found = runCatching { Everywhere.parseGoogle(get(Everywhere.googleTopUrl(), browserUa, ttlMs = 15 * 60_000)) }.cancellable().getOrDefault(emptyList())
        if (found.isNotEmpty()) everywhereCache.put("\u0000top", found)
        return found.map(::withResolved)
    }

    /**
     * One row of the Everywhere home page: Google News' section for a shared category, or a search across publishers for anything
     * more specific. Sections are kept 15 minutes, searches 5 (see [everywhere]). Each story is labelled with the query's chip name.
     */
    suspend fun everywhereRow(q: EverywhereHome.Query): List<Story> {
        val found = if (q.topic != null) {
            val key = "\u0000section:${q.topic}"
            everywhereCache.get(key) ?: runCatching {
                Everywhere.parseGoogle(get(EverywhereHome.googleSectionUrl(q.topic), browserUa, ttlMs = 15 * 60_000))
            }.cancellable().getOrDefault(emptyList()).also { if (it.isNotEmpty()) everywhereCache.put(key, it) }
        } else everywhere(q.term.orEmpty())
        return found.map { withResolved(it).copy(category = q.label) }
    }

    /** Google addresses already resolved this session, so repeat loads show the real article links straight away. */
    private fun withResolved(s: Story): Story = resolvedLinks[s.url]?.let { s.copy(id = it, url = it) } ?: s

    /**
     * Finds the publisher's address behind a news.google.com article link whose id is opaque: reads Google's article page for
     * its signature, then asks its decoder (two spaced requests). Null on any failure; the Google link still works in a browser.
     */
    suspend fun resolveGoogleLink(link: String): String? = resolvedLinks[link] ?: runCatching {
        Everywhere.resolveOffline(link)?.let { return@runCatching it }
        val id = Everywhere.googleArticleId(link) ?: return@runCatching null
        val page = get(Everywhere.googleArticlePage(id), browserUa, ttlMs = 60 * 60_000)
        val sig = Regex("data-n-a-sg=\"([^\"]+)\"").find(page)?.groupValues?.get(1) ?: return@runCatching null
        val ts = Regex("data-n-a-ts=\"([^\"]+)\"").find(page)?.groupValues?.get(1) ?: return@runCatching null
        val inner = "[\"garturlreq\",[[\"X\",\"X\",[\"X\",\"X\"],null,null,1,1,\"US:en\",null,1,null,null,null,null,null,0,1],\"X\",\"X\",1,[1,1,1],1,1,null,0,0,null,0],\"$id\",$ts,\"$sig\"]"
        val payload = "[[[\"Fbv4je\"," + kotlinx.serialization.json.JsonPrimitive(inner) + ",null,\"generic\"]]]"
        withContext(Dispatchers.IO) {
            val host = Everywhere.GOOGLE_HOST
            limiter.acquire(host)
            val req = Request.Builder().url("https://$host/_/DotsSplashUi/data/batchexecute")
                .header("User-Agent", browserUa).header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .post(okhttp3.FormBody.Builder().add("f.req", payload).build()).build()
            val (code, text) = client.newCall(req).execute().use { r -> r.code to (if (r.isSuccessful) r.body!!.string() else "") }
            limiter.report(host, code)
            Regex("garturlres\\\\\",\\\\\"(https?:[^\\\\\"]+)").find(text)?.groupValues?.get(1)
                ?.replace("\\\\u003d", "=")?.replace("\\\\u0026", "&")?.takeIf { it.startsWith("http") }
        }
    }.cancellable().getOrNull()?.also { resolvedLinks[link] = it }

    /**
     * Finds the real BBC topic for a word. BBC has no topic index, so read the "Related topics" tags on the
     * top search results and pick the one whose name is exactly the word.
     */
    suspend fun resolveTopic(term: String): TopicRef? = coroutineScope {
        val urls = search(term).filter { "/news/articles/" in it.url }.take(12).map { it.url }
        // No results at all usually means we're offline: signal "try again later" rather than "no such topic".
        if (urls.isEmpty()) throw IllegalStateException("no search results")
        val topics = urls.map { u -> async { runCatching { ArticleParser.topics(get(u)) }.cancellable().getOrDefault(emptyList()) } }.flatMap { it.await() }
        ArticleParser.pickTopic(topics, term)
    }

    /**
     * Articles by a writer. BBC has no author pages, so: search BBC for the name, open the top results (disk-cached)
     * and keep the ones whose byline credits them, plus anything by them already read in the app. Newest first.
     */
    suspend fun authorStories(name: String): List<Story> = coroutineScope {
        val want = Author.key(name)
        val already = read.values.filter { (_, a) -> a.any { Author.key(it.name) == want } }.map { it.first }
        val candidates = search(name).filter { DeepLinks.parse(it.url) is DeepLinks.Link.Article }.take(24)
        val verified = candidates.map { s ->
            async { s.takeIf { runCatching { ArticleParser.byline(get(s.url)) }.cancellable().getOrDefault(emptyList()).any { Author.key(it.name) == want } } }
        }.mapNotNull { it.await() }
        (verified + already).distinctBy { it.url }.sortedByDescending { it.publishedMillis }
    }

    /** The byline of one article (empty if none/unreadable). */
    suspend fun byline(url: String): List<Author> = runCatching { ArticleParser.byline(get(url)) }.cancellable().getOrDefault(emptyList())

    /** Bylines for many articles, a few at a time (disk-cached), reported as each one arrives. */
    suspend fun bylines(urls: List<String>, onEach: (String, List<Author>) -> Unit) = coroutineScope {
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        urls.map { u -> async { gate.withPermit { runCatching { ArticleParser.byline(get(u)) }.cancellable().getOrNull()?.let { onEach(u, it) } } } }
            .forEach { it.await() }
    }

    /** One section of an added source. [label] is "Source · Section", or just the name for a feed added by address. */
    suspend fun feed(url: String, label: String): List<Story> {
        val source = label.substringBefore(" · ")
        val section = label.substringAfter(" · ", "")
        return runCatching { RssParser.parse(get(url), section, source) }.cancellable().getOrDefault(emptyList())
    }

    /** Reads a feed address fresh (no cache) so Settings can tell the user whether it works. Throws if it isn't a feed. */
    suspend fun checkFeed(url: String): RssParser.Parsed = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", ua).build()
        val xml = client.newCall(req).execute().use { r -> check(r.isSuccessful) { "HTTP ${r.code}" }; r.body!!.string() }
        RssParser.parseFeed(xml, "", "x")
    }

    /** Stories for one followed item: catalogue feed, BBC topic feed, or keyword search. */
    suspend fun followStories(f: String): List<Story> = when {
        Categories.isFeed(f) -> feed(Categories.feedUrl(f), Categories.feedLabel(f))
        Categories.isXAuthor(f) -> emptyList() // built from loaded feed stories in the view model
        Categories.isKeyword(f) -> search(f.removePrefix(Categories.KW))
        Categories.isEverywhere(f) -> everywhere(Categories.everywhereTerm(f))
        Categories.isAuthor(f) -> authorStories(Categories.authorName(f))
        Categories.isTopic(f) -> runCatching { RssParser.parse(get(Categories.topicFeed(Categories.topicId(f))), Categories.topicName(f)) }.cancellable().getOrDefault(emptyList())
        else -> category(f)
    }

    suspend fun allCategories(follows: Collection<String>): Map<String, List<Story>> = coroutineScope {
        follows.map { it to async { followStories(it) } }.associate { (k, v) -> k to v.await() }
    }

    /** A story from an added source: the feed's own full text if it has one, else the page's article text. Writers come from the feed. */
    /** A page that arrived through a Google link is asked for as Google sent us (Google News Showcase pages are free to visitors from Google). */
    private fun googleRef(story: Story): String? = if (story.openUrl != null) "https://www.google.com/" else null

    /**
     * A video page whose player is script-built has no address in its markup. Use the stream the hidden browser saw it request; failing that,
     * show the page's own player inline, so the video still plays. The page's description goes under it.
     */
    private fun withVideo(p: ExternalArticle.Parsed, story: Story, stream: String?): ExternalArticle.Parsed {
        if (p.blocks.any { it is Block.Video } || (stream == null && !p.videoHint)) return p
        // An article that has its text keeps it. Without a stream, loading the whole page inline (scripts, ads, autoplay) over the text is what
        // crashed Sky News stories, so the page's own player is only a fallback for pages with nothing else to show.
        if (stream == null && ExternalArticle.readable(p.blocks)) return p
        val desc = (p.description ?: story.summary.takeIf { it.length >= 40 })?.let { Block.Paragraph(it) }
        val player = if (stream != null) Block.Video(stream, story.imageUrl, null) else Block.Embed(story.url)
        return ExternalArticle.Parsed(listOf(player) + p.blocks + listOfNotNull(desc.takeIf { p.blocks.none { b -> b is Block.Paragraph } }), p.authors, p.published, p.updated, p.paywalled, false, p.description)
    }

    private fun renderedFile(url: String) = File(dir, cacheName(url) + ".web")
    private suspend fun parsePage(html: String, story: Story) = withContext(Dispatchers.Default) { ExternalArticle.parse(html, story.url, story.source) }

    /**
     * A story from an added source (BBC aside, every source goes through here, feeds added by address included). The text comes from,
     * in order: the feed's own full text; the page fetched as a mainstream mobile browser would; and, if the site refused that or
     * sent back no article (bot checks, script-built pages), the page loaded in a hidden in-app browser. Text found that way is
     * kept, so the story opens instantly next time. Offline never triggers the browser. Writers come from the feed.
     */
    private suspend fun externalArticle(story: Story): ArticleContent {
        val published = story.publishedMillis.takeIf { it > 0 }?.let { java.time.Instant.ofEpochMilli(it).toString() }
        val fallback = ArticleContent(emptyList(), emptyList(), ArticleInfo(story.authors, published, null))
        return runCatching {
            var blocks = story.contentHtml?.let { withContext(Dispatchers.Default) { ExternalArticle.blocks(it, story.url) } }.orEmpty()
            var authors = story.authors; var pub = published; var upd: String? = null; var paywalled = false
            if (!ExternalArticle.readable(blocks)) {
                var parsed: ExternalArticle.Parsed? = null
                val kept = (renderedFile(story.url).takeIf { it.exists() } ?: File(savedDir, cacheName(story.url) + ".web").takeIf { it.exists() })?.readText()
                if (kept != null) parsed = parsePage(kept, story)
                var needBrowser = false
                if (parsed == null || parsed.blocks.isEmpty()) {
                    var page: String? = null
                    try { page = get(story.url, browserUa, googleRef(story)) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: IllegalStateException) { needBrowser = true } // the site answered, but refused (HTTP error)
                    catch (e: Exception) { /* no connection: a hidden browser would not help */ }
                    if (page != null) { parsed = parsePage(page, story); if (parsed.blocks.isEmpty()) needBrowser = true }
                }
                var stream: String? = null
                if ((parsed == null || parsed.blocks.isEmpty() || parsed.videoHint) && needBrowser) {
                    val r = WebFetch.fetch(appCtx, story.url, referer = googleRef(story))
                    if (r != null) {
                        val p = parsePage(r.html, story)
                        stream = r.stream
                        if (p.blocks.isNotEmpty() && stream == null) { runCatching { renderedFile(story.url).writeText(r.html.take(3_000_000)) }; parsed = p }
                        else if (parsed == null || parsed.blocks.isEmpty() || stream != null) parsed = p
                    }
                }
                parsed = parsed?.let { withVideo(it, story, stream) }
                val p = parsed
                if (p != null) {
                    paywalled = p.paywalled && p.blocks.isEmpty()
                    blocks = p.blocks
                    if (authors.isEmpty()) authors = p.authors
                    p.published?.let { pub = it }; upd = p.updated
                }
            }
            ArticleContent(blocks, emptyList(), ArticleInfo(authors, pub, upd, paywalled))
        }.cancellable().getOrDefault(fallback)
    }

    suspend fun article(story: Story): ArticleContent = if (story.source != null) externalArticle(story) else runCatching {
        val html = get(story.url)
        val info = ArticleParser.info(html)
        if (info.authors.isNotEmpty()) read[story.url] = story to info.authors
        ArticleContent(ArticleParser.parse(html, story.url), ArticleParser.topics(html), info)
    }.cancellable().getOrDefault(ArticleContent(emptyList(), emptyList()))

    /** A story for a tapped BBC link: headline/summary/image from the page, or a bare placeholder if it can't be read in time. */
    suspend fun storyFromLink(link: DeepLinks.Link): Story {
        val m = withTimeoutOrNull(6_000) { runCatching { ArticleParser.meta(get(link.url)) }.cancellable().getOrNull() }
        return Story(
            id = link.url, title = m?.title ?: "BBC News", summary = m?.description.orEmpty(), url = link.url,
            imageUrl = m?.image, category = "News", publishedMillis = 0L, isLive = link is DeepLinks.Link.Live,
        )
    }

    /** A story for a tapped link to an added source's article: headline, summary and picture from the page's preview tags. */
    suspend fun storyFromSourceLink(url: String, source0: String, pageName: Boolean = false, openUrl: String? = null): Story {
        val ref = if (openUrl != null) "https://www.google.com/" else null
        var m = withTimeoutOrNull(6_000) { runCatching { ArticleParser.meta(get(url, referer = ref)) }.cancellable().getOrNull() }
        // Some publishers (Sky News video pages, for one) refuse a plain request: ask the hidden browser, as the article reader does.
        if (m?.title == null) {
            val html = withTimeoutOrNull(16_000) { runCatching { WebFetch.html(appCtx, url, timeoutMs = 9_000, referer = ref) }.cancellable().getOrNull() }
            m = html?.let { ArticleParser.meta(it) }?.takeIf { it.title != null } ?: m
        }
        // Page titles usually end with the site name ("Headline | Example Post"); the reader shows the source separately.
        val source = if (pageName) m?.siteName?.trim()?.takeIf { it.length in 2..40 } ?: source0 else source0
        val title = m?.title?.replace(Regex("\\s*[|\\-\u2013\\u2014:]\\s*" + Regex.escape(source) + ".*$", RegexOption.IGNORE_CASE), "")?.trim()?.takeIf { it.isNotEmpty() }
        return Story(
            id = url, title = title ?: runCatching { java.net.URI(url).host }.cancellable().getOrNull() ?: source, summary = m?.description.orEmpty(),
            url = url, imageUrl = m?.image, category = "", publishedMillis = 0L, source = source, openUrl = openUrl,
        )
    }

    /** Clip details for a /news/videos page. */
    suspend fun video(story: Story): VideoInfo? = runCatching { VideoParser.parse(get(story.url), story.url) }.cancellable().getOrNull()

    /** A playable HLS stream for a clip, trying the media sets BBC's own web and mobile players use. Null if none (geo/format). */
    suspend fun videoStream(versionId: String): String? = withContext(Dispatchers.IO) {
        for (set in listOf("mobile-phone-main", "pc", "iptv-all")) {
            val url = "https://open.live.bbc.co.uk/mediaselector/6/select/version/2.0/mediaset/$set/vpid/$versionId/format/json"
            val hls = runCatching {
                client.newCall(Request.Builder().url(url).header("User-Agent", ua).build()).execute().use { r -> VideoParser.streamFrom(r.body!!.string()) }
            }.cancellable().getOrNull()
            if (hls != null) return@withContext hls
        }
        null
    }

    /**
     * Follows a share.google / search.app link's HTTP redirects (no browser needed: they are plain 301/302s) and
     * returns where it ends up. Stops as soon as it reaches a BBC News address, without loading that page.
     */
    suspend fun resolveShortLink(url: String): String = withContext(Dispatchers.IO) {
        val noFollow = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        var cur = url
        repeat(6) {
            if (DeepLinks.parse(cur) != null) return@withContext cur
            val next = runCatching {
                noFollow.newCall(Request.Builder().url(cur).header("User-Agent", ua).build()).execute().use { r ->
                    if (r.isRedirect) r.header("Location")?.let { loc -> java.net.URI(cur).resolve(loc).toString() } else null
                }
            }.cancellable().getOrNull() ?: return@withContext cur
            cur = next
        }
        cur
    }

    /** Live pages are always fetched fresh (cache only as offline fallback inside get()). */
    suspend fun live(story: Story): List<LivePost> =
        runCatching { LiveParser.parse(get(story.url), story.url) }.cancellable().getOrDefault(emptyList())
}

/**
 * `runCatching` also catches the CancellationException a cancelled coroutine throws, so a cancelled load quietly turned into
 * "nothing found" instead of stopping. Put this between `runCatching { }` and `getOrDefault` / `getOrNull` to let it through.
 */
internal fun <T> Result<T>.cancellable(): Result<T> = onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
