package app.inkcard.share

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.inkcard.AppTheme
import app.inkcard.R
import app.inkcard.data.SettingsRepository
import app.inkcard.ui.EditorKey
import app.inkcard.ui.editor.EditorScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

/**
 * Receives an image shared from another app and opens the editor in its own task,
 * so back returns to the sharing app (design §3.3).
 */
@AndroidEntryPoint
class ShareActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository

    private var local by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        val restored = savedInstanceState?.getString(STATE_FILE)?.let(::File)?.takeIf { it.exists() }
        if (restored != null) local = Uri.fromFile(restored) else importShared(intent)

        setContent {
            val s by settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AppTheme(s) {
                val uri = local
                if (uri == null) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                } else {
                    EditorScreen(
                        EditorKey(uri = uri.toString(), shared = true),
                        onBack = ::finish,
                        onSaved = {
                            Toast.makeText(this, R.string.share_saved, Toast.LENGTH_SHORT).show()
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        local?.path?.let { outState.putString(STATE_FILE, it) }
    }

    private fun importShared(intent: Intent) {
        val source = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        // Only content URIs: a file:// URI from another app could point at our own private files.
        if (intent.action != Intent.ACTION_SEND || source?.scheme != ContentResolver.SCHEME_CONTENT) {
            fail()
            return
        }
        lifecycleScope.launch {
            val file = try {
                withContext(Dispatchers.IO) { copyToCache(source) }
            } catch (e: IOException) {
                null
            } catch (e: SecurityException) {
                null
            }
            if (file == null) fail() else local = Uri.fromFile(file)
        }
    }

    /** Copies the shared stream so the editor no longer depends on the sender's temporary grant. */
    private fun copyToCache(source: Uri): File? {
        val dir = File(cacheDir, "incoming").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - STALE_MS
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val out = File(dir, "share-${System.currentTimeMillis()}")
        val input = contentResolver.openInputStream(source) ?: return null
        var total = 0L
        input.use { ins ->
            out.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) {
                        os.close()
                        out.delete()
                        return null
                    }
                    os.write(buf, 0, n)
                }
            }
        }
        return out
    }

    private fun fail() {
        Toast.makeText(this, R.string.err_share, Toast.LENGTH_LONG).show()
        finish()
    }

    private companion object {
        const val STATE_FILE = "file"
        const val MAX_BYTES = 64L * 1024 * 1024
        const val STALE_MS = 24L * 60 * 60 * 1000
    }
}
