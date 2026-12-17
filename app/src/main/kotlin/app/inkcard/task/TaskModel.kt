package app.inkcard.task

import app.inkcard.data.TaskKind
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Input of a queued task. Stored as JSON in `task.payload` so it can be retried. */
@Serializable
sealed interface TaskSpec {
    val kind: TaskKind

    /** Stages shown as progress segments, in order. */
    val stages: List<Stage>

    @Serializable
    @SerialName("upload")
    data class Upload(val historyId: Long, val cardId: Long? = null) : TaskSpec {
        override val kind get() = TaskKind.UPLOAD
        override val stages get() = listOf(Stage.UPLOAD)
    }

    @Serializable
    @SerialName("image")
    data class GenerateImage(
        val input: String,
        val templateRef: String?,
        val upload: Boolean,
        val profileId: String? = null,
    ) : TaskSpec {
        override val kind get() = TaskKind.GENERATE_IMAGE
        override val stages get() = listOfNotNull(Stage.GENERATE, Stage.RENDER, Stage.UPLOAD.takeIf { upload })
    }

    @Serializable
    @SerialName("html")
    data class GenerateHtml(
        val input: String,
        val templateRef: String?,
        val upload: Boolean,
        val profileId: String? = null,
        val imagePath: String? = null,
    ) : TaskSpec {
        override val kind get() = TaskKind.GENERATE_HTML
        override val stages get() = listOfNotNull(Stage.GENERATE, Stage.RENDER, Stage.UPLOAD.takeIf { upload })
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }
        fun encode(spec: TaskSpec): String = JSON.encodeToString(serializer(), spec)
        fun decode(s: String?): TaskSpec? = s?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** Progress segments (design §4.3: generate → render → upload). */
enum class Stage { GENERATE, RENDER, UPLOAD }

enum class Step(val stage: Stage) {
    GENERATING(Stage.GENERATE),
    RENDERING(Stage.RENDER),
    CONNECTING(Stage.UPLOAD),
    SENDING(Stage.UPLOAD),
    REFRESHING(Stage.UPLOAD),
}

data class TaskProgress(
    val taskId: Long,
    val spec: TaskSpec,
    val step: Step,
    /** Progress within [step], or null when unknown (LLM generation, BLE connecting/refreshing). */
    val fraction: Float? = null,
    /** Characters received from a streaming chat reply. */
    val chars: Int = 0,
    /** BLE packets sent and total packet count during [Step.SENDING]. */
    val sent: Int = 0,
    val total: Int = 0,
    val startedAt: Long,
) {
    /** Segment lengths summing to 100, aligned with [TaskSpec.stages]. */
    val segments: List<Int> get() = segmentsOf(spec.stages)

    /** Overall progress 0..100, or null while the current stage has no measurable progress. */
    val percent: Int?
        get() {
            val stages = spec.stages
            val i = stages.indexOf(step.stage).coerceAtLeast(0)
            val f = fraction ?: return null
            val seg = segments
            return (seg.take(i).sum() + seg[i] * f.coerceIn(0f, 1f)).toInt().coerceIn(0, 100)
        }

    companion object {
        private fun share(stage: Stage) = when (stage) {
            Stage.GENERATE -> 50
            Stage.RENDER -> 10
            Stage.UPLOAD -> 40
        }

        fun segmentsOf(stages: List<Stage>): List<Int> {
            val raw = stages.map(::share)
            val total = raw.sum()
            val scaled = raw.map { it * 100 / total }.toMutableList()
            scaled[scaled.lastIndex] += 100 - scaled.sum()
            return scaled
        }
    }
}

/** What a finished task produced. */
data class TaskResult(val historyId: Long, val uploaded: Boolean, val overflowPx: Int = 0)
