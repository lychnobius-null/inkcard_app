package app.inkcard.ui.generate

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.ui.GenerateKey
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.TaskBar
import coil3.compose.AsyncImage
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GenerateScreen(
    key: GenerateKey,
    onBack: () -> Unit,
    onDone: (historyId: Long) -> Unit,
    onEditTemplates: () -> Unit,
    vm: GenerateViewModel = hiltViewModel<GenerateViewModel, GenerateViewModel.Factory>(creationCallback = { it.create(key) }),
) {
    val form by vm.form.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(vm) { vm.events.collect { if (it is GenerateEvent.Done) done(it.historyId) } }
    val running = form.taskId != null
    val selectedProfile = form.profileId?.let { id -> profiles.firstOrNull { it.id == id } } ?: profiles.firstOrNull()
    val supportsImage = key.html && selectedProfile?.supportsImageInput == true
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(vm::attachImage)
    }
    val pickImage = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(if (key.html) R.string.fab_ai_layout else R.string.fab_ai_image)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
                actions = {
                    IconButton(onClick = onEditTemplates) { Icon(Icons.Outlined.EditNote, stringResource(R.string.templates_title)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize().imePadding()) {
            TaskBar()
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = padding.calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = form.input,
                    onValueChange = vm::setInput,
                    label = { Text(stringResource(if (key.html) R.string.generate_input_html else R.string.generate_input_image)) },
                    placeholder = { Text(stringResource(if (key.html) R.string.generate_hint_html else R.string.generate_hint_image)) },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                )
                Text(stringResource(R.string.generate_profile), style = MaterialTheme.typography.titleSmall)
                if (profiles.isEmpty()) {
                    Text(
                        stringResource(R.string.generate_no_profile),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val defaultName = stringResource(R.string.endpoint_default_name)
                    val selectedProfileId = selectedProfile?.id
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        profiles.forEach { p ->
                            FilterChip(
                                selected = p.id == selectedProfileId,
                                onClick = { vm.setProfile(p.id) },
                                label = { Text(p.name.ifBlank { defaultName }, maxLines = 1) },
                                enabled = !running,
                            )
                        }
                    }
                }
                if (supportsImage) {
                    ImageAttachmentSection(
                        imagePath = form.imagePath,
                        attaching = form.attachingImage,
                        enabled = !running,
                        onPick = pickImage,
                        onRemove = vm::clearImage,
                    )
                }
                Text(stringResource(R.string.generate_template), style = MaterialTheme.typography.titleSmall)
                val selected = form.templateRef ?: templates.firstOrNull()?.ref
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    templates.forEach { t ->
                        FilterChip(
                            selected = t.ref == selected,
                            onClick = { vm.setTemplate(t.ref) },
                            label = { Text(t.name) },
                            enabled = !running,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.generate_upload), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.generate_upload_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(form.upload, vm::setUpload, enabled = !running)
                }
                form.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (running) {
                    Text(
                        stringResource(R.string.generate_background),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.action_cancel))
                    }
                } else {
                    val hasEffectiveImage = supportsImage && form.imagePath != null
                    Button(
                        onClick = vm::generate,
                        enabled = (form.input.isNotBlank() || hasEffectiveImage) && profiles.isNotEmpty() && !form.attachingImage,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.generate_go))
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageAttachmentSection(
    imagePath: String?,
    attaching: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.generate_image_attachment), style = MaterialTheme.typography.titleSmall)
        if (imagePath == null) {
            OutlinedButton(
                onClick = onPick,
                enabled = enabled && !attaching,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (attaching) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.generate_upload_image))
                }
            }
        } else {
            val shape = RoundedCornerShape(12.dp)
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = File(imagePath),
                        contentDescription = stringResource(R.string.generate_image_attachment),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.generate_image_attached),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(
                            onClick = onPick,
                            enabled = enabled && !attaching,
                        ) {
                            Text(stringResource(R.string.generate_change_image))
                        }
                    }
                    IconButton(onClick = onRemove, enabled = enabled && !attaching) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.generate_remove_image))
                    }
                }
            }
        }
    }
}
