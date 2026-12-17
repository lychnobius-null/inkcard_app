package app.inkcard

import android.app.Application
import android.webkit.WebView
import app.inkcard.card.CardManager
import app.inkcard.data.TaskDao
import app.inkcard.di.AppScope
import app.inkcard.task.Notifier
import app.inkcard.task.TaskRunner
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class InkApp : Application() {
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var tasks: TaskDao
    @Inject lateinit var runner: TaskRunner
    @Inject lateinit var cards: CardManager
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        // Required by the offscreen renderer before any WebView exists (design §3.6).
        WebView.enableSlowWholeDocumentDraw()
        notifier.createChannels()
        scope.launch {
            val now = System.currentTimeMillis()
            tasks.markInterrupted(now)
            tasks.deleteFinishedBefore(now - 7L * 24 * 3600 * 1000)
            runner.prune()
            cards.syncAssociations()
        }
    }
}
