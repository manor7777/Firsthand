package app.firsthand.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.firsthand.AppViewModel
import app.firsthand.data.Categories
import app.firsthand.data.DeepLinks
import app.firsthand.platform.ExternalBrowser
import app.firsthand.data.Story

/** Full-screen pages opened over the tabs. Kept as a stack so back returns one step at a time (article -> writer -> article). */
internal sealed interface Screen {
    val id: Long
    data class Reader(override val id: Long, val list: List<Story>, val index: Int) : Screen
    data class Writer(override val id: Long, val name: String, val role: String?, val source: String?) : Screen
    data class Topic(override val id: Long, val topicId: String, val name: String) : Screen
}

/**
 * The pages open over the tabs, held in a ViewModel so they survive a rotation (or any other configuration change): the activity
 * is rebuilt, but the article being read, its place in the swipe list and the pages under it come straight back.
 */
internal class Navigation : ViewModel() {
    val stack = mutableStateListOf<Screen>()
    var nextId = 0L
    /** Pages that have already slid in, so a rebuilt screen shows them in place instead of animating again. */
    val entered = HashSet<Long>()
}

@Composable
fun AppRoot(vm: AppViewModel = viewModel()) {
    var picked by rememberSaveable { mutableStateOf<Tab?>(null) } // null until the user taps a tab: then the Settings choice decides
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val accent by vm.accent.collectAsStateWithLifecycle()
    val mode by vm.themeMode.collectAsStateWithLifecycle()
    val corners by vm.corners.collectAsStateWithLifecycle()
    val refreshFailed by vm.refreshFailed.collectAsStateWithLifecycle()
    val newUrls by vm.newUrls.collectAsStateWithLifecycle()
    val barIds by vm.barOrder.collectAsStateWithLifecycle()
    val tipSeen by vm.barTipSeen.collectAsStateWithLifecycle()
    val readAny by vm.readAnySite.collectAsStateWithLifecycle()
    val aOn by vm.alertEnabled.collectAsStateWithLifecycle()
    val aFollows by vm.alertOnlyFollows.collectAsStateWithLifecycle()
    val aMode by vm.alertMode.collectAsStateWithLifecycle()
    val aInt by vm.alertInterval.collectAsStateWithLifecycle()

    val nav = viewModel<Navigation>()
    val stack = nav.stack
    fun push(make: (Long) -> Screen) { stack.add(make(nav.nextId++)) }
    fun pop() { if (stack.isNotEmpty()) nav.entered.remove(stack.removeAt(stack.lastIndex).id) }

    val pending by vm.pendingOpen.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        pending?.let { s -> searching = false; settingsOpen = false; push { Screen.Reader(it, listOf(s), 0) }; vm.pendingOpen.value = null }
    }

    val home by vm.home.collectAsStateWithLifecycle()
    val forYou by vm.forYou.collectAsStateWithLifecycle()
    val topics by vm.topicStories.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val pool by vm.searchPool.collectAsStateWithLifecycle()
    val hits by vm.searchHits.collectAsStateWithLifecycle()
    val blocks by vm.blocks.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val articleTopics by vm.articleTopics.collectAsStateWithLifecycle()
    val articleInfo by vm.articleInfo.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val blocked by vm.blockedAuthors.collectAsStateWithLifecycle()
    val blockedTerms by vm.blockedTerms.collectAsStateWithLifecycle()
    val blockedPubs by vm.blockedPublishers.collectAsStateWithLifecycle()
    val everywhere by vm.searchEverywhere.collectAsStateWithLifecycle()
    val everywhereOn by vm.everywhereOn.collectAsStateWithLifecycle()
    val everywhereHome by vm.everywhereHome.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val bbcOn by vm.bbcEnabled.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val favoriteUrls by vm.favoriteUrls.collectAsStateWithLifecycle()
    val readUrls by vm.readUrls.collectAsStateWithLifecycle()
    val hideRead by vm.hideRead.collectAsStateWithLifecycle()
    val alsoCovered by vm.alsoCovered.collectAsStateWithLifecycle()
    val lastDismissed by vm.lastDismissed.collectAsStateWithLifecycle()
    val homeMode by vm.homeMode.collectAsStateWithLifecycle()
    val everywhereForYou by vm.everywhereForYou.collectAsStateWithLifecycle()
    val everywhereLoading by vm.everywhereLoading.collectAsStateWithLifecycle()
    val rScale by vm.readerScale.collectAsStateWithLifecycle()
    val rSpacing by vm.readerSpacing.collectAsStateWithLifecycle()
    val rSerif by vm.readerSerif.collectAsStateWithLifecycle()
    val digestOn by vm.digestEnabled.collectAsStateWithLifecycle()
    val digestHour by vm.digestHour.collectAsStateWithLifecycle()
    // Coming back to the app after a while refreshes For you (a "New stories" pill appears if you're scrolled down).
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.refreshIfStale() }
    val bar = barIds.mapNotNull(Tab::of)
    // The home page is the first button that is a page (the second one when Search comes first).
    val homeTab = Tab.of(app.firsthand.data.BarOrder.home(barIds)) ?: Tab.ForYou
    val tab = picked?.takeIf { it != Tab.Search && it in bar } ?: homeTab
    val aBreaking by vm.alertBreaking.collectAsStateWithLifecycle()
    val aOff by vm.alertOffSources.collectAsStateWithLifecycle()
    val aCats by vm.alertCategories.collectAsStateWithLifecycle()
    val aKeywords by vm.alertKeywords.collectAsStateWithLifecycle()
    val qOn by vm.quietEnabled.collectAsStateWithLifecycle()
    val qStart by vm.quietStart.collectAsStateWithLifecycle()
    val qEnd by vm.quietEnd.collectAsStateWithLifecycle()
    // Alerts can cover BBC News and the added catalogue sources (feeds added by address have no breaking signal worth trusting).
    val alertSources = buildList { if (bbcOn) add("bbc" to "BBC News"); sources.filter { !it.custom }.forEach { add(it.id to it.name) } }
    val alerts = AlertState(
        enabled = aOn, onlyFollows = aFollows, mode = aMode, interval = aInt,
        setEnabled = vm::setAlertEnabled, setOnlyFollows = vm::setAlertOnlyFollows, setMode = vm::setAlertMode, setInterval = vm::setAlertInterval, sendTest = vm::sendTestAlert,
        breaking = aBreaking, setBreaking = vm::setAlertBreaking,
        sources = alertSources, offSources = aOff.toSet(), toggleSource = vm::toggleAlertSource,
        categories = aCats.toSet(), toggleCategory = vm::toggleAlertCategory,
        keywords = aKeywords, addKeyword = vm::addAlertKeyword, removeKeyword = vm::removeAlertKeyword,
        quietEnabled = qOn, quietStart = qStart, quietEnd = qEnd, setQuiet = vm::setQuiet,
        digestOn = digestOn, digestHour = digestHour, setDigest = vm::setDigest, testDigest = vm::sendTestDigest,
    )
    // Pills naming each story's source only make sense once there is more than one source to tell apart.
    val showSource = (if (bbcOn) 1 else 0) + sources.size > 1
    val videos by vm.videos.collectAsStateWithLifecycle()
    val upState by vm.update.collectAsStateWithLifecycle()
    val updates = UpdateUi(vm.installedName, upState, vm::checkForUpdate, vm::openUpdateDownload)
    val open: (List<Story>, Int) -> Unit = { l, i -> push { Screen.Reader(it, l, i) } }

    BackHandler(enabled = searching && stack.isEmpty()) { searching = false; query = "" }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val openLink: (String) -> Unit = { url ->
        val link = DeepLinks.parse(url)?.takeIf { bbcOn && it !is DeepLinks.Link.Unsupported }
        if (link != null) vm.openLink(link) else ExternalBrowser.open(ctx, url)
    }
    val readingTimes = remember(blocks) { blocks.mapNotNull { (url, b) -> app.firsthand.data.ReadingTime.ofBlocks(b)?.let { url to it } }.toMap() }
    CompositionLocalProvider(
        LocalShowSource provides showSource, LocalOpenLink provides openLink,
        LocalReadUrls provides readUrls, LocalNewUrls provides newUrls, LocalAlsoCovered provides alsoCovered, LocalReadingTimes provides readingTimes,
        LocalOpenStories provides open, LocalReaderStyle provides ReaderStyle(rScale / 100f, rSpacing / 100f, rSerif),
    ) {
    // Whatever sits under the top screen stays composed (to keep scroll positions) but is hidden from the semantics tree. Android's
    // scroll capture ("extended screenshot") and screen readers walk that tree, and would otherwise grab the feed under the article.
    val hideUnder: Modifier = Modifier.clearAndSetSemantics { }
    val underReader = stack.isNotEmpty() || settingsOpen
    val hapticView = androidx.compose.ui.platform.LocalView.current
    Box(Modifier.fillMaxSize().tapHaptics(hapticView)) {
        Surface(Modifier.fillMaxSize().then(if (underReader) hideUnder else Modifier), color = MaterialTheme.colorScheme.surface) {
            when {
                searching -> SearchScreen(query, pool, hits, vm::search, open, everywhere, vm::setSearchEverywhere, everywhereOn)
                tab == Tab.MyNews -> MyNewsScreen(cats, topics, sources, bbcOn, vm::setCategories, open, everywhereOn = everywhereOn, hideRead = hideRead, onHideRead = vm::setHideRead,
                    refreshing = refreshing, failed = refreshFailed, onRefresh = { vm.refresh() }) { settingsOpen = true }
                tab == Tab.Favorites -> FavoritesScreen(favorites, open, vm::toggleFavorite) { settingsOpen = true }
                // Everywhere as home: For you built from publishers worldwide, by what you follow (no BBC sections or From everywhere).
                everywhereOn && homeMode == app.firsthand.data.Prefs.HOME_EVERYWHERE -> HomeScreen(
                    emptyList(), emptyList(), everywhereForYou, false, refreshing || everywhereLoading, refreshFailed, { vm.refresh() }, open,
                    title = "Everywhere", everywhereHome = true, hideRead = hideRead, onHideRead = vm::setHideRead, onDismiss = vm::dismiss,
                ) { settingsOpen = true }
                else -> HomeScreen(
                    home.breaking, home.mostRead, forYou, bbcOn, refreshing, refreshFailed, { vm.refresh() }, open, everywhere = everywhereHome,
                    hideRead = hideRead, onHideRead = vm::setHideRead, onDismiss = vm::dismiss,
                ) { settingsOpen = true }
            }
        }
        BottomBar(
            bar, tab, searching, query,
            onTab = { picked = it }, onSearch = { searching = true }, onReorder = { l -> vm.setBarOrder(l.map { it.id }) },
            onExit = { searching = false; query = "" }, onQuery = { query = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        // Undo for a story just swiped away from For you, just above the bar; it goes by itself after a few seconds.
        lastDismissed?.let { gone ->
            LaunchedEffect(gone.url) { kotlinx.coroutines.delay(5_000); if (vm.lastDismissed.value == gone) vm.lastDismissed.value = null }
            if (!searching && !settingsOpen && stack.isEmpty()) UndoBar(gone.title, vm::undoDismiss, Modifier.align(Alignment.BottomCenter))
        }
        if (!tipSeen && !searching && !settingsOpen && stack.isEmpty()) BarTip(vm::dismissBarTip)
        // Every page in the stack stays composed (so going back keeps scroll/swipe position); only the top one handles back.
        stack.forEachIndexed { i, sc ->
            key(sc.id) {
                val isTop = i == stack.lastIndex
                val shown = remember { MutableTransitionState(sc.id in nav.entered) }.apply { targetState = true; nav.entered.add(sc.id) }
                AnimatedVisibility(shown, modifier = if (!isTop || settingsOpen) hideUnder else Modifier, enter = slideInHorizontally { it }) {
                    when (sc) {
                        is Screen.Reader -> ArticlePager(
                            sc.list, sc.index, blocks, vm::loadArticle, live, vm::loadLive, articleTopics, cats,
                            VideoSupport(videos, vm::loadVideo, vm::videoStream), articleInfo,
                            onAuthor = { a -> push { Screen.Writer(it, a.name, a.role, a.source) } },
                            onTopic = { t -> push { Screen.Topic(it, t.id, t.name) } },
                            isTop = isTop, onClose = ::pop, onBlockKeyword = vm::addBlockedTerm,
                            favorites = favoriteUrls, onFavorite = vm::toggleFavorite,
                            onRead = vm::markRead, retry = { s -> vm.loadArticle(s, force = true) },
                        )
                        is Screen.Writer -> {
                            val key = if (sc.source != null) Categories.xauthorFollow(sc.name) else Categories.authorFollow(sc.name)
                            LaunchedEffect(key) { vm.loadPage(key) }
                            val isBlocked = blocked.any { app.firsthand.data.Author.key(it) == app.firsthand.data.Author.key(sc.name) }
                            StoryListPage(
                                title = sc.name, subtitle = sc.role ?: (sc.source?.let { "$it writer" } ?: "BBC writer"), stories = pages[key],
                                loadingText = "Finding articles by ${sc.name}…",
                                emptyText = if (sc.source != null) "No other recent articles by ${sc.name} in the feeds you follow. Follow more of ${sc.source}'s sections in My News to see more."
                                else "No articles by ${sc.name} found yet. BBC search mostly covers recent stories; pull down to try again.",
                                followed = key in cats, onFollow = { vm.toggleFollow(key) },
                                block = BlockControl(isBlocked, { vm.blockAuthor(sc.name) }, { vm.unblockAuthor(sc.name) }),
                                onRefresh = { vm.loadPage(key, force = true) }, onOpen = open, isTop = isTop, onBack = ::pop,
                            )
                        }
                        is Screen.Topic -> {
                            val key = Categories.topicFollow(sc.topicId, sc.name)
                            LaunchedEffect(key) { vm.loadPage(key) }
                            StoryListPage(
                                title = sc.name, subtitle = "BBC topic", stories = pages[key],
                                loadingText = "Loading ${sc.name}…", emptyText = "Nothing in this topic right now. Pull down to try again.",
                                followed = key in cats, onFollow = { vm.toggleFollow(key) }, block = null,
                                onRefresh = { vm.loadPage(key, force = true) }, onOpen = open, isTop = isTop, onBack = ::pop,
                            )
                        }
                    }
                }
            }
        }
        AnimatedVisibility(settingsOpen, enter = slideInHorizontally { it }, exit = slideOutHorizontally { it }) {
            SettingsScreen(accent, mode, corners, vm::setAccent, vm::setThemeMode, vm::setCorners, vm::resetBarOrder, vm::exportJson, vm::importJson, alerts, updates,
                BlockedUi(blocked, vm::unblockAuthor, blockedTerms, vm::addBlockedTerm, vm::removeBlockedTerm, blockedPubs, vm::addBlockedPublisher, vm::removeBlockedPublisher), SourcesUi(sources, vm::addSource, vm::addCustomSource, vm::removeSource, bbcOn, vm::setBbcEnabled, readAny, vm::setReadAnySite, everywhereOn, vm::setEverywhereOn, homeMode, vm::setHomeMode),
                reader = ReaderUi(rScale, rSpacing, rSerif, vm::setReader)) { settingsOpen = false }
        }
    }
    }
}

/** "Story hidden · Undo", floating just above the bottom bar after a card is swiped away. */
@Composable
private fun UndoBar(title: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(
        modifier.padding(horizontal = Gutter)
            .padding(bottom = androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + BarHeight + 12.dp)
            .panel(MaterialTheme.colorScheme.surfaceContainerHighest).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Text(
            "Hidden: $title", Modifier.weight(1f).padding(vertical = 12.dp), maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        androidx.compose.material3.TextButton(onUndo) { androidx.compose.material3.Text("Undo") }
    }
}
