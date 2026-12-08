package app.firsthand.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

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

@Composable
fun StoryCard(s: Story, big: Boolean, rank: Int? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val read = s.url in LocalReadUrls.current
    Card(
        onClick = onClick, shape = shape, modifier = Modifier.fillMaxWidth().alpha(if (read) 0.6f else 1f),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        if (big) {
            Column {
                s.imageUrl?.let { AsyncImage(it, null, Modifier.fillMaxWidth().height(180.dp), contentScale = ContentScale.Crop) }
                Column(Modifier.padding(14.dp)) { Titles(s, MaterialTheme.typography.titleLarge) }
            }
        } else {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                rank?.let { Text("$it", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(30.dp)) }
                Column(Modifier.weight(1f)) { Titles(s, MaterialTheme.typography.titleMedium) }
                s.imageUrl?.let { AsyncImage(it, null, Modifier.size(84.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop) }
            }
        }
    }
}

/** True while more than one source is in use (BBC News counts): only then do cards say which source a story is from. */
val LocalShowSource = compositionLocalOf { false }

@Composable
private fun Titles(s: Story, style: androidx.compose.ui.text.TextStyle) {
    val fromHtml = remember(s.url) { s.contentHtml?.let(ReadingTime::ofHtml) }
    val minutes = LocalReadingTimes.current[s.url] ?: fromHtml
    val also = LocalAlsoCovered.current[s.url].orEmpty()
    Text(s.title, style = style, fontWeight = FontWeight.SemiBold, maxLines = 4, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(6.dp))
    // Pills say what and who: BREAKING / LIVE when flagged, then the source on every story ("BBC News", "Mirror"),
    // then the section and age as plain text, which gives way (ellipsis) when the row is full.
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (s.breaking) Pill("BREAKING", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        if (s.isLive) Pill("LIVE", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        if (LocalShowSource.current) Pill(s.sourceName, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        val rest = listOf(s.sectionName, ago(s.publishedMillis), minutes?.let(ReadingTime::label).orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
        if (rest.isNotEmpty()) Text(
            rest, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    // The same story from other publishers: tap to read their versions (swipe between them in the reader).
    if (also.isNotEmpty()) {
        val open = LocalOpenStories.current
        val names = also.take(3).joinToString(", ") { it.sourceName } + if (also.size > 3) " +${also.size - 3}" else ""
        Text(
            "Also: $names", Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { open(listOf(s) + also, 1) }.padding(vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Pill(text: String, container: androidx.compose.ui.graphics.Color, content: androidx.compose.ui.graphics.Color) {
    Surface(shape = RoundedCornerShape(50), color = container, contentColor = content) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun SectionLabel(t: String) =
    Text(t.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp))

private const val CHIP_BREAKING = "Breaking"
private const val CHIP_MOST_READ = "Most read"

/**
 * For you, with BBC's Breaking and Most read folded in so they need no tab of their own: "All" opens with a few breaking
 * stories (when there are any) above your mix, and the chips under the title narrow it to Breaking, Most read or one topic.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    hz: HazeState, breaking: List<Story>, mostRead: List<Story>, forYou: List<Story>, bbcOn: Boolean,
    refreshing: Boolean, onRefresh: () -> Unit, onOpen: (List<Story>, Int) -> Unit,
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
    val view = LocalView.current
    val state = rememberPullToRefreshState()
    LaunchedEffect(state.distanceFraction >= 1f) { if (state.distanceFraction >= 1f) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }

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
    val breakingShown = when { breakingOnly -> breaking.take(10); sel == null && hasBreaking -> breaking.take(3); else -> emptyList() }.distinctBy { it.url }
    val mostShown = (if (mostOnly) mostRead.take(10) else emptyList()).distinctBy { it.url }
    val mix = (if (sel == null) forYou.filter { f -> breakingShown.none { it.url == f.url } } else if (breakingOnly || mostOnly) emptyList() else forYou.filter { topicOf(it) == sel }).distinctBy { it.url }
    val everywhereShown = (if (sel == null) everywhere.filter { e -> forYou.none { it.url == e.url } && breakingShown.none { it.url == e.url } }.take(6) else emptyList()).distinctBy { it.url }
    val flat = breakingShown + mostShown + mix + everywhereShown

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

    GlassHeaderPage(
        hz,
        header = {
            PageHeaderRow(title, Modifier.padding(horizontal = 12.dp)) {
                HideReadButton(hideRead, onHideRead)
                IconButton(onSettings) { Icon(Icons.Filled.Settings, "Settings") }
            }
            if (chips.isNotEmpty()) ChipRow(hz, listOf("All") + chips, if (sel == null) 0 else 1 + chips.indexOf(sel), { i -> picked = if (i == 0) null else chips[i - 1] })
        },
        overlay = { headerH ->
            if (newPill) Box(Modifier.fillMaxWidth().padding(top = headerH + 8.dp), contentAlignment = Alignment.TopCenter) {
                Box(
                    Modifier.glass(hz).tap { newPill = false; scope.launch { listState.animateScrollToItem(0) } }.padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text("\u2191 New stories", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
            }
        },
    ) { headerH ->
        PullToRefreshBox(
            isRefreshing = refreshing, onRefresh = onRefresh, state = state, modifier = Modifier.fillMaxSize().haze(hz),
            indicator = {
                PullToRefreshDefaults.Indicator(state, refreshing, Modifier.align(Alignment.TopCenter).padding(top = headerH))
            },
        ) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = headerH + 4.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (breakingShown.isNotEmpty()) {
                    item(key = "h-breaking") { SectionLabel("Breaking now") }
                    itemsIndexed(breakingShown, key = { _, s -> "b-${s.url}" }) { i, s -> SwipeAway(s, onDismiss) { StoryCard(s, big = i == 0) { onOpen(flat, i) } } }
                }
                if (mostShown.isNotEmpty()) {
                    item(key = "h-most") { SectionLabel("Most read") }
                    itemsIndexed(mostShown, key = { _, s -> "m-${s.url}" }) { i, s -> SwipeAway(s, onDismiss) { StoryCard(s, false, rank = i + 1) { onOpen(flat, i) } } }
                }
                if (!breakingOnly && !mostOnly) {
                    item(key = "h-mix") { SectionLabel("Top for you") }
                    if (forYou.isEmpty()) item(key = "empty") {
                        Text(
                            when {
                                everywhereHome && refreshing -> "Loading stories from publishers everywhere\u2026"
                                everywhereHome -> "Everywhere builds this page from what you follow. Follow some topics or keywords in My News."
                                bbcOn -> "Follow topics in My News and they will appear here."
                                else -> "Nothing to show yet. Add sources (BBC News, local papers, national titles) in Settings > News sources, then follow their sections in My News."
                            },
                            Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    itemsIndexed(mix, key = { _, s -> "f-${s.url}" }) { i, s ->
                        SwipeAway(s, onDismiss) { StoryCard(s, big = i == 0 && breakingShown.isEmpty()) { onOpen(flat, breakingShown.size + i) } }
                    }
                    if (everywhereShown.isNotEmpty()) {
                        item(key = "h-everywhere") { SectionLabel("From everywhere") }
                        itemsIndexed(everywhereShown, key = { _, s -> "e-${s.url}" }) { i, s ->
                            SwipeAway(s, onDismiss) { StoryCard(s, false) { onOpen(flat, breakingShown.size + mix.size + i) } }
                        }
                    }
                }
            }
        }
    }
}

/** Eye button in a page header: hide stories you have already read (they go at the next refresh), or show them again. */
@Composable
private fun HideReadButton(hideRead: Boolean, onHideRead: (Boolean) -> Unit) {
    IconButton({ onHideRead(!hideRead) }) {
        Icon(
            if (hideRead) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            if (hideRead) "Show read stories" else "Hide read stories",
            tint = if (hideRead) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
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
            val bg by animateColorAsState(if (armed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, label = "swipeBg")
            val fg = if (armed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                Modifier.matchParentSize().clip(RoundedCornerShape(20.dp)).background(bg).padding(horizontal = 24.dp),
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
fun FavoritesScreen(hz: HazeState, stories: List<Story>, onOpen: (List<Story>, Int) -> Unit, onUnfavorite: (Story) -> Unit, onSettings: () -> Unit) {
    GlassHeaderPage(hz, header = {
        PageHeaderRow("Favourites", Modifier.padding(horizontal = 12.dp)) { IconButton(onSettings) { Icon(Icons.Filled.Settings, "Settings") } }
    }) { headerH ->
        LazyColumn(
            Modifier.fillMaxSize().haze(hz),
            contentPadding = PaddingValues(14.dp, headerH + 4.dp, 14.dp, 110.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (stories.isEmpty()) item {
                Text(
                    "Nothing saved yet. Tap the heart at the top of any article to keep it here. Saved stories open even when you're offline.",
                    Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemsIndexed(stories, key = { _, s -> s.url }) { i, s ->
                Box {
                    StoryCard(s, big = false) { onOpen(stories, i) }
                    IconButton({ onUnfavorite(s) }, Modifier.align(Alignment.TopEnd)) {
                        Icon(Icons.Filled.Favorite, "Remove from favourites", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyNewsEditor(hz: HazeState, selected: List<String>, sources: List<Source>, bbcOn: Boolean, onChange: (List<String>) -> Unit, everywhereOn: Boolean = false, onDone: () -> Unit) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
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
        Modifier.fillMaxSize().imePadding().haze(hz),
        contentPadding = PaddingValues(18.dp, top + 16.dp, 18.dp, 110.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Edit My News", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                IconButton(onDone) { Icon(Icons.Filled.Check, "Done") }
            }
            Text("Follow topics or any keyword. Order sets how your sections and For you are arranged.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search topics or follow a keyword") }, shape = RoundedCornerShape(28.dp))
        }
        if (query.isNotEmpty()) {
            item {
                val target = Categories.normalize(kw) // a keyword that names a topic follows the topic
                FilledTonalButton({ toggle(target); q = "" }, Modifier.fillMaxWidth()) {
                    Text(
                        if (target in selected) "Unfollow ${Categories.label(target)}"
                        else if (target != kw) "Follow topic ${Categories.label(target)}" else if (bbcOn) "Follow “$query” (live BBC search)" else "Follow “$query” (matches stories already loaded)",
                    )
                }
            }
            if (everywhereOn) item {
                val ew = Categories.everywhereFollow(query)
                FilledTonalButton({ toggle(ew); q = "" }, Modifier.fillMaxWidth()) {
                    Text(if (ew in selected) "Unfollow “$query” everywhere" else "Follow “$query” everywhere (all publishers)")
                }
            }
            if (matches.isEmpty() && sourceMatches.isEmpty()) item { Text("No matching topics.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (selected.isNotEmpty() && query.isEmpty()) {
            item { SectionLabel("Following · ${selected.size}") }
            itemsIndexed(selected) { i, c ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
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
                    topics.forEach { t -> FilterChip(t.name in selected, { toggle(t.name) }, { Text(t.name) }, Modifier.padding(bottom = 4.dp)) }
                }
            }
        }
        sourceMatches.forEach { (src, feeds) ->
            item { SectionLabel(src.name) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    feeds.forEach { f -> FilterChip(src.follow(f) in selected, { toggle(src.follow(f)) }, { Text(f.name) }, Modifier.padding(bottom = 4.dp)) }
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
    hz: HazeState, query: String, pool: List<Story>, hits: Pair<String, List<Story>>,
    onSearch: (String) -> Unit, onOpen: (List<Story>, Int) -> Unit,
    everywhere: Boolean = false, onEverywhere: (Boolean) -> Unit = {}, everywhereAvailable: Boolean = false,
) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val q = query.trim().lowercase()
    LaunchedEffect(query) { onSearch(query) }
    val live = hits.second.takeIf { hits.first == query.trim() && q.length >= 2 }
    val waiting = q.length >= 2 && live == null
    val local = remember(q, pool) { if (q.isEmpty()) pool.take(20) else pool.filter { (it.title + " " + it.summary + " " + it.category).lowercase().contains(q) } }
    // BBC search results first, then anything already loaded that matches.
    val results = remember(live, local) { ((live ?: emptyList()) + local).distinctBy { it.url } }
    LazyColumn(Modifier.fillMaxSize().imePadding().haze(hz), contentPadding = PaddingValues(14.dp, top + 16.dp, 14.dp, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (everywhereAvailable) FilterChip(everywhere, { onEverywhere(!everywhere) }, { Text("Everywhere") })
                Text(
                    when { q.isEmpty() -> "Recent stories"; waiting -> "Searching…"; else -> "${results.size} results" },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (everywhereAvailable && everywhere && q.isEmpty()) item { Text("Everywhere also searches other publishers worldwide, in your language (via Google News and Bing News). Hide a publisher or topic in Settings > Blocking.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(results) { i, s -> StoryCard(s, false) { onOpen(results, i) } }
    }
}

/** My News: followed topics in the user's order (like the BBC app). Pencil opens the editor. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyNewsScreen(
    hz: HazeState, selected: List<String>, topics: Map<String, List<Story>>, sources: List<Source>, bbcOn: Boolean,
    onChange: (List<String>) -> Unit, onOpen: (List<Story>, Int) -> Unit,
    everywhereOn: Boolean = false,
    hideRead: Boolean = false, onHideRead: (Boolean) -> Unit = {},
    onSettings: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) } // null = all sections
    if (editing || selected.isEmpty()) {
        MyNewsEditor(hz, selected, sources, bbcOn, onChange, everywhereOn) { editing = false }
        return
    }
    // Follows in the same shared category (BBC Tech + Sky Technology) are one group, merged newest first.
    val groups = remember(selected, topics) { NewsGroups.build(selected, topics) }
    val active = groups.firstOrNull { it.key == filter }
    // The header floats over the list in the same frosted band as For you, so the chips' glass has stories to blur.
    GlassHeaderPage(hz, header = {
        PageHeaderRow("My News", Modifier.padding(horizontal = 12.dp)) {
            HideReadButton(hideRead, onHideRead)
            IconButton({ editing = true }) { Icon(Icons.Filled.Edit, "Edit My News") }
            IconButton(onSettings) { Icon(Icons.Filled.Settings, "Settings") }
        }
        ChipRow(hz, listOf("All") + groups.map { it.title }, if (active == null) 0 else 1 + groups.indexOfFirst { it.key == active.key }, { i -> filter = if (i == 0) null else groups[i - 1].key })
    }) { headerH ->
        LazyColumn(
            Modifier.fillMaxSize().haze(hz),
            contentPadding = PaddingValues(14.dp, headerH + 4.dp, 14.dp, 110.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val shown = if (active != null) listOf(active) else groups
            shown.forEach { g ->
                val stories = g.stories
                val list = if (active != null) stories else stories.take(4)
                item(key = "h-${g.key}") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(g.title.uppercase(), Modifier.weight(1f).padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        if (active == null && stories.size > 4) TextButton({ filter = g.key }) { Text("See all") }
                    }
                }
                if (list.isEmpty()) item(key = "e-${g.key}") { Text("Nothing loaded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)) }
                itemsIndexed(list, key = { _, s -> "${g.key}|${s.url}" }) { i, s -> StoryCard(s, big = i == 0 && active != null) { onOpen(list, i) } }
            }
        }
    }
}
