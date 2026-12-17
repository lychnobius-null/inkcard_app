package app.inkcard.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.SectionTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedSettingsScreen(
    onBack: () -> Unit,
    vm: AdvancedSettingsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportLogs(uri)
    }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(R.string.settings_advanced)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!state.loaded) return@Scaffold
        LazyColumn(
            modifier = Modifier
                .padding(top = padding.calculateTopPadding())
                .fillMaxSize()
                .imePadding(),
            contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            item(key = "ble_section") {
                SectionTitle(stringResource(R.string.advanced_ble_section))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.advanced_ble_disable_filter)) },
                    supportingContent = { Text(stringResource(R.string.advanced_ble_disable_filter_hint)) },
                    trailingContent = {
                        Switch(checked = state.bleDisableFilter, onCheckedChange = vm::setBleDisableFilter)
                    },
                    modifier = Modifier.clickable { vm.setBleDisableFilter(!state.bleDisableFilter) },
                )
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    OutlinedTextField(
                        value = state.blePatternInput,
                        onValueChange = vm::setBlePattern,
                        enabled = !state.bleDisableFilter,
                        label = { Text(stringResource(R.string.advanced_ble_filter_pattern)) },
                        isError = !state.bleDisableFilter && !state.blePatternValid,
                        supportingText = {
                            Text(
                                stringResource(
                                    if (!state.bleDisableFilter && !state.blePatternValid) R.string.advanced_ble_filter_invalid
                                    else R.string.advanced_ble_filter_hint,
                                ),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.blePatternInput.isNotEmpty() && !state.bleDisableFilter) {
                        TextButton(onClick = vm::resetBlePattern) {
                            Text(stringResource(R.string.advanced_ble_filter_reset))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = state.bleUuidInput,
                        onValueChange = vm::setBleUuid,
                        enabled = !state.bleDisableFilter,
                        label = { Text(stringResource(R.string.advanced_ble_filter_uuid)) },
                        isError = !state.bleDisableFilter && !state.bleUuidValid,
                        supportingText = {
                            Text(
                                stringResource(
                                    if (!state.bleDisableFilter && !state.bleUuidValid) R.string.advanced_ble_filter_uuid_invalid
                                    else R.string.advanced_ble_filter_uuid_hint,
                                ),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.bleUuidInput.isNotEmpty() && !state.bleDisableFilter) {
                        TextButton(onClick = vm::resetBleUuid) {
                            Text(stringResource(R.string.advanced_ble_filter_uuid_reset))
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }

            item(key = "logs_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.advanced_logs_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        val logHint = if (state.totalLogCount > state.displayedLogs.size) {
                            stringResource(R.string.advanced_logs_hint_limited, state.displayedLogs.size, state.totalLogCount)
                        } else {
                            stringResource(R.string.advanced_logs_hint, state.totalLogCount)
                        }
                        Text(
                            text = logHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = vm::refreshLogs, enabled = !state.loadingLogs) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.advanced_logs_refresh))
                    }
                    IconButton(onClick = vm::copyDisplayedLogs, enabled = state.displayedLogs.isNotEmpty()) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.advanced_logs_copy))
                    }
                    OutlinedButton(
                        onClick = { exportLauncher.launch(vm.defaultExportFilename()) },
                        enabled = !state.exporting && state.totalLogCount > 0,
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.advanced_logs_export))
                    }
                }
            }

            if (state.displayedLogs.isEmpty()) {
                item(key = "logs_empty") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.advanced_logs_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                item(key = "logs_top_spacer") {
                    Spacer(Modifier.height(4.dp))
                }
                itemsIndexed(state.displayedLogs) { index, line ->
                    val shape = when {
                        state.displayedLogs.size == 1 -> RoundedCornerShape(12.dp)
                        index == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                        index == state.displayedLogs.lastIndex -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                        else -> RoundedCornerShape(0.dp)
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = shape,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = if (index == 0) 10.dp else 2.dp,
                                    bottom = if (index == state.displayedLogs.lastIndex) 10.dp else 2.dp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}
