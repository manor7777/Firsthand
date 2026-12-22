package app.firsthand.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("prefs")

/** Ordered list of chosen categories ("My News"). */
class Prefs(private val ctx: Context) {
    private val key = stringPreferencesKey("categories")
    private val default = listOf("World", "Tech", "Sport", "Science")

    private fun decodeCategories(v: String?): List<String> =
        v?.let { (if ('\n' in it) it.split('\n') else it.split('|')) }?.map(Categories::normalize)?.filter(Categories::isValid)?.distinct() ?: default

    val categories: Flow<List<String>> = ctx.store.data.map { p -> decodeCategories(p[key]) }

    /**
     * Read-modify-write in one step. DataStore runs edits one at a time on the stored value, so two quick taps (heart twice,
     * follow then unfollow) both apply instead of the second overwriting the first with a stale list.
     */
    suspend fun updateCategories(f: (List<String>) -> List<String>) { ctx.store.edit { it[key] = f(decodeCategories(it[key])).joinToString("\n") } }
    private suspend fun updateLines(k: androidx.datastore.preferences.core.Preferences.Key<String>, f: (List<String>) -> List<String>) {
        ctx.store.edit { it[k] = f(lines(it[k])).joinToString("\n") }
    }

    private val accentKey = stringPreferencesKey("accent")
    private val themeKey = stringPreferencesKey("theme")
    private val cornersKey = stringPreferencesKey("corners")
    /** A hex colour, or "dynamic" for the wallpaper's; slate blue until one is chosen. */
    val accent: Flow<String> = ctx.store.data.map { it[accentKey] ?: app.firsthand.ui.DEFAULT_ACCENT }
    /** Card corners: "square" or "soft". */
    val corners: Flow<String> = ctx.store.data.map { if (it[cornersKey] == "soft") "soft" else "square" }
    suspend fun setCorners(v: String) { ctx.store.edit { it[cornersKey] = v } }
    val theme: Flow<String> = ctx.store.data.map { it[themeKey] ?: "system" }
    suspend fun setAccent(v: String) { ctx.store.edit { it[accentKey] = v } }
    suspend fun setTheme(v: String) { ctx.store.edit { it[themeKey] = v } }
    private val barKey = stringPreferencesKey("bar_order")
    /** The bottom bar's button order (see BarOrder); always all four ids. */
    val barOrder: Flow<List<String>> = ctx.store.data.map { BarOrder.parse(it[barKey]) }
    suspend fun setBarOrder(v: List<String>) { ctx.store.edit { it[barKey] = BarOrder.encode(v) } }
    private val barTipKey = booleanPreferencesKey("bar_tip_seen")
    /** True once the one-time "press and hold to rearrange" tip has been dismissed. */
    val barTipSeen: Flow<Boolean> = ctx.store.data.map { it[barTipKey] ?: false }
    suspend fun setBarTipSeen(v: Boolean) { ctx.store.edit { it[barTipKey] = v } }

    // Breaking-news alerts
    private val aEnabled = booleanPreferencesKey("alert_enabled")
    private val aFollows = booleanPreferencesKey("alert_only_follows")
    private val aMode = stringPreferencesKey("alert_mode")
    private val aInterval = intPreferencesKey("alert_interval_min")
    private val aSeen = stringPreferencesKey("alert_seen")
    val alertEnabled: Flow<Boolean> = ctx.store.data.map { it[aEnabled] ?: false }
    val alertOnlyFollows: Flow<Boolean> = ctx.store.data.map { it[aFollows] ?: false }
    val alertMode: Flow<String> = ctx.store.data.map { it[aMode] ?: "breaking" }
    val alertInterval: Flow<Int> = ctx.store.data.map { it[aInterval] ?: 30 }
    val alertSeen: Flow<List<String>> = ctx.store.data.map { it[aSeen]?.split('\n')?.filter(String::isNotEmpty) ?: emptyList() }
    suspend fun setAlertEnabled(v: Boolean) { ctx.store.edit { it[aEnabled] = v } }
    suspend fun setAlertOnlyFollows(v: Boolean) { ctx.store.edit { it[aFollows] = v } }
    suspend fun setAlertMode(v: String) { ctx.store.edit { it[aMode] = v } }
    suspend fun setAlertInterval(v: Int) { ctx.store.edit { it[aInterval] = v } }
    suspend fun setAlertSeen(v: List<String>) { ctx.store.edit { it[aSeen] = v.joinToString("\n") } }

