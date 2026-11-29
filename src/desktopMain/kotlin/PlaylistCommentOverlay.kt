import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.feature_playlists.ui.ComposableStyledPositionedText
import fr.camera3d.camera.feature_playlists.ui.parseHexColor

/** Font size of a comment without a style (PlaylistItem.commentStyle == null), as on CameraSync3D's beamer. */
private const val LegacyCommentFontSizeSp = 30

/**
 * The comment of a playlist photo, drawn over it once per eye-half, the two copies shifted apart by the
 * item's commentZPercent (see CLAUDE.md's depth-shift convention) - the desktop counterpart of
 * CameraSync3D's ComposableBeamerSlide legend:
 * - with a [PlaylistItem.commentStyle]: font/color/background/position from that style, positioned in each
 *   half by the shared ComposableStyledPositionedText, like the title slide;
 * - without one (playlists created before comment styles): the legacy look, bottom centered, in
 *   commentColor (white by default) on a dark gray background.
 */
@Composable
fun PlaylistCommentOverlay(item: PlaylistItem) {
    val comment = item.comment
    if (comment.isBlank()) return // a background box would otherwise be drawn with no text
    val style = item.commentStyle
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val shift = maxWidth / 2 * (item.commentZPercent / 100f)
        Row(Modifier.fillMaxSize()) {
            for (eyeShift in listOf(-shift / 2, shift / 2)) { // left half, then right half
                Box(Modifier.weight(1f).fillMaxSize().clipToBounds()) {
                    if (style != null) {
                        ComposableStyledPositionedText(style, extraShiftDp = eyeShift) { textStyle, modifier ->
                            Text(comment, style = textStyle, modifier = modifier)
                        }
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Text(
                                comment,
                                fontSize = LegacyCommentFontSizeSp.sp,
                                color = legacyCommentColor(item.commentColor),
                                modifier = Modifier.offset(x = eyeShift).background(Color.DarkGray),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The legacy commentColor: a "#RRGGBB"/"#AARRGGBB" hex, or one of the color names Android's
 * String.toColorInt() (used by CameraSync3D for this field) also accepts; white otherwise.
 */
private fun legacyCommentColor(value: String): Color {
    val named = when (value.trim().lowercase()) {
        "black" -> Color.Black
        "darkgray", "darkgrey" -> Color(0xFF444444)
        "gray", "grey" -> Color(0xFF888888)
        "lightgray", "lightgrey" -> Color(0xFFCCCCCC)
        "white" -> Color.White
        "red" -> Color.Red
        "green" -> Color.Green
        "blue" -> Color.Blue
        "yellow" -> Color.Yellow
        "cyan", "aqua" -> Color.Cyan
        "magenta", "fuchsia" -> Color.Magenta
        "lime" -> Color(0xFF00FF00)
        "maroon" -> Color(0xFF800000)
        "navy" -> Color(0xFF000080)
        "olive" -> Color(0xFF808000)
        "purple" -> Color(0xFF800080)
        "silver" -> Color(0xFFC0C0C0)
        "teal" -> Color(0xFF008080)
        else -> null
    }
    return named ?: parseHexColor(value.trim(), Color.White)
}
