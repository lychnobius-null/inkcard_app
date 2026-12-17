package app.inkcard

import app.inkcard.task.Stage
import app.inkcard.task.Step
import app.inkcard.task.TaskProgress
import app.inkcard.task.TaskSpec
import app.inkcard.ui.editor.CropGeometry
import app.inkcard.ui.editor.CropState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TaskModelTest {
    @Test
    fun segmentsSumTo100() {
        assertEquals(listOf(50, 10, 40), TaskProgress.segmentsOf(listOf(Stage.GENERATE, Stage.RENDER, Stage.UPLOAD)))
        assertEquals(listOf(83, 17), TaskProgress.segmentsOf(listOf(Stage.GENERATE, Stage.RENDER)))
        assertEquals(listOf(100), TaskProgress.segmentsOf(listOf(Stage.UPLOAD)))
    }

    @Test
    fun percentCombinesFinishedStagesAndFraction() {
        val spec = TaskSpec.GenerateImage("cat", null, upload = true)
        assertEquals(80, TaskProgress(1, spec, Step.SENDING, fraction = 0.5f, startedAt = 0).percent)
        assertEquals(50, TaskProgress(1, spec, Step.RENDERING, fraction = 0f, startedAt = 0).percent)
        assertNull(TaskProgress(1, spec, Step.GENERATING, startedAt = 0).percent)
        assertEquals(100, TaskProgress(1, TaskSpec.Upload(3), Step.SENDING, fraction = 2f, startedAt = 0).percent)
    }

    @Test
    fun specJsonRoundTrip() {
        val specs = listOf(
            TaskSpec.Upload(7),
            TaskSpec.Upload(7, cardId = 2),
            TaskSpec.GenerateImage("a \"quoted\" prompt", "b:flat", upload = false),
            TaskSpec.GenerateHtml("今日の予定", null, upload = true),
        )
        specs.forEach { assertEquals(it, TaskSpec.decode(TaskSpec.encode(it))) }
        assertNull(TaskSpec.decode(null))
        assertNull(TaskSpec.decode("{\"type\":\"unknown\"}"))
        assertNull(TaskSpec.decode("not json"))
    }

    @Test
    fun stagesSkipUploadWhenNotRequested() {
        assertEquals(listOf(Stage.GENERATE, Stage.RENDER), TaskSpec.GenerateHtml("x", null, upload = false).stages)
    }
}

class CropStateTest {
    private val square = CropGeometry(1000, 1000, 528, 792)
    private val eps = 1e-4f

    @Test
    fun defaultIsLargestCenteredCrop() {
        val s = CropState().spec(square)
        assertEquals(1f / 6, s.left, eps)
        assertEquals(5f / 6, s.right, eps)
        assertEquals(0f, s.top, eps)
        assertEquals(1f, s.bottom, eps)
    }

    @Test
    fun moveIsClampedToImage() {
        val s = CropState().moved(-1f, 0.3f, square).spec(square)
        assertEquals(0f, s.left, eps)
        assertEquals(2f / 3, s.right, eps)
        assertEquals(0f, s.top, eps)
        assertEquals(1f, s.bottom, eps)
    }

    @Test
    fun scaleResizesWindowDownToWholeImage() {
        val small = CropState().scaled(0.5f, square)
        val (w, h) = small.size(square)
        assertEquals(1f / 3, w, eps)
        assertEquals(0.5f, h, eps)
        // Growing past the image stops where the window just contains it, centered, with borders above and below.
        val all = CropState(cx = 0.2f).scaled(100f, square)
        assertEquals(square.minZoom(0), all.zoom, eps)
        val s = all.spec(square)
        assertEquals(0f, s.left, eps)
        assertEquals(1f, s.right, eps)
        assertEquals(-0.25f, s.top, eps)
        assertEquals(1.25f, s.bottom, eps)
        assertEquals(CropState.MAX_ZOOM, CropState().scaled(0.001f, square).zoom, eps)
    }

    @Test
    fun windowSetsSizeAndCenter() {
        val s = CropState().window(0.4f, 0.6f, 1f / 3, square)
        assertEquals(2f, s.zoom, eps)
        assertEquals(0.4f, s.cx, eps)
        assertEquals(0.6f, s.cy, eps)
    }

    @Test
    fun rotationKeepsWindowOnItsContent() {
        val start = CropState(zoom = 2f, cx = 0.3f, cy = 0.4f)
        val cw = start.rotated(clockwise = true, square)
        assertEquals(90, cw.rotation)
        assertEquals(0.6f, cw.cx, eps)
        assertEquals(0.3f, cw.cy, eps)
        assertEquals(2f, cw.zoom, eps)
        assertState(start, cw.rotated(clockwise = false, square))
        assertEquals(270, CropState().rotated(clockwise = false, square).rotation)
        // A mirrored image turns the other way in source coordinates.
        assertEquals(270, CropState(flip = true).rotated(clockwise = true, square).rotation)
    }

    @Test
    fun rotationReclampsForNewAspect() {
        val wide = CropGeometry(2000, 1000, 528, 792)
        val r = CropState(cx = 0.2f).rotated(clockwise = true, wide)
        val s = r.spec(wide)
        assertEquals(1f, s.right - s.left, eps)
        assertEquals(0.75f, s.bottom - s.top, eps)
        assertEquals(0f, s.top, eps)
    }

    @Test
    fun flipMirrorsWindow() {
        val start = CropState(zoom = 2f, cx = 0.3f, cy = 0.4f)
        val h = start.flipped(horizontal = true, square)
        assertState(CropState(0, true, 2f, 0.7f, 0.4f), h)
        val v = start.flipped(horizontal = false, square)
        assertState(CropState(180, true, 2f, 0.3f, 0.6f), v)
        assertState(start, h.flipped(horizontal = true, square))
        assertState(start, v.flipped(horizontal = false, square))
        assertEquals(CropState(180, true), v.reset())
    }

    @Test
    fun fromIsInverseOfSpec() {
        listOf(
            CropState(rotation = 0, zoom = 1.5f, cx = 0.4f, cy = 0.6f),
            CropState(rotation = 90, flip = true, zoom = 2f, cx = 0.3f, cy = 0.7f),
            CropState(rotation = 0, zoom = 0.8f),
        ).forEach { state ->
            val spec = state.spec(square)
            assertEquals(state.flip, spec.flipH)
            assertState(state, CropState.from(spec, square))
        }
    }

    private fun assertState(expected: CropState, actual: CropState) {
        assertEquals(expected.rotation, actual.rotation)
        assertEquals(expected.flip, actual.flip)
        assertEquals(expected.zoom, actual.zoom, eps)
        assertEquals(expected.cx, actual.cx, eps)
        assertEquals(expected.cy, actual.cy, eps)
    }
}