    // What to alert on beyond the basics: breaking on/off, which sources, shared categories, keywords, quiet hours.
    private val aBreaking = booleanPreferencesKey("alert_breaking")
    private val aOffSources = stringPreferencesKey("alert_off_sources")
    private val aCategories = stringPreferencesKey("alert_categories")
    private val aKeywords = stringPreferencesKey("alert_keywords")
    private val aPrimed = stringPreferencesKey("alert_primed")
    private val qEnabled = booleanPreferencesKey("quiet_enabled")
    private val qStart = intPreferencesKey("quiet_start")
    private val qEnd = intPreferencesKey("quiet_end")
    private fun lines(v: String?) = v?.split('\n')?.filter(String::isNotBlank) ?: emptyList()
    val alertBreaking: Flow<Boolean> = ctx.store.data.map { it[aBreaking] ?: true }
    /** Source ids ("bbc" or a catalogue id) switched off for alerts; everything added is on by default. */
    val alertOffSources: Flow<List<String>> = ctx.store.data.map { lines(it[aOffSources]) }
    /** Shared categories (see Categories.sharedCategories) to alert on across every source. */
    val alertCategories: Flow<List<String>> = ctx.store.data.map { lines(it[aCategories]) }
    /** Keyword alert rules, stored like blocked keywords ("subject|term"). */
    val alertKeywords: Flow<List<String>> = ctx.store.data.map { lines(it[aKeywords]) }
    /** Alert rules that have already been learned once (see AlertPlanner). */
    val alertPrimed: Flow<List<String>> = ctx.store.data.map { lines(it[aPrimed]) }
    val quietEnabled: Flow<Boolean> = ctx.store.data.map { it[qEnabled] ?: false }
    val quietStart: Flow<Int> = ctx.store.data.map { it[qStart] ?: 22 }
    val quietEnd: Flow<Int> = ctx.store.data.map { it[qEnd] ?: 7 }
    suspend fun setAlertBreaking(v: Boolean) { ctx.store.edit { it[aBreaking] = v } }
    suspend fun setAlertOffSources(v: List<String>) { ctx.store.edit { it[aOffSources] = v.joinToString("\n") } }
    suspend fun setAlertCategories(v: List<String>) { ctx.store.edit { it[aCategories] = v.joinToString("\n") } }
    suspend fun setAlertKeywords(v: List<String>) { ctx.store.edit { it[aKeywords] = v.joinToString("\n") } }
    suspend fun setAlertPrimed(v: Collection<String>) { ctx.store.edit { it[aPrimed] = v.joinToString("\n") } }
    suspend fun updateAlertOffSources(f: (List<String>) -> List<String>) = updateLines(aOffSources, f)
    suspend fun updateAlertCategories(f: (List<String>) -> List<String>) = updateLines(aCategories, f)
    suspend fun updateAlertKeywords(f: (List<String>) -> List<String>) = updateLines(aKeywords, f)
    suspend fun setQuiet(enabled: Boolean, start: Int, end: Int) { ctx.store.edit { it[qEnabled] = enabled; it[qStart] = start.coerceIn(0, 23); it[qEnd] = end.coerceIn(0, 23) } }

    // Writers whose articles are hidden everywhere (display names, one per line).
    private val blockedKey = stringPreferencesKey("blocked_authors")
    val blockedAuthors: Flow<List<String>> = ctx.store.data.map { it[blockedKey]?.split('\n')?.filter(String::isNotBlank) ?: emptyList() }
    suspend fun setBlockedAuthors(v: List<String>) { ctx.store.edit { it[blockedKey] = v.joinToString("\n") } }
    suspend fun updateBlockedAuthors(f: (List<String>) -> List<String>) = updateLines(blockedKey, f)

