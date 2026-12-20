import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CropRatioTest {
    private val photo = Rect(100f, 50f, 900f, 650f)

    private fun assertClose(expected: Float, actual: Float) = assertEquals(expected, actual, 0.01f)

    @Test
    fun dragKeepsRatioAndStaysInsideThePhotoInEveryDirection() {
        val start = Offset(500f, 350f)
        for (ratio in listOf(4f / 3f, 16f / 9f, 2f / 3f)) {
            for (end in listOf(Offset(700f, 360f), Offset(490f, 100f), Offset(0f, 0f), Offset(2000f, 2000f), Offset(510f, 2000f))) {
                val (from, to) = constrainDragToRatio(start, end, ratio, photo)
                assertEquals(start, from)
                assertClose(ratio, abs(to.x - from.x) / abs(to.y - from.y))
                assertTrue(to.x in photo.left - 0.01f..photo.right + 0.01f && to.y in photo.top - 0.01f..photo.bottom + 0.01f)
                assertEquals(end.x < start.x, to.x < from.x)
                assertEquals(end.y < start.y, to.y < from.y)
            }
        }
    }

    @Test
    fun dragStartedOutsideThePhotoStartsAtItsEdge() {
        val (from, to) = constrainDragToRatio(Offset(0f, 0f), Offset(500f, 100f), 4f / 3f, photo)
        assertEquals(photo.topLeft, from)
        assertClose(500f, to.x)
        assertClose(350f, to.y)
    }

    @Test
    fun changingRatioRefitsTheDrawnRectangleWithoutShrinkingItEachTime() {
        val eyeAspect = 1.5f
        val drawn = CropRectFraction(0.2f, 0.2f, 0.5f, 0.5f)
        val tools = PhotoToolsState()
        tools.startCrop()
        tools.finalizeCropRect(drawn)
        repeat(3) {
            for (ratio in listOf(CropRatio.RATIO_4_3, CropRatio.RATIO_16_9)) {
                tools.chooseCropRatio(ratio, eyeAspect)
                val rect = tools.cropRect!!
                assertClose(ratio.value!!, rect.width * eyeAspect / rect.height)
                assertClose(0.5f, maxOf(rect.width, rect.height))
                assertClose(0.45f, rect.x + rect.width / 2)
                assertClose(0.45f, rect.y + rect.height / 2)
            }
        }
        tools.chooseCropRatio(CropRatio.FREE, eyeAspect)
        assertEquals(drawn, tools.cropRect)
    }

    private val area = Rect(300f, 200f, 600f, 400f)

    @Test
    fun pressGrabsCornersEdgesInsideOrNothing() {
        assertEquals(CropGrab(-1, -1), cropGrabAt(area, Offset(295f, 205f), 10f, 10f))
        assertEquals(CropGrab(1, 0), cropGrabAt(area, Offset(608f, 300f), 10f, 10f))
        assertEquals(CropGrab(0, 1), cropGrabAt(area, Offset(450f, 395f), 10f, 10f))
        assertEquals(CropGrab(0, 0), cropGrabAt(area, Offset(450f, 300f), 10f, 10f))
        assertEquals(null, cropGrabAt(area, Offset(620f, 300f), 10f, 10f))
    }

    @Test
    fun movingKeepsTheSizeAndStopsAtThePhotoEdges() {
        assertEquals(Rect(310f, 190f, 610f, 390f), dragCropRect(area, CropGrab(0, 0), Offset(10f, -10f), null, photo, 20f))
        assertEquals(Rect(600f, 50f, 900f, 250f), dragCropRect(area, CropGrab(0, 0), Offset(5000f, -5000f), 1.5f, photo, 20f))
        assertEquals(photo, dragCropRect(photo, CropGrab(0, 0), Offset(50f, 50f), null, photo, 20f))
    }

    @Test
    fun freeResizeOnlyMovesTheGrabbedSidesAndNeverFlips() {
        assertEquals(Rect(250f, 200f, 600f, 400f), dragCropRect(area, CropGrab(-1, 0), Offset(-50f, 70f), null, photo, 20f))
        assertEquals(Rect(300f, 200f, 320f, 650f), dragCropRect(area, CropGrab(1, 1), Offset(-5000f, 5000f), null, photo, 20f))
    }

    @Test
    fun resizeWithARatioKeepsItInsideThePhoto() {
        val drags = listOf(Offset(40f, 10f), Offset(-40f, -30f), Offset(5000f, 5000f), Offset(-5000f, -5000f), Offset(5000f, -5000f))
        for (h in -1..1) for (v in -1..1) for (by in drags) {
            val grab = CropGrab(h, v)
            val rect = dragCropRect(area, grab, by, 1.5f, photo, 20f)
            assertEquals(1.5f, rect.width / rect.height, 0.01f, "$grab $by")
            assertTrue(rect.width >= 19.9f && rect.left >= 99.9f && rect.top >= 49.9f && rect.right <= 900.1f && rect.bottom <= 650.1f, "$grab $by $rect")
            if (h > 0) assertClose(area.left, rect.left)
            if (h < 0) assertClose(area.right, rect.right)
            if (v > 0) assertClose(area.top, rect.top)
            if (v < 0) assertClose(area.bottom, rect.bottom)
        }
    }

    /** ImageScreen chooses the same ratio again when "full-width images" is switched */
    @Test
    fun choosingTheSameRatioForNewPhotoProportionsRefitsTheCropArea() {
        val tools = PhotoToolsState()
        tools.startCrop()
        tools.chooseCropRatio(CropRatio.RATIO_16_9, eyeAspect = 1f)
        tools.finalizeCropRect(CropRectFraction(0f, 0f, 0.8f, 0.45f))
        tools.chooseCropRatio(CropRatio.RATIO_16_9, eyeAspect = 2f)
        val rect = tools.cropRect!!
        assertEquals(16f / 9f, rect.width * 2f / rect.height, 0.001f)
        tools.chooseCropRatio(CropRatio.RATIO_16_9, eyeAspect = 1f)
        assertEquals(0.8f, tools.cropRect!!.width, 0.001f)
    }

    @Test
    fun previewNeedsARectangleAndEndsWithTheTool() {
        val tools = PhotoToolsState()
        tools.startCrop()
        tools.toggleCropPreview()
        assertEquals(false, tools.cropPreview)
        tools.finalizeCropRect(CropRectFraction(0.2f, 0.2f, 0.5f, 0.5f))
        assertEquals(false, tools.cropPreview)
        tools.toggleCropPreview()
        assertEquals(true, tools.cropPreview)
        tools.cancelCrop()
        assertEquals(false, tools.cropPreview)
    }
}
