package app.firsthand.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import app.firsthand.AppViewModel.UpdateState
import app.firsthand.platform.ExternalBrowser
import app.firsthand.update.UpdateChecker
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import app.firsthand.data.BlockScope
import app.firsthand.data.Blocking
import app.firsthand.data.Categories
import app.firsthand.data.Source
import app.firsthand.data.Sources

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    accent: String, mode: String, corners: String,
    onAccent: (String) -> Unit, onMode: (String) -> Unit, onCorners: (String) -> Unit, onResetBar: () -> Unit,
    exportJson: () -> String, importJson: (String) -> Boolean, alerts: AlertState, updates: UpdateUi, blocked: BlockedUi, sources: SourcesUi,
    reader: ReaderUi = ReaderUi(100, 120, false) { _, _, _ -> },
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    var hex by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) status = runCatching {
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(exportJson().toByteArray()) }
        }.fold({ "Settings exported." }, { "Export failed." })
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) status = runCatching {
            ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        }.getOrNull()?.let { if (importJson(it)) "Settings imported." else "That file isn't a Firsthand settings export." } ?: "Couldn't read that file."
    }
    BackHandlerCompat(onBack)
    val tabs = listOf("General", "Sources", "Links", "Blocking", "Alerts")
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("Settings", leading = { SquareButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onBack) })
            TextTabs(tabs, tab, { tab = it })
            key(tab) { // each tab opens scrolled to the top
                Column(
                    Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)).verticalScroll(rememberScrollState())
                        .padding(horizontal = Gutter).padding(top = 6.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (intArrayOf(4, 0, 1, 2, 3)[tab]) { // the pill order differs from the order the sections are written in below
                        0 -> {
                    SectionCard("Everywhere") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Search the whole web's news", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text("Adds an Everywhere option to Search, lets you follow a keyword across all publishers in My News (so it shows in For you), and puts a From everywhere selection on the home page. Uses the Google News and Bing News feeds in your language, spaced out and cached so they don't block you. Hide publishers or topics in Blocking.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(sources.everywhereOn, sources.setEverywhere)
                    }
                    if (sources.everywhereOn) {
                        Text("Home page", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChoiceChip(sources.homeMode != app.firsthand.data.Prefs.HOME_EVERYWHERE, { sources.setHomeMode(app.firsthand.data.Prefs.HOME_SOURCES) }, "Your sources")
                            ChoiceChip(sources.homeMode == app.firsthand.data.Prefs.HOME_EVERYWHERE, { sources.setHomeMode(app.firsthand.data.Prefs.HOME_EVERYWHERE) }, "Everywhere")
                        }
                        Text(
                            if (sources.homeMode == app.firsthand.data.Prefs.HOME_EVERYWHERE) "For you is built from publishers worldwide, tailored to what you follow: each topic you follow in My News (Tech, World, Sport...) reads that section of Google News, and keywords, BBC topics and local sections are searched across all publishers. Chips under the title narrow it to one of them. My News still shows your own sources."
                            else "For you shows your own sources. Choose Everywhere to build it from publishers worldwide instead, using the topics and keywords you already follow.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    }
                    SectionCard("News sources") {
                    Text("Add publishers that offer RSS feeds: local papers, national titles, world news. Their sections appear in My News under the publisher's name, and their writers can be followed or blocked like BBC ones.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!sources.bbcOn && sources.added.isEmpty()) Text("No sources added. Pick one below.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (sources.bbcOn) SourceRow("BBC News", "Default source · Home headlines, topics, writers, search and alerts", sources.removeBbc)
                    sources.added.forEach { src ->
                        SourceRow(src.name, if (src.custom) "Added by address" else "${src.feeds.size} sections · ${src.group}") { sources.remove(src) }
                    }
                    // After adding a publisher, offer to switch on opening its links here (Android needs the user to do that once).
                    var linkPrompt by remember { mutableStateOf<String?>(null) }
                    SourcePicker(
                        sources.added, sources.bbcOn,
                        onAdd = { sources.add(it); linkPrompt = it.name },
                        onAddBbc = { sources.setBbc(true); linkPrompt = "BBC News" },
                    )
                    linkPrompt?.let { name ->
                        AlertDialog(
                            onDismissRequest = { linkPrompt = null },
                            title = { Text("Open $name links here?") },
                            text = { Text("So an article you tap in Google Discover, a browser or another app opens in Firsthand, Android needs you to switch it on once: tap Open settings, then \"Add link\" and tick the $name addresses. You can skip this and still read $name from My News.") },
                            confirmButton = { TextButton({ linkPrompt = null; ExternalBrowser.openDefaultLinkSettings(ctx) }) { Text("Open settings") } },
                            dismissButton = { TextButton({ linkPrompt = null }) { Text("Not now") } },
                        )
                    }
                    var feedUrl by remember { mutableStateOf("") }
                    var feedName by remember { mutableStateOf("") }
                    var feedMsg by remember { mutableStateOf<String?>(null) }
                    var checking by remember { mutableStateOf(false) }
                    OutlinedTextField(feedUrl, { feedUrl = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Or add any RSS feed address") },
                        placeholder = { Text("https://example.com/feed.xml") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(feedName, { feedName = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name (optional)") })
                    SolidButton(
                        { checking = true; feedMsg = null
                            sources.addCustom(feedUrl, feedName) { m -> feedMsg = m; checking = false; if (m.startsWith("Added")) { feedUrl = ""; feedName = "" } } },
                        enabled = feedUrl.isNotBlank() && !checking,
                    ) { Text(if (checking) "Checking…" else "Add feed") }
                    feedMsg?.let { Text(it, color = if (it.startsWith("Added")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                    }
                        }
                        1 -> {
                    SectionCard("Opening links") {
                    Text("Open article links from BBC News and the publishers you've added (and Google share links to them) in Firsthand when you tap them elsewhere, such as in Google Discover. Android needs this switched on once: tap below, tap \"Add link\" and tick every address (the publishers' ones, plus share.google and search.app for links shared from Google). Android doesn't let unofficial apps switch this on themselves, and it only offers publishers you've added. If the official BBC News app is installed, turn its links off there. Feeds added by address can't be opened this way, but sharing one of their articles to Firsthand works.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Read shared websites", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text("Share any web page to Firsthand to read it here without cookie notices, ads or pop-ups. Pages that can't be read, and social, video and map links, open in your browser. Subscriber-only articles can't be unlocked.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(sources.readAny, sources.setReadAny)
                    }
                    var links by remember { mutableStateOf(ExternalBrowser.linkStatus(ctx)) }
                    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { links = ExternalBrowser.linkStatus(ctx) }
                    links?.let { l ->
                        val text = when {
                            l.allOn -> "On: all ${l.total} addresses open here."
                            !l.allowed -> "Off: \"Open supported links\" is switched off."
                            else -> "Partly on: ${l.total - l.off.size} of ${l.total}. Still off: ${l.off.joinToString(", ")}"
                        }
                        Text(text, color = if (l.allOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    }
                    SolidButton({ ExternalBrowser.openDefaultLinkSettings(ctx) }) { Text("Open link settings") }
                    }
                        }
                        2 -> {
                    SectionCard("Blocked writers") {
                    if (blocked.names.isEmpty()) Text("None. Block a writer from their page (tap their name under a headline).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else {
                        Text("Articles they wrote or co-wrote are hidden everywhere.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        blocked.names.forEach { n ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(n, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                LineButton({ blocked.unblock(n) }) { Text("Unblock") }
                            }
                    }
                        }
                    }
                    SectionCard("Blocked publishers") {
                    Text("Hide every story from a publisher, whether it comes from Everywhere search or a source you added. Use its name (Sky News) or website (skynews.com).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    var publisher by remember { mutableStateOf("") }
                    var publisherMsg by remember { mutableStateOf<String?>(null) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(publisher, { publisher = it.take(80); publisherMsg = null }, Modifier.weight(1f), singleLine = true, label = { Text("Publisher, e.g. Sky News") })
                        SolidButton({ val m = blocked.addPublisher(publisher); if (m == null) publisher = "" else publisherMsg = m }, enabled = publisher.isNotBlank()) { Text("Block") }
                    }
                    publisherMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    blocked.publishers.forEach { n ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(n, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            LineButton({ blocked.removePublisher(n) }) { Text("Unblock") }
                    }
                        }
                    }
                    SectionCard("Blocked keywords") {
                    Text("Hide stories about something you don't want to see. Choose how strictly to match:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Subject: the word is in the headline or the story's topic tags, so it's what the story is about. A story that only mentions it in passing stays.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Story: the word appears anywhere in the headline, summary or tags, even in passing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    var keyword by remember { mutableStateOf("") }
                    var keywordScope by remember { mutableStateOf(BlockScope.Subject) }
                    var keywordMsg by remember { mutableStateOf<String?>(null) }
                    OutlinedTextField(keyword, { keyword = it.take(60); keywordMsg = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Keyword or phrase, e.g. Justin Bieber") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BlockScope.entries.forEach { sc -> ChoiceChip(keywordScope == sc, { keywordScope = sc }, sc.label) }
                        Spacer(Modifier.weight(1f))
                        SolidButton({ val m = blocked.addTerm(keyword, keywordScope); if (m == null) keyword = "" else keywordMsg = m }, enabled = keyword.isNotBlank()) { Text("Block") }
                    }
                    keywordMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Blocking.parseAll(blocked.terms).forEach { rule ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.term, style = MaterialTheme.typography.bodyLarge)
                                Text(if (rule.scope == BlockScope.Subject) "Subject: headline or tags" else "Story: headline, summary or tags", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LineButton({ blocked.removeTerm(rule.line) }) { Text("Remove") }
                    }
                        }
                    }
                        }
                        3 -> {
                    AlertsTab(alerts) { status = it }
                        }
                        else -> {
                    SectionCard("Theme") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "System", "light" to "Light", "dark" to "Dark", "black" to "Black").forEach { (k, l) ->
                            ChoiceChip(mode == k, { onMode(k) }, l)
                    }
                        }
                    }
                    if (mode == "black") Text("Dark, on pure black: the screen's pixels are off behind the page, which saves battery on OLED screens.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SectionCard("Corners") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip(corners != CORNERS_SOFT, { onCorners(CORNERS_SQUARE) }, "Square")
                        ChoiceChip(corners == CORNERS_SOFT, { onCorners(CORNERS_SOFT) }, "Soft")
                    }
                    Text("The corners of cards, buttons and pictures.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SectionCard("Accent colour") {
                    Text("Colours the highlights, and tints the page, cards and lines with it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Swatch("Wallpaper (Material You)", null, accent == "dynamic") { onAccent("dynamic") }
                        AccentPresets.forEach { (name, h) -> Swatch(name, parseAccent(h), accent.equals(h, true)) { onAccent(h) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(hex, { hex = it.take(7) }, Modifier.weight(1f), singleLine = true, label = { Text("Custom hex, e.g. #FF6A00") })
                        LineButton({ if (parseAccent(hex) != null && Regex("#?[0-9A-Fa-f]{6}").matches(hex)) onAccent(if (hex.startsWith("#")) hex.uppercase() else "#" + hex.uppercase()) }) { Text("Apply") }
                    }
                    }
                    SectionCard("Reader text") {
                    ReaderTextSettings(reader)
                    }
                    SectionCard("Bottom bar") {
                    Text("Press and hold a button in the bottom bar, then drag it to where you want it. The first button is your home page (the second one if Search is first).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LineButton(onResetBar) { Text("Reset button order") }
                    }
                    SectionCard("Updates") {
                    Text("Installed version ${updates.installedName}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    when (val u = updates.state) {
                        UpdateState.Idle -> LineButton(updates.check) { Text("Check for updates") }
                        UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Checking…"); SweepLine(Modifier.width(100.dp), MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                        }
                        UpdateState.UpToDate -> { Text("You're up to date.", color = MaterialTheme.colorScheme.primary); LineButton(updates.check) { Text("Check again") } }
                        is UpdateState.Available -> {
                            Text("Version ${u.release.versionName} is available.", fontWeight = FontWeight.SemiBold)
                            if (u.release.notes.isNotBlank()) Text(u.release.notes.take(400), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SolidButton({ updates.download(u.release) }) { Text("Download update") }
                            Text("Opens the download in your browser. When it finishes, open the file and tap Install.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        is UpdateState.Error -> { Text(u.message, color = MaterialTheme.colorScheme.error); LineButton(updates.check) { Text("Try again") } }
                    }
                    }
                    SectionCard("Backup") {
                    Text("Export your followed topics, sections, writers, keywords, added sources, blocked writers and keywords, theme, corners and accent to a file, or restore them from one.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SolidButton({ export.launch("firsthand-settings.json") }) { Text("Export") }
                        LineButton({ import.launch(arrayOf("application/json", "text/*", "*/*")) }) { Text("Import") }
                    }
                    status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    }
                    SectionCard("About") {
                    Text("Firsthand is an unofficial, private reader. It isn't affiliated with or endorsed by the BBC or any publisher you add. Open source under GPL-3.0-or-later; no tracking, ads or analytics.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                        }
                    }
                }
            }
        }
    }
}

/** An accent to pick: the colour itself, with a ring round the chosen one. [color] null is the wallpaper's. */
@Composable
private fun Swatch(label: String, color: Color?, selected: Boolean, onClick: () -> Unit) {
    val fill = color ?: dynamicDarkColorScheme(LocalContext.current).primary
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.size(48.dp).clip(CircleShape).border(2.dp, if (selected) c.onSurface else Color.Transparent, CircleShape)
            .selectable(selected, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
            if (color == null) Icon(Icons.Filled.Wallpaper, null, Modifier.size(18.dp), tint = Color.Black)
        }
    }
}

@Composable private fun BackHandlerCompat(onBack: () -> Unit) = androidx.activity.compose.BackHandler(onBack = onBack)

class BlockedUi(
    val names: List<String>, val unblock: (String) -> Unit,
    /** Stored keyword rules ("subject|Justin Bieber"); [addTerm] returns an error message or null; [removeTerm] takes a stored line. */
    val terms: List<String>, val addTerm: (String, BlockScope) -> String?, val removeTerm: (String) -> Unit,
    /** Blocked publishers (names or websites); [addPublisher] returns an error message or null. */
    val publishers: List<String> = emptyList(), val addPublisher: (String) -> String? = { null }, val removePublisher: (String) -> Unit = {},
)

class SourcesUi(
    val added: List<Source>, val add: (Source) -> Unit,
    val addCustom: (String, String, (String) -> Unit) -> Unit, val remove: (Source) -> Unit,
    val bbcOn: Boolean, val setBbc: (Boolean) -> Unit,
    val readAny: Boolean = true, val setReadAny: (Boolean) -> Unit = {},
    val everywhereOn: Boolean = false, val setEverywhere: (Boolean) -> Unit = {},
    /** What For you is built from: Prefs.HOME_SOURCES or Prefs.HOME_EVERYWHERE. */
    val homeMode: String = app.firsthand.data.Prefs.HOME_SOURCES, val setHomeMode: (String) -> Unit = {},
) {
    val removeBbc: () -> Unit get() = { setBbc(false) }
}

@Composable
private fun SourceRow(name: String, sub: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LineButton(onRemove) { Text("Remove") }
    }
}

/** Drop-down of catalogue publishers not added yet, grouped (Reach titles, UK national, world, tech). Picking one adds it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcePicker(added: List<Source>, bbcOn: Boolean, onAdd: (Source) -> Unit, onAddBbc: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val available = remember(added) { Sources.catalog.filter { c -> added.none { it.id == c.id } } }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            "", {}, Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(), readOnly = true,
            label = { Text("Add a source") }, placeholder = { Text("Choose a publisher") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        ExposedDropdownMenu(open, { open = false }) {
            if (available.isEmpty() && bbcOn) Text("Everything in the list is added.", Modifier.padding(16.dp))
            // Default sources come first: BBC News is added on a fresh install and shows up here once removed.
            if (!bbcOn) {
                Text("DEFAULT SOURCES", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                DropdownMenuItem({ Text("BBC News") }, { open = false; onAddBbc() })
            }
            available.groupBy { it.group }.forEach { (group, list) ->
                Text(group.uppercase(), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                list.forEach { s -> DropdownMenuItem({ Text(s.name) }, { open = false; onAdd(s) }) }
            }
        }
    }
}

class UpdateUi(
    val installedName: String, val state: UpdateState,
    val check: () -> Unit, val download: (UpdateChecker.Release) -> Unit,
)

class AlertState(
    val enabled: Boolean, val onlyFollows: Boolean, val mode: String, val interval: Int,
    val setEnabled: (Boolean) -> Unit, val setOnlyFollows: (Boolean) -> Unit,
    val setMode: (String) -> Unit, val setInterval: (Int) -> Unit, val sendTest: () -> Unit,
    val breaking: Boolean, val setBreaking: (Boolean) -> Unit,
    /** Sources that can send alerts: id to name (BBC News first when added, then the added catalogue sources). */
    val sources: List<Pair<String, String>>, val offSources: Set<String>, val toggleSource: (String) -> Unit,
    /** Shared categories (Tech, World, ...) to alert on across every source. */
    val categories: Set<String>, val toggleCategory: (String) -> Unit,
    /** Keyword alerts as stored lines ("subject|Bieber"); [addKeyword] returns an error message or null. */
    val keywords: List<String>, val addKeyword: (String, BlockScope) -> String?, val removeKeyword: (String) -> Unit,
    val quietEnabled: Boolean, val quietStart: Int, val quietEnd: Int, val setQuiet: (Boolean, Int, Int) -> Unit,
    val digestOn: Boolean = false, val digestHour: Int = 8, val setDigest: (Boolean, Int) -> Unit = { _, _ -> }, val testDigest: () -> Unit = {},
)

/** Reader text settings: size and line spacing in percent, serif or sans. */
class ReaderUi(val scale: Int, val spacing: Int, val serif: Boolean, val set: (Int, Int, Boolean) -> Unit)

@Composable
private fun ReaderTextSettings(r: ReaderUi) {
    // Sliders move a local value and save when let go, so dragging doesn't write the setting dozens of times.
    var scale by remember(r.scale) { mutableFloatStateOf(r.scale.toFloat()) }
    var spacing by remember(r.spacing) { mutableFloatStateOf(r.spacing.toFloat()) }
    Text("Size ${scale.toInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Slider(scale, { scale = it }, valueRange = 80f..160f, steps = 7, onValueChangeFinished = { r.set(scale.toInt(), spacing.toInt(), r.serif) })
    Text("Line spacing ${"%.1f".format(spacing / 100f)}\u00D7", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Slider(spacing, { spacing = it }, valueRange = 100f..180f, steps = 7, onValueChangeFinished = { r.set(scale.toInt(), spacing.toInt(), r.serif) })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip(!r.serif, { r.set(scale.toInt(), spacing.toInt(), false) }, "Sans")
        ChoiceChip(r.serif, { r.set(scale.toInt(), spacing.toInt(), true) }, "Serif")
    }
    val preview = ReaderStyle(scale / 100f, spacing / 100f, r.serif)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface, border = hairline(), modifier = Modifier.fillMaxWidth()) {
        Text(
            "This is how articles will read. The quick brown fox jumps over the lazy dog, and the story carries on to a second line.",
            Modifier.padding(16.dp), style = preview.apply(MaterialTheme.typography.bodyLarge),
        )
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

/** A titled card, so a tab with many options reads as a few clear groups. */
@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Eyebrow(title)
        Column(Modifier.fillMaxWidth().panel().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun HourRow(label: String, hour: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        LineButton({ onChange((hour + 23) % 24) }) { Text("\u2212") }
        Text("%02d:00".format(hour), Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.titleMedium)
        LineButton({ onChange((hour + 1) % 24) }) { Text("+") }
    }
}

/**
 * The Alerts tab. What can alert you, per card: the schedule, breaking news (per source), topics shared across sources,
 * keywords, and quiet hours. Anything that needs notifications asks for the permission first, then carries on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlertsTab(alerts: AlertState, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current
    var afterGrant by remember { mutableStateOf<(() -> Unit)?>(null) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) afterGrant?.invoke()
        else {
            // Android won't show the prompt again once denied: send the user to this app's notification settings.
            onStatus("Notifications are off for Firsthand. Turn them on here, then try again.")
            runCatching {
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }
        afterGrant = null
    }
    fun withNotifications(action: () -> Unit) {
        if (app.firsthand.notify.Alerts.canNotify(ctx)) action()
        else { afterGrant = action; askPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    }

    SectionCard("Alerts") {
        ToggleRow("Notify me about news", "Firsthand checks in the background and notifies you.", alerts.enabled) { on ->
            if (!on) alerts.setEnabled(false) else withNotifications { alerts.setEnabled(true) }
        }
        Text("Check every", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 180 to "3 h").forEach { (m, l) -> ChoiceChip(alerts.interval == m, { alerts.setInterval(m) }, l) }
        }
        LineButton({ withNotifications { alerts.sendTest() } }) { Text("Send a test alert") }
        Text("Firsthand has no server, so it checks for news itself on the schedule above. Android may still hold a check back a few minutes while the phone is asleep; setting this app's battery use to Unrestricted makes it the most prompt.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))) } }) { Text("Open app settings (battery)") }
    }

    SectionCard("Breaking news") {
        ToggleRow("Breaking news alerts", "BBC News uses its own breaking flag. For other sources, a headline or tag that says BREAKING.", alerts.breaking, alerts.setBreaking)
        if (alerts.breaking) {
            Text("Alert on", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(alerts.mode == "breaking", { alerts.setMode("breaking") }, "Breaking only")
                ChoiceChip(alerts.mode == "top", { alerts.setMode("top") }, "Top story changes")
            }
            ToggleRow("Only from topics I follow", "Skip breaking stories outside My News.", alerts.onlyFollows, alerts.setOnlyFollows)
        }
    }

    SectionCard("Sources") {
        Text("Alerts can come from BBC News and any source you've added from the list (not feeds added by address). Switch off the ones you don't want alerts from.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (alerts.sources.isEmpty()) Text("No sources to alert from yet. Add some in the Sources tab.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        alerts.sources.forEach { (id, name) -> ToggleRow(name, "Include in alerts", id !in alerts.offSources) { alerts.toggleSource(id) } }
    }

    SectionCard("Topics") {
        Text("Alert me about any new story in these topics, from every source above. Each source's matching section counts (BBC Tech, Sky Technology, and so on).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Categories.sharedCategories.forEach { c -> ChoiceChip(c in alerts.categories, { alerts.toggleCategory(c) }, c, Modifier.padding(bottom = 8.dp)) }
        }
    }

    SectionCard("Keywords") {
        Text("Alert me when a story mentions a word or name, in any source. Subject matches the headline or tags; Story also matches the summary.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        var word by remember { mutableStateOf("") }
        var wordScope by remember { mutableStateOf(BlockScope.Subject) }
        var wordMsg by remember { mutableStateOf<String?>(null) }
        OutlinedTextField(word, { word = it.take(60); wordMsg = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Keyword or phrase, e.g. Bank of England") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BlockScope.entries.forEach { sc -> ChoiceChip(wordScope == sc, { wordScope = sc }, sc.label) }
            Spacer(Modifier.weight(1f))
            SolidButton({ val m = alerts.addKeyword(word, wordScope); if (m == null) word = "" else wordMsg = m }, enabled = word.isNotBlank()) { Text("Add") }
        }
        wordMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Blocking.parseAll(alerts.keywords).forEach { rule ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(rule.term, style = MaterialTheme.typography.bodyLarge)
                    Text(if (rule.scope == BlockScope.Subject) "Subject: headline or tags" else "Story: headline, summary or tags", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LineButton({ alerts.removeKeyword(rule.line) }) { Text("Remove") }
            }
        }
    }

    SectionCard("Daily digest") {
        ToggleRow("Morning briefing", "One notification a day with the top stories from what you follow (the top of For you).", alerts.digestOn) { on ->
            if (!on) alerts.setDigest(false, alerts.digestHour) else withNotifications { alerts.setDigest(true, alerts.digestHour) }
        }
        if (alerts.digestOn) {
            HourRow("At", alerts.digestHour) { alerts.setDigest(true, it) }
            LineButton({ withNotifications { alerts.testDigest() } }) { Text("Send a test digest") }
        }
    }

    SectionCard("Quiet hours") {
        ToggleRow("Mute alerts at night", "Stories that arrive during quiet hours are skipped, not saved for later.", alerts.quietEnabled) { alerts.setQuiet(it, alerts.quietStart, alerts.quietEnd) }
        if (alerts.quietEnabled) {
            HourRow("From", alerts.quietStart) { alerts.setQuiet(true, it, alerts.quietEnd) }
            HourRow("Until", alerts.quietEnd) { alerts.setQuiet(true, alerts.quietStart, it) }
        }
    }
}
