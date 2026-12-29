package fr.camera3d.camera.shared

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import fr.camera3d.camera.feature_camera.video.VideoNaming

enum class EyeSide { LEFT, RIGHT }

enum class StereoDeleteKind {
    /** First frames photo of a stereo video: each eye is already a file, the kept one is just not deleted. */
    VIDEO,
    /** Unedited side-by-side photo: the kept eye must first be saved as a 2D photo. */
    RAW_PHOTO,
    /** Nothing to keep: a plain confirmation is enough. */
    PLAIN,
}

/**
 * What deleting the photo [filename] involves, for a photo as well as for a stereo video (whose 3 files are named by
 * VideoNaming): which eyes the user may keep, and which files go. [videos]: the videos that exist, by eye.
 */
data class StereoDelete(val filename: String, val kind: StereoDeleteKind, val videos: Map<EyeSide, String> = emptyMap()) {
    val keepableEyes: Set<EyeSide>
        get() = when (kind) {
            StereoDeleteKind.VIDEO -> videos.keys
            StereoDeleteKind.RAW_PHOTO -> EyeSide.entries.toSet()
            StereoDeleteKind.PLAIN -> emptySet()
        }

    /** Names of the left and right videos to delete, without the ones to [keep]. */
    fun videosToDelete(keep: Set<EyeSide>): List<String> = videos.filterKeys { it !in keep }.values.toList()

    /**
     * Names of the files to delete, in this order, stopping at the first failure: [filename] is the last one, so that
     * it still stands for the videos that couldn't be deleted.
     */
    fun filesToDelete(keep: EyeSide?): List<String> = videosToDelete(setOfNotNull(keep)) + filename

    companion object {
        /** @param exists whether a file of this name is in the folder of [filename] */
        fun of(filename: String, isRawPhoto: Boolean, exists: (String) -> Boolean): StereoDelete {
            val videos = EyeSide.entries.zip(VideoNaming.eyeVideoNames(filename)).filter { exists(it.second) }.toMap()
            val kind = when {
                videos.isNotEmpty() -> StereoDeleteKind.VIDEO
                isRawPhoto -> StereoDeleteKind.RAW_PHOTO
                else -> StereoDeleteKind.PLAIN
            }
            return StereoDelete(filename, kind, videos)
        }
    }
}
