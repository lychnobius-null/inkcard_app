package app.inkcard.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val EXPAND_KEY = "inkcard.expandFrom"
private const val ExpandMillis = 450
private const val CollapseMillis = 400
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** The height of the small top app bar the row's content travels to. */
private val TopBarHeight = 64.dp

/** How a sub-page expands out of (and collapses back into) its trigger bounds. */
enum class ExpandMode {
    /** Full-width band growing vertically out of a list row or card (Settings, Create sources). */
    VERTICAL,

    /** Circular reveal expanding radially out of a circular FAB and shrinking back into it. */
    RADIAL,
}

/** The [Expansions] of the app's pages, for the triggers that open them. */
val LocalExpansions = staticCompositionLocalOf<Expansions?> { null }

/** A sub-page growing out of (or shrinking back into) its trigger [row], in root coordinates. */
class Expansion internal constructor(
    val row: Rect,
    val sourceKey: Any,
    val mode: ExpandMode,
) {
    internal val progress = Animatable(0f)
    internal var closing = false
}

/** A trigger (row, card, or FAB) that opens a page: its drawing, recorded each frame, and where it is. */
internal class Source(val layer: GraphicsLayer) {
    var coords: LayoutCoordinates? = null

    fun bounds(): Rect? = coords?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }
}

/**
 * Sub-pages opened from a trigger, by key. Their growth is driven here, not by the navigation
 * transition: that only keeps the page below shown, unchanged, for as long as the growth runs.
 * So a page shrinks only when it is itself closed, never when a deeper page opens over it.
 */
class Expansions(private val scope: CoroutineScope) {
    private val open = mutableStateMapOf<NavKey, Expansion>()
    private val sources = mutableStateMapOf<Any, Source>()

    operator fun get(key: NavKey): Expansion? = open[key]

    /**
     * Starts [key] growing out of [from]; without bounds, [key] opens with the default transition.
     * [sourceKey] identifies the registered visual anchor (defaults to [key]; pass a separate anchor key
     * when the destination [key] contains runtime arguments like a picked image URI).
     */
    fun open(key: NavKey, from: Rect?, mode: ExpandMode = ExpandMode.VERTICAL, sourceKey: Any = key) {
        if (from == null) {
            open.remove(key)
            return
        }
        val e = Expansion(from, sourceKey, mode)
        open[key] = e
        scope.launch { e.progress.animateTo(1f, tween(ExpandMillis, easing = Emphasized)) }
    }

    /** Shrinks [key], just taken off the back stack, back into its trigger. */
    fun close(key: NavKey) {
        val e = open[key] ?: return
        e.closing = true
        scope.launch {
            e.progress.animateTo(0f, tween(CollapseMillis, easing = FastOutSlowInEasing))
            if (open[key] === e) open.remove(key)
        }
    }

    /** Drops [key], taken off the back stack along with others, so it leaves the default way. */
    fun forget(key: NavKey) {
        open.remove(key)
    }

    /** Entry metadata marking [key]'s entry as one that may grow out of a trigger. */
    fun metadata(key: NavKey): Map<String, Any> = mapOf(EXPAND_KEY to key)

    internal fun lifted(sourceKey: Any) = open.values.any { it.sourceKey == sourceKey }

    internal fun attach(sourceKey: Any, source: Source) {
        sources[sourceKey] = source
    }

    internal fun detach(sourceKey: Any, source: Source) {
        if (sources[sourceKey] === source) sources.remove(sourceKey)
    }

    internal fun source(sourceKey: Any): Source? = sources[sourceKey]?.takeIf { !it.layer.isReleased }

    fun boundsOf(sourceKey: Any): Rect? = sources[sourceKey]?.bounds()

    private fun Scene<NavKey>.expansion() = (metadata[EXPAND_KEY] as? NavKey)?.let { open[it] }

    /** The push transition while a page grows over the one below, or null for the default. */
    fun enter(scope: AnimatedContentTransitionScope<Scene<NavKey>>): ContentTransform? =
        scope.targetState.expansion()?.takeIf { !it.closing }?.let { hold(ExpandMillis) }

    /** The pop transition while a page shrinks over the one below, or null for the default. */
    fun exit(scope: AnimatedContentTransitionScope<Scene<NavKey>>): ContentTransform? =
        scope.initialState.expansion()?.takeIf { it.closing }?.let { hold(CollapseMillis) }
}

/** Leaves both pages as they are; the leaving one fades too slightly to see, only to stay composed. */
private fun hold(millis: Int) = EnterTransition.None togetherWith fadeOut(tween(millis + 50), targetAlpha = 0.999f)

/**
 * Shows [key]'s page expanding out of its trigger (vertically for rows/cards, radially for a circular FAB)
 * and shrinking back into it when popped. Without a recorded trigger, shows [content] as is.
 */
@Composable
fun ExpandFrom(expansions: Expansions, key: NavKey, content: @Composable () -> Unit) {
    // Kept from the first composition: the page shrinking out must not lose it midway.
    val e = remember { expansions[key] } ?: return content()
    when (e.mode) {
        ExpandMode.VERTICAL -> VerticalExpand(expansions, e, content)
        ExpandMode.RADIAL -> RadialExpand(expansions, e, content)
    }
}

