package app.inkcard.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.AppLog
import app.inkcard.R
import app.inkcard.ble.CompanionPairing
import app.inkcard.data.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AdvancedSettingsState(
    val loaded: Boolean = false,
    val bleDisableFilter: Boolean = false,
    val blePatternInput: String = "",
    val blePatternValid: Boolean = true,
    val bleUuidInput: String = "",
    val bleUuidValid: Boolean = true,
    /** Only the latest [AdvancedSettingsViewModel.DISPLAY_LIMIT] lines are kept in UI state for smoothness. */
    val displayedLogs: List<String> = emptyList(),
    val totalLogCount: Int = 0,
    val loadingLogs: Boolean = false,
    val exporting: Boolean = false,
)

@HiltViewModel
class AdvancedSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AdvancedSettingsState())
    val state: StateFlow<AdvancedSettingsState> = _state.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            val s = settings.current()
            _state.update {
                it.copy(
                    loaded = true,
                    bleDisableFilter = s.bleDisableFilter,
                    blePatternInput = s.bleFilterPattern,
                    blePatternValid = CompanionPairing.isValidPattern(s.bleFilterPattern),
                    bleUuidInput = s.bleFilterUuid,
                    bleUuidValid = CompanionPairing.isValidUuid(s.bleFilterUuid),
                )
            }
            refreshLogs()
        }
    }

    fun setBleDisableFilter(disabled: Boolean) {
        _state.update { it.copy(bleDisableFilter = disabled) }
        viewModelScope.launch {
            settings.update { it.copy(bleDisableFilter = disabled) }
            AppLog.i("Settings", "BLE filter disabled=$disabled")
            refreshLogs()
        }
    }

    fun setBlePattern(input: String) {
        val valid = CompanionPairing.isValidPattern(input)
        _state.update { it.copy(blePatternInput = input, blePatternValid = valid) }
        if (valid) {
            viewModelScope.launch {
                settings.update { it.copy(bleFilterPattern = input.trim()) }
            }
        }
    }

    fun resetBlePattern() {
        _state.update { it.copy(blePatternInput = "", blePatternValid = true) }
        viewModelScope.launch {
            settings.update { it.copy(bleFilterPattern = "") }
            AppLog.i("Settings", "BLE filter regex reset to default")
            refreshLogs()
        }
    }

    fun setBleUuid(input: String) {
        val valid = CompanionPairing.isValidUuid(input)
        _state.update { it.copy(bleUuidInput = input, bleUuidValid = valid) }
        if (valid) {
            viewModelScope.launch {
                settings.update { it.copy(bleFilterUuid = input.trim()) }
            }
        }
    }

    fun resetBleUuid() {
        _state.update { it.copy(bleUuidInput = "", bleUuidValid = true) }
        viewModelScope.launch {
            settings.update { it.copy(bleFilterUuid = "") }
            AppLog.i("Settings", "BLE filter UUID reset to default")
            refreshLogs()
        }
    }

    fun refreshLogs() {
        viewModelScope.launch {
            _state.update { it.copy(loadingLogs = true) }
            val lines = AppLog.readLaunchLogs()
            _state.update {
                it.copy(
                    displayedLogs = if (lines.size > DISPLAY_LIMIT) lines.takeLast(DISPLAY_LIMIT) else lines,
                    totalLogCount = lines.size,
                    loadingLogs = false,
                )
            }
        }
    }

    fun copyDisplayedLogs() {
        val text = _state.value.displayedLogs.joinToString("\n")
        if (text.isEmpty()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("InkCard Logs", text))
        viewModelScope.launch {
            _messages.send(context.getString(R.string.advanced_logs_copied))
        }
    }

    fun defaultExportFilename(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "inkcard-log-$stamp.txt"
    }

    fun exportLogs(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(exporting = true) }
            val ok = runCatching {
                val text = AppLog.exportText()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Cannot open output stream")
                }
            }.isSuccess
            _state.update { it.copy(exporting = false) }
            _messages.send(
                context.getString(if (ok) R.string.advanced_logs_exported else R.string.advanced_logs_export_failed),
            )
        }
    }

    companion object {
        const val DISPLAY_LIMIT = 100
    }
}