    // Keywords whose stories are hidden: "subject|Justin Bieber" or "story|Justin Bieber", one per line (see Blocking).
    private val termsKey = stringPreferencesKey("blocked_terms")
    val blockedTerms: Flow<List<String>> = ctx.store.data.map { it[termsKey]?.split('\n')?.filter(String::isNotBlank) ?: emptyList() }
    suspend fun setBlockedTerms(v: List<String>) { ctx.store.edit { it[termsKey] = v.joinToString("\n") } }
    suspend fun updateBlockedTerms(f: (List<String>) -> List<String>) = updateLines(termsKey, f)

    // Publishers whose stories are hidden everywhere ("Sky News", "dailymail.co.uk"), one per line (see BlockedPublishers).
    private val pubsKey = stringPreferencesKey("blocked_publishers")
    val blockedPublishers: Flow<List<String>> = ctx.store.data.map { it[pubsKey]?.split('\n')?.filter(String::isNotBlank) ?: emptyList() }
    suspend fun setBlockedPublishers(v: List<String>) { ctx.store.edit { it[pubsKey] = v.joinToString("\n") } }
    suspend fun updateBlockedPublishers(f: (List<String>) -> List<String>) = updateLines(pubsKey, f)

    // Master switch for Everywhere (Google News / Bing News): off hides the Search chip, "Everywhere" follows and the home section.
    private val everywhereOnKey = booleanPreferencesKey("everywhere_enabled")
    val everywhereEnabled: Flow<Boolean> = ctx.store.data.map { it[everywhereOnKey] ?: false }
    suspend fun setEverywhereEnabled(v: Boolean) { ctx.store.edit { it[everywhereOnKey] = v } }

    // Whether Search also looks across publishers worldwide (Google News / Bing News feeds).
    private val everywhereKey = booleanPreferencesKey("search_everywhere")
    val searchEverywhere: Flow<Boolean> = ctx.store.data.map { it[everywhereKey] ?: false }
    suspend fun setSearchEverywhere(v: Boolean) { ctx.store.edit { it[everywhereKey] = v } }

    // BBC News is a source like any other and can be switched off (its follows are kept, just hidden, so switching back restores them).
    private val bbcKey = booleanPreferencesKey("bbc_enabled")
    private val readAnyKey = booleanPreferencesKey("read_any_site")
    /** Whether a website shared to the app opens in the reader (default) or just in the browser. */
    val readAnySite: Flow<Boolean> = ctx.store.data.map { it[readAnyKey] ?: true }
    suspend fun setReadAnySite(v: Boolean) { ctx.store.edit { it[readAnyKey] = v } }
    val bbcEnabled: Flow<Boolean> = ctx.store.data.map { it[bbcKey] ?: true }
    suspend fun setBbcEnabled(v: Boolean) { ctx.store.edit { it[bbcKey] = v } }

    // Saved stories (hearts), newest first, as JSON (see Favorites).
    private val favoritesKey = stringPreferencesKey("favorites")
    val favorites: Flow<List<Story>> = ctx.store.data.map { Favorites.decode(it[favoritesKey]) }
    suspend fun setFavorites(v: List<Story>) { ctx.store.edit { it[favoritesKey] = Favorites.encode(v) } }
    /** Applies [f] to the stored favourites atomically and returns the new list. */
    suspend fun updateFavorites(f: (List<Story>) -> List<Story>): List<Story> {
        var out = emptyList<Story>()
        ctx.store.edit { out = f(Favorites.decode(it[favoritesKey])); it[favoritesKey] = Favorites.encode(out) }
        return out
    }

    // Added news sources: "p:<catalogue id>" or "c:<https rss url>|<name>", one per line (see Sources).
    private val sourcesKey = stringPreferencesKey("sources")
    val sources: Flow<List<String>> = ctx.store.data.map { it[sourcesKey]?.split('\n')?.filter(String::isNotBlank) ?: emptyList() }
    suspend fun setSources(v: List<String>) { ctx.store.edit { it[sourcesKey] = v.joinToString("\n") } }
    suspend fun updateSources(f: (List<String>) -> List<String>) = updateLines(sourcesKey, f)

