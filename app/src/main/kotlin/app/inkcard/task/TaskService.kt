package app.inkcard.task

import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.inkcard.Permissions
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps queued work alive (design §4.1). `dataSync` while talking to an LLM,
 * `connectedDevice` while uploading over BLE. Stops itself when the queue is empty.
 */
@AndroidEntryPoint
class TaskService : LifecycleService() {
    @Inject lateinit var manager: TaskManager
    @Inject lateinit var notifier: Notifier

    private var lastStartId = 0
    private var observer: Job? = null
    private var foregroundType = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        // Must be called promptly after every startForegroundService().
        foregroundType = 0
        show(manager.active.value, manager.pending.value)
        when (intent?.action) {
            ACTION_CANCEL -> manager.cancel(intent.getLongExtra(EXTRA_TASK_ID, -1))
            ACTION_UPLOAD -> {
                val id = intent.getLongExtra(EXTRA_HISTORY_ID, -1)
                if (id > 0) {
                    notifier.cancelResult(id)
                    manager.enqueue(TaskSpec.Upload(id))
                }
            }
        }
        if (observer == null) observer = lifecycleScope.launch { observe() }
        return START_NOT_STICKY
    }

    private suspend fun observe() {
        combine(manager.active, manager.pending, ::Pair).conflate().collect { (active, pending) ->
            if (active == null && pending == 0) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                foregroundType = 0
                // False when a newer start arrived meanwhile; that start already called startForeground again.
                stopSelfResult(lastStartId)
            } else {
                show(active, pending)
                delay(UPDATE_INTERVAL_MS)
            }
        }
    }

    private fun show(active: TaskProgress?, pending: Int) {
        val n = notifier.progress(active, pending)
        val type = typeFor(active)
        if (type != foregroundType) {
            startForeground(Notifier.ID_PROGRESS, n, type)
            foregroundType = type
        } else {
            getSystemService(NotificationManager::class.java).notify(Notifier.ID_PROGRESS, n)
        }
    }

    private fun typeFor(p: TaskProgress?): Int =
        if (p?.step?.stage == Stage.UPLOAD && Permissions.granted(this, Permissions.BLUETOOTH)) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }

    /** The daily dataSync limit was reached (Android 15+): give up the current task and stop. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        manager.cancelActive()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        const val ACTION_CANCEL = "app.inkcard.action.CANCEL"
        const val ACTION_UPLOAD = "app.inkcard.action.UPLOAD"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_HISTORY_ID = "history_id"
        private const val UPDATE_INTERVAL_MS = 500L
    }
}
