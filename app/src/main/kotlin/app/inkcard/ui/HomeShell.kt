package app.inkcard.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

enum class HomeTab { CARDS, HISTORY, SETTINGS }

/** Space a tab page leaves free at its bottom for the floating dock (above the navigation bar inset). */
val LocalDockInset = staticCompositionLocalOf { 0.dp }

/** False for the tab page sliding out; its back handlers must stay off. */
val LocalTabActive = compositionLocalOf { true }

/**
 * The tab pages, sliding side by side on tab selection, with a floating dock over them.
 * The create FAB sits to the right of the dock while the cards tab is shown.
 *
 * Only the shown page (and the leaving one, while sliding) is composed: a pager keeps the others
 * reachable, as keyboard focus traversal lays out and scrolls to the page past its edge. Both
 * sliding pages are placed from one shared progress, so they always touch. Separate enter and exit
 * animations (AnimatedContent) drift apart when a switch interrupts another and open a gap.
 */
@Composable
fun HomeShell(
    tab: HomeTab,
    onTab: (HomeTab) -> Unit,
    onCreate: (from: Rect) -> Unit,
    page: @Composable (HomeTab) -> Unit,
) {
    val pages = rememberSaveableStateHolder()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The slide runs from [from] to [to]; at progress 1, [to] fills the screen alone.
    var from by remember { mutableStateOf(tab) }
    var to by remember { mutableStateOf(tab) }
    val progress = remember { Animatable(1f) }
    val sliding by remember { derivedStateOf { progress.value < 1f } }

    LaunchedEffect(tab) {
        if (tab == to) return@LaunchedEffect
        if (tab == from) {
            // Back to the page being left: reverse from where the slide is.
            from = to
            progress.snapTo(1f - progress.value)
        } else {
            // A jump over a tab, or a third page mid-slide: slide straight from the page showing most.
            if (progress.value >= 0.5f) from = to
            progress.snapTo(0f)
        }
        to = tab
        progress.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CompositionLocalProvider(LocalDockInset provides DockHeight + DockMargin * 2) {
            Box(Modifier.fillMaxSize().clipToBounds()) {
                HomeTab.entries.forEach { t ->
                    if (t == to || (sliding && t == from)) key(t) {
                        Box(
                            Modifier.fillMaxSize().graphicsLayer {
                                val dir = if ((to.ordinal > from.ordinal) != rtl) 1f else -1f
                                val p = progress.value
                                translationX = size.width * dir * (if (t == to) 1f - p else -p)
                            },
                        ) {
                            pages.SaveableStateProvider(t.name) {
                                CompositionLocalProvider(LocalTabActive provides (t == tab)) { page(t) }
                            }
                        }
                    }
                }
            }
        }
        // The FAB fades in and out beside the dock, which widens to fill its place while it is gone.
        val fab by animateFloatAsState(
            if (tab == HomeTab.CARDS) 1f else 0f, tween(300, easing = FastOutSlowInEasing), label = "fab",
        )
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(DockMargin),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dock(tab, onTab, itemWidth = lerp(WideItemWidth, ItemWidth, fab))
            if (fab > 0f) {
                val expansions = LocalExpansions.current
                Box(Modifier.width((FabGap + DockHeight) * fab).wrapContentWidth(Alignment.Start, unbounded = true)) {
                    CreateFab(
                        onClick = { onCreate(expansions?.boundsOf(CreateKey) ?: Rect.Zero) },
                        enabled = tab == HomeTab.CARDS,
                        visibility = fab,
                        modifier = Modifier
                            .padding(start = FabGap)
                            .expandAnchor(CreateKey),
                    )
                }
            }
        }
    }
}
