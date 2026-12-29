import java.awt.image.BufferedImage
import java.io.File
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Covers how the gallery shows the 3 files of a stereo video recorded by CameraSync3D (see VideoNaming). */
class StereoVideoGalleryTest {
    private val dir = createTempDirectory("stereo-video-test").toFile()
    private val left = "2026-12-25_143000_L_0012.mp4"
    private val right = "2026-12-25_143000_R_0012.mp4"
    private val firstFrame = "2026-12-25_143000_0012__video.sbs.jpg"
    private val edited = "2026-12-25_143000_0012_edited.sbs.jpg"

    // The photo filters are read from the real user preferences, see AppViewModelNavigationTest.
    private val prefs = Preferences.userNodeForPackage(AppViewModel::class.java)
    private val filterKeys = listOf("keepBestOfEachOnly", "favoritesOnly", "excludeStereoIssues")
    private var savedFilters: Map<String, String?> = emptyMap()

    @BeforeTest
    fun isolateFilterPreferences() {
        savedFilters = filterKeys.associateWith { prefs.get(it, null) }
        filterKeys.forEach { prefs.putBoolean(it, false) }
    }

    @AfterTest
    fun cleanUp() {
        savedFilters.forEach { (key, value) -> if (value == null) prefs.remove(key) else prefs.put(key, value) }
        prefs.flush()
        dir.deleteRecursively()
    }

    private fun galleryNames(vararg names: String): List<String> {
        names.forEach { File(dir, it).writeBytes(byteArrayOf(1)) }
        return scanGalleryDirectory(dir).flatMap { group -> group.files.map { it.name } }
    }

    @Test
    fun `a stereo video is shown by its first frames only`() {
        assertEquals(listOf(firstFrame, edited, "holiday.mp4"), galleryNames(left, right, firstFrame, edited, "holiday.mp4"))
    }

    @Test
    fun `an incomplete stereo video keeps all its files`() {
        assertEquals(listOf(left, right), galleryNames(left, right))
        File(dir, left).delete()
        assertEquals(listOf(firstFrame, right), galleryNames(firstFrame))
    }

    @Test
    fun `the viewer skips both videos of a chosen stereo video`() {
        val viewModel = AppViewModel(null)
        viewModel.onFilesChosen(listOf(left, right, firstFrame, "holiday.jpg").map { File(dir, it) })
        assertEquals(listOf(firstFrame, "holiday.jpg"), viewModel.imageFiles.map { it.name })
        assertEquals(Screen.ImageView, viewModel.screen)
    }

    @Test
    fun `an aligned video is browsed after its first frames and shown in the gallery`() {
        if (!Vlc.isInstalled()) return
        val next = "2026-12-26_100000_0013__raw.sbs.jpg"
        galleryNames(left, right, firstFrame, edited, next)
        val viewModel = AppViewModel(null)
        viewModel.openGallery(dir)
        viewModel.openGalleryImage(viewModel.gallery.groups.single(), 0)

        val aligned = File(dir, "2026-12-25_143000_0012_edited2.sbs.mp4").apply { writeBytes(byteArrayOf(1)) }
        viewModel.insertAlignedVideo(File(dir, firstFrame), aligned)
        assertEquals(listOf(firstFrame, edited, aligned.name, next), viewModel.imageFiles.map { it.name })
        assertEquals(firstFrame, viewModel.currentImage?.name)

        repeat(2) { viewModel.showNextImage() }
        assertEquals(aligned, viewModel.currentImage)
        assertEquals(Screen.VideoView, viewModel.screen)
        viewModel.showNextImage()
        assertEquals(next, viewModel.currentImage?.name)
        assertEquals(Screen.ImageView, viewModel.screen)

        viewModel.closeImageView()
        assertEquals(Screen.Gallery, viewModel.screen)
        assertEquals(listOf(firstFrame, edited, aligned.name, next), viewModel.gallery.groups.single().files.map { it.name })
    }

    @Test
    fun `an extracted picture is browsed after its video, which stays on screen`() {
        if (!Vlc.isInstalled()) return
        val names = listOf("2026-12-25_143000_0012_edited2.sbs.mp4", "2026-12-25_143005_0013__raw.sbs.jpg", "2026-12-26_100000_0014__raw.sbs.jpg")
        val files = names.map { File(dir, it) }
        val viewModel = AppViewModel(null)
        viewModel.onFilesChosen(files)
        val picture = File(dir, "2026-12-25_143007_0012__raw.sbs.jpg")
        viewModel.insertExtractedPicture(files[0], picture)
        assertEquals(listOf(files[0], files[1], picture, files[2]), viewModel.imageFiles)
        assertEquals(files[0], viewModel.currentImage)
        assertEquals(Screen.VideoView, viewModel.screen)
    }

