package app.inkcard.task

import android.content.Context
import android.util.Base64
import app.inkcard.AppLog
import app.inkcard.NoCardException
import app.inkcard.NoHtmlException
import app.inkcard.NotConfiguredException
import app.inkcard.Permissions
import app.inkcard.R
import app.inkcard.TruncatedException
import app.inkcard.card.CardManager
import app.inkcard.data.EditParams
import app.inkcard.data.HistoryEntity
import app.inkcard.data.HistoryRepository
import app.inkcard.data.HistorySource
import app.inkcard.data.SecretStore
import app.inkcard.data.SettingsRepository
import app.inkcard.data.TemplateKind
import app.inkcard.llm.ChatClient
import app.inkcard.llm.ChatClients
import app.inkcard.llm.ChatImage
import app.inkcard.llm.ChatRequest
import app.inkcard.llm.HtmlExtractor
import app.inkcard.llm.ImageGenClient
import app.inkcard.llm.PromptTemplate
import app.inkcard.llm.complete
import java.io.File
import app.inkcard.protocol.Adjustments
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.SixColorPalette
import app.inkcard.render.CropSpec
import app.inkcard.render.HtmlRenderer
import app.inkcard.render.HtmlShell
import app.inkcard.render.ImagePipeline
import app.inkcard.render.RenderResult
import app.inkcard.template.TemplateRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

interface ProgressSink {
    fun step(step: Step, fraction: Float? = null)
    fun chars(count: Int)
    fun packets(sent: Int, total: Int) = step(Step.SENDING, if (total > 0) sent.toFloat() / total else null)
}

