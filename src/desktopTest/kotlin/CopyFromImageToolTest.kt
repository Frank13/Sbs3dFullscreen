import org.jetbrains.skia.Color
import org.jetbrains.skia.Surface
import org.opencv.core.Core
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Covers the painting mask and the dialogs' state of the "Copy from image" tool. */
class CopyFromImageToolTest {
    private val center = PointFraction(0.5f, 0.5f)

    /** Alpha of every pixel once [mask] is drawn over a transparent [width] x [height] surface. */
    private fun drawnAlpha(mask: CopyFromImageMask, width: Int, height: Int): List<Int> =
        Surface.makeRasterN32Premul(width, height).use { surface ->
            mask.draw(surface.canvas, 0f, 0f, width.toFloat(), height.toFloat())
            surface.makeImageSnapshot().use { image ->
                val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
                (0 until height).flatMap { y -> (0 until width).map { x -> Color.getA(bitmap.getColor(x, y)) } }
            }
        }

    @Test
    fun `tiles show no seam at any scale`() {
        val mask = CopyFromImageMask(700, 600)
        mask.stamp(null, center, 2f, CopyBrush.HARD) // covers everything
        for ((w, h) in listOf(700 to 600, 333 to 287, 1131 to 977)) {
            assertEquals(setOf(255), drawnAlpha(mask, w, h).toSet(), "at $w x $h")
        }
    }

    @Test
    fun `tiles redrawn after each stroke match the saved mask`() {
        System.loadLibrary(Core.NATIVE_LIBRARY_NAME)
        val mask = CopyFromImageMask(700, 600)
        var from: PointFraction? = null
        for (i in 0..8) {
            val to = PointFraction(0.1f + 0.1f * i, 0.2f + 0.07f * i)
            mask.stamp(from, to, 0.08f, CopyBrush.SOFT)
            from = to
            val expected = ByteArray(700 * 600).also { mask.toMat().get(0, 0, it) }
            val drawn = drawnAlpha(mask, 700, 600)
            assertTrue(drawn.indices.all { abs(drawn[it] - (expected[it].toInt() and 0xFF)) <= 1 }, "after segment $i")
        }
    }

    private fun paintedTool() = PhotoToolsState().apply {
        startCopyFromImage(CopyDirection.LEFT_TO_RIGHT)
        setCopyAlignPoint(isLeft = true, center)
        setCopyAlignPoint(isLeft = false, center)
        paintCopyStroke(400, 300, null, center)
    }

    @Test
    fun `asking about a new alignment turns the Shift preview off`() {
        val tools = paintedTool()
        tools.updateCopyUnalignedPreview(true)

        tools.requestNewCopyAlignment()

        assertTrue(tools.copyRealignPrompt)
        assertFalse(tools.copyUnalignedPreview)
    }

    @Test
    fun `leaving the tool asks first and keeps the painting`() {
        val tools = paintedTool()

        tools.requestExitCopyFromImage()
        assertTrue(tools.copyExitPrompt)
        tools.dismissCopyExitPrompt()

        assertTrue(tools.copyFromImageMode)
        assertEquals(1, tools.allCopyLayers.size)
    }
}
