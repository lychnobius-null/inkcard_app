package app.inkcard.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row as LayoutRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.inkcard.R
import app.inkcard.data.ThemeMode
import app.inkcard.ui.AdvancedSettingsKey
import app.inkcard.ui.EndpointsKey
import app.inkcard.ui.LocalDockInset
import app.inkcard.ui.TemplatesKey
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.common.EinkHelpSheet
import app.inkcard.ui.common.EinkHelpTopic
import app.inkcard.ui.common.HelpIconButton
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.SectionTitle
import app.inkcard.ui.common.TaskBar
import app.inkcard.ui.editor.ColorMatchPicker
import app.inkcard.ui.editor.DitherPicker
import app.inkcard.ui.editor.PalettePicker
import app.inkcard.ui.expandSource

private val ITEM_LIMITS = listOf(50, 100, 200, 500, 1000)
private val MB_LIMITS = listOf(100, 250, 500, 1000, 2000)
private const val GITHUB_URL = "https://github.com/lychnobius-null/inkcard_app"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onEndpoints: (chat: Boolean, from: Rect) -> Unit,
    onTemplates: (html: Boolean, from: Rect) -> Unit,
    onAdvanced: (from: Rect) -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }
    var helpTopic by remember { mutableStateOf<EinkHelpTopic?>(null) }

    Scaffold(topBar = { InkTopAppBar(title = { Text(stringResource(R.string.nav_settings)) }) }) { padding ->
        val settings = s ?: return@Scaffold
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            TaskBar()
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = padding.calculateBottomPadding() + LocalDockInset.current + 16.dp),
            ) {
                SectionTitle(stringResource(R.string.settings_ai))
                val imageSummary = endpointSummary(
                    activeName = settings.activeImageProfile?.name,
                    activeModel = settings.activeImageProfile?.settings?.model,
                    count = settings.imageProfiles.size,
                )
                val chatSummary = endpointSummary(
                    activeName = settings.activeChatProfile?.name,
                    activeModel = settings.activeChatProfile?.settings?.model,
                    count = settings.chatProfiles.size,
                )
                Row(stringResource(R.string.settings_chat_api), chatSummary, EndpointsKey(true)) { onEndpoints(true, it) }
                Row(stringResource(R.string.settings_image_api), imageSummary, EndpointsKey(false)) { onEndpoints(false, it) }
                Row(stringResource(R.string.settings_html_templates), null, TemplatesKey(true)) { onTemplates(true, it) }
                Row(stringResource(R.string.settings_image_templates), null, TemplatesKey(false)) { onTemplates(false, it) }

                SectionTitle(stringResource(R.string.settings_upload))
                SwitchRow(stringResource(R.string.settings_rotate_on_upload), stringResource(R.string.settings_rotate_on_upload_hint), settings.rotateOnUpload) { v ->
                    vm.update { it.copy(rotateOnUpload = v) }
                }
                SwitchRow(stringResource(R.string.settings_auto_upload), stringResource(R.string.settings_auto_upload_hint), settings.autoUpload) { v ->
                    vm.update { it.copy(autoUpload = v) }
                }
                SwitchRow(stringResource(R.string.settings_auto_optimize), stringResource(R.string.settings_auto_optimize_hint), settings.autoOptimize) { v ->
                    vm.update { it.copy(autoOptimize = v) }
                }
                ListItem(
                    headlineContent = {
                        LayoutRow(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.settings_default_dither), Modifier.weight(1f))
                            HelpIconButton(onClick = { helpTopic = EinkHelpTopic.DITHER })
                        }
                    },
                    supportingContent = {
                        DitherPicker(settings.defaultDither, { d -> vm.update { it.copy(defaultDither = d) } }, Modifier.padding(top = 8.dp))
                    },
                )
                ListItem(
                    headlineContent = {
                        LayoutRow(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.settings_default_palette), Modifier.weight(1f))
                            HelpIconButton(onClick = { helpTopic = EinkHelpTopic.PALETTE })
                        }
                    },
                    supportingContent = {
                        PalettePicker(settings.defaultPalette, { p -> vm.update { it.copy(defaultPalette = p) } }, Modifier.padding(top = 8.dp))
                    },
                )
                ListItem(
                    headlineContent = {
                        LayoutRow(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.settings_default_color_match), Modifier.weight(1f))
                            HelpIconButton(onClick = { helpTopic = EinkHelpTopic.COLOR_MATCH })
                        }
                    },
                    supportingContent = {
                        ColorMatchPicker(settings.defaultColorMatch, { m -> vm.update { it.copy(defaultColorMatch = m) } }, Modifier.padding(top = 8.dp))
                    },
                )

                SectionTitle(stringResource(R.string.settings_history))
                Row(stringResource(R.string.settings_max_items), settings.historyMaxItems.toString()) { dialog = "items" }
                Row(stringResource(R.string.settings_max_mb), stringResource(R.string.settings_mb, settings.historyMaxMb)) { dialog = "mb" }
                Row(stringResource(R.string.settings_clear_history), stringResource(R.string.settings_clear_history_hint)) { dialog = "clear" }

                SectionTitle(stringResource(R.string.settings_appearance))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_theme)) },
                    supportingContent = {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemeMode.entries.forEach { m ->
                                FilterChip(
                                    selected = settings.theme == m,
                                    onClick = { vm.update { it.copy(theme = m) } },
                                    label = { Text(themeLabel(m), maxLines = 1) },
                                )
                            }
                        }
                    },
                )
                SwitchRow(stringResource(R.string.settings_dynamic_color), null, settings.dynamicColor) { v ->
                    vm.update { it.copy(dynamicColor = v) }
                }
                Row(stringResource(R.string.settings_language), null) {
                    val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    context.startActivity(intent)
                }

                SectionTitle(stringResource(R.string.settings_more))
                Row(
                    stringResource(R.string.settings_advanced),
                    stringResource(R.string.settings_advanced_hint),
                    AdvancedSettingsKey,
                ) { onAdvanced(it) }

                SectionTitle(stringResource(R.string.settings_about))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_github)) },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL))) }
                    },
                )
                val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
                Row(stringResource(R.string.app_name), stringResource(R.string.settings_version, version), onClick = null)
            }
        }

        when (dialog) {
            "items" -> ChoiceDialog(stringResource(R.string.settings_max_items), ITEM_LIMITS, settings.historyMaxItems, { it.toString() }, { dialog = null }) {
                dialog = null; vm.setLimits(it, settings.historyMaxMb)
            }
            "mb" -> {
                val label: @Composable (Int) -> String = { stringResource(R.string.settings_mb, it) }
                ChoiceDialog(stringResource(R.string.settings_max_mb), MB_LIMITS, settings.historyMaxMb, label, { dialog = null }) {
                    dialog = null; vm.setLimits(settings.historyMaxItems, it)
                }
            }
            "clear" -> ConfirmDialog(
                stringResource(R.string.settings_clear_history), stringResource(R.string.settings_clear_history_body),
                stringResource(R.string.action_delete), onDismiss = { dialog = null },
            ) { dialog = null; vm.clearHistory() }
        }

        helpTopic?.let { topic ->
            EinkHelpSheet(initialTopic = topic, onDismiss = { helpTopic = null })
        }
    }
}

@Composable
private fun endpointSummary(activeName: String?, activeModel: String?, count: Int): String {
    if (count == 0) return stringResource(R.string.settings_not_set)
    val label = activeName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.endpoint_default_name)
    return if (count == 1) {
        listOfNotNull(label, activeModel?.takeIf { it.isNotBlank() }).joinToString(" · ")
    } else {
        stringResource(R.string.endpoint_summary_multi, label, count)
    }
}

@Composable
private fun themeLabel(m: ThemeMode) = stringResource(
    when (m) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    },
)

/**
 * A row. One that [opens] a page hands [onClick] its bounds in root coordinates, for the page to
 * grow out of; the others ignore them.
 */
@Composable
private fun Row(title: String, summary: String?, opens: NavKey? = null, onClick: ((from: Rect) -> Unit)?) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
        modifier = when {
            onClick == null -> Modifier
            opens != null -> Modifier.expandSource(opens, onClick)
            else -> Modifier.clickable { onClick(Rect.Zero) }
        },
    )
}

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked, onChange) },
        modifier = Modifier.clickable { onChange(!checked) },
    )
}
