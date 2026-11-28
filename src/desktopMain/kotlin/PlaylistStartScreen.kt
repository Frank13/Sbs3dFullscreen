
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.playlist_play_button
import sbs3dViewer.resources.playlist_title_slide_hint

// Just in front of the screen glass, like InfoPanel's HUD and the 3D cursor's own default depth.
private const val PlaylistStartShiftPercent = -0.01f

/**
 * Shown before an automated playlist's title slide (see AppViewModel.awaitingPlaylistStart): a
 * black screen with a round Play button, so the 3D monitor has time to switch into 3D before the
 * title slide's timer (and so the whole slideshow) starts. Play, Space or Right starts it (see
 * AppViewModel.startPlaylist). [showPlayButton] is false while the 2D remote control window is
 * shown (Main.kt's remoteControlBounds): the Play button lives there instead and this stays black.
 * The button is duplicated per eye-half at [PlaylistStartShiftPercent], like every other overlay.
 */
@Composable
fun PlaylistStartScreen(showPlayButton: Boolean, shrinkControls: Boolean, onPlay: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Stereo3DCursorHost(shrinkControls = shrinkControls) {
            if (!showPlayButton) return@Stereo3DCursorHost
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val halfWidth = maxWidth / 2
                Row(Modifier.fillMaxSize()) {
                    PlayButtonHalf(Modifier.fillMaxSize().weight(1f), halfWidth, shiftSign = -1f, shrinkControls, onPlay) // left
                    PlayButtonHalf(Modifier.fillMaxSize().weight(1f), halfWidth, shiftSign = 1f, shrinkControls, onPlay) // right
                }
            }
        }
    }
}

/** One eye-half's copy of the Play button + hint. @param shiftSign -1f for the left half, 1f for the right one. */
@Composable
private fun PlayButtonHalf(modifier: Modifier, halfWidth: Dp, shiftSign: Float, shrinkControls: Boolean, onPlay: () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .offset(x = halfWidth * PlaylistStartShiftPercent * shiftSign / 2)
                .shrinkHorizontally(shrinkControls, TransformOrigin(0.5f, 0.5f))
                .cursor3DDepthTarget(PlaylistStartShiftPercent),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .focusProperties { canFocus = false }
                    .clickable(onClick = onPlay)
                    .cursor3DClickTarget(onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = stringResource(Res.string.playlist_play_button),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(80.dp),
                )
            }
            Text(stringResource(Res.string.playlist_title_slide_hint), color = Color.White, fontSize = 20.sp)
        }
    }
}
