package app.inkcard.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.inkcard.R
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Dock item width while the create FAB stands beside the dock, and while it is gone. */
internal val ItemWidth = 72.dp
internal val WideItemWidth = 88.dp
private val ItemHeight = 56.dp
private val DockPadding = 4.dp
internal val DockMargin = 12.dp
internal val DockHeight = ItemHeight + DockPadding * 2
internal val FabGap = 12.dp

/** How much a held lens outgrows its item; it rises past the bar's top and bottom. */
private val LensGrowX = 16.dp
private val LensGrowY = 24.dp

/** How far, in items, the lens may be pulled past either end of the bar. */
private const val Overshoot = 0.35f

private val LiftSpring = spring<Float>(dampingRatio = 0.8f, stiffness = 700f)
private val DropSpring = spring<Float>(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)
private val FollowSpring = spring<Float>(dampingRatio = 0.9f, stiffness = 1500f)
private val SettleSpring = spring<Float>(dampingRatio = 0.7f, stiffness = 500f)

private data class TabItem(val label: Int, val icon: ImageVector, val selectedIcon: ImageVector)

private fun itemOf(tab: HomeTab) = when (tab) {
    HomeTab.CARDS -> TabItem(R.string.nav_cards, Icons.Outlined.Badge, Icons.Filled.Badge)
    HomeTab.HISTORY -> TabItem(R.string.nav_history, Icons.Outlined.History, Icons.Filled.History)
    HomeTab.SETTINGS -> TabItem(R.string.nav_settings, Icons.Outlined.Settings, Icons.Filled.Settings)
}

/** Eases a value past [0, max] toward at most [Overshoot] beyond either end. */
private fun rubber(x: Float, max: Float): Float {
    fun damp(over: Float) = Overshoot * over / (over + Overshoot)
    return when {
        x < 0f -> -damp(-x)
        x > max -> max + damp(x - max)
        else -> x
    }
}

private val ActivationKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/**
 * Keyboard and accessibility activation for an element whose touches are handled by a pointer
 * input of its own (or of its parent), so no click ripple fights the custom press feedback.
 */
private fun Modifier.activatable(
    role: Role,
    selected: Boolean?,
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
) = semantics(mergeDescendants = true) {
    this.role = role
    if (selected != null) this.selected = selected
    onClick { onClick(); true }
}.onKeyEvent { e ->
    if (e.key !in ActivationKeys) return@onKeyEvent false
    if (e.type == KeyEventType.KeyUp) onClick()
    true
}.focusable(interactionSource = interaction)

@Composable
private fun Modifier.focusRing(interaction: MutableInteractionSource): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    return if (focused) border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else this
}

/**
 * Pill-shaped tab bar. Pressing it swells the bar and lifts the selection lens past its edges; the
 * lens follows the finger (stretching past the ends) and the tab under it is selected on release.
 */
@Composable
internal fun Dock(selected: HomeTab, onSelect: (HomeTab) -> Unit, itemWidth: Dp) {
    val tabs = HomeTab.entries
    val last = (tabs.size - 1).toFloat()
    val scope = rememberCoroutineScope()
    // Lens position in items: 0 centers it on the first one.
    val lens = remember { Animatable(selected.ordinal.toFloat()) }
    val lift = remember { Animatable(0f) }
    var held by remember { mutableStateOf(false) }
    val hovered by remember { derivedStateOf { lens.value.roundToInt().coerceIn(0, tabs.size - 1) } }
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)

    LaunchedEffect(selected) { if (!held) lens.animateTo(selected.ordinal.toFloat(), SettleSpring) }

    val lensColor = MaterialTheme.colorScheme.secondaryContainer
    Box(
        Modifier
            .graphicsLayer {
                val l = lift.value
                val over = lens.value - lens.value.coerceIn(0f, last)
                scaleX = 1f + 0.05f * l + abs(over) * 0.08f
                scaleY = 1f + 0.05f * l
                translationX = over * itemWidth.toPx() * 0.3f
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val pad = DockPadding.toPx()
                    fun at(x: Float) = (x - pad) / ((size.width - pad * 2) / tabs.size) - 0.5f
                    held = true
                    val rise = scope.launch { lift.animateTo(1f, LiftSpring) }
                    var target = rubber(at(down.position.x), last)
                    scope.launch { lens.animateTo(target, FollowSpring) }
                    var released = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) { released = true; break }
                            target = rubber(at(change.position.x), last)
                            scope.launch { lens.animateTo(target, FollowSpring) }
                        }
                    } finally {
                        held = false
                        val tab = if (released) tabs[target.roundToInt().coerceIn(0, tabs.size - 1)] else current
                        scope.launch { lens.animateTo(tab.ordinal.toFloat(), SettleSpring) }
                        // A quick tap still lifts the lens all the way before it drops.
                        scope.launch { rise.join(); lift.animateTo(0f, DropSpring) }
                        if (released) select(tab)
                    }
                }
            }
            .shadow(6.dp, CircleShape, clip = false)
            .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
            .drawWithContent {
                val pad = DockPadding.toPx()
                val item = (size.width - pad * 2) / tabs.size
                val l = lift.value
                // A moving lens stretches along its way and thins a little.
                val stretch = (abs(lens.velocity) * 0.04f).coerceAtMost(0.25f)
                val w = (item + LensGrowX.toPx() * l) * (1f + stretch)
                val h = (ItemHeight.toPx() + LensGrowY.toPx() * l) * (1f - stretch * 0.3f)
                val cx = pad + item * (lens.value + 0.5f)
                drawRoundRect(
                    lensColor.copy(alpha = 1f - 0.15f * l),
                    Offset(cx - w / 2, size.height / 2 - h / 2), Size(w, h), CornerRadius(h / 2),
                )
                drawContent()
            }
            .padding(DockPadding),
    ) {
        Row(Modifier.selectableGroup()) {
            tabs.forEach { t ->
                DockItem(
                    item = itemOf(t),
                    selected = t == selected,
                    highlighted = t.ordinal == (if (held) hovered else selected.ordinal),
                    width = itemWidth,
                    // What lies under a lifted lens is magnified a little.
                    scale = { 1f + 0.12f * lift.value * (1f - abs(lens.value - t.ordinal)).coerceAtLeast(0f) },
                ) { onSelect(t) }
            }
        }
    }
}

