package app.inkcard.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.ui.EditorKey
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.common.EinkHelpSheet
import app.inkcard.ui.common.EinkHelpTopic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    key: EditorKey,
    onBack: () -> Unit,
    onSaved: (historyId: Long) -> Unit,
    vm: EditorViewModel = hiltViewModel<EditorViewModel, EditorViewModel.Factory>(creationCallback = { it.create(key) }),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val saved by rememberUpdatedState(onSaved)
    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                is EditorEvent.Saved -> saved(e.historyId)
                is EditorEvent.Error -> snackbar.showSnackbar(e.message)
            }
        }
    }
    var activeTab by rememberSaveable { mutableStateOf<EditorTab?>(null) }
    var showResult by rememberSaveable { mutableStateOf(false) }
    var simulateEink by rememberSaveable { mutableStateOf(true) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var helpTopic by remember { mutableStateOf<EinkHelpTopic?>(null) }

    val back = {
        when {
            activeTab != null -> activeTab = null
            ui.dirty -> confirmDiscard = true
            else -> onBack()
        }
    }
    BackHandler(enabled = activeTab != null || ui.dirty) { back() }

    val openTab: (EditorTab) -> Unit = { tab ->
        activeTab = tab
        showResult = tab != EditorTab.CROP
    }

    val switchMode: (Boolean) -> Unit = { next ->
        showResult = next
        val tab = activeTab
        if (tab != null && ((next && tab == EditorTab.CROP) || (!next && tab != EditorTab.CROP))) {
            activeTab = null
        }
    }

    Scaffold(
        topBar = {
            app.inkcard.ui.common.InkTopAppBar(
                title = {
                    if (!ui.loading && ui.error == null) {
                        ModeToggle(showResult, onShowResult = switchMode)
                    } else {
                        Text(stringResource(R.string.editor_title))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (!ui.loading && ui.error == null) {
                        IconButton(onClick = { vm.save(upload = false) }, enabled = !ui.saving) {
                            Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.action_save))
                        }
                        FilledTonalButton(
                            onClick = { vm.save(upload = true) },
                            enabled = !ui.saving,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text(stringResource(R.string.action_upload), maxLines = 1)
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            when {
                ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                ui.error != null -> Text(
                    ui.error!!,
                    Modifier.align(Alignment.Center).padding(24.dp),
                    color = MaterialTheme.colorScheme.error,
                )
                else -> EditorContent(
                    ui = ui,
                    vm = vm,
                    activeTab = activeTab,
                    onOpenTab = openTab,
                    onCloseTab = { activeTab = null },
                    showResult = showResult,
                    simulateEink = simulateEink,
                    onSimulateEink = { simulateEink = it },
                    onShowHelp = { helpTopic = it },
                )
            }
        }
    }

    helpTopic?.let { topic ->
        EinkHelpSheet(initialTopic = topic, onDismiss = { helpTopic = null })
    }

    if (confirmDiscard) {
        ConfirmDialog(
            stringResource(R.string.editor_discard_title), null, stringResource(R.string.action_discard),
            onDismiss = { confirmDiscard = false },
        ) { confirmDiscard = false; onBack() }
    }
}

@Composable
private fun ModeToggle(showResult: Boolean, onShowResult: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        listOf(false to R.string.editor_mode_crop, true to R.string.editor_mode_result).forEachIndexed { i, (result, label) ->
            SegmentedButton(
                selected = showResult == result,
                onClick = { onShowResult(result) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
                icon = {},
                label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun EditorContent(
    ui: EditorUi,
    vm: EditorViewModel,
    activeTab: EditorTab?,
    onOpenTab: (EditorTab) -> Unit,
    onCloseTab: () -> Unit,
    showResult: Boolean,
    simulateEink: Boolean,
    onSimulateEink: (Boolean) -> Unit,
    onShowHelp: (EinkHelpTopic) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
        if (wide) {
            val sideTab = activeTab ?: EditorTab.CROP
            Row(
                Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Frame(ui, showResult, simulateEink, vm)
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    tonalElevation = 1.dp,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        EditorTabBar(selected = sideTab, onSelect = onOpenTab)
                        Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            EditorToolPanel(
                                tab = sideTab,
                                params = ui.params,
                                autoKind = ui.autoKind,
                                autoApplied = ui.autoApplied,
                                vm = vm,
                                simulateEink = simulateEink,
                                onSimulateEink = onSimulateEink,
                                onShowHelp = onShowHelp,
                                onClose = null,
                            )
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                // Upper stage: always keeps the entire card preview visible above the bottom bar or pop-up sheet.
                val dismissModifier = if (activeTab != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onCloseTab,
                    )
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(dismissModifier)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Frame(ui, showResult, simulateEink, vm)
                }

                // Bottom stage: pure vertical slide with clip = false and no alpha fade over shadowElevation,
                // avoiding RenderNode rectangular corner shadow artifacts during transition.
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = {
                        val slideIn = slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it }
                        val slideOut = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it }
                        (slideIn togetherWith slideOut) using SizeTransform(clip = false)
                    },
                    label = "editor_bottom_panel",
                ) { tab ->
                    if (tab == null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                                EditorTabBar(
                                    selected = null,
                                    onSelect = onOpenTab,
                                    modifier = Modifier.navigationBarsPadding(),
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shadowElevation = 8.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            EditorToolPanel(
                                tab = tab,
                                params = ui.params,
                                autoKind = ui.autoKind,
                                autoApplied = ui.autoApplied,
                                vm = vm,
                                simulateEink = simulateEink,
                                onSimulateEink = onSimulateEink,
                                onShowHelp = onShowHelp,
                                onClose = onCloseTab,
                                modifier = Modifier.navigationBarsPadding(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Card-shaped frame: slides horizontally between the live crop editor and the six-color preview. */
@Composable
private fun Frame(
    ui: EditorUi,
    showResult: Boolean,
    simulateEink: Boolean,
    vm: EditorViewModel,
    modifier: Modifier = Modifier,
) {
    val g = ui.geometry ?: return
    val source = ui.source ?: return
    val shape = RoundedCornerShape(14.dp)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .aspectRatio(g.targetW.toFloat() / g.targetH)
            .clip(shape)
            .background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        AnimatedContent(
            targetState = showResult,
            transitionSpec = {
                // Moving from Crop (false, left) to Preview (true, right) slides left; reverse slides right.
                val forward = targetState && !initialState
                val dir = if (forward != rtl) 1 else -1
                val spec = tween<androidx.compose.ui.unit.IntOffset>(280, easing = FastOutSlowInEasing)
                slideInHorizontally(spec) { it * dir } togetherWith slideOutHorizontally(spec) { -it * dir }
            },
            label = "editor_stage_slide",
            modifier = Modifier.fillMaxSize(),
        ) { result ->
            if (!result) {
                CropView(source, g, ui.crop, ui.params.adjustments, vm::setCrop, Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize()) {
                    val preview = if (simulateEink) ui.preview else ui.devicePreview
                    if (preview != null) {
                        val image = remember(preview) { preview.asImageBitmap() }
                        Image(
                            image, null, Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None,
                        )
                    }
                    if (ui.processing || preview == null) {
                        CircularProgressIndicator(
                            Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
        }
    }
}