/** Executes one task (design §3.4, §3.5, §4.2). Runs inside [TaskManager]'s serial queue. */
@Singleton
class TaskRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val http: OkHttpClient,
    private val history: HistoryRepository,
    private val cards: CardManager,
    private val renderer: HtmlRenderer,
    private val templates: TemplateRepository,
) {
    suspend fun run(spec: TaskSpec, sink: ProgressSink): TaskResult = when (spec) {
        is TaskSpec.Upload -> {
            upload(spec.historyId, spec.cardId, sink)
            TaskResult(spec.historyId, uploaded = true)
        }
        is TaskSpec.GenerateImage -> finish(generateImage(spec, sink), 0, spec.upload, sink)
        is TaskSpec.GenerateHtml -> generateHtml(spec, sink).let { (id, overflow) -> finish(id, overflow, spec.upload, sink) }
    }

    private suspend fun finish(id: Long, overflowPx: Int, upload: Boolean, sink: ProgressSink): TaskResult {
        if (upload) upload(id, null, sink)
        return TaskResult(id, uploaded = upload, overflowPx = overflowPx)
    }

    private suspend fun upload(historyId: Long, cardId: Long?, sink: ProgressSink) {
        sink.step(Step.CONNECTING, null)
        val item = history.get(historyId) ?: error("history $historyId not found")
        val card = (cardId?.let { cards.get(it) } ?: cards.current.first()) ?: throw NoCardException()
        Permissions.requireBluetooth(context)
        val rotate180 = settings.current().rotateOnUpload
        history.markUploading(historyId)
        try {
            val data = withContext(Dispatchers.Default) {
                ImagePipeline.fromProcessedPng(history.processedFile(historyId).readBytes()).encode(rotate180 = rotate180)
            }
            AppLog.i("Task", "Uploading history=$historyId (rotate180=$rotate180, ${data.size}B)")
            cards.upload(card, item.cardW, item.cardH, data) { sent, total ->
                if (sent < total) sink.packets(sent, total)
                else sink.step(Step.REFRESHING, null)
            }
            history.markUploaded(historyId, card.id)
        } catch (e: Throwable) {
            withContext(NonCancellable) { history.markFailed(historyId) }
            throw e
        }
    }

    private suspend fun vars(input: String, w: Int, h: Int) =
        PromptTemplate.standardVars(input, w, h, SixColorPalette.hexList(), context.uiLanguageTag())

    private suspend fun generateImage(spec: TaskSpec.GenerateImage, sink: ProgressSink): Long {
        sink.step(Step.GENERATING)
        val s = settings.current()
        val profile = s.imageProfile(spec.profileId)
        val img = profile?.settings
        if (profile == null || img == null || !img.isConfigured) throw NotConfiguredException(chat = false)
        Permissions.requireLocalNetwork(context, img.url)
        AppLog.i("Task", "Generating image with profile='${profile.name.ifBlank { profile.id }}', model='${img.model}'")
        val target = cards.target()
        val tpl = templates.byRef(TemplateKind.IMAGE, spec.templateRef)
        val prompt = PromptTemplate.render(tpl.body, vars(spec.input, target.width, target.height))
        val key = secrets.get(SecretStore.profileKey(chat = false, profileId = profile.id))
        val config = img.toConfig(key, target.width, target.height)
        val bytes = ImageGenClient(http, config).generate(prompt)

        sink.step(Step.RENDERING, 0f)
        return withContext(Dispatchers.Default) {
            val src = ImagePipeline.decode(bytes)
            val crop = CropSpec.center(src.width, src.height, target.width, target.height)
            val scaled = ImagePipeline.cropAndScale(src, crop, target.width, target.height)
            val baseParams = EditParams(
                cropLeft = crop.left, cropTop = crop.top, cropRight = crop.right, cropBottom = crop.bottom,
                dither = s.defaultDither,
                palette = s.defaultPalette,
                colorMatch = s.defaultColorMatch,
            )
            val params = if (s.autoOptimize) {
                baseParams.withRecommendation(ImagePipeline.recommend(scaled))
            } else {
                baseParams
            }
            val processed = ImagePipeline.process(scaled, params.adjustments, params.dither, params.quantizeOptions)
            val thumb = ImagePipeline.webp(scaled, quality = app.inkcard.history.HistoryThumbnails.THUMB_QUALITY)
            history.create(
                HistoryEntity(
                    source = HistorySource.T2I,
                    createdAt = 0,
                    cardW = target.width,
                    cardH = target.height,
                    colorTypeCode = target.colorTypeCode,
                    prompt = spec.input,
                    editParams = params.toJson(),
                ),
                processedPng = ImagePipeline.png(processed.preview),
                originalWebp = ImagePipeline.webp(src),
                thumbnailWebp = thumb,
            )
        }
    }

    /** Returns the history id and the overflow left after the single automatic retry. */
    private suspend fun generateHtml(spec: TaskSpec.GenerateHtml, sink: ProgressSink): Pair<Long, Int> {
        sink.step(Step.GENERATING)
        val s = settings.current()
        val profile = s.chatProfile(spec.profileId)
        val chat = profile?.settings
        if (profile == null || chat == null || !chat.isConfigured) throw NotConfiguredException(chat = true)
        Permissions.requireLocalNetwork(context, chat.url)
        val image = if (chat.supportsImageInput && !spec.imagePath.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                val f = File(spec.imagePath)
                if (f.exists()) ChatImage("image/jpeg", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)) else null
            }
        } else {
            null
        }
        AppLog.i(
            "Task",
            "Generating HTML with profile='${profile.name.ifBlank { profile.id }}', model='${chat.model}', thinking=${chat.enableThinking}, hasImage=${image != null}",
        )
        val target = cards.target()
        val key = secrets.get(SecretStore.profileKey(chat = true, profileId = profile.id))
        val client = ChatClients.create(http, chat.toConfig(key))
        val tpl = templates.byRef(TemplateKind.HTML, spec.templateRef)
        val prompt = PromptTemplate.render(tpl.body, vars(spec.input, target.width, target.height))

        var html = ask(client, prompt, image, sink)
        sink.step(Step.RENDERING, 0f)
        var result = render(html, target.width, target.height)
        if (result.overflowPx > 0) {
            sink.step(Step.GENERATING)
            val retry = prompt + "\n\n" + context.getString(R.string.overflow_retry, result.overflowPx, target.height)
            html = ask(client, retry, image, sink)
            sink.step(Step.RENDERING, 0f)
            result = render(html, target.width, target.height)
        }
        val id = withContext(Dispatchers.Default) {
            val processed = ImagePipeline.process(result.bitmap, Adjustments(), DitherMode.NONE)
            val thumb = ImagePipeline.webp(result.bitmap, quality = app.inkcard.history.HistoryThumbnails.THUMB_QUALITY)
            history.create(
                HistoryEntity(
                    source = HistorySource.HTML,
                    createdAt = 0,
                    cardW = target.width,
                    cardH = target.height,
                    colorTypeCode = target.colorTypeCode,
                    prompt = spec.input.ifBlank { null },
                ),
                processedPng = ImagePipeline.png(processed.preview),
                html = html,
                thumbnailWebp = thumb,
            )
        }
        return id to result.overflowPx
    }

    private suspend fun ask(client: ChatClient, prompt: String, image: ChatImage?, sink: ProgressSink): String {
        var count = 0
        val reply = client.complete(ChatRequest(system = null, user = prompt, image = image)) { delta ->
            count += delta.length
            sink.chars(count)
        }
        if (reply.truncated) throw TruncatedException()
        return HtmlExtractor.extract(reply.text) ?: throw NoHtmlException()
    }

    suspend fun render(html: String, width: Int, height: Int): RenderResult =
        renderer.render(HtmlShell.wrap(html, width, height, context.uiLanguageTag()), width, height)

    /** Applies the history storage limit (design §3.9). */
    suspend fun prune() {
        val s = settings.current()
        history.prune(s.historyMaxItems, s.historyMaxMb * 1024L * 1024)
    }
}

/** BCP-47 tag of the UI language as used by templates and the HTML shell: en, ja, zh-Hans or zh-Hant. */
fun Context.uiLanguageTag(): String {
    val locale = resources.configuration.locales[0]
    return when {
        locale.language != "zh" -> locale.language.ifEmpty { "en" }
        locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO")) -> "zh-Hant"
        else -> "zh-Hans"
    }
}
