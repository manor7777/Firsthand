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
import coil.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

private fun ago(ms: Long): String {
    if (ms <= 0) return ""
    val m = ((System.currentTimeMillis() - ms) / 60000).coerceAtLeast(0)
    return if (m < 60) "$m min ago" else if (m < 1440) "${m / 60} h ago" else "${m / 1440} d ago"
}

@Composable
fun StoryCard(s: Story, big: Boolean, rank: Int? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Card(onClick = onClick, shape = shape, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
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
    Text(s.title, style = style, fontWeight = FontWeight.SemiBold, maxLines = 4, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(6.dp))
    // Pills say what and who: BREAKING / LIVE when flagged, then the source on every story ("BBC News", "Mirror"),
    // then the section and age as plain text, which gives way (ellipsis) when the row is full.
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (s.breaking) Pill("BREAKING", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        if (s.isLive) Pill("LIVE", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        if (LocalShowSource.current) Pill(s.sourceName, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        val rest = listOf(s.sectionName, ago(s.publishedMillis)).filter { it.isNotEmpty() }.joinToString(" · ")
        if (rest.isNotEmpty()) Text(
            rest, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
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
    onSettings: () -> Unit,
) {
    val headerH = 117.dp // title row and the chip row (the same height as My News, so the first section label sits at the same height on every tab)
    val view = LocalView.current
    val state = rememberPullToRefreshState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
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
    val breakingShown = when { breakingOnly -> breaking.take(10); sel == null && hasBreaking -> breaking.take(3); else -> emptyList() }
    val mostShown = if (mostOnly) mostRead.take(10) else emptyList()
    val mix = if (sel == null) forYou.filter { f -> breakingShown.none { it.url == f.url } } else if (breakingOnly || mostOnly) emptyList() else forYou.filter { topicOf(it) == sel }
    val everywhereShown = if (sel == null) everywhere.filter { e -> forYou.none { it.url == e.url } && breakingShown.none { it.url == e.url } }.take(6) else emptyList()
    val flat = breakingShown + mostShown + mix + everywhereShown

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = refreshing, onRefresh = onRefresh, state = state, modifier = Modifier.fillMaxSize().haze(hz),
            indicator = {
                PullToRefreshDefaults.Indicator(state, refreshing, Modifier.align(Alignment.TopCenter).padding(top = top + 110.dp))
            },
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top + headerH, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (breakingShown.isNotEmpty()) {
                    item { SectionLabel("Breaking now") }
                    itemsIndexed(breakingShown) { i, s -> StoryCard(s, big = i == 0) { onOpen(flat, i) } }
                }
                if (mostShown.isNotEmpty()) {
                    item { SectionLabel("Most read") }
                    itemsIndexed(mostShown) { i, s -> StoryCard(s, false, rank = i + 1) { onOpen(flat, i) } }
                }
                if (!breakingOnly && !mostOnly) {
                    item { SectionLabel("Top for you") }
                    if (forYou.isEmpty()) item {
                        Text(
                            if (bbcOn) "Follow topics in My News and they will appear here."
                            else "Nothing to show yet. Add sources (BBC News, local papers, national titles) in Settings > News sources, then follow their sections in My News.",
                            Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    itemsIndexed(mix) { i, s -> StoryCard(s, big = i == 0 && breakingShown.isEmpty()) { onOpen(flat, breakingShown.size + i) } }
                    if (everywhereShown.isNotEmpty()) {
                        item { SectionLabel("From everywhere") }
                        itemsIndexed(everywhereShown) { i, s -> StoryCard(s, false) { onOpen(flat, breakingShown.size + mix.size + i) } }
                    }
                }
            }
        }
        EdgeScrim(hz, atTop = true, Modifier.align(Alignment.TopCenter).height(top + headerH))
        Column(Modifier.fillMaxWidth().padding(top = top + 4.dp)) {
            PageHeaderRow("For you", Modifier.padding(horizontal = 12.dp)) { IconButton(onSettings) { Icon(Icons.Filled.Settings, "Settings") } }
            if (chips.isNotEmpty()) ChipRow(hz, listOf("All") + chips, if (sel == null) 0 else 1 + chips.indexOf(sel), { i -> picked = if (i == 0) null else chips[i - 1] })
        }
    }
}

/** Favourites: stories saved with the heart in the reader, newest saved first. The heart on a card takes it off the list. */
@Composable
fun FavoritesScreen(hz: HazeState, stories: List<Story>, onOpen: (List<Story>, Int) -> Unit, onUnfavorite: (Story) -> Unit, onSettings: () -> Unit) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(Modifier.fillMaxSize()) {
        PageHeaderRow("Favourites", Modifier.padding(horizontal = 12.dp).padding(top = top + 4.dp)) { IconButton(onSettings) { Icon(Icons.Filled.Settings, "Settings") } }
        LazyColumn(
            Modifier.fillMaxSize().haze(hz),
            contentPadding = PaddingValues(14.dp, 8.dp, 14.dp, 110.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (stories.isEmpty()) item {
                Text(
                    "Nothing saved yet. Tap the heart at the top of any article to keep it here.",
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
    onSettings: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) } // null = all sections
    if (editing || selected.isEmpty()) {
        MyNewsEditor(hz, selected, sources, bbcOn, onChange, everywhereOn) { editing = false }
        return
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // Follows in the same shared category (BBC Tech + Sky Technology) are one group, merged newest first.
    val groups = remember(selected, topics) { NewsGroups.build(selected, topics) }
    val active = groups.firstOrNull { it.key == filter }
    Column(Modifier.fillMaxSize()) {
        PageHeaderRow("My News", Modifier.padding(horizontal = 12.dp).padding(top = top + 4.dp)) {
            IconButton({ editing = true }) { Icon(Icons.Filled.Edit, "Edit My News") }
            IconButton(onSettings) { Icon(Icons.Filled.Settings, "Settings") }
        }
        ChipRow(hz, listOf("All") + groups.map { it.title }, if (active == null) 0 else 1 + groups.indexOfFirst { it.key == active.key }, { i -> filter = if (i == 0) null else groups[i - 1].key })
        LazyColumn(
            Modifier.fillMaxSize().haze(hz),
            contentPadding = PaddingValues(14.dp, 8.dp, 14.dp, 110.dp),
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
