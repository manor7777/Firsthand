package app.firsthand.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import android.webkit.WebView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.firsthand.platform.ExternalBrowser
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import app.firsthand.data.Block
import app.firsthand.data.Author
import app.firsthand.data.ArticleInfo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import app.firsthand.data.Categories
import app.firsthand.data.DeepLinks
import app.firsthand.data.TopicRef
import app.firsthand.data.LivePost
import kotlinx.coroutines.delay
import app.firsthand.data.Story
import android.content.Context
import androidx.compose.ui.unit.isSpecified
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import app.firsthand.data.BlockScope
import app.firsthand.data.Blocking
import coil.compose.AsyncImage
import app.firsthand.data.ReadingTime
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Stop
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Native article reader: swipe left/right between stories in the list you opened it from. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArticlePager(
    stories: List<Story>, start: Int, blocks: Map<String, List<Block>>,
    load: (Story) -> Unit, live: Map<String, List<LivePost>>, loadLive: (Story) -> Unit,
    topics: Map<String, List<TopicRef>>, follows: List<String>,
    video: VideoSupport, info: Map<String, ArticleInfo>, onAuthor: (Author) -> Unit, onTopic: (TopicRef) -> Unit,
    isTop: Boolean, onClose: () -> Unit, onBlockKeyword: (String, BlockScope) -> String?,
    favorites: Set<String> = emptySet(), onFavorite: (Story) -> Unit = {},
    /** Called for each story shown, so its card can be marked as read. */
    onRead: (Story) -> Unit = {},
    /** Loads an article again after it failed (offline, timeout). */
    retry: (Story) -> Unit = {},
) {
    BackHandler(enabled = isTop, onBack = onClose)
    val pager = rememberPagerState(start) { stories.size }
    val ctx = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(pager.currentPage, isTop) { if (isTop) stories.getOrNull(pager.currentPage)?.let(onRead) }
    // Listen: the phone's own text-to-speech reads the story on screen; swiping to another story stops it.
    val speaker = remember { Speaker(ctx) }
    DisposableEffect(Unit) { onDispose { speaker.shutdown() } }
    LaunchedEffect(pager.currentPage) { speaker.stop() }
    // Selected text can be copied, shared or blocked as a keyword; the menu hands the text here.
    var blockText by remember { mutableStateOf<String?>(null) }
    val toolbar = remember(view) { FirsthandTextToolbar(view) { blockText = it } }
    // A tapped picture opens full screen (pinch to zoom, save), along with the story's other pictures.
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    val current = stories[pager.currentPage.coerceIn(0, stories.lastIndex)]
    val read = remember { mutableStateMapOf<Int, Float>() } // how far down each page is, 0..1
    CompositionLocalProvider(LocalTextToolbar provides toolbar, LocalOpenImage provides { viewing = it }) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            val saved = current.url in favorites
            ReaderBar(
                "${pager.currentPage + 1} / ${stories.size}", { read[pager.currentPage] ?: 0f }, onClose,
                speaking = speaker.speaking, onListen = { if (speaker.speaking) speaker.stop() else speaker.speak(spokenText(current, blocks[current.url])) },
                saved = saved, onFavorite = { onFavorite(current) }, onShare = { shareStory(ctx, current) },
            )
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 1) { p ->
                val s = stories[p]
                LaunchedEffect(s.url) { if (DeepLinks.parse(s.url) is DeepLinks.Link.Video) video.load(s) else load(s) }
                CompositionLocalProvider(LocalPageVisible provides (pager.currentPage == p && isTop), LocalPageUrl provides s.url) {
                SelectionContainer {
                    when {
                        s.isLive -> LivePage(s, live[s.url], loadLive, pager.currentPage == p)
                        DeepLinks.parse(s.url) is DeepLinks.Link.Video ->
                            VideoPage(s, video, pager.currentPage == p && isTop, follows, onTopic)
                        else -> ArticlePage(s, blocks[s.url], topics[s.url].orEmpty(), follows, info[s.url], onAuthor, onTopic, onProgress = { read[p] = it }) { retry(s) }
                    }
                }
                }
            }
        }
        viewing?.let { url -> ImageViewer(storyImages(current, blocks[current.url], live[current.url]), url, current, enabled = isTop) { viewing = null } }
    }
    }
    blockText?.let { raw ->
        val term = Blocking.clean(raw)
        var scope by remember(raw) { mutableStateOf(BlockScope.Subject) }
        var error by remember(raw) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { blockText = null },
            title = { Text(if (term != null) "Block \u201C$term\u201D?" else "Can't block that") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (term == null) Text("Select a word or short phrase (2 to 60 characters).")
                    else {
                        Text("Hide stories about it:")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BlockScope.entries.forEach { sc -> ChoiceChip(scope == sc, { scope = sc }, sc.label) }
                        }
                        Text(
                            if (scope == BlockScope.Subject) "Subject: it's in the headline or topic tags, so the story is about it."
                            else "Story: it appears anywhere in the headline, summary or tags, even in passing.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = {
                if (term != null) TextButton({
                    val message = onBlockKeyword(term, scope)
                    if (message == null) { blockText = null; Toast.makeText(ctx, "Blocked \u201C$term\u201D (see Settings > Blocked keywords)", Toast.LENGTH_LONG).show() }
                    else error = message
                }) { Text("Block") }
            },
            dismissButton = { TextButton({ blockText = null }) { Text("Cancel") } },
        )
    }
}

