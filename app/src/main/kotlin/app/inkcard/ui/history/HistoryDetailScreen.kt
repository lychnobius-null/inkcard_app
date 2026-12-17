package app.inkcard.ui.history

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.data.HistorySource
import app.inkcard.data.UploadState
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.cards.formatTime
import app.inkcard.ui.common.CardImage
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.TaskBar
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HistoryDetailScreen(
    id: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onEditHtml: (Long) -> Unit,
    onRegenerate: (html: Boolean, prompt: String) -> Unit,
    vm: HistoryDetailViewModel = hiltViewModel<HistoryDetailViewModel, HistoryDetailViewModel.Factory>(
        key = "history-$id", creationCallback = { it.create(id) },
    ),
) {
    val item by vm.item.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                DetailEvent.Deleted -> back()
                is DetailEvent.Message -> snackbar.showSnackbar(e.text)
            }
        }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    val share: () -> Unit = {
        scope.launch {
            val file = vm.exportFile()
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, null))
        }
    }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { item?.let { Text(sourceLabel(it.source)) } },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
                actions = {
                    val h = item ?: return@InkTopAppBar
                    IconToggleButton(h.pinned, vm::setPinned) {
                        Icon(Icons.Outlined.PushPin, stringResource(if (h.pinned) R.string.history_unpin else R.string.history_pin))
                    }
                    IconButton(onClick = share) { Icon(Icons.Outlined.Share, stringResource(R.string.action_share)) }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val h = item ?: return@Scaffold
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            TaskBar()
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = padding.calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CardImage(vm.processed, h.cardW, h.cardH, Modifier.widthIn(max = 360.dp).fillMaxWidth(0.8f))
                }
                Text(formatTime(h.createdAt) + " · " + stringResource(R.string.card_resolution, h.cardW, h.cardH), style = MaterialTheme.typography.bodyMedium)
                val state = when (h.uploadState) {
                    UploadState.NONE -> null
                    UploadState.UPLOADING -> stringResource(R.string.history_uploading)
                    UploadState.UPLOADED -> stringResource(R.string.history_uploaded_at, formatTime(h.lastUploadedAt ?: h.createdAt))
                    UploadState.FAILED -> stringResource(R.string.history_upload_failed)
                }
                state?.let {
                    Text(it, color = if (h.uploadState == UploadState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                h.prompt?.let {
                    Text(stringResource(R.string.history_prompt), style = MaterialTheme.typography.titleSmall)
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::upload, enabled = h.uploadState != UploadState.UPLOADING) {
                        Text(stringResource(if (h.uploadState == UploadState.UPLOADED) R.string.action_reupload else R.string.action_upload))
                    }
                    if (h.source == HistorySource.HTML) {
                        OutlinedButton(onClick = { onEditHtml(h.id) }) { Text(stringResource(R.string.history_edit_html)) }
                    } else {
                        OutlinedButton(onClick = { onEdit(h.id) }) { Text(stringResource(R.string.history_edit)) }
                    }
                    val prompt = h.prompt
                    if (prompt != null && (h.source == HistorySource.T2I || h.source == HistorySource.HTML)) {
                        OutlinedButton(onClick = { onRegenerate(h.source == HistorySource.HTML, prompt) }) {
                            Text(stringResource(R.string.history_regenerate))
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            stringResource(R.string.history_delete_one), null, stringResource(R.string.action_delete),
            onDismiss = { confirmDelete = false },
        ) { confirmDelete = false; vm.delete() }
    }
}
