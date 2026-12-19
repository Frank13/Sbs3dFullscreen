import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.painterResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.icon

/** Depth of the idle screen's title: slightly in front of the screen (see the shift convention in CLAUDE.md). */
const val IdleTitleShiftPercent = -0.01f

/** Depth of the idle screen's logo: slightly behind the screen. */
const val IdleLogoShiftPercent = 0.01f

private const val IdleTitle = "SBS 3D Viewer"
private const val IdleTitleHeightFraction = 0.09f
private const val IdleLogoHeightFraction = 0.35f
private const val IdleSpacingHeightFraction = 0.06f

/**
 * Shown on the fullscreen viewer's display (Extend mode, see Main.kt's idle window) while the app
 * itself sits on the Welcome/Gallery screens of another display: the 3D title "SBS 3D Viewer"
 * floating at [IdleTitleShiftPercent] with the app logo below it at [IdleLogoShiftPercent], each
 * duplicated once per eye-half and shifted in opposite directions. Under [mode3D] each
 * eye-half is squeezed by 2 ([SqueezedPerEyeHalf]) so the 3D monitor's stretch restores the proportions.
 *
 * [media], the SBS photo or video chosen in the Welcome settings, replaces both the title and the
 * logo ([mediaHalfWidth]: its eye-halves are stored squeezed). They come back if it can't be read,
 * and the screen just stays black while it loads.
 */
@Composable
fun IdleScreen(mode3D: Boolean, media: IdleMedia? = null, mediaHalfWidth: Boolean = false) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (media != null) {
            val frame = media.frame
            if (frame != null) VideoFrame(frame, squeezeOutput = mode3D, isHalfWidth = mediaHalfWidth)
            if (frame != null || !media.failed) return@Box
        }
        SqueezedPerEyeHalf(active = mode3D) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val halfWidth = maxWidth / 2
                val height = maxHeight
                Row(Modifier.fillMaxSize()) {
                    IdleHalf(Modifier.weight(1f).fillMaxHeight(), halfWidth, height, shiftSign = -1f) // left eye
                    IdleHalf(Modifier.weight(1f).fillMaxHeight(), halfWidth, height, shiftSign = 1f) // right eye
                }
            }
        }
    }
}

/** One eye's copy: [shiftSign] is -1f for the left half, 1f for the right one. */
@Composable
private fun IdleHalf(modifier: Modifier, halfWidth: Dp, height: Dp, shiftSign: Float) {
    val fontSize = with(LocalDensity.current) { (height * IdleTitleHeightFraction).toSp() }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(height * IdleSpacingHeightFraction, Alignment.CenterVertically),
    ) {
        Text(
            text = IdleTitle,
            color = Color.White,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.offset(x = halfWidth * IdleTitleShiftPercent * shiftSign / 2),
        )
        Image(
            painter = painterResource(Res.drawable.icon),
            contentDescription = null,
            modifier = Modifier
                .size(height * IdleLogoHeightFraction)
                .offset(x = halfWidth * IdleLogoShiftPercent * shiftSign / 2),
        )
    }
}

/**
 * Win32 stacking order for the idle window (see Main.kt's idleCoversViewer): AWT's toFront() is
 * often ignored by Windows' foreground rules, and alwaysOnTop alone can't put a window right
 * behind another one, so this calls SetWindowPos directly. Never throws; false on failure.
 */
object IdleWindowZOrder {
    private const val SwpNoSize = 0x0001
    private const val SwpNoMove = 0x0002
    private const val SwpNoActivate = 0x0010
    private const val SwpNoOwnerZOrder = 0x0200
    private const val Flags = SwpNoSize or SwpNoMove or SwpNoActivate or SwpNoOwnerZOrder
    private val HwndTopmost = com.sun.jna.Pointer(-1L)
    private val HwndNoTopmost = com.sun.jna.Pointer(-2L)

    private interface User32ZOrder : com.sun.jna.Library {
        fun SetWindowPos(hwnd: com.sun.jna.Pointer, insertAfter: com.sun.jna.Pointer?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
    }

    private val api: User32ZOrder? by lazy {
        runCatching { com.sun.jna.Native.load("user32", User32ZOrder::class.java) }.getOrNull()
    }

    /** Puts [idle] above every normal window, without activating it. */
    fun placeOnTop(idle: java.awt.Window): Boolean = runCatching {
        val hwnd = ScreenManager.windowHandle(idle) ?: return false
        api?.SetWindowPos(hwnd, HwndTopmost, 0, 0, 0, 0, Flags) == true
    }.getOrDefault(false)

    /** Drops [idle]'s topmost state and puts it right behind [viewer], without activating either. */
    fun placeBelow(idle: java.awt.Window, viewer: java.awt.Window): Boolean = runCatching {
        val idleHwnd = ScreenManager.windowHandle(idle) ?: return false
        val viewerHwnd = ScreenManager.windowHandle(viewer) ?: return false
        val user32 = api ?: return false
        user32.SetWindowPos(idleHwnd, HwndNoTopmost, 0, 0, 0, 0, Flags)
        user32.SetWindowPos(idleHwnd, viewerHwnd, 0, 0, 0, 0, Flags)
    }.getOrDefault(false)
}
