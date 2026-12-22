package app.firsthand.ui

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The app's look, in one place: flat matte surfaces, hairline borders, light spaced capitals, one accent. Pages use these instead
 * of Material's own buttons and chips, whose pill shapes don't follow the theme's corners.
 */

/** The easing every sliding part shares (tabs, the bar, the pulled page). */
val Glide = CubicBezierEasing(0.3f, 0.8f, 0.25f, 1f)

/** Side margin of every page. */
val Gutter = 18.dp

/** Height of the docked bottom bar, without the system's gesture area under it. */
val BarHeight = 64.dp

/** Bottom padding for a list that scrolls behind the docked bar. */
@Composable
fun barSpace(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + BarHeight + 20.dp

@Composable
fun hairline(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/** A flat card: panel colour, hairline, the theme's corners. */
@Composable
fun Modifier.panel(color: Color = MaterialTheme.colorScheme.surfaceContainer): Modifier {
    val shape = MaterialTheme.shapes.medium
    return clip(shape).background(color).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/** A tap with no press ripple. */
fun Modifier.tap(onClick: () -> Unit): Modifier = this.composed {
    clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}

/**
 * A small haptic tick whenever something is tapped. It watches the whole subtree without consuming anything: a tap that a button,
 * card, chip or switch handled has its release consumed by that control, while scrolls, swipes and taps on nothing are not, so this
 * covers every control (existing and future) without wiring each one. Follows the system's touch-feedback setting.
 */
fun Modifier.tapHaptics(view: View): Modifier = this.pointerInput(view) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var handled = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
            if (event.changes.any { it.changedToUpIgnoreConsumed() && it.isConsumed }) handled = true
        } while (event.changes.any { it.pressed })
        if (handled) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }
}

/** The title row of every top-level page: light spaced capitals, with square buttons on the right. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 8.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Text(
            title.uppercase(), Modifier.weight(1f).padding(start = if (leading == null) 0.dp else 6.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 3.2.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

/** A small label over a group of cards or settings: spaced capitals in the accent. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) = Text(
    text.uppercase(), modifier.semantics { heading() }, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 2.2.sp),
)

/** A square icon button with a hairline. [on] shows it switched on, in the accent. */
@Composable
fun SquareButton(icon: ImageVector, label: String, on: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Box(
        modifier.size(44.dp).clip(shape).background(c.surface).border(1.dp, if (on) c.primary else c.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(20.dp), tint = if (on) c.primary else c.onSurface) }
}

/** The main action of a group: solid accent. */
@Composable
fun SolidButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    Button(onClick, modifier.heightIn(min = 44.dp), enabled, MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp), content = content)

/** Every other action: a quiet panel with an outline. */
@Composable
fun LineButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = OutlinedButton(
    onClick, modifier.heightIn(min = 44.dp), enabled, MaterialTheme.shapes.small,
    ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 1f else 0.4f)),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), content = content,
)

/** One of a set of options (or an on/off tag): solid accent when chosen. */
@Composable
fun ChoiceChip(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val bg by animateColorAsState(if (selected) c.primary else c.surfaceContainerHigh, tween(160), label = "chip")
    Box(
        modifier.heightIn(min = 40.dp).clip(shape).background(bg).border(1.dp, if (selected) c.primary else c.outline, shape)
            .selectable(selected, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) c.onPrimary else c.onSurface, style = MaterialTheme.typography.labelLarge) }
}

/** A tag that opens something; [ticked] shows a check mark (already followed). */
@Composable
fun TagChip(label: String, ticked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 40.dp).panel(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (ticked) Icon(Icons.Filled.Check, "Following", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/** A small square label: LIVE, BREAKING, NEW. */
@Composable
fun Label(text: String, container: Color = MaterialTheme.colorScheme.errorContainer, content: Color = MaterialTheme.colorScheme.onErrorContainer) = Text(
    text, Modifier.clip(MaterialTheme.shapes.extraSmall).background(container).padding(horizontal = 6.dp, vertical = 2.dp), color = content, maxLines = 1,
    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp),
)

/**
 * A scrolling row of text tabs over a hairline. The accent line under the chosen one stretches towards the next (the edge it is heading
 * for runs ahead, the other follows) and settles.
 */
@Composable
fun TextTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (DiagOff == "tabs") return
    val scroll = rememberScrollState()
    val spots = remember { mutableStateMapOf<Int, Pair<Float, Float>>() } // tab index -> left, right of its text (px)
    val sel = selected.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
    val last = remember { intArrayOf(sel) }
    val right = remember(sel) { (sel >= last[0]).also { last[0] = sel } }
    val spot = spots[sel]
    val x0 by animateFloatAsState(spot?.first ?: 0f, tween(if (right) 380 else 200, easing = Glide), label = "tabLeft")
    val x1 by animateFloatAsState(spot?.second ?: 0f, tween(if (right) 200 else 380, easing = Glide), label = "tabRight")
    val tabPad = with(androidx.compose.ui.platform.LocalDensity.current) { TabPad.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outlineVariant
    // A tab chosen from elsewhere ("See all"), or restored, is brought into view.
    LaunchedEffect(sel, spot != null) {
        val s = spots[sel] ?: return@LaunchedEffect
        if (s.first < scroll.value || s.second > scroll.value + scroll.viewportSize) scroll.animateScrollTo((s.first - scroll.viewportSize / 3f).toInt().coerceAtLeast(0))
    }
    Row(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .drawBehind { drawRect(line, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
            .horizontalScroll(scroll)
            .drawBehind { if (spot != null) drawRect(accent, Offset(x0, size.height - 2.dp.toPx()), Size((x1 - x0).coerceAtLeast(0f), 2.dp.toPx())) }
            .selectableGroup().padding(horizontal = Gutter - TabPad),
    ) {
        labels.forEachIndexed { i, label ->
            Box(
                Modifier.heightIn(min = 46.dp)
                    .onPlaced { c ->
                        val l = c.positionInParent().x
                        val spot = (l + tabPad) to (l + c.size.width - tabPad)
                        if (spots[i] != spot) spots[i] = spot // writing an unchanged value would redraw the row for ever
                    }
                    .selectable(i == sel, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelect(i) }
                    .padding(horizontal = TabPad, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, maxLines = 1, style = MaterialTheme.typography.bodyMedium, color = if (i == sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val TabPad = 11.dp
