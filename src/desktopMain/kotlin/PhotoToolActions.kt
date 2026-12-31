import fr.camera3d.camera.feature_edit.colormatch.ColorMatchReference
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptions

/**
 * Every callback of the per-photo edit tools (auto-align/correct zoom, manual and click align, crop,
 * spot stereo issues, delete), grouped so Main.kt -> ImageScreen -> InfoPanel -> InfoPanelHalf ->
 * AlignButtonsRow pass one object down instead of re-threading ~20 positional lambdas through each
 * level. A data class so InfoPanel can [copy] it with the submenu-collapsing variants of
 * [onStartManualAlign]/[onStartClickAlign]. Defaults to no-ops, like the individual parameters it
 * replaces, so previews/screenshot tests only pass what they need.
 */
data class PhotoToolActions(
    // AlignKind.VERTICAL or HOMOGRAPHY - the "Auto Align" dropdown's two choices (AFFINE is onCorrectZoom).
    val onAutoAlign: (AlignKind) -> Unit = {},
    val onCorrectZoom: () -> Unit = {},
    // "Match colors" dropdown: the eye whose colors are kept.
    val onMatchColors: (ColorMatchReference) -> Unit = {},
    /** The "Merge and align videos" button, for the first frames photo of a stereo video: set by InfoPanel itself, to open the options panel. */
    val onAlignVideo: () -> Unit = {},
    /** The "Set the stereoscopic window" button: set by InfoPanel itself, to open the dialog. */
    val onSetStereoWindow: () -> Unit = {},
    /** Start button of the "Merge and align videos" panel: aligns with the last chosen options. onEnd is called once the alignment is over, whatever its outcome. */
    val onStartVideoAlign: (onEnd: () -> Unit) -> Unit = {},
    val onVideoAlignOptionsChosen: (VideoAlignOptions) -> Unit = {},
    val onCancelVideoAlign: () -> Unit = {},
    val onSaveAligned: () -> Unit = {},
    val onCancelAligned: () -> Unit = {},
    val onStartManualAlign: () -> Unit = {},
    val onCancelManualAlign: () -> Unit = {},
    val onSaveManualAlign: () -> Unit = {},
    val onStartCrop: () -> Unit = {},
    val onCropRectFinalized: (CropRectFraction) -> Unit = {},
    val onCropRatioChosen: (ratio: CropRatio, eyeAspect: Float) -> Unit = { _, _ -> },
    val onToggleCropPreview: () -> Unit = {},
    val onCancelCrop: () -> Unit = {},
    val onSaveCrop: () -> Unit = {},
    val onStartSpotIssues: () -> Unit = {},
    val onSpotIssueRectAdded: (IssueRectFraction) -> Unit = {},
    val onCancelSpotIssues: () -> Unit = {},
    val onSaveSpotIssues: () -> Unit = {},
    val onStartClickAlign: () -> Unit = {},
    val onClickAlignPointSet: (isLeft: Boolean, PointFraction) -> Unit = { _, _ -> },
    val onCancelClickAlign: () -> Unit = {},
    val onSaveClickAlign: () -> Unit = {},
    val onRequestClickAlignPreview: () -> Unit = {},
    val onStartCopyFromImage: (CopyDirection) -> Unit = {},
    val onCopyAlignPointSet: (isLeft: Boolean, PointFraction) -> Unit = { _, _ -> },
    val onCopyPaintStroke: (eyeWidth: Int, eyeHeight: Int, from: PointFraction?, to: PointFraction) -> Unit = { _, _, _, _ -> },
    val onScaleCopyBrush: (factor: Float, eyeHeight: Int) -> Unit = { _, _ -> },
    val onCopyBrushChosen: (CopyBrush) -> Unit = {},
    val onCopyBrushRadiusChosen: (radius: Float, eyeHeight: Int) -> Unit = { _, _ -> },
    val onSwitchCopyDirection: () -> Unit = {},
    val onCopy3DOffChosen: (Boolean) -> Unit = {},
    val onNewCopyAlignment: () -> Unit = {},
    val onNewCopyAlignmentConfirmed: (keepPainting: Boolean) -> Unit = {},
    val onNewCopyAlignmentDismissed: () -> Unit = {},
    val onUndoCopy: () -> Unit = {},
    val onCopyExitDismissed: () -> Unit = {},
    val onCancelCopyFromImage: () -> Unit = {},
    val onSaveCopyFromImage: () -> Unit = {},
    // Asks for confirmation first (see DeletePhotoDialog); the three below are its choices.
    val onDeleteRequest: () -> Unit = {},
    val onDeleteCurrentImage: () -> Unit = {},
    val onDeleteKeepingLeft: () -> Unit = {},
    val onDeleteKeepingRight: () -> Unit = {},
)

/**
 * Read-only snapshot of which edit tool is active and whether it has something to save - what
 * InfoPanel's AlignButtonsRow needs to decide which buttons to show/enable. Built by ImageScreen
 * from PhotoToolsState's values (see AppViewModel.photoTools).
 */
data class PhotoToolsUiState(
    val hasAlignedPreview: Boolean = false,
    val isAligning: Boolean = false,
    val manualAlignMode: Boolean = false,
    val hasManualOffset: Boolean = false,
    val cropMode: Boolean = false,
    val hasCropRect: Boolean = false,
    val spotIssuesMode: Boolean = false,
    val hasSpotIssueRects: Boolean = false,
    val clickAlignMode: Boolean = false,
    val hasClickAlignPoints: Boolean = false,
    val copyFromImageMode: Boolean = false,
    // Something was painted, with the current alignment or a previous one: can be saved or undone.
    val hasCopyPainting: Boolean = false,
    // The photo couldn't be decoded (0-byte/corrupt/offline OneDrive file - see ImageScreen's
    // decodeFailed): every edit tool would only fail on it, so only Delete is offered.
    val photoUnreadable: Boolean = false,
    // The photo is the first frames of a stereo video whose left and right videos are both there (set by InfoPanel).
    val hasEyeVideos: Boolean = false,
    // An aligned video, not a photo (set by InfoPanel): it can only be deleted.
    val isAlignedVideo: Boolean = false,
    // 0..1 while a video is being aligned in the background (this one or another one), null otherwise.
    val videoAlignProgress: Float? = null,
    val videoAlignOptions: VideoAlignOptions = VideoAlignOptions(),
) {
    /** Whether the photo edit tools (not Delete) are offered. */
    val canEdit: Boolean get() = !photoUnreadable && !hasEyeVideos && !isAlignedVideo

    /** True while any tool owns the panel (only its Cancel/Save pair shows). */
    val anyToolActive: Boolean get() = manualAlignMode || cropMode || spotIssuesMode || clickAlignMode || copyFromImageMode || hasAlignedPreview
}