    @Test
    fun `an aligned video is reached with the best of each filter on`() {
        if (!Vlc.isInstalled()) return
        val viewModel = AppViewModel(null)
        viewModel.onFilesChosen(listOf(File(dir, firstFrame)))
        viewModel.onKeepBestOfEachOnlyChosen(true)
        val aligned = File(dir, "2026-12-25_143000_0012_edited.sbs.mp4")
        viewModel.insertAlignedVideo(File(dir, firstFrame), aligned)
        viewModel.showNextImage()
        assertEquals(aligned, viewModel.currentImage)
        assertEquals(Screen.VideoView, viewModel.screen)
        viewModel.showPreviousImage()
        assertEquals(aligned, viewModel.currentImage) // it replaces its first frames
    }

    /** What clicking [clicked] in the gallery opens with the best of each filter on. */
    private fun openedWithBestOfEach(clicked: String, vararg names: String): String? {
        galleryNames(*names)
        val group = scanGalleryDirectory(dir).single()
        val viewModel = AppViewModel(null)
        viewModel.onKeepBestOfEachOnlyChosen(true)
        viewModel.openGalleryImage(group, group.files.indexOfFirst { it.name == clicked })
        val opened = viewModel.currentImage
        assertEquals(if (opened?.extension == "mp4") Screen.VideoView else Screen.ImageView, viewModel.screen)
        return opened?.name
    }

    @Test
    fun `clicking a stereo video opens its last aligned version with the best of each filter on`() {
        if (!Vlc.isInstalled()) return
        val aligned = "2026-12-25_143000_0012_edited2.sbs.mp4"
        val aligned3 = "2026-12-25_143000_0012_edited3.sbs.mp4"
        val names = arrayOf(left, right, firstFrame, edited, aligned, aligned3)
        assertEquals(aligned3, openedWithBestOfEach(firstFrame, *names))
        assertEquals(aligned3, openedWithBestOfEach(aligned, *names))
        assertEquals(edited, openedWithBestOfEach(edited, *names))
    }

    @Test
    fun `clicking a stereo video never aligned opens its first frames with the best of each filter on`() {
        assertEquals(firstFrame, openedWithBestOfEach(firstFrame, left, right, firstFrame, "holiday.jpg"))
    }

    @Test
    fun `clicking a favorite stereo video still opens it when the filters hide its aligned version`() {
        prefs.putBoolean("favoritesOnly", true)
        val photo = File(dir, firstFrame)
        ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "jpg", photo)
        Exif3d.setFavoriteInExif(photo, true)
        val aligned = File(dir, "2026-12-25_143000_0012_edited.sbs.mp4").apply { writeBytes(byteArrayOf(1)) }
        val viewModel = AppViewModel(null)
        viewModel.onKeepBestOfEachOnlyChosen(true)
        viewModel.openGalleryImage(GalleryGroup("", "", listOf(photo, aligned)), 0)
        assertEquals(photo, viewModel.currentImage)
    }

    @Test
    fun `clicking a photo opens its own edited version, not the nearest photo`() {
        // Sorted between a photo and its edited version, or after both.
        assertEquals("a_edited.jpg", openedWithBestOfEach("a.jpg", "a.jpg", "a_2.jpg", "a_edited.jpg"))
        assertEquals("p_edited2.sbs.jpg", openedWithBestOfEach("p_raw.sbs.jpg", "p_edited.sbs.jpg", "p_edited2.sbs.jpg", "p_raw.sbs.jpg", "q.jpg"))
    }

    @Test
    fun `inserting an aligned video doesn't change the photo being viewed`() {
        val next = "2026-12-26_100000_0013__raw.sbs.jpg"
        val viewModel = AppViewModel(null)
        viewModel.onFilesChosen(listOf(firstFrame, next).map { File(dir, it) })
        viewModel.showNextImage()
        viewModel.insertAlignedVideo(File(dir, firstFrame), File(dir, "2026-12-25_143000_0012_edited.sbs.mp4"))
        assertEquals(next, viewModel.currentImage?.name)
    }

    @Test
    fun `the first frames are labelled video`() {
        assertEquals("video", rawEditedLabel(File(dir, firstFrame)))
        assertEquals("", rawEditedLabel(File(dir, "holiday_video.jpg")))
    }

    @Test
    fun `an edited copy replaces the video marker and is the best version`() {
        val source = File(dir, firstFrame)
        assertEquals(edited, AutoAlign.nextAvailableFile(source).name)
        assertEquals(setOf(File(dir, edited)), bestVersionsOnly(listOf(source, File(dir, edited))))
    }

    @Test
    fun `an aligned video is labelled edited and opens in the video viewer`() {
        val aligned = "2026-12-25_143000_0012_edited2.sbs.mp4"
        assertEquals(listOf(firstFrame, aligned), galleryNames(left, right, firstFrame, aligned))
        assertEquals("edited2", rawEditedLabel(File(dir, aligned)))
        val viewModel = AppViewModel(null)
        val group = scanGalleryDirectory(dir).single()
        viewModel.openGalleryImage(group, 0)
        assertEquals(Screen.ImageView, viewModel.screen)
        if (Vlc.isInstalled()) {
            viewModel.openGalleryImage(group, 1)
            assertEquals(Screen.VideoView, viewModel.screen)
        }
    }
}
