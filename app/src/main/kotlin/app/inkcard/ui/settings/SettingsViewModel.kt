package app.inkcard.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.data.AppSettings
import app.inkcard.data.HistoryRepository
import app.inkcard.data.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    private val history: HistoryRepository,
) : ViewModel() {

    /** Null until loaded, so switches do not flicker from their defaults. */
    val settings: StateFlow<AppSettings?> = repo.settings.map<AppSettings, AppSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repo.update(transform) }
    }

    /** Changing a limit applies it right away rather than at the next generation. */
    fun setLimits(maxItems: Int, maxMb: Int) {
        viewModelScope.launch {
            repo.update { it.copy(historyMaxItems = maxItems, historyMaxMb = maxMb) }
            history.prune(maxItems, maxMb * 1024L * 1024)
        }
    }

    fun clearHistory() {
        viewModelScope.launch { history.clear() }
    }
}
