package app.inkcard.ui.html

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.common.InkTopAppBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HtmlEditScreen(
    historyId: Long,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    vm: HtmlEditViewModel = hiltViewModel<HtmlEditViewModel, HtmlEditViewModel.Factory>(
        key = "html-$historyId", creationCallback = { it.create(historyId) },
    ),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val saved by rememberUpdatedState(onSaved)
    LaunchedEffect(vm) { vm.saved.collect { saved(it) } }
    var confirmDiscard by remember { mutableStateOf(false) }
    BackHandler(enabled = ui.dirty) { confirmDiscard = true }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(R.string.history_edit_html)) },
                navigationIcon = {
                    IconButton(onClick = { if (ui.dirty) confirmDiscard = true else onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = vm::rerender, enabled = !ui.rendering) {
                        Icon(Icons.Outlined.Refresh, stringResource(R.string.html_render))
                    }
                },
            )
        },
    ) { padding ->
        if (ui.loading) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        BoxWithConstraints(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize().imePadding()) {
            val wide = maxWidth > maxHeight && maxWidth >= 600.dp
            val bottomPad = padding.calculateBottomPadding() + 16.dp
            if (wide) {
                Row(
                    Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPad),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) { Preview(ui, Modifier) }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Editor(ui, vm) }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPad),
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Preview(ui, Modifier.fillMaxWidth(0.6f)) }
                    Editor(ui, vm)
                }
            }
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            stringResource(R.string.editor_discard_title), null, stringResource(R.string.action_discard),
            onDismiss = { confirmDiscard = false },
        ) { confirmDiscard = false; onBack() }
    }
}

@Composable
private fun Preview(ui: HtmlEditUi, modifier: Modifier) {
    if (ui.width <= 0 || ui.height <= 0) return
    Box(
        modifier.aspectRatio(ui.width.toFloat() / ui.height).background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        ui.preview?.let { bmp ->
            val image = remember(bmp) { bmp.asImageBitmap() }
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
        }
        if (ui.rendering) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun Editor(ui: HtmlEditUi, vm: HtmlEditViewModel) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (ui.overflowPx > 0) Text(stringResource(R.string.result_overflow, ui.overflowPx), color = MaterialTheme.colorScheme.error)
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (ui.stale) {
            OutlinedButton(onClick = vm::rerender, enabled = !ui.rendering, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.html_render))
            }
        }
        OutlinedTextField(
            value = ui.html,
            onValueChange = vm::setHtml,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { vm.save(false) }, enabled = !ui.saving, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_save))
            }
            Button(onClick = { vm.save(true) }, enabled = !ui.saving, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.editor_save_upload))
            }
        }
    }
}
