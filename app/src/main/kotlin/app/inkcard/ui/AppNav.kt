package app.inkcard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigation3.ui.defaultPopTransitionSpec
import androidx.navigation3.ui.defaultTransitionSpec
import app.inkcard.ui.cards.CardsScreen
import app.inkcard.ui.create.CreatePickAnchor
import app.inkcard.ui.create.CreateScreen
import app.inkcard.ui.editor.EditorScreen
import app.inkcard.ui.generate.GenerateScreen
import app.inkcard.ui.history.HistoryDetailScreen
import app.inkcard.ui.history.HistoryScreen
import app.inkcard.ui.html.HtmlEditScreen
import app.inkcard.ui.settings.AdvancedSettingsScreen
import app.inkcard.ui.settings.EndpointScreen
import app.inkcard.ui.settings.EndpointsScreen
import app.inkcard.ui.settings.SettingsScreen
import app.inkcard.ui.templates.TemplateEditScreen
import app.inkcard.ui.templates.TemplatesScreen
import kotlinx.coroutines.CoroutineScope

/**
 * Back stack helpers. [HomeKey] is always the only bottom entry and tab changes never touch the
 * stack, so system back on any tab leaves the app.
 */
private class Navigator(
    val stack: NavBackStack<NavKey>,
    private val tabState: MutableState<HomeTab>,
    scope: CoroutineScope,
) {
    var tab: HomeTab
        get() = tabState.value
        set(value) { tabState.value = value }

    val expansions = Expansions(scope)

    /** Opens [key]; with [from], it grows out of that trigger ([mode] controls vertical vs radial). */
    fun push(
        key: NavKey,
        from: Rect? = null,
        mode: ExpandMode = ExpandMode.VERTICAL,
        sourceKey: Any = key,
    ) {
        expansions.open(key, from, mode, sourceKey)
        stack.add(key)
    }

    fun pop() {
        if (stack.size > 1) expansions.close(stack.removeAt(stack.lastIndex))
    }

    /** Closes every sub-screen and shows [tab]. */
    fun home(tab: HomeTab) {
        while (stack.size > 1) expansions.forget(stack.removeAt(stack.lastIndex))
        this.tab = tab
    }

    fun openHistory(id: Long) {
        home(HomeTab.HISTORY)
        stack.add(HistoryDetailKey(id))
    }
}

@Composable
fun AppNav(deepLink: NavKey?, onDeepLinkHandled: () -> Unit) {
    val stack = rememberNavBackStack(HomeKey)
    val tab = rememberSaveable { mutableStateOf(HomeTab.CARDS) }
    val scope = rememberCoroutineScope()
    val nav = remember(stack, tab) { Navigator(stack, tab, scope) }

    LaunchedEffect(deepLink) {
        when (val k = deepLink ?: return@LaunchedEffect) {
            is HistoryDetailKey -> nav.openHistory(k.id)
            else -> nav.push(k)
        }
        onDeepLinkHandled()
    }

    // In-app back is a plain (not predictive) back: it pops, and the page leaves with its full
    // transition. On home this is off, so the system's predictive back-to-home still plays.
    // NavDisplay is built from its parts to leave out its own predictive back handler.
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    val push = remember { defaultTransitionSpec<NavKey>() }
    val pop = remember { defaultPopTransitionSpec<NavKey>() }
    val entries = rememberDecoratedNavEntries(
        nav.stack,
        listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        entryProvider {
            entry<HomeKey> {
                HomeShell(
                    tab = nav.tab,
                    onTab = { nav.tab = it },
                    onCreate = { from -> nav.push(CreateKey, from, ExpandMode.RADIAL) },
                ) { page ->
                    when (page) {
                        HomeTab.CARDS -> CardsScreen(onOpenHistory = nav::openHistory)
                        HomeTab.HISTORY -> HistoryScreen(onOpen = { nav.push(HistoryDetailKey(it)) })
                        HomeTab.SETTINGS -> SettingsScreen(
                            onEndpoints = { chat, from -> nav.push(EndpointsKey(chat), from) },
                            onTemplates = { html, from -> nav.push(TemplatesKey(html), from) },
                            onAdvanced = { from -> nav.push(AdvancedSettingsKey, from) },
                        )
                    }
                }
            }
            entry<CreateKey>(metadata = nav.expansions::metadata) {
                ExpandFrom(nav.expansions, CreateKey) {
                    CreateScreen(
                        onBack = nav::pop,
                        onPicked = { uri, from ->
                            nav.push(EditorKey(uri = uri.toString()), from, sourceKey = CreatePickAnchor)
                        },
                        onGenerate = { html, from -> nav.push(GenerateKey(html), from) },
                    )
                }
            }
            entry<HistoryDetailKey> { k ->
                HistoryDetailScreen(
                    id = k.id,
                    onBack = nav::pop,
                    onEdit = { nav.push(EditorKey(historyId = it)) },
                    onEditHtml = { nav.push(HtmlEditKey(it)) },
                    onRegenerate = { html, prompt -> nav.push(GenerateKey(html, prompt)) },
                )
            }
            entry<EditorKey>(metadata = nav.expansions::metadata) { k ->
                ExpandFrom(nav.expansions, k) {
                    EditorScreen(k, onBack = nav::pop, onSaved = nav::openHistory)
                }
            }
            entry<GenerateKey>(metadata = nav.expansions::metadata) { k ->
                ExpandFrom(nav.expansions, k) {
                    GenerateScreen(
                        k, onBack = nav::pop, onDone = nav::openHistory,
                        onEditTemplates = { nav.push(TemplatesKey(k.html)) },
                    )
                }
            }
            entry<HtmlEditKey> { k -> HtmlEditScreen(k.historyId, onBack = nav::pop, onSaved = { nav.pop() }) }
            entry<EndpointsKey>(metadata = nav.expansions::metadata) { k ->
                ExpandFrom(nav.expansions, k) {
                    EndpointsScreen(
                        k,
                        onBack = nav::pop,
                        onEdit = { id, from -> nav.push(EndpointKey(k.chat, id), from) },
                    )
                }
            }
            entry<EndpointKey>(metadata = nav.expansions::metadata) { k ->
                ExpandFrom(nav.expansions, k) { EndpointScreen(k, onBack = nav::pop) }
            }
            entry<TemplatesKey>(metadata = nav.expansions::metadata) { k ->
                ExpandFrom(nav.expansions, k) {
                    TemplatesScreen(
                        k, onBack = nav::pop,
                        onEdit = { ref, from -> nav.push(TemplateEditKey(k.html, ref), from) },
                    )
                }
            }
            entry<TemplateEditKey>(metadata = nav.expansions::metadata) { k ->
                ExpandFrom(nav.expansions, k) { TemplateEditScreen(k, onBack = nav::pop) }
            }
            entry<AdvancedSettingsKey>(metadata = nav.expansions::metadata) {
                ExpandFrom(nav.expansions, AdvancedSettingsKey) { AdvancedSettingsScreen(onBack = nav::pop) }
            }
        },
    )
    val scenes = rememberSceneState(entries, listOf(SinglePaneSceneStrategy()), onBack = nav::pop)
    CompositionLocalProvider(LocalExpansions provides nav.expansions) {
        NavDisplay(
            scenes,
            rememberNavigationEventState(scenes),
            transitionSpec = { nav.expansions.enter(this) ?: push(this) },
            popTransitionSpec = { nav.expansions.exit(this) ?: pop(this) },
        )
    }
}
