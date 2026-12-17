package app.inkcard.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.inkcard.AppLog
import app.inkcard.ble.CardConnection
import app.inkcard.ble.NordicTransport
import app.inkcard.data.CardRepository
import app.inkcard.data.HistoryFiles
import app.inkcard.data.HistoryRepository
import app.inkcard.data.InkDatabase
import app.inkcard.data.KeystoreCipher
import app.inkcard.data.SecretStore
import app.inkcard.data.SettingsRepository
import app.inkcard.data.TaskDao
import app.inkcard.data.TemplateDao
import app.inkcard.llm.LlmHttp
import app.inkcard.render.HtmlRenderer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/** Process-wide scope for work that outlives screens (task queue, BLE link watcher). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppScope

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SettingsStore

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SecretsStore

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton @AppScope
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun database(@ApplicationContext c: Context): InkDatabase = InkDatabase.create(c)

    @Provides
    fun taskDao(db: InkDatabase): TaskDao = db.tasks()

    @Provides
    fun templateDao(db: InkDatabase): TemplateDao = db.templates()

    @Provides @Singleton @SettingsStore
    fun settingsStore(@ApplicationContext c: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { c.preferencesDataStoreFile(SettingsRepository.FILE) }

    @Provides @Singleton @SecretsStore
    fun secretsStore(@ApplicationContext c: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { c.preferencesDataStoreFile(SecretStore.FILE) }

    @Provides @Singleton
    fun settings(@SettingsStore store: DataStore<Preferences>) = SettingsRepository(store)

    @Provides @Singleton
    fun secrets(@SecretsStore store: DataStore<Preferences>) = SecretStore(store, KeystoreCipher())

    @Provides @Singleton
    fun history(db: InkDatabase, @ApplicationContext c: Context) =
        HistoryRepository(db.history(), HistoryFiles(File(c.filesDir, "history")))

    @Provides @Singleton
    fun cards(db: InkDatabase) = CardRepository(db.cards())

    @Provides @Singleton
    fun http(): OkHttpClient = LlmHttp.client().newBuilder()
        .addInterceptor { chain ->
            val req = chain.request()
            val start = System.currentTimeMillis()
            try {
                val resp = chain.proceed(req)
                val elapsed = System.currentTimeMillis() - start
                AppLog.i("HTTP", "${req.method} ${req.url.host}${req.url.encodedPath} -> ${resp.code} (${elapsed}ms)")
                resp
            } catch (e: Exception) {
                val elapsed = System.currentTimeMillis() - start
                AppLog.w("HTTP", "${req.method} ${req.url.host}${req.url.encodedPath} failed after ${elapsed}ms", e)
                throw e
            }
        }
        .build()

    @Provides @Singleton
    fun renderer(@ApplicationContext c: Context) = HtmlRenderer(c)

    @Provides @Singleton
    fun connection(@ApplicationContext c: Context, @AppScope scope: CoroutineScope) =
        CardConnection(NordicTransport(c), scope)
}