@Composable
private fun VerticalExpand(expansions: Expansions, e: Expansion, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
    val bar = with(density) { TopBarHeight.toPx() }
    var top by remember { mutableFloatStateOf(0f) }
    val background = MaterialTheme.colorScheme.background
    fun row() = expansions.source(e.sourceKey)?.bounds() ?: e.row

    Box(
        Modifier
            .fillMaxSize()
            .onPlaced { top = it.positionInRoot().y }
            .graphicsLayer {
                val p = e.progress.value
                val r = row()
                translationY = (r.top - top) * (1f - p)
                clip = true
                shape = TopBand(lerp(r.height, size.height, p))
            }
            .drawBehind { drawRect(background) },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = (1f - e.progress.value / 0.3f).coerceIn(0f, 1f) }
                .drawBehind {
                    val layer = expansions.source(e.sourceKey)?.layer ?: return@drawBehind
                    val r = row()
                    val targetTop = statusBar + ((bar - r.height) / 2f).coerceAtLeast(0f)
                    translate(r.left, lerp(0f, targetTop, e.progress.value)) { drawLayer(layer) }
                },
        )
        Box(Modifier.graphicsLayer { alpha = ((e.progress.value - 0.2f) / 0.4f).coerceIn(0f, 1f) }) { content() }
    }
}

@Composable
private fun RadialExpand(expansions: Expansions, e: Expansion, content: @Composable () -> Unit) {
    var originX by remember { mutableFloatStateOf(0f) }
    var originY by remember { mutableFloatStateOf(0f) }
    val background = MaterialTheme.colorScheme.background
    val fabColor = MaterialTheme.colorScheme.primaryContainer
    fun fab() = expansions.source(e.sourceKey)?.bounds() ?: e.row

    Box(
        Modifier
            .fillMaxSize()
            .onPlaced {
                val pos = it.positionInRoot()
                originX = pos.x
                originY = pos.y
            }
            .graphicsLayer {
                val p = e.progress.value
                val r = fab()
                val cx = r.center.x - originX
                val cy = r.center.y - originY
                val startRadius = min(r.width, r.height) / 2f
                val maxDx = max(cx, size.width - cx)
                val maxDy = max(cy, size.height - cy)
                val endRadius = hypot(maxDx, maxDy)
                clip = true
                shape = RadialCircle(cx, cy, lerp(startRadius, endRadius, p))
            }
            .drawBehind {
                val fill: Color = lerpColor(fabColor, background, (e.progress.value / 0.35f).coerceIn(0f, 1f))
                drawRect(fill)
            },
    ) {
        // The FAB graphic sits at its exact spot, fading out early on open and returning late on close.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = (1f - e.progress.value / 0.25f).coerceIn(0f, 1f) }
                .drawBehind {
                    val layer = expansions.source(e.sourceKey)?.layer ?: return@drawBehind
                    val r = fab()
                    translate(r.left - originX, r.top - originY) { drawLayer(layer) }
                },
        )
        Box(Modifier.graphicsLayer { alpha = ((e.progress.value - 0.15f) / 0.4f).coerceIn(0f, 1f) }) { content() }
    }
}

/**
 * Records a composable's bounds and drawing layer under [sourceKey] without adding a click handler,
 * for triggers that already manage their own click/gesture (such as [CreateFab] or an [ElevatedCard]).
 */
@Composable
fun Modifier.expandAnchor(sourceKey: Any): Modifier {
    val expansions = LocalExpansions.current
    val layer = rememberGraphicsLayer()
    val source = remember(layer) { Source(layer) }
    DisposableEffect(expansions, sourceKey, source) {
        expansions?.attach(sourceKey, source)
        onDispose { expansions?.detach(sourceKey, source) }
    }
    return onPlaced { source.coords = it }
        .drawWithContent {
            layer.clip = false
            layer.record { this@drawWithContent.drawContent() }
            if (expansions?.lifted(sourceKey) != true) drawLayer(layer)
        }
}

/**
 * A clickable row that opens [key] with [onClick], handed the row's bounds in root coordinates.
 * While the page is open, the row is drawn riding on the page ([ExpandFrom]) instead of in place.
 */
@Composable
fun Modifier.expandSource(key: NavKey, onClick: (from: Rect) -> Unit): Modifier {
    val expansions = LocalExpansions.current
    return expandAnchor(key).clickable { onClick(expansions?.boundsOf(key) ?: Rect.Zero) }
}

/** The top [height] of the bounds. */
private class TopBand(private val height: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rectangle(Rect(0f, 0f, size.width, height.coerceIn(0f, size.height)))
}

/** A circle centered at ([cx], [cy]) with [radius], represented as a square RoundRect for hardware clipping. */
private class RadialCircle(private val cx: Float, private val cy: Float, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = radius.coerceAtLeast(0f)
        return Outline.Rounded(
            RoundRect(
                left = cx - r,
                top = cy - r,
                right = cx + r,
                bottom = cy + r,
                cornerRadius = CornerRadius(r, r),
            ),
        )
    }
}
