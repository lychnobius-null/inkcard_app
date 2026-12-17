package app.inkcard.task

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import app.inkcard.MainActivity
import app.inkcard.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Notification channels and builders (design §4.3). */
@Singleton
class Notifier @Inject constructor(@ApplicationContext private val context: Context) {
    private val nm = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_PROGRESS, context.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CH_RESULT, context.getString(R.string.channel_result), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    private fun title(spec: TaskSpec) = context.getString(
        when (spec) {
            is TaskSpec.Upload -> R.string.task_upload
            is TaskSpec.GenerateImage -> R.string.task_image
            is TaskSpec.GenerateHtml -> R.string.task_html
        },
    )

    fun stepText(p: TaskProgress): String = when (p.step) {
        Step.GENERATING ->
            if (p.chars > 0) context.getString(R.string.step_generating_chars, p.chars) else context.getString(R.string.step_generating)
        Step.RENDERING -> context.getString(R.string.step_rendering)
        Step.CONNECTING -> context.getString(R.string.step_connecting)
        Step.SENDING -> {
            val base = context.getString(R.string.step_sending, ((p.fraction ?: 0f) * 100).toInt())
            if (p.total > 0) "$base (${p.sent}/${p.total})" else base
        }
        Step.REFRESHING -> context.getString(R.string.step_refreshing)
    }

    /** The foreground notification. [p] null means the service is starting or a queued task is about to run. */
    fun progress(p: TaskProgress?, pending: Int): Notification {
        val b = Notification.Builder(context, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(null))
        if (p == null) {
            return b.setContentTitle(context.getString(R.string.task_preparing)).setProgress(0, 0, true).build()
        }
        val text = stepText(p) + if (pending > 0) " · " + context.resources.getQuantityString(R.plurals.task_queued, pending, pending) else ""
        b.setContentTitle(title(p.spec))
            .setContentText(text)
            .setWhen(p.startedAt)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.action_cancel), cancelIntent(p.taskId)).build())
        val percent = p.percent
        if (Build.VERSION.SDK_INT >= 36) {
            val style = Notification.ProgressStyle().setStyledByProgress(true)
            p.spec.stages.zip(p.segments).forEach { (stage, len) ->
                style.addProgressSegment(Notification.ProgressStyle.Segment(len).setColor(colorOf(stage)))
            }
            if (percent == null) style.setProgressIndeterminate(true) else style.setProgress(percent)
            b.setStyle(style)
            // Live Update promotion arrived in Android 16 QPR2 (36.1).
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
                b.setRequestPromotedOngoing(true)
                b.setShortCriticalText(percent?.let { "$it%" } ?: context.getString(R.string.step_short_generating))
            }
        } else {
            b.setProgress(100, percent ?: 0, percent == null)
        }
        return b.build()
    }

    fun succeeded(taskId: Long, spec: TaskSpec, r: TaskResult) {
        val text = when {
            r.uploaded -> context.getString(R.string.result_uploaded)
            else -> context.getString(R.string.result_generated)
        } + if (r.overflowPx > 0) "\n" + context.getString(R.string.result_overflow, r.overflowPx) else ""
        val b = result(spec, text, r.historyId)
        if (!r.uploaded) b.addAction(action(R.string.action_upload, uploadIntent(r.historyId)))
        post(taskId, r.historyId, b)
    }

    fun failed(taskId: Long, spec: TaskSpec, message: String) {
        val historyId = (spec as? TaskSpec.Upload)?.historyId
        val b = result(spec, message, historyId).setContentTitle(context.getString(R.string.result_failed, title(spec)))
        if (historyId != null) b.addAction(action(R.string.action_reupload, uploadIntent(historyId)))
        post(taskId, historyId, b)
    }

    fun cancelResult(historyId: Long) = nm.cancel(TAG_RESULT, historyId.toInt())

    private fun result(spec: TaskSpec, text: String, historyId: Long?) = Notification.Builder(context, CH_RESULT)
        .setSmallIcon(R.drawable.ic_stat_card)
        .setContentTitle(title(spec))
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setAutoCancel(true)
        .setContentIntent(openApp(historyId))
        .apply { if (historyId != null) addAction(action(R.string.action_view, openApp(historyId))) }

    /** Keyed by history id so "upload" from a result replaces it; failures without a history item by task id. */
    private fun post(taskId: Long, historyId: Long?, b: Notification.Builder) {
        if (!nm.areNotificationsEnabled()) return
        if (historyId != null) nm.notify(TAG_RESULT, historyId.toInt(), b.build())
        else nm.notify(TAG_TASK, taskId.toInt(), b.build())
    }

    private fun action(label: Int, intent: PendingIntent) =
        Notification.Action.Builder(null, context.getString(label), intent).build()

    private fun openApp(historyId: Long?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { historyId?.let { putExtra(MainActivity.EXTRA_HISTORY_ID, it) } }
        return PendingIntent.getActivity(
            context, historyId?.toInt() ?: 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun cancelIntent(taskId: Long): PendingIntent = PendingIntent.getService(
        context, taskId.toInt(),
        Intent(context, TaskService::class.java).setAction(TaskService.ACTION_CANCEL).putExtra(TaskService.EXTRA_TASK_ID, taskId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun uploadIntent(historyId: Long): PendingIntent = PendingIntent.getForegroundService(
        context, historyId.toInt(),
        Intent(context, TaskService::class.java).setAction(TaskService.ACTION_UPLOAD).putExtra(TaskService.EXTRA_HISTORY_ID, historyId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun colorOf(stage: Stage) = when (stage) {
        Stage.GENERATE -> Color.rgb(0x67, 0x50, 0xA4)
        Stage.RENDER -> Color.rgb(0x7D, 0x52, 0x60)
        Stage.UPLOAD -> Color.rgb(0x00, 0x6A, 0x6A)
    }

    companion object {
        const val CH_PROGRESS = "task_progress"
        const val CH_RESULT = "task_result"
        const val ID_PROGRESS = 1
        private const val TAG_RESULT = "result"
        private const val TAG_TASK = "task"
    }
}
