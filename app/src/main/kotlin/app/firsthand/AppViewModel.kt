package app.firsthand

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.firsthand.ui.DEFAULT_ACCENT
import app.firsthand.data.*
import app.firsthand.notify.Alerts
import app.firsthand.notify.Digest
import app.firsthand.widget.StoriesWidget
import app.firsthand.platform.SourceLinks
import app.firsthand.update.UpdateChecker
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository(app)
    private val prefs = Prefs(app)

    /** BBC News on/off. Off hides everything from the BBC (Home headlines, topics, writers, search, alerts); the choices are kept. */
    val readAnySite = prefs.readAnySite.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setReadAnySite(v: Boolean) { viewModelScope.launch { prefs.setReadAnySite(v) } }
    val bbcEnabled = prefs.bbcEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setBbcEnabled(v: Boolean) {
        viewModelScope.launch {
            prefs.setBbcEnabled(v)
            if (!v) {
                _home.value = HomeData(emptyList(), emptyList()); _top.value = emptyList(); _searchHits.value = "" to emptyList()
                _byCat.update { it.filterKeys { k -> !Categories.isBbc(k) } } // no BBC stories left in search or For you
            }
            // The preference flows update a moment later, so work from the value just chosen.
            refreshWith(v, follows.value.filter { f -> (v || !Categories.isBbc(f)) && (everywhereOn.value || !Categories.isEverywhere(f)) })
        }
    }

    /** Everything followed, including BBC follows hidden while BBC is off. All writes go through this so nothing is lost. */
    private val follows = prefs.categories.stateIn(viewModelScope, SharingStarted.Eagerly, listOf("World", "Tech", "Sport", "Science"))
    /** Master switch for Everywhere (Google News / Bing News): search chip, "Everywhere" follows and the home section. Off by default. */
    val everywhereOn = prefs.everywhereEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setEverywhereOn(v: Boolean) {
        viewModelScope.launch {
            prefs.setEverywhereEnabled(v)
            if (!v) {
                _everywhereHome.value = emptyList()
                _ewFeed.value = emptyMap(); ewKeys = emptyList()
                _byCat.update { it.filterKeys { k -> !Categories.isEverywhere(k) } }
                _searchHits.value = "" to emptyList()
            }
            refreshWith(bbcEnabled.value, follows.value.filter { f -> (bbcEnabled.value || !Categories.isBbc(f)) && (v || !Categories.isEverywhere(f)) })
        }
    }
    /** What is shown and loaded: the follows, minus BBC's while BBC is off and Everywhere keywords while Everywhere is off. */
    val categories: StateFlow<List<String>> = combine(follows, bbcEnabled, everywhereOn) { f, on, ew -> f.filter { (on || !Categories.isBbc(it)) && (ew || !Categories.isEverywhere(it)) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, listOf("World", "Tech", "Sport", "Science"))
    val accent = prefs.accent.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_ACCENT)
    val corners = prefs.corners.stateIn(viewModelScope, SharingStarted.Eagerly, "square")
    fun setCorners(v: String) { viewModelScope.launch { prefs.setCorners(v) } }
    val themeMode = prefs.theme.stateIn(viewModelScope, SharingStarted.Eagerly, "system")
    fun setAccent(v: String) { viewModelScope.launch { prefs.setAccent(v); StoriesWidget.restyle(getApplication(), v) } }
    fun setThemeMode(v: String) { viewModelScope.launch { prefs.setTheme(v) } }
    private val barOrderStored = prefs.barOrder.stateIn(viewModelScope, SharingStarted.Eagerly, BarOrder.default)
    /** The bottom bar's buttons in the user's order. */
    val barOrder: StateFlow<List<String>> = barOrderStored
    fun setBarOrder(order: List<String>) { viewModelScope.launch { prefs.setBarOrder(BarOrder.normalise(order)) } }

    /** Saved stories (hearts), newest first, as stored; [favorites] is the same list behind blocking. */
    private val favoritesStored = prefs.favorites.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val favoriteUrls: StateFlow<Set<String>> = favoritesStored.map { l -> l.map { it.url }.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    /** Saves or unsaves a story. A saved story's page is kept in app storage so it opens offline. */
    fun toggleFavorite(s: Story) {
        viewModelScope.launch {
            val now = prefs.updateFavorites { Favorites.toggle(it, s) }
            if (now.any { it.url == s.url }) repo.keepOffline(s) else repo.dropOffline(s.url)
        }
    }
    fun resetBarOrder() { viewModelScope.launch { prefs.setBarOrder(BarOrder.default) } }
    /** Starts true (hidden) so the tip doesn't flash before the saved value loads. */
    val barTipSeen = prefs.barTipSeen.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun dismissBarTip() { viewModelScope.launch { prefs.setBarTipSeen(true) } }

    /** Stored source entries and the publishers they stand for. BBC News is built in; these are the ones added in Settings. */
    private val sourceEntries = prefs.sources.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val sources: StateFlow<List<Source>> = sourceEntries.map(Sources::resolveAll).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Adds a catalogue publisher and follows its front page so it shows up in My News straight away. */
    fun addSource(s: Source) {
        viewModelScope.launch {
            prefs.updateSources { (it + Sources.presetEntry(s)).distinct() }
            val f = s.follow(s.frontPage)
            prefs.updateCategories { if (f in it) it else it + f }
        }
    }

    /** Adds a feed by address after checking it really is a feed. [done] gets a message to show the user. */
    fun addCustomSource(url: String, name: String, done: (String) -> Unit) {
        val u = url.trim()
        if (!Sources.validUrl(u)) { done("Enter a full https:// address for the feed."); return }
        if (sources.value.any { s -> s.feeds.any { it.url == u } }) { done("That feed is already added."); return }
        viewModelScope.launch {
            val feed = runCatching { repo.checkFeed(u) }.getOrNull()
            if (feed == null) { done("Couldn't read that address as an RSS or Atom feed."); return@launch }
            if (feed.stories.isEmpty()) { done("That feed has no articles in it."); return@launch }
            val n = name.ifBlank { feed.title ?: java.net.URI(u).host }.replace(Regex("\\s+"), " ").trim().take(80)
            val src = Sources.resolve(Sources.customEntry(u, n))
            if (src == null) { done("Couldn't add that feed."); return@launch }
            prefs.updateSources { (it + Sources.customEntry(u, n)).distinct() }
            val f = src.follow(src.frontPage)
            prefs.updateCategories { if (f in it) it else it + f }
            done("Added ${src.name}.")
        }
    }

    /** Removes a source and stops following any of its sections. */
    fun removeSource(s: Source) {
        viewModelScope.launch {
            prefs.updateSources { l -> l.filter { e -> Sources.resolve(e)?.id != s.id } }
            prefs.updateCategories { l -> l.filterNot { s.owns(it) } }
        }
    }

    /** Writers the user has blocked (display names). Their articles, and any they co-wrote, are hidden everywhere. */
    val blockedAuthors = prefs.blockedAuthors.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _bylines = MutableStateFlow<Map<String, List<Author>>>(emptyMap())
    /** URLs of articles credited (even partly) to a blocked writer. */
    /** Keywords the user has blocked, as stored lines ("subject|Justin Bieber"), and the parsed rules. */
    val blockedTerms = prefs.blockedTerms.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val blockedRules: StateFlow<List<BlockRule>> = blockedTerms.map(Blocking::parseAll).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Everything to hide: articles by blocked writers (by URL) and stories matching a blocked keyword. */
    private class Hide(val urls: Set<String>, val rules: List<BlockRule>, val publishers: Set<String>) {
        val isEmpty get() = urls.isEmpty() && rules.isEmpty() && publishers.isEmpty()
        fun hides(s: Story) = s.url in urls || rules.any { it.matches(s) } || BlockedPublishers.hides(s, publishers)
    }
    val blockedPublishers = prefs.blockedPublishers.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val hidden: StateFlow<Hide> = combine(blockedAuthors, _bylines, blockedRules, blockedPublishers) { b, by, rules, pubs ->
        val keys = b.map { Author.key(it) }.toSet()
        Hide(if (keys.isEmpty()) emptySet() else by.filterValues { a -> a.any { Author.key(it.name) in keys } }.keys, rules, pubs.map(BlockedPublishers::key).toSet())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, Hide(emptySet(), emptyList(), emptySet()))
    private fun List<Story>.visible(h: Hide) = if (h.isEmpty) this else filterNot { h.hides(it) }

    // ---- Read stories, swiped-away stories, reader text, digest and the home page mode ----

    /** Stories opened in the reader: their cards are dimmed. */
    val readUrls: StateFlow<Set<String>> = prefs.readUrls.map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val hideRead = prefs.hideRead.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /**
     * What "Hide read" hides: the stories read as of the last refresh (or when it was switched on). Taking a snapshot means a
     * story you have just opened doesn't vanish from under you when you go back; it is gone after the next refresh.
     */
    private val _readSnapshot = MutableStateFlow<Set<String>>(emptySet())
    private val readSkip: StateFlow<Set<String>> = combine(hideRead, _readSnapshot) { on, snap -> if (on) snap else emptySet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    fun setHideRead(v: Boolean) {
        _readSnapshot.value = readUrls.value
        viewModelScope.launch { prefs.setHideRead(v) }
    }
    fun markRead(s: Story) { if (s.url !in readUrls.value && s.url.startsWith("http")) viewModelScope.launch { prefs.addRead(s.url) } }

    /** Stories swiped away from For you, and the last one (for Undo). */
    private val dismissed: StateFlow<Set<String>> = prefs.dismissedUrls.map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val lastDismissed = MutableStateFlow<Story?>(null)
    fun dismiss(s: Story) { lastDismissed.value = s; viewModelScope.launch { prefs.addDismissed(s.url) } }
    fun undoDismiss() {
        val s = lastDismissed.value ?: return
        lastDismissed.value = null
        viewModelScope.launch { prefs.removeDismissed(s.url) }
    }

    /** Reader text: size and line spacing (percent) and serif or sans. */
    val readerScale = prefs.readerScale.stateIn(viewModelScope, SharingStarted.Eagerly, 100)
    val readerSpacing = prefs.readerSpacing.stateIn(viewModelScope, SharingStarted.Eagerly, 120)
    val readerSerif = prefs.readerSerif.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setReader(scale: Int, spacing: Int, serif: Boolean) { viewModelScope.launch { prefs.setReader(scale, spacing, serif) } }

    /** Daily digest: one notification a day with the top stories from your follows. */
    val digestEnabled = prefs.digestEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val digestHour = prefs.digestHour.stateIn(viewModelScope, SharingStarted.Eagerly, 8)
    fun setDigest(enabled: Boolean, hour: Int) {
        viewModelScope.launch { prefs.setDigest(enabled, hour); Digest.schedule(getApplication(), enabled, hour) }
    }
    fun sendTestDigest() { viewModelScope.launch { Digest.post(getApplication(), forYou.value.take(Digest.COUNT), test = true) } }

    /** What For you is built from: your sources (default) or Everywhere, by your follows. */
    val homeMode = prefs.homeMode.stateIn(viewModelScope, SharingStarted.Eagerly, Prefs.HOME_SOURCES)
    fun setHomeMode(v: String) {
        viewModelScope.launch { prefs.setHomeMode(v); loadEverywhereFeed(mode = v) }
    }
    /** The Everywhere home page's rows: chip label to stories, in follow order. */
    private val _ewFeed = MutableStateFlow<Map<String, List<Story>>>(emptyMap())
    private val _ewLoading = MutableStateFlow(false)
    private var ewJob: kotlinx.coroutines.Job? = null
    private var ewKeys: List<String> = emptyList()

    /**
     * Loads the Everywhere home page: one Google News section or search per follow (see EverywhereHome). Rows arrive one by one
     * (the requests are spaced out), so the page fills in as they come. Does nothing unless Everywhere is on and chosen as home.
     */
    private fun loadEverywhereFeed(mode: String = homeMode.value, on: Boolean = everywhereOn.value, force: Boolean = true) {
        if (mode != Prefs.HOME_EVERYWHERE || !on) return
        val queries = EverywhereHome.queries(categories.value)
        val keys = queries.map { it.key }
        if (!force && keys == ewKeys && _ewFeed.value.isNotEmpty()) return
        ewKeys = keys
        ewJob?.cancel()
        ewJob = viewModelScope.launch {
            _ewLoading.value = true
            try {
                for (q in queries) {
                    val rows = repo.everywhereRow(q)
                    if (rows.isNotEmpty() || q.label !in _ewFeed.value) _ewFeed.update { it + (q.label to rows) }
                    resolveGoogle(rows)
                }
                val labels = queries.map { it.label }.toSet()
                _ewFeed.update { m -> m.filterKeys { it in labels } }
            } finally { _ewLoading.value = false }
        }
    }

    /** Adds a blocked keyword. Returns a message if it can't be added, else null. */
    fun addBlockedTerm(raw: String, scope: BlockScope): String? {
        val term = Blocking.clean(raw) ?: return "Enter 2 to 60 characters, with at least one letter or number, and no | symbol."
        val rule = BlockRule(term, scope)
        if (rule in blockedRules.value) return "You've already blocked that."
        viewModelScope.launch { prefs.updateBlockedTerms { l -> if (Blocking.parseAll(l).contains(rule)) l else l + rule.line } }
        return null
    }
    fun removeBlockedTerm(line: String) {
        val gone = Blocking.parse(line)
        viewModelScope.launch { prefs.updateBlockedTerms { l -> l.filterNot { Blocking.parse(it) == gone } } }
    }

    /** Adds a blocked publisher (by name or website). Returns a message if it can't be added, else null. */
    fun addBlockedPublisher(raw: String): String? {
        val name = BlockedPublishers.clean(raw) ?: return "Enter a publisher's name or website, e.g. Sky News or dailymail.co.uk."
        if (blockedPublishers.value.any { BlockedPublishers.key(it) == BlockedPublishers.key(name) }) return "You've already blocked that."
        viewModelScope.launch { prefs.updateBlockedPublishers { l -> if (l.any { BlockedPublishers.key(it) == BlockedPublishers.key(name) }) l else l + name } }
        return null
    }
    fun removeBlockedPublisher(name: String) {
        viewModelScope.launch { prefs.updateBlockedPublishers { l -> l.filterNot { BlockedPublishers.key(it) == BlockedPublishers.key(name) } } }
    }

    fun isBlocked(name: String) = blockedAuthors.value.any { Author.key(it) == Author.key(name) }
    fun blockAuthor(name: String) {
        viewModelScope.launch {
            prefs.updateBlockedAuthors { l -> (l + name.trim()).distinctBy { Author.key(it) } }
            val drop = setOf(Categories.authorFollow(name), Categories.xauthorFollow(name))
            prefs.updateCategories { l -> if (l.any { it in drop }) l - drop else l } // blocking someone also unfollows them
        }
    }
    fun unblockAuthor(name: String) {
        viewModelScope.launch { prefs.updateBlockedAuthors { l -> l.filterNot { Author.key(it) == Author.key(name) } } }
    }

    private var scanJob: kotlinx.coroutines.Job? = null
    /**
     * BBC feeds don't say who wrote a story, so while anyone is blocked, or a BBC writer is followed or their page is open,
     * read the bylines of the articles in loaded lists (a few at a time, disk-cached). Blocked writers' stories are hidden
     * as they are found, and BBC writer pages fill up with them (BBC search alone rarely finds more than one).
     */
    private fun scanBylines() {
        val wantWriters = categories.value.any(Categories::isAuthor) || _pages.value.keys.any(Categories::isAuthor)
        if (blockedAuthors.value.isEmpty() && !wantWriters) return
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            kotlinx.coroutines.delay(500)
            val known = _bylines.value.keys
            val urls = (_home.value.breaking + _home.value.mostRead + _top.value + _byCat.value.values.flatten() +
                _pages.value.values.filterNotNull().flatten() + _searchHits.value.second)
                .map { it.url }.distinct().filter { it !in known && DeepLinks.parse(it) is DeepLinks.Link.Article }
            repo.bylines(urls) { url, a -> _bylines.update { it + (url to a) } }
        }
    }

    val alertEnabled = prefs.alertEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val alertOnlyFollows = prefs.alertOnlyFollows.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val alertMode = prefs.alertMode.stateIn(viewModelScope, SharingStarted.Eagerly, "breaking")
    val alertInterval = prefs.alertInterval.stateIn(viewModelScope, SharingStarted.Eagerly, 30)
    fun setAlertEnabled(v: Boolean) { viewModelScope.launch { prefs.setAlertEnabled(v); Alerts.schedule(getApplication(), v, alertInterval.value) } }
    fun setAlertOnlyFollows(v: Boolean) { viewModelScope.launch { prefs.setAlertOnlyFollows(v) } }
    fun setAlertMode(v: String) { viewModelScope.launch { prefs.setAlertMode(v) } }
    fun setAlertInterval(v: Int) { viewModelScope.launch { prefs.setAlertInterval(v); Alerts.schedule(getApplication(), alertEnabled.value, v) } }
    fun sendTestAlert() = Alerts.test(getApplication())

    // What to alert on: breaking (per source), shared categories across all sources, keywords, quiet hours.
    val alertBreaking = prefs.alertBreaking.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val alertOffSources = prefs.alertOffSources.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val alertCategories = prefs.alertCategories.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val alertKeywords = prefs.alertKeywords.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val quietEnabled = prefs.quietEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val quietStart = prefs.quietStart.stateIn(viewModelScope, SharingStarted.Eagerly, 22)
    val quietEnd = prefs.quietEnd.stateIn(viewModelScope, SharingStarted.Eagerly, 7)
    fun setAlertBreaking(v: Boolean) { viewModelScope.launch { prefs.setAlertBreaking(v) } }
    fun toggleAlertSource(id: String) {
        viewModelScope.launch { prefs.updateAlertOffSources { if (id in it) it - id else it + id } }
    }
    fun toggleAlertCategory(cat: String) {
        if (cat !in Categories.sharedCategories) return
        viewModelScope.launch { prefs.updateAlertCategories { if (cat in it) it - cat else it + cat } }
    }
    /** Adds a keyword alert (same matching as blocked keywords). Returns a message if it can't be added, else null. */
    fun addAlertKeyword(raw: String, scope: BlockScope): String? {
        val term = Blocking.clean(raw) ?: return "Enter 2 to 60 characters, with at least one letter or number, and no | symbol."
        val rule = BlockRule(term, scope)
        if (rule in Blocking.parseAll(alertKeywords.value)) return "You already have that alert."
        viewModelScope.launch { prefs.updateAlertKeywords { l -> if (Blocking.parseAll(l).contains(rule)) l else l + rule.line } }
        return null
    }
    fun removeAlertKeyword(line: String) {
        val gone = Blocking.parse(line)
        viewModelScope.launch { prefs.updateAlertKeywords { l -> l.filterNot { Blocking.parse(it) == gone } } }
    }
    fun setQuiet(enabled: Boolean, start: Int = quietStart.value, end: Int = quietEnd.value) { viewModelScope.launch { prefs.setQuiet(enabled, start, end) } }

    @kotlinx.serialization.Serializable
    private data class SettingsExport(
        val version: Int = 1, val follows: List<String> = emptyList(), val accent: String = "dynamic", val theme: String = "system",
        val alertOnlyFollows: Boolean = false, val alertMode: String = "breaking", val alertInterval: Int = 30,
        val blockedAuthors: List<String> = emptyList(), val sources: List<String> = emptyList(), val bbc: Boolean = true,
        val blockedTerms: List<String> = emptyList(),
        val alertBreaking: Boolean = true, val alertOffSources: List<String> = emptyList(), val alertCategories: List<String> = emptyList(),
        val alertKeywords: List<String> = emptyList(), val quietEnabled: Boolean = false, val quietStart: Int = 22, val quietEnd: Int = 7,
        val barOrder: List<String> = emptyList(), val readAnySite: Boolean = true,
        val blockedPublishers: List<String> = emptyList(), val searchEverywhere: Boolean = false, val everywhere: Boolean = false,
        val favorites: List<Story> = emptyList(),
        val hideRead: Boolean = false, val readerScale: Int = 100, val readerSpacing: Int = 120, val readerSerif: Boolean = false,
        val digestEnabled: Boolean = false, val digestHour: Int = 8, val homeMode: String = Prefs.HOME_SOURCES,
        val corners: String = "square",
    )

    fun exportJson(): String = kotlinx.serialization.json.Json { prettyPrint = true }
        .encodeToString(SettingsExport.serializer(), SettingsExport(1, follows.value, accent.value, themeMode.value, alertOnlyFollows.value, alertMode.value, alertInterval.value, blockedAuthors.value, sourceEntries.value, bbcEnabled.value, blockedTerms.value,
            alertBreaking.value, alertOffSources.value, alertCategories.value, alertKeywords.value, quietEnabled.value, quietStart.value, quietEnd.value, barOrderStored.value, readAnySite.value, blockedPublishers.value, searchEverywhere.value, everywhereOn.value, favoritesStored.value,
            hideRead.value, readerScale.value, readerSpacing.value, readerSerif.value, digestEnabled.value, digestHour.value, homeMode.value, corners.value))

    /** Validates then applies an exported settings file. Returns false if it isn't one. */
    fun importJson(text: String): Boolean = runCatching {
        val e = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(SettingsExport.serializer(), text)
        val follows = e.follows.map(Categories::normalize).filter(Categories::isValid).distinct()
        val accent = if (e.accent == "dynamic" || Regex("#[0-9A-Fa-f]{6}").matches(e.accent)) e.accent else "dynamic"
        val theme = if (e.theme in setOf("system", "light", "dark", "black")) e.theme else "system"
        viewModelScope.launch {
            prefs.set(follows); prefs.setAccent(accent); prefs.setTheme(theme)
            prefs.setAlertOnlyFollows(e.alertOnlyFollows)
            prefs.setAlertMode(if (e.alertMode in setOf("breaking", "top")) e.alertMode else "breaking")
            prefs.setAlertInterval(e.alertInterval.coerceIn(15, 720))
            prefs.setBbcEnabled(e.bbc)
            prefs.setAlertBreaking(e.alertBreaking)
            prefs.setAlertOffSources(e.alertOffSources.filter { it.length in 1..60 && '\n' !in it }.distinct())
            prefs.setAlertCategories(e.alertCategories.filter { it in Categories.sharedCategories }.distinct())
            prefs.setAlertKeywords(Blocking.parseAll(e.alertKeywords).map { it.line })
            prefs.setQuiet(e.quietEnabled, e.quietStart, e.quietEnd)
            prefs.setReadAnySite(e.readAnySite)
            if (e.barOrder.isNotEmpty()) prefs.setBarOrder(BarOrder.normalise(e.barOrder))
            prefs.setBlockedTerms(Blocking.parseAll(e.blockedTerms).map { it.line })
            prefs.setBlockedPublishers(e.blockedPublishers.mapNotNull(BlockedPublishers::clean).distinctBy(BlockedPublishers::key))
            if (e.favorites.isNotEmpty()) prefs.setFavorites(Favorites.clean(e.favorites)) // older exports have none: keep what is saved
            prefs.setSearchEverywhere(e.searchEverywhere)
            prefs.setEverywhereEnabled(e.everywhere)
            prefs.setSources(e.sources.filter { Sources.resolve(it) != null }.distinct())
            prefs.setBlockedAuthors(e.blockedAuthors.map(String::trim).filter { it.length in 2..80 }.distinctBy { Author.key(it) })
            prefs.setHideRead(e.hideRead)
            prefs.setReader(e.readerScale, e.readerSpacing, e.readerSerif)
            prefs.setDigest(e.digestEnabled, e.digestHour)
            prefs.setHomeMode(e.homeMode)
            prefs.setCorners(if (e.corners == "soft") "soft" else "square")
            StoriesWidget.restyle(getApplication(), accent)
            // The imported interval and digest time only take effect once the background checks are re-armed with them.
            Alerts.schedule(getApplication(), prefs.alertEnabled.first(), prefs.alertInterval.first())
            Digest.schedule(getApplication(), prefs.digestEnabled.first(), prefs.digestHour.first())
        }
        true
    }.getOrDefault(false)

    private val _home = MutableStateFlow(HomeData(emptyList(), emptyList()))
    val home: StateFlow<HomeData> = combine(_home, hidden, dismissed, readSkip) { h, hid, gone, read ->
        fun List<Story>.shown() = visible(hid).filter { it.url !in gone && it.url !in read }
        HomeData(h.breaking.shown(), h.mostRead.shown())
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, HomeData(emptyList(), emptyList()))
    private val _byCat = MutableStateFlow<Map<String, List<Story>>>(emptyMap())
    private val _top = MutableStateFlow<List<Story>>(emptyList())
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    /** True when nothing could be fetched in the last refresh (offline): what is showing is what was saved. */
    private val _refreshFailed = MutableStateFlow(false)
    val refreshFailed = _refreshFailed.asStateFlow()
    /** Stories that came in with the last refresh (not the first one of the session, when everything is new): marked NEW. */
    private val _newUrls = MutableStateFlow<Set<String>>(emptySet())
    val newUrls = _newUrls.asStateFlow()
    private fun loadedUrls(): Set<String> =
        (_home.value.breaking + _home.value.mostRead + _byCat.value.values.flatten()).mapTo(HashSet()) { it.url }
    private val _blocks = MutableStateFlow<Map<String, List<Block>>>(emptyMap())
    val blocks = _blocks.asStateFlow()
    private val _articleTopics = MutableStateFlow<Map<String, List<TopicRef>>>(emptyMap())
    val articleTopics = _articleTopics.asStateFlow()

    private val _articleInfo = MutableStateFlow<Map<String, ArticleInfo>>(emptyMap())
    /** Byline and dates per article URL. */
    val articleInfo = _articleInfo.asStateFlow()

    private val _pages = MutableStateFlow<Map<String, List<Story>?>>(emptyMap())
    /** Author/topic pages by follow key ("author:Name", "topic:id|Name"); a null value means still loading. */
    val pages: StateFlow<Map<String, List<Story>?>> by lazy {
        combine(_pages, hidden, _byCat, loadedBylines) { m, h, by, (pool, bl) ->
            m.mapValues { (k, l) ->
                when {
                    Categories.isXAuthor(k) -> writerStories(Categories.xauthorName(k), by.values.flatten())
                    // A BBC writer: what search found, plus every loaded story whose byline credits them.
                    Categories.isAuthor(k) -> Writers.storiesBy(Categories.authorName(k), pool, bl).let { mine -> if (l == null) mine.ifEmpty { null } else Writers.merge(l, mine) }
                    else -> l
                }?.visible(h)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    }

    /** A non-BBC writer's stories: whatever their publisher's feeds you follow have loaded, newest first. */
    private fun writerStories(name: String, pool: List<Story>): List<Story> = Writers.storiesBy(name, pool, emptyMap())

    /** Remembers who wrote each story the feeds named a writer for, so blocking works on them like on BBC bylines. */
    private fun seedBylines(m: Map<String, List<Story>>) {
        val found = m.values.flatten().filter { it.authors.isNotEmpty() }.associate { it.url to it.authors }
        if (found.isNotEmpty()) _bylines.update { it + found }
    }

    fun loadPage(key: String, force: Boolean = false) {
        if (Categories.isXAuthor(key)) { _pages.update { it + (key to emptyList()) }; return } // derived in [pages], nothing to fetch
        if (!force && _pages.value[key] != null) return
        if (_pages.value.containsKey(key) && _pages.value[key] == null) return // already loading
        _pages.update { it + (key to null) }
        viewModelScope.launch {
            val list = runCatching { repo.followStories(key) }.getOrDefault(emptyList())
            _pages.update { it + (key to list) }
            scanBylines()
        }
    }

    private val _searchHits = MutableStateFlow("" to emptyList<Story>())
    /** Live BBC search results for the Search tab, tagged with the query they answer. */
    val searchHits: StateFlow<Pair<String, List<Story>>> by lazy {
        combine(_searchHits, hidden) { (q, l), h -> q to l.visible(h) }.stateIn(viewModelScope, SharingStarted.Eagerly, "" to emptyList())
    }
    private var searchJob: kotlinx.coroutines.Job? = null
    private var lastQuery = ""
    /** Search also looks across publishers worldwide (Google News / Bing News), not only BBC. */
    val searchEverywhere = prefs.searchEverywhere.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setSearchEverywhere(on: Boolean) { viewModelScope.launch { prefs.setSearchEverywhere(on); search(lastQuery) } }

    private val triedResolve = HashSet<String>()
    private var resolveJob: kotlinx.coroutines.Job? = null
    /**
     * Google's links are wrappers: find the real article addresses for the first few (spaced by the limiter, one run at a time) and
     * swap them in wherever the story is showing, so they open as articles in the reader.
     */
    private fun resolveGoogle(stories: List<Story>) {
        val todo = stories.filter(Everywhere::needsResolving).map { it.url }.filter { triedResolve.add(it) }.take(8)
        if (todo.isEmpty()) return
        val prev = resolveJob
        resolveJob = viewModelScope.launch {
            prev?.join()
            for (old in todo) {
                val real = repo.resolveGoogleLink(old) ?: continue
                fun Story.swap() = if (url == old) copy(id = real, url = real) else this
                _searchHits.update { (q, l) -> q to l.map { it.swap() } }
                _everywhereHome.update { l -> l.map { it.swap() } }
                _byCat.update { m -> m.mapValues { (k, l) -> if (Categories.isEverywhere(k)) l.map { it.swap() } else l } }
                _ewFeed.update { m -> m.mapValues { (_, l) -> l.map { it.swap() } } }
            }
        }
    }

    private val _everywhereHome = MutableStateFlow(emptyList<Story>())
    /** Home page "From everywhere": Google News top stories for your region, cached 15 minutes, with blocking applied. */
    val everywhereHome: StateFlow<List<Story>> by lazy {
        combine(_everywhereHome, hidden, dismissed, readSkip) { l, h, gone, read -> l.visible(h).filter { it.url !in gone && it.url !in read } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    }
    private suspend fun loadEverywhereHome() {
        if (!everywhereOn.value) { _everywhereHome.value = emptyList(); return }
        val top = repo.everywhereTop()
        if (top.isNotEmpty()) _everywhereHome.value = top
        resolveGoogle(top)
    }

    fun search(q: String) {
        searchJob?.cancel()
        val t = q.trim()
        lastQuery = t
        if (t.length < 2) { _searchHits.value = "" to emptyList(); return }
        searchJob = viewModelScope.launch {
            // Typing is debounced harder when it will hit Google/Bing, so a word costs one request, not one per letter.
            val everywhere = everywhereOn.value && searchEverywhere.value
            kotlinx.coroutines.delay(if (everywhere) 900 else 400)
            val (bbc, world) = kotlinx.coroutines.coroutineScope {
                val b = async { if (bbcEnabled.value) repo.search(t) else emptyList() }
                val w = async { if (everywhere) repo.everywhere(t) else emptyList() }
                b.await() to w.await()
            }
            _searchHits.value = t to Everywhere.merge(bbc, world)
            scanBylines()
            resolveGoogle(world)
        }
    }

    private val triedKeywords = mutableSetOf<String>()
    /** Turns keyword follows into real BBC topic follows where a matching topic exists (once per keyword per launch). */
    private fun resolveKeywords() = viewModelScope.launch {
        if (!bbcEnabled.value) return@launch
        for (c in categories.value.filter { Categories.isKeyword(it) && triedKeywords.add(it) }) {
            val t = runCatching { repo.resolveTopic(c.removePrefix(Categories.KW)) }
                .onFailure { triedKeywords.remove(c) } // retry on the next refresh/launch
                .getOrNull() ?: continue
            val f = Categories.topicFollow(t.id, t.name)
            prefs.updateCategories { cur -> if (c in cur) cur.map { if (it == c) f else it }.distinct() else cur }
        }
    }

    /** The added source a link belongs to (catalogue sources open from other apps; custom feeds from Share > Firsthand), or null. */
    fun linkSource(url: String): Source? = Sources.matchLink(url, sources.value)

    /** Opens an added source's article in the reader (headline and picture are read from the page first). */
    /** Opens any shared web page in the reader (headline and picture from the page; the site's address gives its name). */
    fun openWebLink(url: String, openUrl: String? = null) { viewModelScope.launch { pendingOpen.value = repo.storyFromSourceLink(url, Sources.siteName(url), pageName = true, openUrl = openUrl) } }

    fun openSourceLink(src: Source, url: String, openUrl: String? = null) { viewModelScope.launch { pendingOpen.value = repo.storyFromSourceLink(url, src.name, openUrl = openUrl) } }

    /** Opens a tapped bbc.com / bbc.co.uk news link in the reader (title/image are read from the page first). */
    fun openLink(link: DeepLinks.Link) { viewModelScope.launch { pendingOpen.value = repo.storyFromLink(link) } }

    // In-app updates (GitHub Releases of this repo).
    sealed interface UpdateState {
        data object Idle : UpdateState
        data object Checking : UpdateState
        data object UpToDate : UpdateState
        data class Available(val release: UpdateChecker.Release) : UpdateState
        data class Error(val message: String) : UpdateState
    }
    private val http = okhttp3.OkHttpClient()
    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update = _update.asStateFlow()
    private val installedCode: Long get() = getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).longVersionCode
    val installedName: String get() = getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).versionName.orEmpty()

    fun checkForUpdate() {
        if (_update.value is UpdateState.Checking) return
        _update.value = UpdateState.Checking
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { UpdateChecker.check(http, installedCode) }
            prefs.setUpdateCheckedAt(System.currentTimeMillis())
            _update.value = when (r) {
                is UpdateChecker.Result.Found -> UpdateState.Available(r.release)
                UpdateChecker.Result.UpToDate -> UpdateState.UpToDate
                is UpdateChecker.Result.Failed -> UpdateState.Error(r.message)
            }
        }
    }

    /**
     * Opens the release APK's link in the browser, which downloads it; the user then opens the file and Android's own installer
     * takes over. Firsthand deliberately has no install permission and no installer of its own: with them, Google Play Protect
     * blocked the app as harmful.
     */
    fun openUpdateDownload(r: UpdateChecker.Release) {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(r.apkUrl)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { _update.value = UpdateState.Error("Couldn't open the browser. Download it from ${r.apkUrl}") }
    }

    /** A story to open on screen, set when the app is launched from an alert or a BBC link. */
    val pendingOpen = MutableStateFlow<Story?>(null)

    fun toggleFollow(f: String) { viewModelScope.launch { prefs.updateCategories { c -> if (f in c) c - f else c + f } } }

    private val hiddenAndRead = combine(hidden, readSkip) { h, r -> h to r }

    /** Every BBC story loaded so far and the bylines read for them, so a BBC writer's page and follow list what they wrote. */
    private val loadedBylines: StateFlow<Pair<List<Story>, Map<String, List<Author>>>> = combine(_home, _top, _byCat, _pages, _bylines) { h, top, by, pages, bl ->
        (h.breaking + h.mostRead + top + by.values.flatten() + pages.values.filterNotNull().flatten()).filter { it.source == null && it.url in bl } to bl
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<Story>() to emptyMap())

    /** Stories per followed item, in the user's order. Keywords match across everything loaded. */
    val topicStories: StateFlow<Map<String, List<Story>>> = combine(categories, _byCat, _home, combine(_top, loadedBylines) { t, l -> t to l }, hiddenAndRead) { cats, by, h, topAndBylines, hr ->
        val (top, writers) = topAndBylines
        val (hid, read) = hr
        val pool = (h.breaking + h.mostRead + top + by.values.flatten()).distinctBy { it.url }
        cats.associateWith { c ->
            if (Categories.isXAuthor(c)) writerStories(Categories.xauthorName(c), by.values.flatten()).visible(hid)
            else if (Categories.isAuthor(c)) Writers.merge(by[c].orEmpty(), Writers.storiesBy(Categories.authorName(c), writers.first, writers.second)).visible(hid)
            else if (Categories.isKeyword(c)) {
                // BBC search results, plus anything already loaded that mentions the word.
                val k = c.removePrefix(Categories.KW).lowercase()
                (by[c].orEmpty() + pool.filter { (it.title + " " + it.summary).lowercase().contains(k) }).distinctBy { it.url }.visible(hid)
            } else by[c].orEmpty().visible(hid)
        }.mapValues { (_, l) -> if (read.isEmpty()) l else l.filter { it.url !in read } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * Other publishers' versions of each story ("Also: Sky News, Guardian"), found across everything loaded. Worked out off the
     * main thread: it compares every headline with the others that share a word.
     */
    val alsoCovered: StateFlow<Map<String, List<Story>>> = combine(_home, _byCat, _top, _ewFeed, hidden) { h, by, top, ew, hid ->
        StoryClusters.alsoCovered((h.breaking + h.mostRead + top + by.values.flatten() + ew.values.flatten()).visible(hid))
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** "For you": round-robin mix across followed items, in the user's order, one card per news story, minus swiped-away ones. */
    val forYou: StateFlow<List<Story>> = combine(topicStories, alsoCovered, dismissed) { m, also, gone ->
        StoryClusters.dedupe(ForYouMix.mix(m.values.toList()), also).filter { it.url !in gone }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** For you on the Everywhere home page: a mix across the rows built from your follows. */
    val everywhereForYou: StateFlow<List<Story>> = combine(_ewFeed, hiddenAndRead, alsoCovered, dismissed) { m, hr, also, gone ->
        val (hid, read) = hr
        StoryClusters.dedupe(ForYouMix.mix(m.values.map { it.visible(hid) }, perList = 8), also).filter { it.url !in gone && it.url !in read }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val everywhereLoading = _ewLoading.asStateFlow()

    /** The favourites page: saved stories, newest saved first, with blocking applied like every other list. */
    val favorites: StateFlow<List<Story>> = combine(favoritesStored, hidden) { l, h -> l.visible(h) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val searchPool: StateFlow<List<Story>> = combine(_home, _byCat, _top, hidden) { h, by, top, hid ->
        (h.breaking + h.mostRead + top + by.values.flatten()).distinctBy { it.url }.visible(hid)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        Alerts.ensureChannel(app)
        // Which publishers' links the app is eligible to open follows what is added (and BBC), so Android's "Open by default" lists them.
        viewModelScope.launch { combine(sources, bbcEnabled) { s, b -> s to b }.collect { (s, b) -> SourceLinks.sync(app, s, b) } }
        viewModelScope.launch { Alerts.schedule(app, prefs.alertEnabled.first(), prefs.alertInterval.first()) }
        // Load feeds for followed topics as the list changes (only what's missing).
        viewModelScope.launch {
            categories.collect { cats ->
                val missing = cats.filter { it !in _byCat.value }
                if (missing.isNotEmpty()) { val got = repo.allCategories(missing); _byCat.update { it + got }; seedBylines(got); scanBylines(); got.filterKeys(Categories::isEverywhere).values.forEach(::resolveGoogle) }
                resolveKeywords()
            }
        }
        // "Hide read" starts from what had been read before this launch.
        viewModelScope.launch { _readSnapshot.value = prefs.readUrls.first().toSet() }
        refresh()
        viewModelScope.launch { blockedAuthors.collect { scanBylines() } }
        // The Everywhere home page follows the follow list: reload its rows when the queries change.
        viewModelScope.launch { categories.collect { loadEverywhereFeed(force = false) } }
        viewModelScope.launch { combine(homeMode, everywhereOn) { m, on -> m to on }.collect { (m, on) -> loadEverywhereFeed(m, on, force = false) } }
        // Keep the home screen widget showing the top of For you.
        viewModelScope.launch {
            combine(homeMode, everywhereOn, forYou, everywhereForYou) { m, on, mine, ew -> if (m == Prefs.HOME_EVERYWHERE && on) ew else mine }
                .map { it.take(StoriesWidget.COUNT) }
                .distinctUntilChangedBy { l -> l.map { it.url } }
                .collect { if (it.isNotEmpty()) StoriesWidget.publish(getApplication(), it) }
        }
        // Quiet update check at most every 12 hours; the result shows in Settings > Updates.
        viewModelScope.launch {
            if (System.currentTimeMillis() - prefs.updateCheckedAt.first() > 12 * 3600_000L) checkForUpdate()
        }
    }

    private var lastRefresh = 0L
    fun refresh() = refreshWith(bbcEnabled.value, categories.value)

    /** Refreshes when the app comes back to the front after a while, so For you is current (the "New stories" pill says so). */
    fun refreshIfStale() { if (!_refreshing.value && System.currentTimeMillis() - lastRefresh > 10 * 60_000L) refresh() }

    private fun refreshWith(bbc: Boolean, cats: List<String>) = viewModelScope.launch {
        _refreshing.value = true
        lastRefresh = System.currentTimeMillis()
        val began = lastRefresh
        val before = loadedUrls()
        _readSnapshot.value = readUrls.value
        try {
            if (bbc) {
                // A failed load (offline, BBC down) keeps what is showing instead of emptying the page.
                val h = repo.home()
                if (h.breaking.isNotEmpty() || h.mostRead.isNotEmpty()) _home.value = h
                repo.top().takeIf { it.isNotEmpty() }?.let { _top.value = it }
            }
            val got = repo.allCategories(cats).also(::seedBylines)
            // Merge rather than replace: a follow added while this was loading keeps the stories it loaded meanwhile, and a
            // feed that came back empty keeps its last stories. Follows that are gone are dropped.
            _byCat.update { cur ->
                val keep = cats.toSet() + categories.value
                cur.filterKeys { it in keep } + got.filter { (k, v) -> v.isNotEmpty() || k !in cur }
            }
            loadEverywhereHome()
            loadEverywhereFeed()
            if (before.isNotEmpty()) _newUrls.value = loadedUrls() - before
            _refreshFailed.value = repo.lastFailAt >= began && repo.lastOkAt < began
            _byCat.value.values.forEach { resolveGoogle(it.filter { s -> s.source != null }) }
        } finally {
            _refreshing.value = false
        }
        scanBylines()
    }

    /** Video page details by URL; a null value means the page couldn't be read. */
    private val _videos = MutableStateFlow<Map<String, VideoInfo?>>(emptyMap())
    val videos = _videos.asStateFlow()
    fun loadVideo(s: Story) {
        if (_videos.value[s.url] != null) return // a page that couldn't be read (null) is tried again next time
        viewModelScope.launch { val v = repo.video(s); _videos.update { it + (s.url to v) } }
    }
    suspend fun videoStream(versionId: String): String? = repo.videoStream(versionId)

    /** Where a share.google / search.app link really goes. */
    suspend fun resolveShortLink(url: String): String = repo.resolveShortLink(url)

    private val _live = MutableStateFlow<Map<String, List<LivePost>>>(emptyMap())
    val live = _live.asStateFlow()

    fun loadLive(s: Story) { viewModelScope.launch { _live.update { it + (s.url to repo.live(s)) } } }

    /** Saves the visible follows, keeping any BBC ones that are hidden while BBC is off. */
    fun setCategories(list: List<String>) {
        // Follows hidden while BBC News or Everywhere is off are kept, so switching back restores them.
        val bbc = bbcEnabled.value; val ew = everywhereOn.value
        viewModelScope.launch {
            prefs.updateCategories { stored ->
                val hiddenNow = stored.filter { (!bbc && Categories.isBbc(it)) || (!ew && Categories.isEverywhere(it)) }
                list + hiddenNow.filterNot { it in list }
            }
        }
    }

    /** Articles whose text couldn't be read last time (offline, timeout): opening them again tries again. */
    private val unreadable = java.util.Collections.synchronizedSet(HashSet<String>())

    fun loadArticle(s: Story, force: Boolean = false) {
        if (!force && _blocks.value.containsKey(s.url) && s.url !in unreadable) return
        if (force || s.url in unreadable) _blocks.update { it - s.url } // back to the spinner while it loads again
        viewModelScope.launch {
            val a = repo.article(s)
            if (a.blocks.isEmpty() && !a.info.paywalled) unreadable += s.url else unreadable -= s.url
            _blocks.update { it + (s.url to a.blocks) }
            _articleTopics.update { it + (s.url to a.topics) }
            _articleInfo.update { it + (s.url to a.info) }
            if (a.info.authors.isNotEmpty()) _bylines.update { it + (s.url to a.info.authors) }
        }
    }
}
