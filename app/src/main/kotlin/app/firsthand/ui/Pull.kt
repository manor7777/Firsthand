package app.firsthand.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Letting go past this starts a refresh. */
private const val PULL_AT = 72f
/** Where the page rests while it refreshes. */
private const val PULL_HOLD = 96f

/** How far the page moves for a finger that has moved [drag] (both in dp): it follows closely at first, then stiffens. */
internal fun pullResistance(drag: Float): Float = if (drag <= 0f) 0f else 190f * (1f - exp(-drag / 218f))

/** What the panel says when a refresh is over. */
internal fun pullResult(before: Set<String>, after: Collection<String>, failed: Boolean): String {
    val n = after.toSet().count { it !in before }
    return when { n > 0 && before.isNotEmpty() -> "$n NEW"; n > 0 -> "UPDATED"; failed -> "COULD NOT REFRESH"; else -> "UP TO DATE" }
}

/**
 * Pull to refresh, the way Foyer does it: the whole page moves down with the finger and uncovers a panel where the wordmark opens up
 * and a line draws across. It says PULL TO REFRESH, RELEASE (with a tick), REFRESHING, then the result, and the page springs back.
 *
 * [content] is the page: anything that scrolls vertically. A refresh nobody pulled for (the app starting, or coming back after a
 * while) leaves the page alone and only runs a thin line along its top edge. [keys] are the addresses of the stories showing.
 */
@Composable
fun PullPage(refreshing: Boolean, failed: Boolean, keys: List<String>, onRefresh: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val off = remember { Animatable(0f) } // dp
    var drag by remember { mutableFloatStateOf(0f) } // how far the finger has pulled, dp
    var mine by remember { mutableStateOf(false) } // a pull is being answered: the page rests down
    var result by remember { mutableStateOf<String?>(null) }
    val busy by rememberUpdatedState(refreshing)
    val bad by rememberUpdatedState(failed)
    val now by rememberUpdatedState(keys)
    val refresh by rememberUpdatedState(onRefresh)

    LaunchedEffect(mine) {
        if (!mine) return@LaunchedEffect
        val before = now.toSet()
        launch { off.animateTo(PULL_HOLD, tween(380, easing = Glide)) }
        if (!busy) refresh()
        withTimeoutOrNull(1_500) { snapshotFlow { busy }.first { it } } // it has begun
        val done = withTimeoutOrNull(45_000) { delay(700); snapshotFlow { busy }.first { !it }; true }
        delay(250) // the lists settle a moment after the loading flag
        val text = if (done == null) "STILL LOADING" else pullResult(before, now, bad)
        result = text
        view.performHapticFeedback(if (text.endsWith("NEW")) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)
        delay(900)
        off.animateTo(0f, tween(380, easing = Glide))
        result = null; mine = false
    }

    val connection = remember(density) {
        object : NestedScrollConnection {
            fun pull(byPx: Float) {
                val was = off.value
                drag = (drag + byPx / density.density).coerceAtLeast(0f)
                val next = pullResistance(drag)
                if (was < PULL_AT && next >= PULL_AT) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                scope.launch { off.snapTo(next) }
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (mine || drag <= 0f || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                val used = maxOf(available.y, -drag * density.density) // back up again: the page returns before the list scrolls
                pull(used)
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (mine || available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                pull(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (mine || drag <= 0f) return Velocity.Zero
                val far = pullResistance(drag)
                drag = 0f
                if (far >= PULL_AT) mine = true else scope.launch { off.animateTo(0f, tween(320, easing = Glide)) }
                return available
            }
        }
    }

    Box(modifier.fillMaxSize().nestedScroll(connection)) {
        if (off.value > 0.5f) PullPanel(off.value, mine, result)
        Box(Modifier.fillMaxSize().offset { IntOffset(0, (off.value * density.density).roundToInt()) }.background(MaterialTheme.colorScheme.surface)) {
            content()
            if (refreshing && !mine) SweepLine(Modifier.fillMaxWidth(), Color.Transparent)
        }
    }
}

@Composable
private fun PullPanel(off: Float, mine: Boolean, result: String?) {
    val t = (off / PULL_AT).coerceAtMost(1f)
    val status = result ?: if (mine) "REFRESHING" else if (off >= PULL_AT) "RELEASE" else "PULL TO REFRESH"
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val accent = MaterialTheme.colorScheme.primary
    // Pinned to the bottom edge of what is uncovered, so it slides in from above with the page.
    Box(Modifier.fillMaxWidth().height(off.dp).clipToBounds().background(Color(LocalPalette.current.bar))) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true).height(88.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
        ) {
            val spread = 4f + t * 10f
            Text(
                "FIRSTHAND", Modifier.graphicsLayer { alpha = 0.35f + 0.65f * t }.padding(start = (spread / 2).dp), maxLines = 1, softWrap = false,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp, lineHeight = 26.sp, letterSpacing = spread.sp),
            )
            Text(status, Modifier.semantics { if (mine) liveRegion = LiveRegionMode.Polite }, color = accent, maxLines = 1, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.4.sp))
            if (mine && result == null) SweepLine(Modifier.width(140.dp), track)
            else Box(Modifier.width(140.dp).height(2.dp).background(track).drawBehind { drawRect(accent, size = Size(size.width * t, size.height)) })
        }
    }
}

/** A short accent line running back and forth along a track: something is loading. */
@Composable
fun SweepLine(modifier: Modifier, track: Color) {
    if (DiagOff == "sweep") return
    val accent = MaterialTheme.colorScheme.primary
    val at by rememberInfiniteTransition(label = "sweep").animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweepAt")
    Box(modifier.height(2.dp).background(track).drawBehind {
        val w = size.width * 0.4f
        drawRect(accent, Offset((size.width - w) * at, 0f), Size(w, size.height))
    })
}

/** The app's loading mark for an empty page: the same sweeping line, with a word under it. */
@Composable
fun Loading(text: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SweepLine(Modifier.width(140.dp), MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
        text?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
