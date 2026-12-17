package app.inkcard

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.inkcard.data.AppSettings
import app.inkcard.data.SettingsRepository
import app.inkcard.ui.AppNav
import app.inkcard.ui.HistoryDetailKey
import app.inkcard.ui.theme.InkTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository

    private var deepLink by mutableStateOf<NavKey?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) deepLink = linkOf(intent)
        setContent {
            val s by settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AppTheme(s) {
                RequestNotificationsOnce()
                AppNav(deepLink, onDeepLinkHandled = { deepLink = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        linkOf(intent)?.let { deepLink = it }
    }

    private fun linkOf(intent: Intent?): NavKey? =
        intent?.getLongExtra(EXTRA_HISTORY_ID, -1L)?.takeIf { it > 0 }?.let { HistoryDetailKey(it) }

    companion object {
        const val EXTRA_HISTORY_ID = "history_id"
    }
}

/** Applies the user's theme settings; falls back to defaults until they load. */
@Composable
fun AppTheme(s: AppSettings?, content: @Composable () -> Unit) {
    val d = s ?: AppSettings()
    InkTheme(d.theme, d.dynamicColor, animate = s != null, content = content)
}

/** Task progress and results are shown as notifications, so ask once on first launch. */
@Composable
private fun RequestNotificationsOnce() {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (!asked && !Permissions.granted(context, Permissions.NOTIFICATIONS)) {
            asked = true
            launcher.launch(Permissions.NOTIFICATIONS)
        }
    }
}
