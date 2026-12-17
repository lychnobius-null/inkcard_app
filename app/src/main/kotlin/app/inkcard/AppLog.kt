package app.inkcard

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * In-app runtime log collector scoped to the current process launch.
 * Records explicit app events in memory and can read this process's logcat buffer for diagnostics & export.
 */
object AppLog {
    private const val MAX_MEMORY_LINES = 2000
    private const val MAX_LOGCAT_LINES = 3000

    private val lock = Any()
    private val buffer = ArrayDeque<String>(256)
    private val _entries = MutableStateFlow<List<String>>(emptyList())
    val entries: StateFlow<List<String>> = _entries.asStateFlow()

    @Volatile
    private var appVersion: String = ""

    @Volatile
    private var startedAtMs: Long = System.currentTimeMillis()

    private val bearerRegex = Regex("(?i)(Bearer\\s+|x-api-key[:=]\\s*)[A-Za-z0-9._\\-]{8,}")

    fun init(context: Context) {
        startedAtMs = System.currentTimeMillis()
        appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        i(
            "App",
            "InkCard started (v$appVersion, Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}, pid=${Process.myPid()})",
        )
    }

    fun d(tag: String, message: String) = record('D', tag, message, null) { Log.d(tag, message) }
    fun i(tag: String, message: String) = record('I', tag, message, null) { Log.i(tag, message) }
    fun w(tag: String, message: String, error: Throwable? = null) = record('W', tag, message, error) { Log.w(tag, message, error) }
    fun e(tag: String, message: String, error: Throwable? = null) = record('E', tag, message, error) { Log.e(tag, message, error) }

    private fun record(level: Char, tag: String, message: String, error: Throwable?, logcat: () -> Int) {
        runCatching { logcat() }
        val time = formatTime(System.currentTimeMillis())
        val safeMsg = redact(message)
        val suffix = error?.let { " (${it.javaClass.simpleName}: ${redact(it.message.orEmpty())})" }.orEmpty()
        val line = "$time $level/$tag: $safeMsg$suffix"
        synchronized(lock) {
            if (buffer.size >= MAX_MEMORY_LINES) buffer.removeFirst()
            buffer.addLast(line)
            _entries.value = buffer.toList()
        }
    }

    /**
     * Reads logs from this process since launch. Combines Android's per-PID logcat (which includes BLE, HTTP,
     * and system diagnostics for this process only) with fallback to the in-memory [entries] buffer.
     */
    suspend fun readLaunchLogs(): List<String> = withContext(Dispatchers.IO) {
        val pid = Process.myPid()
        val logcatLines = runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=$pid")
                .redirectErrorStream(true)
                .start()
            val lines = proc.inputStream.bufferedReader().useLines { seq ->
                seq.filter { it.isNotBlank() && !it.startsWith("--------- beginning of ") }
                    .map(::redact)
                    .toList()
            }
            proc.waitFor()
            if (lines.size > MAX_LOGCAT_LINES) lines.takeLast(MAX_LOGCAT_LINES) else lines
        }.getOrDefault(emptyList())
        if (logcatLines.isNotEmpty()) logcatLines else synchronized(lock) { buffer.toList() }
    }

    suspend fun exportText(): String {
        val lines = readLaunchLogs()
        val header = buildString {
            appendLine("# InkCard Runtime Log")
            appendLine("# Version: $appVersion")
            appendLine("# Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("# Launch: ${formatDateTime(startedAtMs)} | Exported: ${formatDateTime(System.currentTimeMillis())}")
            appendLine("# PID: ${Process.myPid()} | Lines: ${lines.size}")
            appendLine()
        }
        return header + lines.joinToString("\n")
    }

    private fun redact(text: String): String = bearerRegex.replace(text) { m -> m.groupValues[1] + "***" }

    private fun formatTime(ms: Long): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(ms))

    private fun formatDateTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
}
