package app.firsthand.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Tune
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.firsthand.data.Categories
import app.firsthand.data.NewsGroups
import app.firsthand.data.Source
import app.firsthand.data.Story
import app.firsthand.data.ReadingTime
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import coil.compose.AsyncImage

private fun ago(ms: Long): String {
    if (ms <= 0) return ""
    val m = ((System.currentTimeMillis() - ms) / 60000).coerceAtLeast(0)
    return if (m < 60) "$m min ago" else if (m < 1440) "${m / 60} h ago" else "${m / 1440} d ago"
}

/** Addresses of stories opened in the reader: their cards are dimmed. */
val LocalReadUrls = compositionLocalOf<Set<String>> { emptySet() }
/** Other publishers' versions of each story, by address (see StoryClusters). */
val LocalAlsoCovered = compositionLocalOf<Map<String, List<Story>>> { emptyMap() }
/** Reading time in minutes of articles already loaded, by address. */
val LocalReadingTimes = compositionLocalOf<Map<String, Int>> { emptyMap() }
/** Opens the reader on a list of stories at an index (used by "Also: ..." on a card). */
val LocalOpenStories = compositionLocalOf<(List<Story>, Int) -> Unit> { { _, _ -> } }

/**
 * A story as a flat card. Usual form: the words on the left, the photo filling the right edge; [big]: the photo across the top.
 */
@Composable
fun StoryCard(s: Story, big: Boolean, onClick: () -> Unit) {
    val read = s.url in LocalReadUrls.current
    Box(Modifier.fillMaxWidth().panel().clickable(onClick = onClick)) {
        if (big) {
            Column {
                s.imageUrl?.let { Photo(it, Modifier.fillMaxWidth().height(190.dp), dim = read) }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { Titles(s, big = true, read = read) }
            }
        } else {
            // The words set the card's height and the photo is laid over the space kept for it. Don't size this with IntrinsicSize: asking
            // a photo for its intrinsic height makes Coil decode it at full size, which filled the graphics memory.
            Column(
                Modifier.fillMaxWidth().heightIn(min = 116.dp).padding(start = 14.dp, top = 13.dp, bottom = 13.dp, end = if (s.imageUrl != null) 126.dp else 14.dp),
            ) { Titles(s, big = false, read = read) }
            s.imageUrl?.let { url ->
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) { Photo(url, Modifier.width(112.dp).fillMaxHeight(), dim = read) }
            }
        }
    }
}

@Composable
private fun Photo(url: String, modifier: Modifier, dim: Boolean = false) =
    if (DiagOff == "photos") Unit else AsyncImage(url, null, modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest).alpha(if (dim) 0.5f else 1f), contentScale = ContentScale.Crop)

/** True while more than one source is in use (BBC News counts): only then do cards say which source a story is from. */
val LocalShowSource = compositionLocalOf { false }

/** Addresses of the stories that came in with the last refresh: their cards say NEW until the next one, or until they are read. */
val LocalNewUrls = compositionLocalOf<Set<String>> { emptySet() }

