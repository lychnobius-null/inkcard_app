package app.inkcard.ui.templates

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.ui.TemplateEditKey
import app.inkcard.ui.TemplatesKey
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.expandSource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(
    key: TemplatesKey,
    onBack: () -> Unit,
    onEdit: (ref: String?, from: Rect?) -> Unit,
    vm: TemplatesViewModel = hiltViewModel<TemplatesViewModel, TemplatesViewModel.Factory>(
        key = "templates-${key.html}", creationCallback = { it.create(key) },
    ),
) {
    val list by vm.templates.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(if (key.html) R.string.settings_html_templates else R.string.settings_image_templates)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEdit(null, null) }) { Icon(Icons.Outlined.Add, stringResource(R.string.template_new)) }
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize(),
            contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 96.dp),
        ) {
            items(list.orEmpty(), key = { it.ref }) { t ->
                val tag = when {
                    t.builtInKey == null -> null
                    t.modified -> stringResource(R.string.template_builtin_modified)
                    else -> stringResource(R.string.template_builtin)
                }
                ListItem(
                    headlineContent = { Text(t.name) },
                    supportingContent = {
                        Text(listOfNotNull(tag, t.body.lineSequence().firstOrNull { it.isNotBlank() }).joinToString(" · "), maxLines = 2)
                    },
                    modifier = Modifier.expandSource(TemplateEditKey(key.html, t.ref)) { onEdit(t.ref, it) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateEditScreen(
    key: TemplateEditKey,
    onBack: () -> Unit,
    vm: TemplateEditViewModel = hiltViewModel<TemplateEditViewModel, TemplateEditViewModel.Factory>(
        key = "template-${key.html}-${key.ref}", creationCallback = { it.create(key) },
    ),
) {
    val f by vm.form.collectAsStateWithLifecycle()
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(vm) { vm.done.collect { back() } }
    var dialog by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = f.dirty) { dialog = "discard" }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(if (f.original == null) R.string.template_new else R.string.template_edit)) },
                navigationIcon = {
                    IconButton(onClick = { if (f.dirty) dialog = "discard" else onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    val t = f.original
                    if (t != null && (t.builtInKey == null || t.modified)) {
                        TextButton(onClick = { dialog = "delete" }) {
                            Text(stringResource(if (t.builtInKey != null) R.string.template_restore else R.string.action_delete))
                        }
                    }
                    TextButton(onClick = vm::save, enabled = f.name.isNotBlank() && f.body.isNotBlank()) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { padding ->
        if (!f.loaded) return@Scaffold
        Column(
            Modifier
                .padding(top = padding.calculateTopPadding())
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = padding.calculateBottomPadding() + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                f.name, vm::setName, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.template_name)) }, singleLine = true,
            )
            OutlinedTextField(
                f.body, vm::setBody, Modifier.fillMaxWidth().heightIn(min = 280.dp),
                label = { Text(stringResource(R.string.template_body)) },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            Text(
                stringResource(R.string.template_vars),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    when (dialog) {
        "discard" -> ConfirmDialog(
            stringResource(R.string.editor_discard_title), null, stringResource(R.string.action_discard),
            onDismiss = { dialog = null },
        ) { dialog = null; onBack() }
        "delete" -> ConfirmDialog(
            stringResource(if (f.original?.builtInKey != null) R.string.template_restore_confirm else R.string.template_delete_confirm),
            null, stringResource(R.string.action_confirm), onDismiss = { dialog = null },
        ) { dialog = null; vm.delete() }
    }
}
