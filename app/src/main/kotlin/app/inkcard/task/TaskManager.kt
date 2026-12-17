package app.inkcard.task

import android.content.Context
import android.content.Intent
import app.inkcard.AppLog
import app.inkcard.data.TaskDao
import app.inkcard.data.TaskEntity
import app.inkcard.data.TaskStatus
import app.inkcard.describe
import app.inkcard.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Serial task queue (design §4.1). Work runs in the application scope; [TaskService] keeps the process in the
 * foreground and mirrors [active] in the progress notification while anything is queued or running.
 */
@Singleton
class TaskManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: TaskDao,
    private val runner: TaskRunner,
    private val notifier: Notifier,
    @AppScope private val scope: CoroutineScope,
) {
    private val queue = Channel<Pair<Long, TaskSpec>>(Channel.UNLIMITED)
    private val cancelled = ConcurrentHashMap.newKeySet<Long>()

    private val _active = MutableStateFlow<TaskProgress?>(null)
    val active: StateFlow<TaskProgress?> = _active.asStateFlow()

    /** Tasks accepted but not started yet. Counted before the database insert so the service never sees a gap. */
    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending.asStateFlow()

    @Volatile private var job: Job? = null

    init {
        scope.launch {
            for ((id, spec) in queue) {
                if (cancelled.remove(id)) {
                    _pending.update { it - 1 }
                    dao.setStatus(id, TaskStatus.CANCELLED, null, now())
                } else {
                    execute(id, spec)
                }
            }
        }
    }

    /** Queues [spec] and starts [TaskService]. The returned id can be observed with [observe]. */
    fun enqueue(spec: TaskSpec): Deferred<Long> {
        _pending.update { it + 1 }
        startService()
        return scope.async {
            val t = now()
            val upload = spec as? TaskSpec.Upload
            val id = dao.insert(
                TaskEntity(
                    kind = spec.kind,
                    status = TaskStatus.QUEUED,
                    createdAt = t,
                    updatedAt = t,
                    cardId = upload?.cardId,
                    historyId = upload?.historyId,
                    payload = TaskSpec.encode(spec),
                ),
            )
            queue.send(id to spec)
            id
        }
    }

    fun observe(id: Long): Flow<TaskEntity?> = dao.observe(id)

    fun cancel(id: Long) {
        if (_active.value?.taskId == id) job?.cancel() else cancelled += id
    }

    /** Cancels the running task; queued ones still run. Used when the system times out the foreground service. */
    fun cancelActive() {
        job?.cancel()
    }

    private fun startService() {
        try {
            context.startForegroundService(Intent(context, TaskService::class.java))
        } catch (e: IllegalStateException) {
            // Not allowed from the background; an already running service still picks up the task.
            AppLog.w(TAG, "cannot start TaskService: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun execute(id: Long, spec: TaskSpec) {
        val started = now()
        AppLog.i(TAG, "task $id (${spec.kind}) started")
        _active.value = TaskProgress(id, spec, step = Step.CONNECTING.takeIf { spec is TaskSpec.Upload } ?: Step.GENERATING, startedAt = started)
        _pending.update { it - 1 }
        dao.setStatus(id, TaskStatus.RUNNING, null, started)

        val sink = object : ProgressSink {
            override fun step(step: Step, fraction: Float?) = _active.update {
                it?.copy(step = step, fraction = fraction, sent = if (step == Step.SENDING) it.sent else 0, total = if (step == Step.SENDING) it.total else 0)
            }

            override fun chars(count: Int) = _active.update { it?.copy(chars = count) }

            override fun packets(sent: Int, total: Int) = _active.update {
                it?.copy(
                    step = Step.SENDING,
                    fraction = if (total > 0) sent.toFloat() / total else null,
                    sent = sent,
                    total = total,
                )
            }
        }
        val work = scope.async { runner.run(spec, sink) }
        job = work
        val outcome = runCatching { work.await() }
        job = null
        _active.value = null

        withContext(NonCancellable) {
            outcome.fold(
                onSuccess = { r ->
                    AppLog.i(TAG, "task $id (${spec.kind}) succeeded -> history=${r.historyId}, uploaded=${r.uploaded}")
                    dao.setHistory(id, r.historyId, now())
                    dao.setStatus(id, TaskStatus.SUCCEEDED, null, now())
                    notifier.succeeded(id, spec, r)
                    if (spec !is TaskSpec.Upload) runCatching { runner.prune() }
                },
                onFailure = { e ->
                    if (e is CancellationException) {
                        AppLog.i(TAG, "task $id (${spec.kind}) cancelled")
                        dao.setStatus(id, TaskStatus.CANCELLED, null, now())
                    } else {
                        AppLog.w(TAG, "task $id (${spec.kind}) failed", e)
                        val message = context.describe(e)
                        dao.setStatus(id, TaskStatus.FAILED, message, now())
                        notifier.failed(id, spec, message)
                    }
                },
            )
        }
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val TAG = "InkCardTask"
    }
}