@Composable
private fun Titles(s: Story, big: Boolean, read: Boolean) {
    val fromHtml = remember(s.url) { s.contentHtml?.let(ReadingTime::ofHtml) }
    val minutes = LocalReadingTimes.current[s.url] ?: fromHtml
    val also = LocalAlsoCovered.current[s.url].orEmpty()
    val c = MaterialTheme.colorScheme
    // Over the headline: who it is from (or the section, when there is only one source), and BREAKING / LIVE / NEW.
    val showSource = LocalShowSource.current
    val top = if (showSource) s.sourceName else s.sectionName
    val isNew = s.url in LocalNewUrls.current && !read
    if (top.isNotBlank() || s.breaking || s.isLive || isNew) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (top.isNotBlank()) Text(top, Modifier.weight(1f, fill = false), color = c.primary, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (s.breaking) Label("BREAKING")
        if (s.isLive) Label("LIVE")
        if (isNew) Label("NEW", c.primary, c.onPrimary)
    }
    Text(
        s.title, Modifier.padding(top = 5.dp, bottom = 7.dp), maxLines = 5, overflow = TextOverflow.Ellipsis, color = if (read) c.onSurfaceVariant else c.onSurface,
        style = if (big) MaterialTheme.typography.titleLarge.copy(lineHeight = 27.sp) else MaterialTheme.typography.titleMedium.copy(lineHeight = 21.sp, letterSpacing = 0.sp),
    )
    val rest = listOf(if (showSource) s.sectionName else "", ago(s.publishedMillis), minutes?.let(ReadingTime::label).orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
    if (rest.isNotEmpty()) Text(rest, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    // The same story from other publishers: tap to read their versions (swipe between them in the reader).
    if (also.isNotEmpty()) {
        val open = LocalOpenStories.current
        val names = also.take(3).joinToString(", ") { it.sourceName } + if (also.size > 3) " +${also.size - 3}" else ""
        Text(
            "Also: $names", Modifier.padding(top = 4.dp).clickable { open(listOf(s) + also, 1) }.padding(vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium, color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SectionLabel(t: String) = Eyebrow(t, Modifier.padding(top = 16.dp, bottom = 2.dp))

/**
 * The lead stories: large photos you swipe between, with the headline over a dark fade. [onHide] hides one from For you (the cards
 * below are swiped away instead; here a sideways swipe turns the page).
 */
@Composable
private fun LeadCarousel(stories: List<Story>, label: (Story) -> String, onHide: ((Story) -> Unit)?, onOpen: (Int) -> Unit) {
    val pager = rememberPagerState { stories.size }
    val scope = rememberCoroutineScope()
    val palette = LocalPalette.current
    val accent = Color(palette.accentOnImage)
    val light = Color(0xFFF6F2EA)
    Box(Modifier.fillMaxWidth().height(310.dp).then(if (DiagOff == "noborder") Modifier.clip(MaterialTheme.shapes.medium) else Modifier.panel())) {
        val page: @Composable (Int) -> Unit = page@{ p ->
            val s = stories.getOrNull(p) ?: return@page
            Box(Modifier.fillMaxSize().clickable { onOpen(p) }) {
                Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(accent.copy(alpha = 0.35f).compositeOver(Color.Black), Color.Black))))
                if (DiagOff != "img") s.imageUrl?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                val fade = if (DiagOff == "two") Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))
                    else Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.2f to Color.Transparent, 0.62f to Color.Black.copy(alpha = 0.72f), 1f to Color.Black.copy(alpha = 0.92f))
                if (DiagOff == "rect") Canvas(Modifier.matchParentSize()) { drawRoundRect(fade, cornerRadius = CornerRadius(2.dp.toPx())) }
                else Box(Modifier.matchParentSize().background(fade))
                Column(Modifier.align(Alignment.BottomStart).padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label(s).uppercase(), color = accent, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.sp))
                        if (s.isLive) Label("LIVE")
                    }
                    Text(s.title, color = light, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp, lineHeight = 30.sp, letterSpacing = (-0.3).sp))
                    Text(
                        listOf(s.sourceName, s.sectionName, ago(s.publishedMillis)).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                        color = light.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val also = LocalAlsoCovered.current[s.url].orEmpty()
                    if (also.isNotEmpty()) {
                        val open = LocalOpenStories.current
                        Text(
                            "Also: " + also.take(3).joinToString(", ") { it.sourceName } + if (also.size > 3) " +${also.size - 3}" else "",
                            Modifier.clickable { open(listOf(s) + also, 1) }.padding(vertical = 4.dp), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                onHide?.let { hide ->
                    Box(Modifier.align(Alignment.TopEnd).size(48.dp).clickable { hide(s) }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.VisibilityOff, "Hide this story", Modifier.size(18.dp), tint = light.copy(alpha = 0.85f))
                    }
                }
            }
        }
        if (DiagOff == "pager") page(0) else HorizontalPager(pager, Modifier.fillMaxSize(), key = { stories.getOrNull(it)?.url ?: it }) { page(it) }
        if (DiagOff != "dots" && stories.size > 1) Row(Modifier.align(Alignment.TopStart).padding(start = 12.dp)) {
            stories.indices.forEach { i ->
                val here = i == pager.currentPage
                val w by animateDpAsState(if (here) 22.dp else 10.dp, label = "dot")
                Box(Modifier.height(48.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show lead story ${i + 1}") { scope.launch { pager.animateScrollToPage(i) } }.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(w, 4.dp).background(if (here) accent else light.copy(alpha = 0.6f)))
                }
            }
        }
    }
}

