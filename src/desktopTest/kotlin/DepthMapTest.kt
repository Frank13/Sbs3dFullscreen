import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import java.awt.Color
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DepthMapTest {
    private fun noise(width: Int, height: Int, seed: Long, cell: Int): BufferedImage {
        val random = Random(seed)
        val small = BufferedImage(width / cell + 1, height / cell + 1, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val gray = random.nextInt(256)
            small.setRGB(x, y, Color(gray, gray, gray).rgb)
        }
        return BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also {
            val g = it.createGraphics()
            g.drawImage(small, 0, 0, small.width * cell, small.height * cell, null)
            g.dispose()
        }
    }

    /** A background 2 % behind the screen (xR - xL > 0), and in the middle a square [near] in front of it. The right eye can be [tilt]ed (px per px). */
    private fun twoPlanes(eyeWidth: Int, height: Int, squeeze: Int = 1, enlarge: Int = 1, rightLower: Int = 0, near: Double = 0.03, tilt: Double = 0.0): ImageBitmap {
        val cell = maxOf(3, eyeWidth / 300)
        val background = noise(eyeWidth * 2, height, 1, cell)
        val square = noise(eyeWidth / 3, height / 3, 2, cell)
        val pair = BufferedImage(eyeWidth * 2, height, BufferedImage.TYPE_INT_RGB)
        for (eye in 0..1) {
            val image = BufferedImage(eyeWidth, height, BufferedImage.TYPE_INT_RGB)
            val g = image.createGraphics()
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            if (eye == 1 && tilt != 0.0) g.transform(java.awt.geom.AffineTransform(1.0, tilt, 0.0, 1.0, 0.0, -tilt * eyeWidth / 2))
            g.drawImage(background, -eyeWidth / 2 + eye * (eyeWidth * 0.02).roundToInt(), eye * rightLower, null)
            g.drawImage(square, eyeWidth / 3 - eye * (eyeWidth * near).roundToInt(), height / 3 + eye * rightLower, null)
            g.dispose()
            pair.graphics.drawImage(image, eye * eyeWidth, 0, null)
        }
        if (enlarge != 1) {
            return BufferedImage(pair.width * enlarge, height * enlarge, BufferedImage.TYPE_INT_RGB)
                .also { it.graphics.drawImage(pair, 0, 0, it.width, it.height, null) }.toComposeImageBitmap()
        }
        if (squeeze == 1) return pair.toComposeImageBitmap()
        val squeezed = BufferedImage(pair.width / squeeze, height, BufferedImage.TYPE_INT_RGB)
        squeezed.createGraphics().drawImage(pair.getScaledInstance(squeezed.width, height, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null)
        return squeezed.toComposeImageBitmap()
    }

    /** Median gray of a small area around ([x], [y]), fractions of the eye. */
    private fun grayAt(map: ImageBitmap, rightEye: Boolean, x: Double, y: Double): Int {
        val pixels = map.toPixelMap()
        val eyeWidth = map.width / 2
        val cx = (x * eyeWidth).toInt() + (if (rightEye) eyeWidth else 0)
        val cy = (y * map.height).toInt()
        return (-5..5).flatMap { dy -> (-5..5).map { dx -> (pixels[cx + dx, cy + dy].red * 255).roundToInt() } }.sorted()[60]
    }

    private fun checkTwoPlanes(result: DepthMap.Result) {
        assertTrue(result.reliable)
        for (rightEye in listOf(false, true)) {
            val near = grayAt(result.bitmap, rightEye, 0.48, 0.5)
            assertTrue(near >= 250, "near: $near")
            // Up to the sides: they must not be lost to the search range.
            for (x in listOf(0.06, 0.2, 0.85, 0.94)) {
                val far = grayAt(result.bitmap, rightEye, x, 0.15)
                assertTrue(far in 38..50, "far at $x: $far")
            }
        }
    }

    @Test
    fun `near is light and far is dark, in both eyes`() {
        val photo = twoPlanes(1000, 700)
        val result = assertNotNull(DepthMap.compute(photo, halfWidth = false))
        checkTwoPlanes(result)
        assertEquals(photo.width, result.bitmap.width)
        assertEquals(photo.height, result.bitmap.height)
    }

    @Test
    fun `a half-width photo gives a half-width map`() {
        val result = assertNotNull(DepthMap.compute(twoPlanes(1000, 700, squeeze = 2), halfWidth = true))
        checkTwoPlanes(result)
        assertEquals(1000, result.bitmap.width)
    }

    @Test
    fun `a vertical shift between the eyes is corrected, and each map stays on its photo`() {
        for (rightLower in listOf(15, -15)) {
            val result = assertNotNull(DepthMap.compute(twoPlanes(1000, 700, rightLower = rightLower), halfWidth = false))
            checkTwoPlanes(result)
            // Just inside and outside the top of the square, whose place is not the same in both eyes.
            for (rightEye in listOf(false, true)) {
                val top = 233 + (if (rightEye) rightLower else 0)
                assertTrue(grayAt(result.bitmap, rightEye, 0.48, (top + 10) / 700.0) >= 250)
                assertTrue(grayAt(result.bitmap, rightEye, 0.48, (top - 10) / 700.0) <= 50)
            }
        }
    }

    @Test
    fun `a rotation between the eyes is corrected, and each map stays on its photo`() {
        for (tilt in listOf(0.03, -0.03)) {
            val result = assertNotNull(DepthMap.compute(twoPlanes(1000, 700, tilt = tilt), halfWidth = false))
            checkTwoPlanes(result)
            val x = 0.35
            val top = 233 + tilt * (x - 0.5) * 1000
            assertTrue(grayAt(result.bitmap, rightEye = true, x, (top + 10) / 700.0) >= 250)
            assertTrue(grayAt(result.bitmap, rightEye = true, x, (top - 10) / 700.0) <= 50)
        }
    }

    @Test
    fun `a very near subject is found`() {
        val result = assertNotNull(DepthMap.compute(twoPlanes(1000, 700, near = 0.16), halfWidth = false))
        checkTwoPlanes(result)
        assertEquals(-16.0, assertNotNull(result.disparityPercentAt(PointFraction(0.5f, 0.5f))), 0.1)
    }

    @Test
    fun `disparity of a point of the left eye`() {
        val result = assertNotNull(DepthMap.compute(twoPlanes(1000, 700), halfWidth = false))
        assertEquals(-3.0, assertNotNull(result.disparityPercentAt(PointFraction(0.5f, 0.5f))), 0.1)
        assertEquals(2.0, assertNotNull(result.disparityPercentAt(PointFraction(0.8f, 0.15f))), 0.1)
        assertNull(result.disparityPercentAt(PointFraction(1 / 3f - 0.025f, 0.5f)))
    }

    @Test
    fun `what only one eye sees is black`() {
        // From the left to the right eye, the square moves by 5 % to the left over the background: it then hides what
        // the left eye sees just left of it, and uncovers as much on its right.
        val map = assertNotNull(DepthMap.compute(twoPlanes(1000, 700), halfWidth = false)).bitmap
        assertEquals(0, grayAt(map, rightEye = false, x = 1 / 3.0 - 0.025, y = 0.5))
        assertEquals(0, grayAt(map, rightEye = true, x = 2 / 3.0 - 0.03 + 0.025, y = 0.5))
    }

    @Test
    fun `a flat picture is black and unreliable`() {
        val flat = BufferedImage(1600, 600, BufferedImage.TYPE_INT_RGB).also {
            it.graphics.apply { color = Color(120, 160, 220); fillRect(0, 0, 1600, 600) }
        }
        val result = assertNotNull(DepthMap.compute(flat.toComposeImageBitmap(), halfWidth = false))
        assertFalse(result.reliable)
        assertEquals(0, grayAt(result.bitmap, false, 0.5, 0.5))
        assertNull(DepthMap.compute(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB).toComposeImageBitmap(), halfWidth = false))
    }

    @Test
    fun `a large photo is reduced, and can be cancelled`() {
        val photo = twoPlanes(1000, 675, enlarge = 4)
        val start = System.nanoTime()
        val result = assertNotNull(DepthMap.compute(photo, halfWidth = false))
        println("depth map of a 2 x 11 MP photo: ${(System.nanoTime() - start) / 1_000_000} ms")
        checkTwoPlanes(result)
        assertEquals(2400, result.bitmap.width)
        assertTrue(abs(result.bitmap.height - 810) <= 1)
        assertFailsWith<IllegalStateException> { DepthMap.compute(photo, halfWidth = false) { error("cancelled") } }
    }
}