@Composable
private fun DockItem(
    item: TabItem,
    selected: Boolean,
    highlighted: Boolean,
    width: Dp,
    scale: () -> Float,
    onClick: () -> Unit,
) {
    val highlightFraction by animateFloatAsState(if (highlighted) 1f else 0f, label = "dockItem")
    val color = lerpColor(
        MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.colorScheme.onSecondaryContainer,
        highlightFraction,
    )
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .size(width, ItemHeight)
            .graphicsLayer { val s = scale(); scaleX = s; scaleY = s }
            .focusRing(interaction)
            .activatable(Role.Tab, selected, interaction, onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (highlighted) item.selectedIcon else item.icon, null, tint = color)
        Text(stringResource(item.label), color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** How far the FAB can be pulled from its place, and how much it stretches when pulled that far. */
private val FabPull = 20.dp
private const val FabStretch = 0.22f

/**
 * The create FAB. A press swells it; dragging pulls it after the finger on an elastic leash,
 * stretching it toward the finger, and it springs back on release. Releasing near it creates.
 */
@Composable
internal fun CreateFab(
    onClick: () -> Unit,
    enabled: Boolean,
    visibility: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val press = remember { Animatable(0f) }
    val click by rememberUpdatedState(onClick)
    val interaction = remember { MutableInteractionSource() }
    val v = visibility.coerceIn(0f, 1f)
    Box(
        modifier
            .size(DockHeight)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val leash = FabPull.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val swell = scope.launch { press.animateTo(1f, LiftSpring) }
                    var near = true
                    var released = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) { released = true; break }
                            val raw = change.position - down.position
                            val d = raw.getDistance()
                            near = d < size.width
                            val eased = if (d == 0f) Offset.Zero else raw * (leash / (d + leash))
                            scope.launch { pull.snapTo(eased) }
                        }
                    } finally {
                        scope.launch {
                            pull.animateTo(Offset.Zero, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium))
                        }
                        scope.launch { swell.join(); press.animateTo(0f, DropSpring) }
                        if (released && near) click()
                    }
                }
            }
            .graphicsLayer {
                translationX = pull.value.x
                translationY = pull.value.y
                val s = (0.8f + 0.2f * v) * (1f + 0.08f * press.value)
                scaleX = s
                scaleY = s
            }
            .focusRing(interaction)
            .activatable(Role.Button, null, interaction) { if (enabled) onClick() },
        contentAlignment = Alignment.Center,
    ) {
        // Keep the circle fill 100% opaque (blended from background -> primaryContainer) so the
        // hardware elevation shadow's octagonal inner cutout never shows through the circle.
        val fill = lerpColor(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primaryContainer, v)
        val shadowMod = if (v > 0.05f) {
            val sc = DefaultShadowColor.copy(alpha = v)
            Modifier.shadow(6.dp * v, CircleShape, clip = false, ambientColor = sc, spotColor = sc)
        } else {
            Modifier
        }
        // Stretched along the pull: rotate to its direction, then scale; a circle hides the rotation.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val p = pull.value
                    rotationZ = Math.toDegrees(atan2(p.y, p.x).toDouble()).toFloat()
                }
                .graphicsLayer {
                    val k = FabStretch * pull.value.getDistance() / FabPull.toPx()
                    scaleX = 1f + k
                    scaleY = 1f - k * 0.5f
                }
                .then(shadowMod)
                .background(fill, CircleShape),
        )
        Icon(
            Icons.Outlined.Add,
            stringResource(R.string.fab_create),
            tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = v),
        )
    }
}