/** The reader's docked top bar: back, place in the list, listen, save, share, and a thin line showing how far down the story you are. */
@Composable
private fun ReaderBar(
    place: String, progress: () -> Float, onClose: () -> Unit, speaking: Boolean, onListen: () -> Unit,
    saved: Boolean, onFavorite: () -> Unit, onShare: () -> Unit,
) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().background(Color(LocalPalette.current.bar)).drawBehind {
            drawRect(line, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
            drawRect(accent, Offset(0f, size.height - 2.dp.toPx()), Size(size.width * progress(), 2.dp.toPx()))
        }.statusBarsPadding().padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SquareButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onClose)
        Text(place, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        SquareButton(if (speaking) Icons.Filled.Stop else Icons.Filled.Headphones, if (speaking) "Stop reading aloud" else "Listen", on = speaking, onClick = onListen)
        SquareButton(if (saved) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (saved) "Remove from favourites" else "Add to favourites", on = saved, onClick = onFavorite)
        SquareButton(Icons.Filled.Share, "Share link", onClick = onShare)
    }
}

/** Opens a picture of the story full screen; provided by [ArticlePager]. */
internal val LocalOpenImage = compositionLocalOf<(String) -> Unit> { {} }

/** A picture that opens full screen when tapped. */
@Composable
private fun TapImage(url: String, caption: String?, modifier: Modifier, scale: ContentScale) {
    val open = LocalOpenImage.current
    AsyncImage(url, caption, modifier.clickable(onClickLabel = "View picture") { open(url) }, contentScale = scale)
}

/** Width over height of pictures already seen, so one scrolled back to takes its place at once. */
private val pictureShapes = android.util.LruCache<String, Float>(200)

/**
 * A picture in the body of a story. Its space is kept before it has loaded (most news photos are 16:9, and it is corrected once
 * the real shape is known): a picture with no height until it arrives shoves the text down while you scroll.
 */
@Composable
private fun BodyImage(url: String, caption: String?) {
    val open = LocalOpenImage.current
    var shape by remember(url) { mutableFloatStateOf(pictureShapes.get(url) ?: (16f / 9f)) }
    AsyncImage(
        url, caption,
        Modifier.fillMaxWidth().aspectRatio(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = "View picture") { open(url) },
        contentScale = ContentScale.Fit,
        onSuccess = {
            val d = it.result.drawable
            if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                shape = d.intrinsicWidth.toFloat() / d.intrinsicHeight
                pictureShapes.put(url, shape)
            }
        },
    )
}

/** The lead picture shown at the top of a story, given its text: none when it opens with a video. */
private fun heroOf(s: Story, blocks: List<Block>?): String? =
    if (blocks?.firstOrNull() is Block.Video) null else (leadDuplicate(s.imageUrl, blocks)?.value as? Block.Image)?.url ?: s.imageUrl

/** Every picture in a story with its caption, in reading order, for the full-screen viewer. */
internal fun storyImages(s: Story, blocks: List<Block>?, posts: List<LivePost>?): List<Block.Image> {
    val body = (blocks.orEmpty() + posts.orEmpty().flatMap { it.blocks }).filterIsInstance<Block.Image>()
    val hero = heroOf(s, blocks)?.takeIf { h -> !s.isLive && body.none { it.url == h } }?.let { Block.Image(it, null) }
    return (listOfNotNull(hero) + body).distinctBy { it.url }
}