/** Most read as a sideways row of small numbered cards. */
@Composable
private fun MostReadRow(stories: List<Story>, onOpen: (Int) -> Unit) {
    if (DiagOff == "most") return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = Gutter)) {
        itemsIndexed(stories, key = { _, s -> s.url }) { i, s ->
            val read = s.url in LocalReadUrls.current
            Column(Modifier.width(164.dp).height(232.dp).panel().clickable { onOpen(i) }) {
                Box(Modifier.fillMaxWidth().height(112.dp)) {
                    Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainerHighest))
                    s.imageUrl?.let { Photo(it, Modifier.matchParentSize(), dim = read) }
                    Box(Modifier.align(Alignment.BottomStart).size(38.dp).background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) { Rank(i + 1) }
                }
                Text(s.title, Modifier.padding(12.dp), maxLines = 5, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge.copy(lineHeight = 18.sp, letterSpacing = 0.sp), color = if (read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun Rank(n: Int) = Text("$n", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Light), color = MaterialTheme.colorScheme.primary)

private const val CHIP_BREAKING = "Breaking"
private const val CHIP_MOST_READ = "Most read"

/**
 * For you, with BBC's Breaking and Most read folded in so they need no tab of their own: "All" opens with a few breaking
 * stories (when there are any) above your mix, and the chips under the title narrow it to Breaking, Most read or one topic.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    breaking: List<Story>, mostRead: List<Story>, forYou: List<Story>, bbcOn: Boolean,
    refreshing: Boolean, failed: Boolean, onRefresh: () -> Unit, onOpen: (List<Story>, Int) -> Unit,
    /** The "From everywhere" selection (empty unless Everywhere is switched on). */
    everywhere: List<Story> = emptyList(),
    /** The page title: "For you", or "Everywhere" when the home page is built from publishers worldwide. */
    title: String = "For you",
    /** True on the Everywhere home page (only changes what an empty page says). */
    everywhereHome: Boolean = false,
    hideRead: Boolean = false, onHideRead: (Boolean) -> Unit = {},
    /** Swiping a card away hides it from For you (null: cards can't be swiped). */
    onDismiss: ((Story) -> Unit)? = null,
    onSettings: () -> Unit,
) {
    // Filter chips under the title, like My News: Breaking and Most read (BBC News), then the topics found in For you (shared category names).
    fun topicOf(s: Story) = Categories.sharedName(s.category) ?: s.category.trim()
    val hasBreaking = bbcOn && breaking.isNotEmpty()
    val hasMost = bbcOn && mostRead.isNotEmpty()
    val chips: List<String> = buildList {
        if (hasBreaking) add(CHIP_BREAKING)
        if (hasMost) add(CHIP_MOST_READ)
        addAll(forYou.map(::topicOf).filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key })
    }.distinct()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val sel = picked?.takeIf { it in chips }
    val breakingOnly = sel == CHIP_BREAKING
    val mostOnly = sel == CHIP_MOST_READ
    // The lead carousel: up to three breaking stories, or your top stories when nothing is breaking.
    val breakingShown = when { breakingOnly -> breaking.take(10); sel == null && hasBreaking -> breaking.take(3); else -> emptyList() }.distinctBy { it.url }
    val mostShown = (if (mostOnly) mostRead.take(10) else emptyList()).distinctBy { it.url }
    val mix = (if (sel == null) forYou.filter { f -> breakingShown.none { it.url == f.url } } else if (breakingOnly || mostOnly) emptyList() else forYou.filter { topicOf(it) == sel }).distinctBy { it.url }
    val everywhereShown = (if (sel == null) everywhere.filter { e -> forYou.none { it.url == e.url } && breakingShown.none { it.url == e.url } }.take(6) else emptyList()).distinctBy { it.url }
    val lead = if (breakingShown.isNotEmpty()) breakingShown.take(3) else if (mostOnly) emptyList() else mix.take(if (sel == null) 3 else 1).filter { it.imageUrl != null }
    val leadUrls = lead.map { it.url }.toSet()
    val moreBreaking = breakingShown.filter { it.url !in leadUrls }
    val cards = mix.filter { it.url !in leadUrls }
    val flat = lead + moreBreaking + mostShown + cards + everywhereShown

    // New stories: items are keyed, so a refresh that adds stories above doesn't move what you are reading. When the top story
    // changes while you are scrolled down, a pill offers to jump up to the new ones.
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val topUrl = flat.firstOrNull()?.url
    var seenTop by remember { mutableStateOf(topUrl) }
    var newPill by remember { mutableStateOf(false) }
    LaunchedEffect(topUrl) {
        if (topUrl != null && seenTop != null && topUrl != seenTop && listState.firstVisibleItemIndex > 1) newPill = true
        seenTop = topUrl
    }
    val atTop by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    LaunchedEffect(atTop) { if (atTop) newPill = false }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PullPage(refreshing, failed, (breaking + mostRead + forYou + everywhere).map { it.url }, onRefresh) {
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = barSpace()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "head") {
                    PageHeader(title) {
                        HideReadButton(hideRead, onHideRead)
                        SquareButton(Icons.Filled.Tune, "Settings", onClick = onSettings)
                    }
                }
                if (chips.isNotEmpty()) stickyHeader(key = "tabs") {
                    TextTabs(listOf("All") + chips, if (sel == null) 0 else 1 + chips.indexOf(sel), { i -> picked = if (i == 0) null else chips[i - 1] })
                }
                if (lead.isNotEmpty()) item(key = "lead") {
                    Box(Modifier.padding(horizontal = Gutter).padding(top = 8.dp)) {
                        LeadCarousel(lead, { s -> if (breakingShown.isNotEmpty()) "Breaking now" else if (s.url == lead.first().url) "Top story" else "For you" }, onDismiss) { onOpen(flat, it) }
                    }
                }
                itemsIndexed(moreBreaking, key = { _, s -> "b-${s.url}" }) { i, s -> InGutter { SwipeAway(s, onDismiss) { StoryCard(s, false) { onOpen(flat, lead.size + i) } } } }
                if (mostShown.isNotEmpty()) {
                    item(key = "h-most") { InGutter { SectionLabel("Most read") } }
                    itemsIndexed(mostShown, key = { _, s -> "m-${s.url}" }) { i, s ->
                        InGutter {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(38.dp)) { Rank(i + 1) }
                                Box(Modifier.weight(1f)) { SwipeAway(s, onDismiss) { StoryCard(s, false) { onOpen(flat, lead.size + moreBreaking.size + i) } } }
                            }
                        }
                    }
                }
                if (!breakingOnly && !mostOnly) {
                    if (forYou.isEmpty()) item(key = "empty") {
                        if (refreshing && !everywhereHome) Loading("Loading your stories\u2026") else InGutter {
                            Text(
                                when {
                                    everywhereHome && refreshing -> "Loading stories from publishers everywhere\u2026"
                                    everywhereHome -> "Everywhere builds this page from what you follow. Follow some topics or keywords in My News."
                                    bbcOn -> "Follow topics in My News and they will appear here."
                                    else -> "Nothing to show yet. Add sources (BBC News, local papers, national titles) in Settings > News sources, then follow their sections in My News."
                                },
                                Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (cards.isNotEmpty()) item(key = "h-mix") { InGutter { SectionLabel(sel ?: "Top for you") } }
                    // Most read sits a few cards down, so it breaks up the list instead of ending it.
                    val first = if (sel == null && hasMost) cards.take(4) else cards
                    itemsIndexed(first, key = { _, s -> "f-${s.url}" }) { i, s -> InGutter { SwipeAway(s, onDismiss) { StoryCard(s, false) { onOpen(flat, lead.size + i) } } } }
                    if (sel == null && hasMost) {
                        val most = mostRead.take(10).distinctBy { it.url }
                        item(key = "h-mostrow") { InGutter { SectionLabel("Most read") } }
                        item(key = "mostrow") { MostReadRow(most) { onOpen(most, it) } }
                        if (cards.size > first.size) item(key = "h-more") { InGutter { SectionLabel("More for you") } }
                        itemsIndexed(cards.drop(first.size), key = { _, s -> "f-${s.url}" }) { i, s -> InGutter { SwipeAway(s, onDismiss) { StoryCard(s, false) { onOpen(flat, lead.size + first.size + i) } } } }
                    }
                    if (everywhereShown.isNotEmpty()) {
                        item(key = "h-everywhere") { InGutter { SectionLabel("From everywhere") } }
                        itemsIndexed(everywhereShown, key = { _, s -> "e-${s.url}" }) { i, s ->
                            InGutter { SwipeAway(s, onDismiss) { StoryCard(s, false) { onOpen(flat, lead.size + cards.size + i) } } }
                        }
                    }
                }
            }
            if (newPill) Text(
                "\u2191 New stories",
                Modifier.align(Alignment.TopCenter).padding(top = 58.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.primary)
                    .clickable { newPill = false; scope.launch { listState.animateScrollToItem(0) } }.padding(horizontal = 18.dp, vertical = 11.dp),
                color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

/** The page's side margins, for a list whose tabs and rows run edge to edge. */
@Composable
private fun InGutter(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxWidth().padding(horizontal = Gutter)) { content() }

/** Eye button in a page header: hide stories you have already read (they go at the next refresh), or show them again. */
@Composable
private fun HideReadButton(hideRead: Boolean, onHideRead: (Boolean) -> Unit) {
    SquareButton(if (hideRead) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (hideRead) "Show read stories" else "Hide read stories", on = hideRead) { onHideRead(!hideRead) }
}

/**
 * Swipe a card left or right to hide that story from For you (Undo appears above the bar). Plain card when [onDismiss] is null.
 *
 * Deliberately hard to do by accident: only a clearly sideways drag (twice as far across as down) moves the card, so
 * scrolling leaves it alone; the card has to be dragged [HIDE_AT] of its width before it is ready to go, which a buzz and
 * a "Release to hide" label show; and nothing happens until you let go. Letting go short of that, or flicking, springs it back.
 */
@Composable
private fun SwipeAway(s: Story, onDismiss: ((Story) -> Unit)?, content: @Composable () -> Unit) {
    if (onDismiss == null) { content(); return }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val slop = LocalViewConfiguration.current.touchSlop
    val drag = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    var armed by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(false) }
    Box(
        Modifier.onSizeChanged { width = it.width }.pointerInput(s.url) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (gone) return@awaitEachGesture
                // Work out which way the finger is going before taking the gesture; up/down belongs to the list.
                var dx = 0f; var dy = 0f
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!c.pressed || c.isConsumed) return@awaitEachGesture
                    val d = c.positionChange(); dx += d.x; dy += d.y
                    if (abs(dx) > slop || abs(dy) > slop) {
                        if (abs(dx) > 2 * abs(dy)) { c.consume(); break } else return@awaitEachGesture
                    }
                }
                val threshold = width * HIDE_AT
                var pos = drag.value
                val released = horizontalDrag(down.id) { c ->
                    pos += c.positionChange().x
                    c.consume()
                    scope.launch { drag.snapTo(pos) }
                    val now = width > 0 && abs(pos) >= threshold
                    if (now != armed) {
                        armed = now
                        haptic.performHapticFeedback(if (now) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove)
                    }
                }
                if (released && armed) {
                    gone = true
                    scope.launch { drag.animateTo(if (pos < 0) -width.toFloat() else width.toFloat(), tween(180)); onDismiss(s) }
                } else {
                    armed = false
                    scope.launch { drag.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
                }
            }
        },
    ) {
        if (drag.value != 0f) {
            val toStart = drag.value < 0
            val bg by animateColorAsState(if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface, label = "swipeBg")
            val fg = if (armed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                Modifier.matchParentSize().clip(MaterialTheme.shapes.medium).background(bg).padding(horizontal = 24.dp),
                contentAlignment = if (toStart) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.VisibilityOff, null, tint = fg)
                    Text(if (armed) "Release to hide" else "Hide", style = MaterialTheme.typography.labelLarge, color = fg)
                }
            }
        }
        Box(Modifier.offset { IntOffset(drag.value.roundToInt(), 0) }) { content() }
    }
}

