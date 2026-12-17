package app.inkcard.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.Permissions
import app.inkcard.R
import app.inkcard.llm.ApiKind
import app.inkcard.llm.ChatConfig
import app.inkcard.llm.Endpoints
import app.inkcard.ui.EndpointKey
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.rememberPermissionGate
import kotlinx.coroutines.launch

private data class ProviderPreset(
    val name: String,
    val url: String,
    val model: String,
    val supportsImageInput: Boolean = false,
)

private val CHAT_PROVIDER_PRESETS = listOf(
    ProviderPreset("OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-6.2-sol", supportsImageInput = true),
    ProviderPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-4-hydrogen", supportsImageInput = true),
    ProviderPreset("DeepSeek", "https://api.deepseek.com/v1/chat/completions", "deepseek-flash", supportsImageInput = true),
    ProviderPreset("Anthropic", "https://api.anthropic.com/v1/messages", "claude-sonnet-5-5", supportsImageInput = true),
    ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "openai/gpt-6.2-sol", supportsImageInput = true),
    ProviderPreset("DashScope", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", "qwen4-max", supportsImageInput = true),
)

private val IMAGE_PROVIDER_PRESETS = listOf(
    ProviderPreset("OpenAI", "https://api.openai.com/v1/images/generations", "gpt-image-2.6-sunburst"),
    ProviderPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/images/generations", "gemini-nano-banana-3"),
    ProviderPreset("xAI", "https://api.x.ai/v1/images/generations", "grok-imagine-image-2.0"),
    ProviderPreset("SiliconFlow", "https://api.siliconflow.cn/v1/images/generations", "black-forest-labs/FLUX.2-pro"),
    ProviderPreset("Volcengine", "https://ark.cn-beijing.volces.com/api/v3/images/generations", "doubao-seedream-5-5-261028"),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EndpointScreen(
    key: EndpointKey,
    onBack: () -> Unit,
    vm: EndpointViewModel = hiltViewModel<EndpointViewModel, EndpointViewModel.Factory>(
        key = "endpoint-${key.chat}-${key.profileId ?: "new"}", creationCallback = { it.create(key) },
    ),
) {
    val f by vm.form.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localNetwork = rememberPermissionGate(Permissions.LOCAL_NETWORK)
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(vm) { vm.events.collect { back() } }
    val valid = vm.urlValid(f)

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (f.isNew) R.string.endpoint_new
                            else if (vm.chat) R.string.settings_chat_api
                            else R.string.settings_image_api,
                        ),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
                actions = {
                    TextButton(onClick = vm::save, enabled = valid && f.model.isNotBlank()) { Text(stringResource(R.string.action_save)) }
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
            if (f.isNew) {
                val presets = if (vm.chat) CHAT_PROVIDER_PRESETS else IMAGE_PROVIDER_PRESETS
                val presetNames = presets.map { it.name }.toSet()
                Text(
                    stringResource(R.string.endpoint_presets),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = f.url.trim().equals(preset.url, ignoreCase = true),
                            onClick = {
                                vm.edit { cur ->
                                    val nextName = if (cur.name.isBlank() || cur.name.trim() in presetNames) preset.name else cur.name
                                    cur.copy(
                                        name = nextName,
                                        url = preset.url,
                                        model = preset.model,
                                        supportsImageInput = if (vm.chat) preset.supportsImageInput else cur.supportsImageInput,
                                        bearer = if (vm.chat) false else cur.bearer,
                                    )
                                }
                            },
                            label = { Text(preset.name, maxLines = 1) },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = f.name,
                onValueChange = { v -> vm.edit { it.copy(name = v) } },
                label = { Text(stringResource(R.string.endpoint_name)) },
                placeholder = { Text(f.model.ifBlank { stringResource(R.string.endpoint_default_name) }) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = f.url,
                onValueChange = { v -> vm.edit { it.copy(url = v) } },
                label = { Text(stringResource(R.string.endpoint_url)) },
                placeholder = { Text(if (vm.chat) "https://api.example.com/v1/chat/completions" else "https://api.example.com/v1/images/generations") },
                supportingText = { Text(urlHint(f.url, f.kind, valid)) },
                isError = f.url.isNotBlank() && !valid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            val kinds = ApiKind.entries.filter { it.isChat == vm.chat }
            val suggestions = Endpoints.suggestions(f.url, kinds)
            if (suggestions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.forEach { s -> AssistChip(onClick = { vm.edit { it.copy(url = s) } }, label = { Text(s, maxLines = 1) }) }
                }
            }
            Field(f.model, R.string.endpoint_model) { v -> vm.edit { it.copy(model = v) } }
            OutlinedTextField(
                value = f.apiKey,
                onValueChange = { v -> vm.edit { it.copy(apiKey = v, clearKey = false) } },
                label = { Text(stringResource(R.string.endpoint_key)) },
                placeholder = {
                    Text(stringResource(if (f.keyStored && !f.clearKey) R.string.endpoint_key_stored else R.string.endpoint_key_none))
                },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            if (f.keyStored && !f.clearKey) {
                TextButton(onClick = { vm.edit { it.copy(clearKey = true, apiKey = "") } }) { Text(stringResource(R.string.endpoint_key_remove)) }
            }
            if (vm.chat) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.endpoint_supports_image), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.endpoint_supports_image_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = f.supportsImageInput,
                        onCheckedChange = { enabled -> vm.edit { it.copy(supportsImageInput = enabled) } },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.endpoint_enable_thinking), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.endpoint_enable_thinking_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = f.enableThinking,
                        onCheckedChange = { enabled ->
                            vm.edit {
                                it.copy(
                                    enableThinking = enabled,
                                    reasoningEffort = if (enabled && it.reasoningEffort.isBlank()) "medium" else it.reasoningEffort,
                                )
                            }
                        },
                    )
                }
                if (f.enableThinking) {
                    Text(
                        stringResource(R.string.endpoint_reasoning_effort),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatConfig.REASONING_EFFORT_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = f.reasoningEffort.trim().equals(preset, ignoreCase = true),
                                onClick = { vm.edit { it.copy(reasoningEffort = preset) } },
                                label = { Text(reasoningPresetLabel(preset), maxLines = 1) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = f.reasoningEffort,
                        onValueChange = { v -> vm.edit { it.copy(reasoningEffort = v) } },
                        label = { Text(stringResource(R.string.endpoint_reasoning_effort_custom)) },
                        placeholder = { Text("medium") },
                        supportingText = { Text(stringResource(R.string.endpoint_reasoning_effort_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Field(f.maxTokens, R.string.endpoint_max_tokens, KeyboardType.Number) { v -> vm.edit { it.copy(maxTokens = v) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.endpoint_bearer), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.endpoint_bearer_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(f.bearer, { v -> vm.edit { it.copy(bearer = v) } })
                }
            } else {
                Field(f.size, R.string.endpoint_size, hint = R.string.endpoint_size_hint) { v -> vm.edit { it.copy(size = v) } }
            }
            Field(f.timeoutSec, R.string.endpoint_timeout, KeyboardType.Number) { v -> vm.edit { it.copy(timeoutSec = v) } }

            OutlinedButton(
                onClick = {
                    scope.launch {
                        if (Permissions.needsLocalNetwork(context, f.url)) localNetwork { vm.test() } else vm.test()
                    }
                },
                enabled = valid && !f.testing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (f.testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.endpoint_test))
            }
            f.testMessage?.let {
                Text(it, color = if (f.testOk == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun reasoningPresetLabel(preset: String): String = when (preset) {
    "low" -> stringResource(R.string.reasoning_low)
    "medium" -> stringResource(R.string.reasoning_medium)
    "high" -> stringResource(R.string.reasoning_high)
    "max" -> stringResource(R.string.reasoning_max)
    else -> preset
}

@Composable
private fun urlHint(url: String, kind: ApiKind?, valid: Boolean): String = when {
    url.isBlank() -> stringResource(R.string.endpoint_url_hint)
    valid -> stringResource(
        when (kind) {
            ApiKind.OPENAI_CHAT -> R.string.endpoint_kind_openai_chat
            ApiKind.ANTHROPIC_MESSAGES -> R.string.endpoint_kind_anthropic
            else -> R.string.endpoint_kind_openai_images
        },
    )
    else -> stringResource(R.string.err_endpoint)
}

@Composable
private fun Field(value: String, label: Int, type: KeyboardType = KeyboardType.Text, hint: Int? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        supportingText = hint?.let { { Text(stringResource(it)) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = Modifier.fillMaxWidth(),
    )
}
