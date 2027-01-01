import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PointDisparityTest {
    /** Two [eyeWidth] x [height] eyes of cloudy texture, with xR - xL = [dx] and yR - yL = [dy]. */
    private fun stereoPair(eyeWidth: Int, height: Int, dx: Int, dy: Int = 0): ImageBitmap {
        val margin = 300
        val random = Random(1)
        val noise = BufferedImage((eyeWidth + 2 * margin) / 6, (height + 2 * margin) / 6, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until noise.height) for (x in 0 until noise.width) {
            val gray = random.nextInt(256)
            noise.setRGB(x, y, Color(gray, gray, gray).rgb)
        }
        fun eye(shiftX: Int, shiftY: Int) = BufferedImage(eyeWidth, height, BufferedImage.TYPE_INT_RGB).also {
            val g = it.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.drawImage(noise, shiftX - margin, shiftY - margin, eyeWidth + 2 * margin, height + 2 * margin, null)
            g.dispose()
        }
        val pair = BufferedImage(eyeWidth * 2, height, BufferedImage.TYPE_INT_RGB)
        val g = pair.createGraphics()
        g.drawImage(eye(0, 0), 0, 0, null)
        g.drawImage(eye(dx, dy), eyeWidth, 0, null)
        g.dispose()
        return pair.toComposeImageBitmap()
    }

    private val center = PointFraction(0.5f, 0.5f)

    @Test
    fun `a point shifted to the right in the right eye is behind the screen`() {
        val result = assertIs<DisparityResult.Found>(PointDisparity.measure(stereoPair(1600, 900, dx = 32), center, halfWidth = false))
        assertEquals(2.0, result.seen.percent, 0.05)
        assertEquals(2.0, result.seen.percent16x9, 0.05)
        assertEquals(0.52f, result.right.x, 0.001f)
    }

    @Test
    fun `a point shifted to the left is in front, even with a vertical shift`() {
        val result = assertIs<DisparityResult.Found>(PointDisparity.measure(stereoPair(1600, 900, dx = -48, dy = 16), center, halfWidth = false))
        assertEquals(-3.0, result.seen.percent, 0.05)
        assertEquals(0.5f + 16f / 900, result.right.y, 0.0012f)
    }

    @Test
    fun `a large disparity is measured`() {
        val result = assertIs<DisparityResult.Found>(PointDisparity.measure(stereoPair(1600, 900, dx = -256), center, halfWidth = false))
        assertEquals(-16.0, result.seen.percent, 0.05)
    }

    @Test
    fun `the 16 9 value is smaller for a narrower photo, and the stereo window is added`() {
        val pair = stereoPair(1200, 900, dx = 24)
        val result = assertIs<DisparityResult.Found>(PointDisparity.measure(pair, center, halfWidth = false))
        assertEquals(2.0, result.seen.percent, 0.05)
        assertEquals(1.5, result.seen.percent16x9, 0.05)
        val inWindow = assertIs<DisparityResult.Found>(PointDisparity.measure(pair, center, halfWidth = false, stereoWindowZPercent = -1.5))
        assertEquals(0.0, inWindow.seen.percent, 0.05)
        assertEquals(0.0, inWindow.seen.percent16x9, 0.05)
    }

    @Test
    fun `a half-width photo gives percentages of its real width`() {
        val result = assertIs<DisparityResult.Found>(PointDisparity.measure(stereoPair(800, 900, dx = 16), center, halfWidth = true))
        assertEquals(2.0, result.seen.percent, 0.1)
        assertEquals(2.0, result.seen.percent16x9, 0.1)
    }

    @Test
    fun `a point near a corner is measured`() {
        val result = assertIs<DisparityResult.Found>(
            PointDisparity.measure(stereoPair(1600, 900, dx = 32), PointFraction(0.005f, 0.005f), halfWidth = false),
        )
        assertEquals(2.0, result.seen.percent, 0.05)
    }

    @Test
    fun `a flat area, or a point out of the other eye, has no disparity`() {
        val flat = BufferedImage(3200, 900, BufferedImage.TYPE_INT_RGB).toComposeImageBitmap()
        assertIs<DisparityResult.NotFound>(PointDisparity.measure(flat, center, halfWidth = false))
        assertIs<DisparityResult.NotFound>(
            PointDisparity.measure(stereoPair(1600, 900, dx = 100), PointFraction(0.99f, 0.5f), halfWidth = false),
        )
    }

    @Test
    fun `positions convert both ways with the zoom and the stereo window`() {
        for (zoom in listOf(1f, 3f)) for (window in listOf(0f, -0.04f)) for (rightEye in listOf(false, true)) {
            val pan = if (zoom == 1f) Offset.Zero else Offset(-900f, -700f)
            val layout = EyePhotoLayout(960f, 1080f, 4000, 3000, 0.5f, window, zoom, pan)
            val point = PointFraction(0.4f, 0.6f)
            val back = assertNotNull(layout.toFraction(layout.toPixel(point, rightEye), rightEye))
            assertEquals(point.x, back.x, 0.001f)
            assertEquals(point.y, back.y, 0.001f)
        }
        // The window moves the two halves apart by its depth, whatever the zoom.
        val layout = EyePhotoLayout(960f, 1080f, 4000, 3000, 0.5f, -0.04f, 3f, Offset.Zero)
        assertEquals(-0.04f * 960, layout.toPixel(center, true).x - layout.toPixel(center, false).x, 0.01f)
        // In the black stripe at the left of a 4:3 photo.
        assertNull(EyePhotoLayout(960f, 1080f, 4000, 3000, 0.5f, 0f, 1f, Offset.Zero).toFraction(Offset(50f, 500f), false))
    }
}