/** How far across (share of the card's width) a card must be dragged before letting go hides it. */
private const val HIDE_AT = 0.45f

/** Favourites: stories saved with the heart in the reader, newest saved first. The heart on a card takes it off the list. */
@Composable
fun FavoritesScreen(stories: List<Story>, onOpen: (List<Story>, Int) -> Unit, onUnfavorite: (Story) -> Unit, onSettings: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = barSpace()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "head") { PageHeader("Favourites") { SquareButton(Icons.Filled.Tune, "Settings", onClick = onSettings) } }
        if (stories.isEmpty()) item {
            InGutter {
                Text(
                    "Nothing saved yet. Tap the heart at the top of any article to keep it here. Saved stories open even when you're offline.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(stories, key = { _, s -> s.url }) { i, s ->
            InGutter {
                StoryCard(s, big = false) { onOpen(stories, i) }
                Box(
                    Modifier.align(Alignment.TopEnd).size(44.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainer).clickable { onUnfavorite(s) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Favorite, "Remove from favourites", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyNewsEditor(selected: List<String>, sources: List<Source>, bbcOn: Boolean, onChange: (List<String>) -> Unit, everywhereOn: Boolean = false, onDone: () -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    val query = q.trim()
    val matches = remember(query, bbcOn) { if (!bbcOn) emptyList() else Categories.catalog.filter { query.isEmpty() || it.name.contains(query, true) || it.group.contains(query, true) } }
    val sourceMatches = remember(query, sources) {
        sources.mapNotNull { s ->
            val feeds = if (query.isEmpty() || s.name.contains(query, true)) s.feeds else s.feeds.filter { it.name.contains(query, true) }
            if (feeds.isEmpty()) null else s to feeds
        }
    }
    val kw = Categories.KW + query.lowercase()
    fun toggle(f: String) = onChange(if (f in selected) selected - f else selected + f)
    fun move(i: Int, d: Int) = onChange(selected.toMutableList().also { it.add(i + d, it.removeAt(i)) })

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = barSpace()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            PageHeader("Edit My News", Modifier.layoutOutset(Gutter)) { SquareButton(Icons.Filled.Check, "Done", onClick = onDone) }
            Text("Follow topics or any keyword. Order sets how your sections and For you are arranged.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search topics or follow a keyword") })
        }
        if (query.isNotEmpty()) {
            item {
                val target = Categories.normalize(kw) // a keyword that names a topic follows the topic
                SolidButton({ toggle(target); q = "" }, Modifier.fillMaxWidth()) {
                    Text(
                        if (target in selected) "Unfollow ${Categories.label(target)}"
                        else if (target != kw) "Follow topic ${Categories.label(target)}" else if (bbcOn) "Follow “$query” (live BBC search)" else "Follow “$query” (matches stories already loaded)",
                    )
                }
            }
            if (everywhereOn) item {
                val ew = Categories.everywhereFollow(query)
                LineButton({ toggle(ew); q = "" }, Modifier.fillMaxWidth()) {
                    Text(if (ew in selected) "Unfollow “$query” everywhere" else "Follow “$query” everywhere (all publishers)")
                }
            }
            if (matches.isEmpty() && sourceMatches.isEmpty()) item { Text("No matching topics.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (selected.isNotEmpty() && query.isEmpty()) {
            item { SectionLabel("Following · ${selected.size}") }
            itemsIndexed(selected) { i, c ->
                Box(Modifier.fillMaxWidth().panel()) {
                    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(Categories.label(c), Modifier.weight(1f))
                        TextButton({ if (i > 0) move(i, -1) }) { Text("↑") }
                        TextButton({ if (i < selected.lastIndex) move(i, 1) }) { Text("↓") }
                        TextButton({ toggle(c) }) { Text("Remove") }
                    }
                }
            }
        }
        matches.groupBy { it.group }.forEach { (group, topics) ->
            item { SectionLabel(group) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    topics.forEach { t -> ChoiceChip(t.name in selected, { toggle(t.name) }, t.name, Modifier.padding(bottom = 8.dp)) }
                }
            }
        }
        sourceMatches.forEach { (src, feeds) ->
            item { SectionLabel(src.name) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    feeds.forEach { f -> ChoiceChip(src.follow(f) in selected, { toggle(src.follow(f)) }, f.name, Modifier.padding(bottom = 8.dp)) }
                }
            }
        }
        if (sources.isEmpty() && query.isEmpty()) item {
            Text("Want local or national papers too? Add publishers in Settings > News sources and their sections appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SearchScreen(
    query: String, pool: List<Story>, hits: Pair<String, List<Story>>,
    onSearch: (String) -> Unit, onOpen: (List<Story>, Int) -> Unit,
    everywhere: Boolean = false, onEverywhere: (Boolean) -> Unit = {}, everywhereAvailable: Boolean = false,
) {
    val q = query.trim().lowercase()
    LaunchedEffect(query) { onSearch(query) }
    val live = hits.second.takeIf { hits.first == query.trim() && q.length >= 2 }
    val waiting = q.length >= 2 && live == null
    val local = remember(q, pool) { if (q.isEmpty()) pool.take(20) else pool.filter { (it.title + " " + it.summary + " " + it.category).lowercase().contains(q) } }
    // BBC search results first, then anything already loaded that matches.
    val results = remember(live, local) { ((live ?: emptyList()) + local).distinctBy { it.url } }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().imePadding(), contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = barSpace()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            PageHeader("Search", Modifier.layoutOutset(Gutter))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (everywhereAvailable) ChoiceChip(everywhere, { onEverywhere(!everywhere) }, "Everywhere")
                Eyebrow(
                    when { q.isEmpty() -> "Recent stories"; waiting -> "Searching…"; else -> "${results.size} results" },
                )
            }
        }
        if (everywhereAvailable && everywhere && q.isEmpty()) item { Text("Everywhere also searches other publishers worldwide, in your language (via Google News and Bing News). Hide a publisher or topic in Settings > Blocking.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(results) { i, s -> StoryCard(s, false) { onOpen(results, i) } }
    }
}

/** My News: followed topics in the user's order (like the BBC app). Pencil opens the editor. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MyNewsScreen(
    selected: List<String>, topics: Map<String, List<Story>>, sources: List<Source>, bbcOn: Boolean,
    onChange: (List<String>) -> Unit, onOpen: (List<Story>, Int) -> Unit,
    everywhereOn: Boolean = false,
    hideRead: Boolean = false, onHideRead: (Boolean) -> Unit = {},
    refreshing: Boolean = false, failed: Boolean = false, onRefresh: () -> Unit = {},
    onSettings: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) } // null = all sections
    if (editing || selected.isEmpty()) {
        MyNewsEditor(selected, sources, bbcOn, onChange, everywhereOn) { editing = false }
        return
    }
    // Follows in the same shared category (BBC Tech + Sky Technology) are one group, merged newest first.
    val groups = remember(selected, topics) { NewsGroups.build(selected, topics) }
    val active = groups.firstOrNull { it.key == filter }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PullPage(refreshing, failed, groups.flatMap { g -> g.stories.map { it.url } }, onRefresh) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = barSpace()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "head") {
                    PageHeader("My News") {
                        HideReadButton(hideRead, onHideRead)
                        SquareButton(Icons.Filled.Edit, "Edit My News") { editing = true }
                        SquareButton(Icons.Filled.Tune, "Settings", onClick = onSettings)
                    }
                }
                stickyHeader(key = "tabs") {
                    TextTabs(listOf("All") + groups.map { it.title }, if (active == null) 0 else 1 + groups.indexOfFirst { it.key == active.key }, { i -> filter = if (i == 0) null else groups[i - 1].key })
                }
                val shown = if (active != null) listOf(active) else groups
                shown.forEach { g ->
                    val stories = g.stories
                    val list = if (active != null) stories else stories.take(4)
                    item(key = "h-${g.key}") {
                        Row(Modifier.padding(horizontal = Gutter).heightIn(min = 44.dp), verticalAlignment = Alignment.Bottom) {
                            Eyebrow(g.title, Modifier.weight(1f).padding(bottom = 2.dp))
                            if (active == null && stories.size > 4) Text(
                                "See all", Modifier.clickable { filter = g.key }.padding(start = 16.dp, top = 12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    if (list.isEmpty()) item(key = "e-${g.key}") {
                        if (refreshing) Loading() else InGutter { Text("Nothing loaded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    itemsIndexed(list, key = { _, s -> "${g.key}|${s.url}" }) { i, s -> InGutter { StoryCard(s, big = i == 0 && active != null) { onOpen(list, i) } } }
                }
            }
        }
    }
}

/** Lets a full-width child ignore its list's side padding ([by] on each side). */
private fun Modifier.layoutOutset(by: androidx.compose.ui.unit.Dp): Modifier = this.layout { m, c ->
    val px = by.roundToPx()
    val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * px, maxWidth = c.maxWidth + 2 * px))
    layout(c.maxWidth, p.height) { p.place(-px, 0) }
}