/** How far down [this] list is, 0 to 1, counting part-scrolled rows so it moves smoothly. */
private fun LazyListState.progress(): Float {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0f
    if (!canScrollForward) return if (canScrollBackward) 1f else 0f
    val end = info.visibleItemsInfo.last()
    val top = first.index + (info.viewportStartOffset - first.offset).toFloat() / first.size.coerceAtLeast(1)
    val left = info.totalItemsCount - end.index - 1 + (end.offset + end.size - info.viewportEndOffset).toFloat() / end.size.coerceAtLeast(1)
    return (top / (top + left).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
}

/** Shares the story's headline and link through Android's share sheet. */
private fun shareStory(ctx: Context, s: Story) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, s.title).putExtra(Intent.EXTRA_TEXT, "${s.title}\n${s.url}")
    runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArticlePage(
    s: Story, blocks: List<Block>?, topics: List<TopicRef>, follows: List<String>,
    info: ArticleInfo?, onAuthor: (Author) -> Unit, onTopic: (TopicRef) -> Unit,
    onProgress: (Float) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val rs = LocalReaderStyle.current
    // The lead photo usually appears twice: as the story's image (feed thumbnail, or BBC's "BBC NEWS"-branded share image
    // for links) and as the first body image. Match them by file ID and show it once, preferring the clean body copy.
    val dup = leadDuplicate(s.imageUrl, blocks)
    val lead = blocks?.firstOrNull() as? Block.Video
    val hero = heroOf(s, blocks)
    val list = rememberLazyListState()
    val report by rememberUpdatedState(onProgress)
    LaunchedEffect(list) { snapshotFlow { list.progress() }.collect { report(it) } }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 48.dp)) {
        item {
            if (lead != null) VideoBlockView(lead, s.url)
            else hero?.let { TapImage(it, null, Modifier.fillMaxWidth().height(240.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest), ContentScale.Crop) }
        }
        item {
            Column(Modifier.padding(20.dp, 18.dp, 20.dp, 4.dp)) {
                Text(listOf(s.sourceName, s.sectionName).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                Text(s.title, Modifier.padding(top = 8.dp), style = rs.apply(MaterialTheme.typography.headlineMedium.copy(letterSpacing = (-0.4).sp), body = false))
                info?.authors?.forEach { a -> BylineRow(a) { onAuthor(a) } }
                val minutes = blocks?.let(ReadingTime::ofBlocks)?.let(ReadingTime::label)
                listOfNotNull(dateLine(info), minutes).joinToString(" \u00B7 ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
        when {
            blocks == null -> item { Loading() }
            blocks.isEmpty() -> item {
                // Parser found nothing (page format changed or offline): show the RSS summary and a link out.
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.summary, style = MaterialTheme.typography.bodyLarge)
                    Text(if (info?.paywalled == true) "This story is behind the publisher's paywall." else "Full text isn't available in-app for this story. If you were offline, try again.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SolidButton({ ExternalBrowser.open(ctx, s.openUrl ?: s.url) }) { Text("Open original") }
                        if (info?.paywalled != true) LineButton(onRetry) { Text("Try again") }
                    }
                }
            }
            else -> {
                val body = if (lead != null) blocks.drop(1) else if (dup == null) blocks else blocks.filterIndexed { i, _ -> i != dup.index }
                (dup?.value as? Block.Image)?.caption?.let { cap ->
                    item { Text(cap, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(body) { b -> BlockView(b) }
            }
        }
        if (topics.isNotEmpty()) item { TopicChips(topics, follows, onTopic) }
    }
}

/** BBC image file ID: the last path segment without extensions, the same across sizes, .webp copies and branded variants. */
internal fun imageKey(u: String) = u.substringBefore('?').substringAfterLast('/').substringBefore('.')

/** The body image (in the first few blocks) that is the same photo as the story's lead image, if any. */
internal fun leadDuplicate(lead: String?, blocks: List<Block>?): IndexedValue<Block>? {
    if (lead.isNullOrBlank() || blocks == null) return null
    val k = imageKey(lead).takeIf { it.length >= 8 }
    val byId = k?.let { blocks.withIndex().firstOrNull { (i, b) -> i < 4 && b is Block.Image && imageKey(b.url) == k } }
    if (byId != null) return byId
    // Some stories carry the same photo under a different file ID in the feed and the page. A body that opens
    // straight with an image is BBC's lead photo again, so treat it as the duplicate.
    return blocks.firstOrNull()?.takeIf { it is Block.Image }?.let { IndexedValue(0, it) }
}

/** Topic tags: tap opens the topic's page (follow from there); a tick marks topics you already follow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TopicChips(topics: List<TopicRef>, follows: List<String>, onOpen: (TopicRef) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Eyebrow("Related topics")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            topics.forEach { t ->
                val followed = Categories.topicFollow(t.id, t.name) in follows
                TagChip(t.name, followed, Modifier.padding(bottom = 8.dp)) { onOpen(t) }
            }
        }
    }
}

/** "Michael Race · Business reporter": tappable, opens that writer's page. */
@Composable
internal fun BylineRow(a: Author, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, border = hairline(),
        modifier = Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(a.name, style = MaterialTheme.typography.titleMedium)
                a.role?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Articles by ${a.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "18 Nov 2026, 07:15 · Updated 7 hours ago" in the phone's time zone; null without dates. */
internal fun dateLine(info: ArticleInfo?): String? {
    fun instant(s: String?) = s?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
    val p = instant(info?.published) ?: return null
    val u = instant(info?.updated)
    val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(java.time.ZoneId.systemDefault())
    val updated = if (u != null && java.time.Duration.between(p, u).toMinutes() >= 5) " · Updated ${relative(u)}" else ""
    return fmt.format(p) + updated
}

private fun relative(t: java.time.Instant): String {
    val m = java.time.Duration.between(t, java.time.Instant.now()).toMinutes().coerceAtLeast(0)
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 1440 -> "${m / 60} hour${if (m / 60 == 1L) "" else "s"} ago"
        else -> "${m / 1440} day${if (m / 1440 == 1L) "" else "s"} ago"
    }
}

/** Opens a tapped link inside the reader (BBC pages) or the browser; provided by AppRoot. */
internal val LocalPageUrl = compositionLocalOf { "" }
internal val LocalOpenLink = compositionLocalOf<(String) -> Unit> { {} }

/** Reader text settings (Settings > General > Reader text): size and line spacing as factors, and serif or sans. */
data class ReaderStyle(val scale: Float = 1f, val spacing: Float = 1.2f, val serif: Boolean = false) {
    /** [base] at the chosen size and font; body text also gets the chosen line spacing. */
    fun apply(base: androidx.compose.ui.text.TextStyle, body: Boolean = true): androidx.compose.ui.text.TextStyle = base.copy(
        // Unspecified sizes can't be multiplied (it throws), so those are left as they are.
        fontSize = if (base.fontSize.isSpecified) base.fontSize * scale else base.fontSize,
        lineHeight = if (!base.lineHeight.isSpecified) base.lineHeight else if (body) base.lineHeight * (scale * spacing) else base.lineHeight * scale,
        fontFamily = if (serif) androidx.compose.ui.text.font.FontFamily.Serif else base.fontFamily,
    )
}
val LocalReaderStyle = compositionLocalOf { ReaderStyle() }

@Composable
internal fun BlockView(b: Block) {
    val pad = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
    val rs = LocalReaderStyle.current
    when (b) {
        is Block.Paragraph -> Text(b.text, pad, style = rs.apply(MaterialTheme.typography.bodyLarge))
        is Block.Link -> {
            val open = LocalOpenLink.current
            Text(
                b.text, pad.clickable { open(b.url) }, color = MaterialTheme.colorScheme.primary,
                style = rs.apply(MaterialTheme.typography.bodyLarge).copy(textDecoration = TextDecoration.Underline),
            )
        }
        is Block.Heading -> Text(b.text, pad.padding(top = 10.dp), style = rs.apply(MaterialTheme.typography.titleLarge, body = false).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium))
        is Block.Quote -> Text(b.text, pad, style = rs.apply(MaterialTheme.typography.titleMedium), color = MaterialTheme.colorScheme.primary)
        is Block.Image -> Column(Modifier.padding(vertical = 8.dp)) {
            BodyImage(b.url, b.caption)
            b.caption?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        is Block.Embed -> if (b.url.startsWith("https://www.instagram.com/")) InstagramEmbed(b.url) else InlineEmbed(b.url)
        is Block.Video -> VideoBlockView(b, LocalPageUrl.current)
    }
}

/** Borderless inline WebView for interactive/unknown blocks. Best-effort: not every BBC widget will work. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InlineEmbed(url: String) {
    AndroidView(
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true; setBackgroundColor(0)
                // A dead renderer would otherwise take the whole app down with it.
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean = true
                }
                loadUrl(url)
            }
        },
        modifier = Modifier.fillMaxWidth().height(420.dp).padding(vertical = 8.dp),
    )
}

/** An Instagram post (its /embed/ page) inline; taps on anything but the post itself open outside the frame. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InstagramEmbed(url: String) {
    val open = LocalOpenLink.current
    AndroidView(
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true; setBackgroundColor(0)
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean = true
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                        val u = request.url.toString()
                        if (u.startsWith(url.substringBefore("/embed/"))) return false
                        if (request.hasGesture()) open(u)
                        return true
                    }
                }
                loadUrl(url)
            }
        },
        modifier = Modifier.fillMaxWidth().height(640.dp).padding(vertical = 8.dp),
    )
}

/** Native live timeline: pinned posts first, newest next, re-polled every 30s while this page is on screen. */
@Composable
private fun LivePage(s: Story, posts: List<LivePost>?, loadLive: (Story) -> Unit, visible: Boolean) {
    val ctx = LocalContext.current
    LaunchedEffect(s.url, visible) {
        if (!visible) return@LaunchedEffect
        while (true) { loadLive(s); delay(30_000) }
    }
    when {
        posts == null -> Loading()
        posts.isEmpty() -> Column(Modifier.fillMaxSize().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Format not recognised or nothing posted yet: keep it native (no website inside the app) and offer the original.
            Text(s.title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineSmall)
            if (s.summary.isNotBlank()) Text(s.summary, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge)
            Text("Live updates can't be shown in the app right now.", Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            SolidButton({ ExternalBrowser.open(ctx, s.openUrl ?: s.url) }, Modifier.padding(horizontal = 20.dp)) { Text("Open original") }
        }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(s.title, style = MaterialTheme.typography.headlineSmall)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("LIVE")
                    Text("Updates every 30 s", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(posts, key = { it.id }) { p ->
                Box(Modifier.fillMaxWidth().panel()) {
                    Column(Modifier.padding(14.dp)) {
                        Text((if (p.pinned) "PINNED · " else "") + (if (p.breaking) "BREAKING · " else "") + (p.time ?: ""), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        p.title?.let { Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
                        p.blocks.forEach { b -> BlockView(b) }
                    }
                }
            }
        }
    }
}

/** What Listen reads for a story: headline, then the article text (or the summary when there is no text). */
internal fun spokenText(s: Story, blocks: List<Block>?): List<String> {
    val body = blocks.orEmpty().mapNotNull { b ->
        when (b) {
            is Block.Paragraph -> b.text
            is Block.Heading -> b.text
            is Block.Quote -> b.text
            else -> null
        }
    }
    return listOf(s.title) + body.ifEmpty { listOf(s.summary) }.filter { it.isNotBlank() }
}

/**
 * Reads text aloud with the phone's own text-to-speech engine (nothing is sent anywhere). The engine starts up on first use;
 * text asked for before it is ready is spoken once it is. Long articles are sent in pieces the engine accepts.
 */
private class Speaker(ctx: Context) {
    var speaking by mutableStateOf(false)
        private set
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var ready = false
    private var pending: List<String>? = null
    private val tts: TextToSpeech = TextToSpeech(ctx.applicationContext) { status ->
        main.post {
            ready = status == TextToSpeech.SUCCESS
            val p = pending; pending = null
            if (p != null) { if (ready) start(p) else speaking = false }
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == LAST) main.post { speaking = false } }
            override fun onError(utteranceId: String?) { main.post { speaking = false } }
        })
    }

    fun speak(parts: List<String>) {
        speaking = true
        if (ready) start(parts) else pending = parts
    }

    private fun start(parts: List<String>) {
        tts.stop()
        val chunks = chunks(parts, TextToSpeech.getMaxSpeechInputLength() - 100)
        if (chunks.isEmpty()) { speaking = false; return }
        chunks.forEachIndexed { i, c ->
            tts.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, if (i == chunks.lastIndex) LAST else "part$i")
        }
    }

    fun stop() { pending = null; if (ready) tts.stop(); speaking = false }

    fun shutdown() { runCatching { tts.stop(); tts.shutdown() } }

    companion object {
        private const val LAST = "last"

        /** Joins paragraphs into pieces of at most [max] characters, splitting a too-long paragraph at sentence ends. */
        fun chunks(parts: List<String>, max: Int): List<String> {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            fun flush() { if (cur.isNotBlank()) out += cur.toString().trim(); cur.clear() }
            for (p in parts.flatMap { para -> if (para.length <= max) listOf(para) else para.split(Regex("(?<=[.!?])\\s+")).flatMap { it.chunked(max) } }) {
                if (cur.length + p.length + 2 > max) flush()
                cur.append(p).append("\n\n")
            }
            flush()
            return out
        }
    }
}
