import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import fr.camera3d.camera.shared.SideBySideCheck
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SideBySideCheckTest {
    private val eyeWidth = 1000
    private val height = 750

    private fun isSurelyNot(photo: ImageBitmap) =
        SideBySideCheck.isSurelyNotSideBySide(photo.sbsPixels(), loadOpenCv = AutoAlign::ensureOpenCvLoaded)

    private fun photo(draw: (Graphics2D) -> Unit): ImageBitmap {
        val image = BufferedImage(eyeWidth * 2, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        draw(g)
        g.dispose()
        return image.toComposeImageBitmap()
    }

    private fun texture(seed: Long, width: Int): BufferedImage {
        val random = Random(seed)
        return BufferedImage(width / 8, height / 8, BufferedImage.TYPE_INT_RGB).also {
            for (y in 0 until it.height) for (x in 0 until it.width) {
                val gray = random.nextInt(256)
                it.setRGB(x, y, Color(gray, gray, gray).rgb)
            }
        }
    }

    /** Black borders around each eye, so that nothing shows in the middle columns. */
    private fun framedPair(rightSeed: Long, dx: Int, dy: Int) = photo { g ->
        g.drawImage(texture(1, 900), 50, 40, 900, 670, null)
        g.drawImage(texture(rightSeed, 900), eyeWidth + 50 + dx, 40 + dy, 900, 670, null)
    }

    @Test
    fun `a 3D photo with black borders is recognized by its points`() {
        val pair = framedPair(rightSeed = 1, dx = 20, dy = 0)
        assertTrue(SideBySideCheck.looksContinuous(pair.sbsPixels())) // the former false alarm
        assertFalse(isSurelyNot(pair))
    }

    @Test
    fun `a 3D photo that isn't aligned yet is recognized`() {
        assertFalse(isSurelyNot(framedPair(rightSeed = 1, dx = -30, dy = 30)))
    }

    @Test
    fun `an ordinary photo is found`() {
        val single = photo { g -> g.drawImage(texture(1, eyeWidth * 2), 0, 0, eyeWidth * 2, height, null) }
        AutoAlign.ensureOpenCvLoaded()
        assertTrue(SideBySideCheck.halvesDiffer(single.sbsPixels()))
        assertTrue(isSurelyNot(framedPair(rightSeed = 2, dx = 0, dy = 0)))
    }

    @Test
    fun `nothing is said of a photo without details, or too small`() {
        assertFalse(isSurelyNot(photo { }))
        for ((w, h) in listOf(1 to 1, 2 to 500, 40 to 40, 20000 to 70, 130 to 9000)) {
            assertFalse(isSurelyNot(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).toComposeImageBitmap()))
        }
    }
}
