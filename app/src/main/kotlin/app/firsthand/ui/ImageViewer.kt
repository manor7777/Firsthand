package app.firsthand.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import app.firsthand.data.Block
import app.firsthand.data.PictureFile
import app.firsthand.data.Story
import app.firsthand.platform.SavePicture
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch

private const val MAX_ZOOM = 6f
private const val TAP_ZOOM = 2.5f
private val Light = Color(0xFFF6F2EA)

/**
 * A story's pictures full screen, on black in every theme. Pinch or double-tap to zoom, drag to look around, swipe for the story's
 * next picture, tap to hide the buttons and caption. The arrow saves the picture to the gallery.
 */
@Composable
fun ImageViewer(images: List<Block.Image>, start: String, story: Story, enabled: Boolean, onClose: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onClose)
    // Fixed when it opens: text that finishes loading behind must not shuffle the pictures being looked at.
    val pictures = remember(start) { if (images.any { it.url == start }) images else listOf(Block.Image(start, null)) + images }
    val pager = rememberPagerState(pictures.indexOfFirst { it.url == start }.coerceAtLeast(0)) { pictures.size }
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // Light status bar icons on the black page, whatever the theme; put back when it closes.
    DisposableEffect(Unit) {
        val bars = (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
        val was = bars?.isAppearanceLightStatusBars
        val wasNav = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose { if (was != null) bars.isAppearanceLightStatusBars = was; if (wasNav != null) bars.isAppearanceLightNavigationBars = wasNav }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1) { p ->
            Zoomable(pictures[p], active = pager.currentPage == p, onZoomed = { if (pager.currentPage == p) zoomed = it }, onTap = { chrome = !chrome })
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).statusBarsPadding().padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ViewerButton(Icons.Filled.Close, "Close picture", onClick = onClose)
                Text(
                    if (pictures.size > 1) "${pager.currentPage + 1} / ${pictures.size}" else "", Modifier.weight(1f), color = Light.copy(alpha = 0.8f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                )
                ViewerButton(Icons.Filled.Download, "Save picture", enabled = !saving) {
                    val url = pictures[pager.currentPage].url
                    saving = true
                    scope.launch {
                        val ok = SavePicture.save(ctx, listOfNotNull(PictureFile.larger(url), url), story.title)
                        saving = false
                        Toast.makeText(ctx, if (ok) "Saved to Pictures/Firsthand" else "Couldn't save this picture", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        val caption = pictures[pager.currentPage].caption?.takeIf { it.isNotBlank() }
        AnimatedVisibility(chrome && caption != null, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Text(
                caption.orEmpty(), Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
                color = Light, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ViewerButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(44.dp).border(1.dp, Light.copy(alpha = 0.35f), MaterialTheme.shapes.small).clickable(enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Icon(icon, label, Modifier.size(20.dp), tint = Light.copy(alpha = if (enabled) 1f else 0.4f)) }

/** Keeps a picture [scale] times its fitted size from being dragged past its own edges. [fitted] is its size at 1x inside [box]. */
internal fun clampPan(pan: Offset, scale: Float, box: Size, fitted: Size): Offset {
    val x = ((fitted.width * scale - box.width) / 2f).coerceAtLeast(0f)
    val y = ((fitted.height * scale - box.height) / 2f).coerceAtLeast(0f)
    return Offset(pan.x.coerceIn(-x, x), pan.y.coerceIn(-y, y))
}

/** The pan that keeps the point under the fingers ([at], from the box's centre) still while the scale goes from [from] to [to]. */
internal fun zoomPan(pan: Offset, at: Offset, from: Float, to: Float): Offset = at - (at - pan) * (to / from)

@Composable
private fun Zoomable(image: Block.Image, active: Boolean, onZoomed: (Boolean) -> Unit, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(Size.Zero) }
    var natural by remember { mutableStateOf(Size.Zero) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val larger = remember(image.url) { PictureFile.larger(image.url) }
    var source by remember(image.url) { mutableStateOf(larger ?: image.url) } // falls back to the one in the article
    val scope = rememberCoroutineScope()
    val zoomedNow by rememberUpdatedState(onZoomed)
    val tapped by rememberUpdatedState(onTap)

    fun fitted(): Size {
        if (natural.width <= 0f || natural.height <= 0f || box.width <= 0f) return box
        val k = minOf(box.width / natural.width, box.height / natural.height)
        return Size(natural.width * k, natural.height * k)
    }
    fun set(newScale: Float, newPan: Offset) {
        scale = newScale.coerceIn(1f, MAX_ZOOM)
        pan = if (scale == 1f) Offset.Zero else clampPan(newPan, scale, box, fitted())
        zoomedNow(scale > 1.01f)
    }
    // Swiped to another picture: this one goes back to fitting the screen.
    LaunchedEffect(active) { if (!active) { scale = 1f; pan = Offset.Zero } else zoomedNow(scale > 1.01f) }

    val ctx = LocalContext.current
    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { box = it.toSize() }
            .pointerInput(image.url) {
                detectTapGestures(
                    onTap = { tapped() },
                    onDoubleTap = { at ->
                        val from = scale
                        val to = if (from > 1.01f) 1f else TAP_ZOOM
                        val p0 = pan
                        val centre = at - Offset(size.width / 2f, size.height / 2f)
                        val p1 = if (to == 1f) Offset.Zero else clampPan(zoomPan(p0, centre, from, to), to, box, fitted())
                        scope.launch { Animatable(0f).animateTo(1f, tween(240, easing = Glide)) { set(from + (to - from) * value, p0 + (p1 - p0) * value) } }
                    },
                )
            }
            .pointerInput(image.url) {
                // Two fingers zoom; one finger drags once zoomed. At normal size a one-finger swipe is left for the pager.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val drag = event.calculatePan()
                            if (fingers >= 2 && zoom != 1f) {
                                val at = event.calculateCentroid(useCurrent = false) - Offset(size.width / 2f, size.height / 2f)
                                val to = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                                set(to, zoomPan(pan, at, scale, to) + drag)
                            } else set(scale, pan + drag)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            // Decoded larger than the screen, so there is detail to zoom into.
            remember(source) { ImageRequest.Builder(ctx).data(source).size(2560).build() },
            image.caption ?: "Picture",
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
            contentScale = ContentScale.Fit,
            onSuccess = { loading = false; natural = Size(it.result.drawable.intrinsicWidth.toFloat(), it.result.drawable.intrinsicHeight.toFloat()) },
            onError = { if (source != image.url) source = image.url else { loading = false; failed = true } },
        )
        if (loading) SweepLine(Modifier.width(140.dp), Light.copy(alpha = 0.15f))
        if (failed) Text("This picture couldn't be loaded.", color = Light)
    }
}
