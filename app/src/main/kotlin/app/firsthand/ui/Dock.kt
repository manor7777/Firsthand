package app.firsthand.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Search as SearchOutlined
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.zIndex
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import app.firsthand.data.BarOrder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** The bottom bar's buttons. Search is one too: it opens the search field instead of a page. The user orders them (see [BarOrder]). */
enum class Tab(val id: String, val label: String, val icon: ImageVector, val iconOff: ImageVector) {
    ForYou(BarOrder.FOR_YOU, "For you", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome),
    MyNews(BarOrder.MY_NEWS, "My News", Icons.Filled.Newspaper, Icons.Outlined.Newspaper),
    Favorites(BarOrder.FAVORITES, "Favourites", Icons.Filled.Favorite, Icons.Outlined.FavoriteBorder),
    Search(BarOrder.SEARCH, "Search", Icons.Filled.Search, Icons.Outlined.SearchOutlined);

    companion object {
        fun of(id: String): Tab? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The bottom bar: flat, docked, with a hairline on top. An accent line marks the selected tab; it stretches towards the next one (the
 * edge it is heading for runs ahead, the other follows) and settles. Press and hold a button, then drag it sideways to rearrange; the
 * new order is saved when you let go. Search is a button like the rest (it never stays selected: it turns the bar into the search
 * field, and tapping the page button or X exits search).
 */
@Composable
fun BottomBar(
    items: List<Tab>,
    tab: Tab,
    searching: Boolean,
    query: String,
    onTab: (Tab) -> Unit,
    onSearch: () -> Unit,
    onReorder: (List<Tab>) -> Unit,
    onExit: () -> Unit,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier.fillMaxWidth().background(Color(LocalPalette.current.bar))
            .drawBehind { drawRect(line, size = Size(size.width, 1.dp.toPx())) }
            .tap {} // taps between the buttons don't reach the list behind the bar
            .windowInsetsPadding(if (searching) WindowInsets.ime.union(WindowInsets.navigationBars) else WindowInsets.navigationBars)
            .height(BarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!searching) {
            val view = LocalView.current
            // The order shown while dragging; saved (onReorder) when the finger lifts.
            var work by remember(items) { mutableStateOf(items) }
            var dragging by remember { mutableStateOf<Tab?>(null) }
            var dragX by remember { mutableFloatStateOf(0f) }
            var barW by remember { mutableIntStateOf(0) }
            var quietUntil by remember { mutableLongStateOf(0L) } // a press-and-hold that ends without a drag must not also count as a tap
            // The drag handlers live as long as their button does, so they must read the latest values, not the ones from when they started.
            val itemW by rememberUpdatedState(if (work.isEmpty() || barW == 0) 1f else barW.toFloat() / work.size)
            val savedItems by rememberUpdatedState(items)
            val save by rememberUpdatedState(onReorder)
            fun finish() { dragging = null; dragX = 0f; quietUntil = android.os.SystemClock.uptimeMillis() + 350; if (work != savedItems) save(work) }
            val slot = work.indexOf(tab).coerceAtLeast(0)
            val last = remember { intArrayOf(slot) }
            val right = remember(slot) { (slot >= last[0]).also { last[0] = slot } }
            // While the selected button itself is dragged the line follows the finger instead of springing to its slot a beat late.
            val held = dragging == tab
            val target = if (held) slot + dragX / itemW else slot.toFloat()
            val x0 by animateFloatAsState(target, if (held) snap() else tween(if (right) 380 else 200, easing = Glide), label = "barLeft")
            val x1 by animateFloatAsState(target + 1f, if (held) snap() else tween(if (right) 200 else 380, easing = Glide), label = "barRight")
            Row(
                Modifier.fillMaxSize().onSizeChanged { barW = it.width }.drawBehind {
                    val w = size.width / work.size.coerceAtLeast(1)
                    drawRect(accent, Offset((x0 + 0.28f) * w, 0f), Size(((x1 - x0 - 0.56f) * w).coerceAtLeast(0f), 2.dp.toPx()))
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                work.forEach { t -> key(t.id) {
                val sel = t == tab
                val lifted = dragging == t
                val c = if (sel) accent else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { if (lifted) { translationX = dragX; scaleX = 1.12f; scaleY = 1.12f; alpha = 0.92f } }
                        .pointerInput(t) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragging = t; dragX = 0f; view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragX += amount.x
                                    // Swap with the neighbour each time the button is dragged past half its width (several, if the finger is quick).
                                    while (true) {
                                        val at = work.indexOf(t)
                                        val to = when {
                                            dragX > itemW / 2 && at < work.lastIndex -> at + 1
                                            dragX < -itemW / 2 && at > 0 -> at - 1
                                            else -> break
                                        }
                                        work = work.toMutableList().also { l -> l.add(to, l.removeAt(at)) }
                                        dragX += if (to > at) -itemW else itemW
                                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                },
                                onDragEnd = { finish() },
                                onDragCancel = { finish() },
                            )
                        }
                        .tap { if (dragging == null && android.os.SystemClock.uptimeMillis() >= quietUntil) { if (t == Tab.Search) onSearch() else onTab(t) } }
                        .semantics { selected = sel },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Icon(if (sel) t.icon else t.iconOff, t.label, tint = c)
                    Text(t.label, color = c, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                } }
            }
        } else {
            val focus = FocusRequester()
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            // Always-visible way out: this button returns to the tab you came from.
            Box(Modifier.size(BarHeight).tap(onExit), contentAlignment = Alignment.Center) {
                Icon(tab.icon, "Back to ${tab.label}", tint = accent)
            }
            Row(Modifier.weight(1f).padding(end = 12.dp).height(48.dp).panel(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    if (query.isEmpty()) Text("Search news", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BasicTextField(
                        query, onQuery, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(),
                    )
                }
                Box(Modifier.size(48.dp).tap { if (query.isEmpty()) onExit() else onQuery("") }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Clear")
                }
            }
        }
    }
}

/** One-time tip over the page (above the bar): the bar can be rearranged. Tap anywhere to dismiss. */
@Composable
fun BarTip(onDismiss: () -> Unit) {
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)).tap(onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        androidx.compose.material3.Surface(
            Modifier.padding(horizontal = 24.dp).padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 120.dp),
            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, border = hairline(),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Eyebrow("Make the bar yours")
                Text("Press and hold any button down here, then drag it left or right to put the buttons in the order you like. The first one is your home page.", style = MaterialTheme.typography.bodyMedium)
                Text("Tap anywhere to dismiss", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