    // Stories opened in the reader (addresses, newest last), so cards can be dimmed and optionally hidden.
    private val readKey = stringPreferencesKey("read_urls")
    private val hideReadKey = booleanPreferencesKey("hide_read")
    val readUrls: Flow<List<String>> = ctx.store.data.map { lines(it[readKey]) }
    val hideRead: Flow<Boolean> = ctx.store.data.map { it[hideReadKey] ?: false }
    suspend fun addRead(url: String) = updateLines(readKey) { l -> if (l.lastOrNull() == url) l else (l - url + url).takeLast(MAX_READ) }
    suspend fun setHideRead(v: Boolean) { ctx.store.edit { it[hideReadKey] = v } }

    // Stories swiped away from For you (addresses, newest last).
    private val dismissedKey = stringPreferencesKey("dismissed_urls")
    val dismissedUrls: Flow<List<String>> = ctx.store.data.map { lines(it[dismissedKey]) }
    suspend fun addDismissed(url: String) = updateLines(dismissedKey) { l -> (l - url + url).takeLast(MAX_READ) }
    suspend fun removeDismissed(url: String) = updateLines(dismissedKey) { l -> l - url }

    // Reader text: size and line spacing in percent, and serif or sans.
    private val rScale = intPreferencesKey("reader_scale")
    private val rSpacing = intPreferencesKey("reader_spacing")
    private val rSerif = booleanPreferencesKey("reader_serif")
    val readerScale: Flow<Int> = ctx.store.data.map { (it[rScale] ?: 100).coerceIn(80, 160) }
    val readerSpacing: Flow<Int> = ctx.store.data.map { (it[rSpacing] ?: 120).coerceIn(100, 180) }
    val readerSerif: Flow<Boolean> = ctx.store.data.map { it[rSerif] ?: false }
    suspend fun setReader(scale: Int, spacing: Int, serif: Boolean) {
        ctx.store.edit { it[rScale] = scale.coerceIn(80, 160); it[rSpacing] = spacing.coerceIn(100, 180); it[rSerif] = serif }
    }

    // Daily digest: one notification a day at [digestHour] with the top stories from your follows.
    private val dEnabled = booleanPreferencesKey("digest_enabled")
    private val dHour = intPreferencesKey("digest_hour")
    val digestEnabled: Flow<Boolean> = ctx.store.data.map { it[dEnabled] ?: false }
    val digestHour: Flow<Int> = ctx.store.data.map { (it[dHour] ?: 8).coerceIn(0, 23) }
    suspend fun setDigest(enabled: Boolean, hour: Int) { ctx.store.edit { it[dEnabled] = enabled; it[dHour] = hour.coerceIn(0, 23) } }

    // What For you is built from: "sources" (your sources, the default) or "everywhere" (publishers worldwide, by your follows).
    private val homeModeKey = stringPreferencesKey("home_mode")
    val homeMode: Flow<String> = ctx.store.data.map { if (it[homeModeKey] == HOME_EVERYWHERE) HOME_EVERYWHERE else HOME_SOURCES }
    suspend fun setHomeMode(v: String) { ctx.store.edit { it[homeModeKey] = if (v == HOME_EVERYWHERE) HOME_EVERYWHERE else HOME_SOURCES } }

    private val updChecked = longPreferencesKey("update_checked_at")
    val updateCheckedAt: Flow<Long> = ctx.store.data.map { it[updChecked] ?: 0L }
    suspend fun setUpdateCheckedAt(v: Long) { ctx.store.edit { it[updChecked] = v } }

    suspend fun set(list: List<String>) { ctx.store.edit { it[key] = list.joinToString("\n") } }

    companion object {
        /** How many read / dismissed addresses are remembered (oldest are forgotten first). */
        const val MAX_READ = 1500
        const val HOME_SOURCES = "sources"
        const val HOME_EVERYWHERE = "everywhere"
    }
}
