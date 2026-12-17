package app.inkcard.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.data.HistoryEntity
import app.inkcard.data.HistorySource
import app.inkcard.data.UploadState
import app.inkcard.ui.LocalDockInset
import app.inkcard.ui.LocalTabActive
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.common.CardImage
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.TaskBar
import app.inkcard.ui.common.ThumbnailShape
import app.inkcard.ui.common.pluralString

@Composable
fun sourceLabel(s: HistorySource): String = stringResource(
    when (s) {
        HistorySource.PICK -> R.string.source_pick
        HistorySource.SHARE -> R.string.source_share
        HistorySource.T2I -> R.string.source_t2i
        HistorySource.HTML -> R.string.source_html
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onOpen: (Long) -> Unit, vm: HistoryViewModel = hiltViewModel()) {
    val items by vm.items.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val showProcessed by vm.showProcessed.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    val dockInset = LocalDockInset.current
    BackHandler(enabled = selecting && LocalTabActive.current) { vm.clearSelection() }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(if (selecting) pluralString(R.plurals.history_selected, selected.size) else stringResource(R.string.nav_history)) },
                navigationIcon = {
                    if (selecting) IconButton(onClick = vm::clearSelection) { Icon(Icons.Outlined.Close, stringResource(R.string.action_cancel)) }
                },
                actions = {
                    if (selecting) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete)) }
                    } else {
                        HistoryPreviewToggle(
                            showProcessed = showProcessed,
                            onShowProcessed = vm::setShowProcessed,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            TaskBar()
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(filter == null, { vm.setFilter(null) }, { Text(stringResource(R.string.filter_all)) })
                HistorySource.entries.forEach { s ->
                    FilterChip(filter == s, { vm.setFilter(s) }, { Text(sourceLabel(s)) })
                }
            }
            val list = items
            when {
                list == null -> Unit
                list.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding() + dockInset).padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp, top = 16.dp,
                        bottom = padding.calculateBottomPadding() + dockInset + 16.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { it.id }) { h ->
                        HistoryTile(
                            h = h,
                            vm = vm,
                            showProcessed = showProcessed,
                            checked = h.id in selected,
                            onClick = { if (selecting) vm.toggle(h.id) else onOpen(h.id) },
                            onLongClick = { vm.toggle(h.id) },
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            pluralString(R.plurals.history_delete_confirm, selected.size), null, stringResource(R.string.action_delete),
            onDismiss = { confirmDelete = false },
        ) { confirmDelete = false; vm.deleteSelected() }
    }
}

@Composable
private fun HistoryPreviewToggle(
    showProcessed: Boolean,
    onShowProcessed: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        listOf(false to R.string.history_view_original, true to R.string.history_view_card).forEachIndexed { i, (processed, label) ->
            SegmentedButton(
                selected = showProcessed == processed,
                onClick = { onShowProcessed(processed) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
                icon = {},
                label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun HistoryTile(
    h: HistoryEntity,
    vm: HistoryViewModel,
    showProcessed: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val thumb by produceState(
        initialValue = if (showProcessed) vm.processedFile(h.id) else vm.immediateThumbnail(h.id),
        key1 = h.id,
        key2 = showProcessed,
        key3 = h.editParams to h.sizeBytes,
    ) {
        value = if (showProcessed) vm.processedFile(h.id) else vm.resolveThumbnail(h)
    }
    val overlayAlpha by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(150),
        label = "history_select_overlay",
    )
    Box(
        Modifier
            .clip(ThumbnailShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        CardImage(
            file = thumb,
            width = h.cardW,
            height = h.cardH,
            modifier = Modifier.fillMaxWidth(),
            shape = ThumbnailShape,
            smooth = !showProcessed,
        )
        Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            if (h.pinned) Icon(Icons.Outlined.PushPin, stringResource(R.string.history_pinned), tint = MaterialTheme.colorScheme.primary)
            when (h.uploadState) {
                UploadState.UPLOADED -> Icon(Icons.Outlined.CheckCircle, stringResource(R.string.history_uploaded), tint = MaterialTheme.colorScheme.primary)
                UploadState.FAILED -> Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.history_upload_failed), tint = MaterialTheme.colorScheme.error)
                else -> Unit
            }
        }
        if (overlayAlpha > 0f) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f * overlayAlpha), ThumbnailShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f * overlayAlpha), ThumbnailShape)
                    .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = overlayAlpha), ThumbnailShape),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = overlayAlpha),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = overlayAlpha),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
