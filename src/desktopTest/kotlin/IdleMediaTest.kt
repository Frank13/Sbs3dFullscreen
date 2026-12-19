import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class IdleMediaTest {
    @Test
    fun smallPhotoIsKeptAsIs() = assertEquals(IntSize(3840, 1080), idlePhotoSize(3840, 1080))

    @Test
    fun largePhotoStillCoversA4KDisplay() = assertEquals(IntSize(5760, 2160), idlePhotoSize(12000, 4500))

    @Test
    fun reducedWidthStaysEven() = assertEquals(0, idlePhotoSize(12003, 4501).width % 2)
}
