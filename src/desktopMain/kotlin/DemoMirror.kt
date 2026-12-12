import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.welcome_duplicate_on_3d_screen_label
import sbs3dViewer.resources.duplicate_on_3d_screen_stop_label
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/** Pause between two captures of the mirrored window (~12 frames/s: enough for a demo, light on the CPU). */
private const val MirrorFrameIntervalMs = 80L

/**
 * Demo mode's overlay button (Main.kt, on every 2D screen while the viewer's 3D display is
 * another screen): starts/stops "Duplicate on 3D screen". Round, on a filled circle - the primary
 * color while duplicating, so it's obvious the 3D screen is showing this window.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DuplicateOn3DScreenButton(active: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(
        if (active) Res.string.duplicate_on_3d_screen_stop_label else Res.string.welcome_duplicate_on_3d_screen_label,
    )
    TooltipArea(
        tooltip = {
            Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                Text(
                    label,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        },
        tooltipPlacement = TooltipPlacement.ComponentRect(alignment = Alignment.CenterEnd, offset = DpOffset(8.dp, 0.dp)),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (active) Icons.Filled.StopScreenShare else Icons.Filled.ScreenShare,
                contentDescription = label,
                tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** One capture: the window's pixels and where the mouse is in it (fractions of its size, null when outside). */
private class MirrorFrame(val image: ImageBitmap, val cursor: Offset?)

/**
 * Demo mode's "Duplicate on 3D screen" (see Main.kt's idle window): a live copy of [source] (the
 * 2D app window) for the 3D display, with no depth - the same picture in both eye-halves, each
 * squeezed to half width so the 3D monitor's 2x stretch per eye restores its proportions.
 *
 * Captured from the screen (java.awt.Robot) rather than re-rendered, so whatever covers the app
 * window there (its dialogs, the native file chooser) is mirrored too. The mouse pointer, which
 * Robot never captures, is drawn back on top. Captures only while [active]; the last frame stays
 * up meanwhile. Shows [fallback] until the first frame, or for good if capturing is impossible.
 * Never throws.
 */
@Composable
fun DemoMirrorScreen(source: () -> java.awt.Window?, active: Boolean, fallback: @Composable () -> Unit) {
    var frame by remember { mutableStateOf<MirrorFrame?>(null) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val robot = runCatching { java.awt.Robot() }.getOrNull() ?: return@LaunchedEffect
        while (true) {
            val captured = withContext(Dispatchers.IO) { capture(robot, source()) }
            if (captured != null) frame = captured
            delay(MirrorFrameIntervalMs.milliseconds)
        }
    }
    val current = frame
    if (current == null) {
        fallback()
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Fitted to the whole screen's shape (what each eye sees once its half is stretched 2x),
            // then each copy squeezed to half that width.
            val aspect = current.image.width.toFloat() / current.image.height.coerceAtLeast(1)
            val fitWidth = minOf(maxWidth, maxHeight * aspect)
            val fitHeight = fitWidth / aspect
            Row(Modifier.fillMaxSize()) {
                repeat(2) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(fitWidth / 2, fitHeight)) {
                            Image(
                                bitmap = current.image,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                filterQuality = FilterQuality.Medium,
                                modifier = Modifier.fillMaxSize(),
                            )
                            current.cursor?.let { MirrorCursor(it) }
                        }
                    }
                }
            }
        }
    }
}

/** An arrow pointer at [at] (fractions of the copy), squeezed to half width like the copy itself. */
@Composable
private fun MirrorCursor(at: Offset) {
    Canvas(Modifier.fillMaxSize()) {
        val h = size.height * 0.03f
        // The path spans 1.1w across: a usual arrow is ~0.6h wide, halved here so it reads right once stretched 2x.
        val w = h * 0.28f
        val tip = Offset(at.x * size.width, at.y * size.height)
        val path = Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(tip.x, tip.y + h)
            lineTo(tip.x + w * 0.4f, tip.y + h * 0.75f)
            lineTo(tip.x + w * 0.65f, tip.y + h * 1.05f)
            lineTo(tip.x + w * 0.85f, tip.y + h * 0.95f)
            lineTo(tip.x + w * 0.6f, tip.y + h * 0.68f)
            lineTo(tip.x + w * 1.1f, tip.y + h * 0.68f)
            close()
        }
        drawPath(path, Color.White)
        drawPath(path, Color.Black, style = Stroke(width = (h * 0.06f).coerceAtLeast(1f)))
    }
}

/** Grabs [window]'s area of the screen; null when it can't (no window, minimized, capture refused). */
private fun capture(robot: java.awt.Robot, window: java.awt.Window?): MirrorFrame? = try {
    if (window == null || !window.isShowing) {
        null
    } else if (window is java.awt.Frame && (window.extendedState and java.awt.Frame.ICONIFIED) != 0) {
        null
    } else {
        val bounds = java.awt.Rectangle(window.locationOnScreen, window.size)
        if (bounds.width <= 0 || bounds.height <= 0) {
            null
        } else {
            // The largest variant is the screen's real pixels (the plain capture is downscaled to
            // AWT's user-space size on a scaled display, blurring text).
            val image = robot.createMultiResolutionScreenCapture(bounds).resolutionVariants
                .maxByOrNull { it.getWidth(null) } as? java.awt.image.BufferedImage
            if (image == null) {
                null
            } else {
                val pointer = java.awt.MouseInfo.getPointerInfo()?.location
                val cursor = pointer?.takeIf { bounds.contains(it) }?.let {
                    Offset((it.x - bounds.x).toFloat() / bounds.width, (it.y - bounds.y).toFloat() / bounds.height)
                }
                MirrorFrame(image.toComposeImageBitmap(), cursor)
            }
        }
    }
} catch (e: Exception) {
    // IllegalComponentStateException (window just hidden), SecurityException, a refused capture...
    null
}
