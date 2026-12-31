import fr.camera3d.camera.feature_edit.colormatch.ColorMatchReference
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

/**
 * The three mutually-exclusive per-photo edit tools (manual align, crop, "spot stereo issues")
 * plus the auto-align/correct-zoom preview - all state that's local to whichever photo is
 * currently on screen in ImageView, owned by AppViewModel as `photoTools`. Pulled out of
 * AppViewModel because every navigation method (onFilesChosen, showNextImage,
 * showPreviousImage, ...) had to remember to reset all four pieces of state separately;
 * [resetAll] is the one call each of them needs now, and the mutual-exclusion guard the three
 * start*() functions used to repeat individually is centralized in [anyToolActive].
 */
class PhotoToolsState {
    // Ephemeral auto-align/correct-zoom result for the current image only (not persisted to
    // disk) - see AppViewModel.applyAlignedPreview.
    var alignedPreview by mutableStateOf<ImageBitmap?>(null)
        private set

    // Depth alignedPreview is to be shown at, null for the one of the photo. Only meaningful along with it.
    var alignedStereoWindowPercent by mutableStateOf<Double?>(null)
        private set

    // Which algorithm produced alignedPreview - needed so Save knows what to redo against the
    // original file (see AppViewModel.performSaveAligned).
    var pendingAlignKind by mutableStateOf<AlignKind?>(null)
        private set

    // Set instead of pendingAlignKind when alignedPreview comes from the "Match colors" tool: the eye
    // whose colors are kept, so Save redoes the matching against the original file (see
    // AppViewModel.performSaveAligned).
    var pendingColorMatch by mutableStateOf<ColorMatchReference?>(null)
        private set

    // True while the user is nudging the right eye-half with arrow keys (see Main.kt's
    // onPreviewKeyEvent and startManualAlign below) - drives AlignButtonsRow's Cancel/Save pair and
    // locks out the auto-align buttons/other keyboard shortcuts so the two pipelines can't mix.
    var manualAlignMode by mutableStateOf(false)
        private set

    // Accumulated offset applied to the right half only - a fraction of the eye-half's
    // width(X)/height(Y), resolution independent, same idiom as CropRectFraction (see
    // ImageScreen.kt's StereoImage, which multiplies this by the actual bitmap size for the live
    // preview crop, and ManualAlign.saveManualAlign, which does the same against the full-res file).
    var manualAlignOffsetX by mutableStateOf(0f)
        private set
    var manualAlignOffsetY by mutableStateOf(0f)
        private set

    // True while the crop tool is active for the current photo (see Exif3dInfoPanel's Crop
    // button) - from the click on "Crop" until Cancel/Save, covering the drag-to-draw phase
    // (cropRect still null), its adjustment once drawn, and its preview (cropPreview). Mirrors
    // manualAlignMode's role of locking out the other tools/navigation while active - see Main.kt's
    // onPreviewKeyEvent.
    var cropMode by mutableStateOf(false)
        private set

    // The crop rectangle drawn so far (fraction of one eye-half's width/height, resolution
    // independent - see CropRectFraction), set each time the user releases a drag
    // that draws, resizes or moves it (ImageScreen's onRectDragEnd). Null until then - CropRatioPicker's
    // Preview and AlignButtonsRow's Save buttons are only enabled once non-null.
    var cropRect by mutableStateOf<CropRectFraction?>(null)
        private set

    // Only the crop area is shown, as it will be saved, instead of the whole photo with its handles:
    // toggled by CropRatioPicker's Preview button and the Enter key.
    var cropPreview by mutableStateOf(false)
        private set

    // The rectangle as last drawn or adjusted: cropRect is refitted inside it when the ratio is changed, so trying several ratios doesn't shrink the crop area each time.
    private var drawnCropRect: CropRectFraction? = null

    // Chosen in CropRatioPicker. Deliberately not cleared by resetAll, so it survives across photos.
    var cropRatio by mutableStateOf(CropRatio.FREE)
        private set

    // True while the "Spot stereo issues" tool is active for the current photo (see
    // Exif3dInfoPanel's "Spot stereo issues" button) - from the click until Cancel/Save. Unlike
    // cropMode, multiple rectangles can be drawn while this stays true (see spotIssueRects) rather
    // than the tool locking into a review-only phase after the first one - see Main.kt's
    // onPreviewKeyEvent for the same lock-out-other-tools treatment as manualAlignMode/cropMode.
    var spotIssuesMode by mutableStateOf(false)
        private set

    // Rectangles drawn so far (fraction of one eye-half's width/height, resolution independent -
    // see IssueRectFraction), appended to in ImageScreen's onSpotIssueDragEnd. Drives both
    // ImageScreen's preview overlay and AlignButtonsRow's Save button (only enabled once non-empty).
    var spotIssueRects by mutableStateOf<List<IssueRectFraction>>(emptyList())
        private set

    // True while the "click matching points" manual-align variant is active (see
    // AlignButtonsRow's "Manual Align" submenu) - from the click on "Click matching points" until
    // Cancel/Save, same lock-out-other-tools treatment as manualAlignMode/cropMode/spotIssuesMode.
    var clickAlignMode by mutableStateOf(false)
        private set

    // The point clicked so far on each eye-half (fraction of that eye-half's own width/height -
    // see PointFraction), set/overwritten in setClickAlignPoint. Null until that half has been
    // clicked at least once. Drives both the pink-crosshair overlay and AlignButtonsRow's Save
    // button (only enabled once both are non-null).
    var clickAlignLeftPoint by mutableStateOf<PointFraction?>(null)
        private set
    var clickAlignRightPoint by mutableStateOf<PointFraction?>(null)
        private set

    // True while Shift is held during clickAlignMode (see Main.kt's onPreviewKeyEvent) - drives
    // ImageScreen's Shift-held alignment preview (see ClickAlign.Preview).
    var clickAlignPreviewActive by mutableStateOf(false)
        private set

    // The last computed Shift-preview (see AppViewModel.refreshClickAlignPreview) - null until
    // both points are set and a preview has actually been requested/computed.
    var clickAlignPreview by mutableStateOf<ClickAlign.Preview?>(null)
        private set

    // Non-null while the "Copy from image" tool is active (see AlignButtonsRow's "Copy from image"
    // submenu and CopyFromImage.kt) - from the submenu choice until Cancel/Save, same
    // lock-out-other-tools treatment as clickAlignMode. Its first phase reuses the click-align
    // points below (copyAlignLeftPoint/RightPoint); once both are set, the tool switches to painting.
    var copyDirection by mutableStateOf<CopyDirection?>(null)
        private set
    var copyAlignLeftPoint by mutableStateOf<PointFraction?>(null)
        private set
    var copyAlignRightPoint by mutableStateOf<PointFraction?>(null)
        private set

    // Created on the first brush stroke (its size depends on the decoded photo) - see paintCopyStroke.
    var copyMask by mutableStateOf<CopyFromImageMask?>(null)
        private set

    // Confirmed paintings, one per previous alignment, oldest first - the restore points undoCopy goes
    // back through. The current alignment's own painting (copyMask) isn't in there yet.
    var copyLayers by mutableStateOf<List<CopyLayer>>(emptyList())
        private set

    // True while the user is asked to confirm or discard copyMask before making a new alignment.
    var copyRealignPrompt by mutableStateOf(false)
        private set

    // True from Escape or Backspace until the user saves, ignores or resumes the painting: ImageScreen
    // then shows the plain result (in 3D under "3D mode"), whatever layout was being used.
    var copyExitPrompt by mutableStateOf(false)
        private set

    // True while Shift is held during the painting phase (see Main.kt's onPreviewKeyEvent): the
    // view temporarily drops the alignment to show the photo as it will be saved.
    var copyUnalignedPreview by mutableStateOf(false)
        private set

    // Brush radius as a fraction of the eye-half's height, changed with the mouse wheel while the
    // tool is active. Deliberately not cleared by resetAll, so the chosen size survives across photos.
    var copyBrushRadius by mutableStateOf(0.04f)
        private set

    // Chosen in CopyBrushPicker. Survives across photos like copyBrushRadius.
    var copyBrush by mutableStateOf(CopyBrush.SOFT)
        private set

    // CopyBrushPicker's 3D button, off each time an alignment is completed: while true (and only for the current use of the tool - cleared by
    // resetAll), painting happens on a flat [left | right] pair shown identically in both halves of the
    // 3D display, like when picking the points, instead of on the fused 3D photo.
    var copy3DOff by mutableStateOf(false)
        private set

    val copyFromImageMode: Boolean get() = copyDirection != null

    /** True once both alignment points are set - the "Copy from image" tool then paints instead of placing points. */
    val copyPaintingPhase: Boolean get() = copyFromImageMode && copyAlignLeftPoint != null && copyAlignRightPoint != null

    /** Everything painted so far, confirmed or not - what Save writes. Empty = nothing to save or undo. */
    val allCopyLayers: List<CopyLayer> get() {
        val left = copyAlignLeftPoint
        val right = copyAlignRightPoint
        val mask = copyMask
        val direction = copyDirection
        return if (left != null && right != null && mask != null && direction != null && !mask.isEmpty) {
            copyLayers + CopyLayer(left, right, mask, direction)
        } else {
            copyLayers
        }
    }

    /** The mutual-exclusion guard [startManualAlign]/[startCrop]/[startSpotIssues]/[startClickAlign]/[startCopyFromImage] all share. */
    val anyToolActive: Boolean get() = manualAlignMode || cropMode || spotIssuesMode || clickAlignMode || copyFromImageMode

    /** Clears every tool's pending state - called on every navigation so nothing carries over onto a different photo. */
    fun resetAll() {
        alignedPreview = null
        pendingAlignKind = null
        pendingColorMatch = null
        manualAlignMode = false
        manualAlignOffsetX = 0f
        manualAlignOffsetY = 0f
        cropMode = false
        cropRect = null
        drawnCropRect = null
        cropPreview = false
        spotIssuesMode = false
        spotIssueRects = emptyList()
        clickAlignMode = false
        clickAlignLeftPoint = null
        clickAlignRightPoint = null
        clickAlignPreviewActive = false
        clickAlignPreview = null
        copyDirection = null
        copyAlignLeftPoint = null
        copyAlignRightPoint = null
        copyMask = null
        copyLayers = emptyList()
        copyRealignPrompt = false
        copyExitPrompt = false
        copyUnalignedPreview = false
        copy3DOff = false
    }

    /** Applies a finished auto-align/correct-zoom attempt's result - see AppViewModel.performAutoAlign. */
    fun applyAlignedPreview(result: AutoAlign.AutoAlignResult?, kind: AlignKind?) {
        alignedPreview = result?.bitmap
        alignedStereoWindowPercent = result?.stereoWindowPercent
        pendingAlignKind = if (result != null) kind else null
        pendingColorMatch = null
    }

    /** Applies a finished "Match colors" attempt's result - see AppViewModel.performColorMatch. */
    fun applyColorMatchPreview(bitmap: ImageBitmap?, reference: ColorMatchReference) {
        alignedPreview = bitmap
        alignedStereoWindowPercent = null
        pendingAlignKind = null
        pendingColorMatch = if (bitmap != null) reference else null
    }

    /** Discards the pending auto-align/correct-zoom preview without touching disk - same shape as
     *  [cancelManualAlign]/[cancelCrop]/[cancelSpotIssues]/[cancelClickAlign]. */
    fun cancelAlignedPreview() = resetAll()

    /** Enters manual-align mode for the currently shown photo - see Main.kt's arrow-key handling. */
    fun startManualAlign() {
        if (anyToolActive) return
        alignedPreview = null
        pendingAlignKind = null
        manualAlignMode = true
        manualAlignOffsetX = 0f
        manualAlignOffsetY = 0f
    }

    /** Adds a fractional delta to the pending manual-align offset - see Main.kt's tick loop. */
    fun nudgeManualAlign(dx: Float, dy: Float) {
        if (!manualAlignMode) return
        manualAlignOffsetX += dx
        manualAlignOffsetY += dy
    }

    /** Discards the pending manual-align offset without touching disk. */
    fun cancelManualAlign() = resetAll()

    /** Enters crop mode for the currently shown photo - see Exif3dInfoPanel's Crop button. */
    fun startCrop() {
        if (anyToolActive) return
        alignedPreview = null
        pendingAlignKind = null
        cropMode = true
        cropRect = null
        drawnCropRect = null
        cropPreview = false
    }

    /** Records the rectangle drawn, resized or moved in ImageScreen's onRectDragEnd. */
    fun finalizeCropRect(rect: CropRectFraction) {
        if (!cropMode) return
        cropRect = rect
        drawnCropRect = rect
    }

    /** Preview button/Enter key - see [cropPreview]. Nothing to preview until a rectangle is drawn. */
    fun toggleCropPreview() {
        if (!cropMode || cropRect == null) return
        cropPreview = !cropPreview
    }

    /** CropRatioPicker's choice, also applied to the rectangle already drawn, if any - see [fitToRatio] for [eyeAspect]. */
    fun chooseCropRatio(ratio: CropRatio, eyeAspect: Float) {
        if (!cropMode) return
        cropRatio = ratio
        cropRect = drawnCropRect?.fitToRatio(ratio, eyeAspect)
    }

    /** Discards the crop tool (drawn rectangle or not) without touching disk. */
    fun cancelCrop() = resetAll()

    /** Enters "spot stereo issues" mode for the currently shown photo - see Exif3dInfoPanel's button. */
    fun startSpotIssues() {
        if (anyToolActive) return
        alignedPreview = null
        pendingAlignKind = null
        spotIssuesMode = true
        spotIssueRects = emptyList()
    }

    /** Appends one rectangle drawn in ImageScreen's onSpotIssueDragEnd - the tool stays active so
     *  further rectangles can be drawn, unlike [finalizeCropRect]'s single rectangle. */
    fun addSpotIssueRect(rect: IssueRectFraction) {
        if (!spotIssuesMode) return
        spotIssueRects = spotIssueRects + rect
    }

    /** Discards the "spot stereo issues" tool (drawn rectangles or not) without touching disk. */
    fun cancelSpotIssues() = resetAll()

    /** Enters "click matching points" mode for the currently shown photo - see AlignButtonsRow's "Manual Align" submenu. */
    fun startClickAlign() {
        if (anyToolActive) return
        alignedPreview = null
        pendingAlignKind = null
        clickAlignMode = true
        clickAlignLeftPoint = null
        clickAlignRightPoint = null
        clickAlignPreviewActive = false
        clickAlignPreview = null
    }

    /** Records/moves the point for whichever eye-half was clicked - see ImageScreen's onRawClick
     *  wiring. Always overwrites, so re-clicking a half simply moves that half's point. */
    fun setClickAlignPoint(isLeft: Boolean, point: PointFraction) {
        if (!clickAlignMode) return
        if (isLeft) clickAlignLeftPoint = point else clickAlignRightPoint = point
    }

    /** Discards the click-align tool (points placed or not) without touching disk. */
    fun cancelClickAlign() = resetAll()

    /** Toggled by Main.kt's onPreviewKeyEvent while Shift is held during clickAlignMode. */
    fun updateClickAlignPreviewActive(active: Boolean) {
        clickAlignPreviewActive = active
    }

    /** Set by AppViewModel.refreshClickAlignPreview once the Shift-held preview has been computed. */
    fun applyClickAlignPreview(preview: ClickAlign.Preview?) {
        clickAlignPreview = preview
    }

    /** Enters the "Copy from image" tool for the currently shown photo - see AlignButtonsRow's "Copy from image" submenu. */
    fun startCopyFromImage(direction: CopyDirection) {
        if (anyToolActive) return
        alignedPreview = null
        pendingAlignKind = null
        copyDirection = direction
        copyAlignLeftPoint = null
        copyAlignRightPoint = null
        copyMask = null
        copyLayers = emptyList()
        copyRealignPrompt = false
        copyExitPrompt = false
        copyUnalignedPreview = false
        copy3DOff = false
    }

    /** Back to picking points - asking first (see [copyRealignPrompt]) if something was painted with the current ones. */
    fun requestNewCopyAlignment() {
        if (!copyPaintingPhase) return
        if (copyMask?.isEmpty != false) {
            startNewCopyAlignment(keepPainting = false)
            return
        }
        copyRealignPrompt = true
        // Shift's key-up would go to the dialog instead, leaving the preview stuck.
        copyUnalignedPreview = false
    }

    /** Back to picking points; what was painted with the current ones becomes a restore point, or is discarded. */
    fun startNewCopyAlignment(keepPainting: Boolean) {
        if (!copyPaintingPhase) return
        if (keepPainting) copyLayers = allCopyLayers
        copyRealignPrompt = false
        copyAlignLeftPoint = null
        copyAlignRightPoint = null
        copyMask = null
        copyUnalignedPreview = false
    }

    /** Keeps painting with the current alignment. */
    fun dismissCopyRealignPrompt() {
        copyRealignPrompt = false
    }

    /**
     * Goes back to the previous restore point: drops what was painted since the last one or, if there
     * is nothing, the last confirmed painting, whose alignment is then current again. Down to the original photo.
     */
    fun undoCopy() {
        if (!copyFromImageMode || copyRealignPrompt) return
        if (copyMask?.isEmpty == false) {
            copyMask = null
            return
        }
        val last = copyLayers.lastOrNull() ?: return
        copyLayers = copyLayers.dropLast(1)
        copyAlignLeftPoint = last.left
        copyAlignRightPoint = last.right
        copyDirection = last.direction
        copyMask = null
    }

    /**
     * CopyBrushPicker's side button: the other eye-half is painted from now on, read from the one painted so far. What
     * was painted with the current side becomes a restore point (each [CopyLayer] keeps its own side), and the
     * alignment is kept: the same two points line both eyes up whichever way the copy goes.
     */
    fun switchCopyDirection() {
        val direction = copyDirection ?: return
        if (copyRealignPrompt || copyExitPrompt) return
        if (copyMask?.isEmpty == false) copyLayers = allCopyLayers
        copyMask = null
        copyDirection = if (direction == CopyDirection.LEFT_TO_RIGHT) CopyDirection.RIGHT_TO_LEFT else CopyDirection.LEFT_TO_RIGHT
    }

    /** Records/moves an alignment point during the tool's first phase - same overwrite semantics as [setClickAlignPoint]. */
    fun setCopyAlignPoint(isLeft: Boolean, point: PointFraction) {
        if (!copyFromImageMode || copyPaintingPhase) return
        if (isLeft) copyAlignLeftPoint = point else copyAlignRightPoint = point
        // Painting starts on the flat layout the points were just picked on; the picker's button turns 3D on.
        if (copyPaintingPhase) copy3DOff = true
    }

    /** Paints one brush segment into the target eye-half's mask - see CopyFromImageMask.stamp. */
    fun paintCopyStroke(eyeWidth: Int, eyeHeight: Int, from: PointFraction?, to: PointFraction) {
        if (!copyPaintingPhase) return
        val mask = copyMask ?: CopyFromImageMask(eyeWidth, eyeHeight).also { copyMask = it }
        mask.stamp(from, to, copyBrushRadius, copyBrush)
    }

    /** Picks the brush used by the next strokes; what's already painted is unchanged. */
    fun chooseCopyBrush(brush: CopyBrush) {
        copyBrush = brush
    }

    /** Turns 3D off/back on while the "Copy from image" tool is active - see [copy3DOff]. */
    fun chooseCopy3DOff(off: Boolean) {
        copy3DOff = off && copyFromImageMode
    }

    /** Mouse-wheel brush resizing: [factor] > 1 grows the brush. [eyeHeight] sets the smallest size, see minCopyBrushRadius. */
    fun scaleCopyBrush(factor: Float, eyeHeight: Int) {
        chooseCopyBrushRadius(copyBrushRadius * factor, eyeHeight)
    }

    /** CopyBrushPicker's size slider - same limits as the mouse wheel. */
    fun chooseCopyBrushRadius(radius: Float, eyeHeight: Int) {
        copyBrushRadius = radius.coerceIn(minCopyBrushRadius(eyeHeight), MaxCopyBrushRadius)
    }

    /** Toggled by Main.kt's onPreviewKeyEvent while Shift is held during the painting phase. */
    fun updateCopyUnalignedPreview(active: Boolean) {
        copyUnalignedPreview = active
    }

    /** Leaves the tool - asking first (see [copyExitPrompt]) if something was painted, confirmed or not. */
    fun requestExitCopyFromImage() {
        if (!copyFromImageMode) return
        if (allCopyLayers.isEmpty()) {
            cancelCopyFromImage()
            return
        }
        copyExitPrompt = true
        // Escape turns 3D back on for good: painting resumes in 3D if the dialog is dismissed.
        copy3DOff = false
        // Shift's key-up would go to the dialog instead, leaving the preview stuck.
        copyUnalignedPreview = false
    }

    /** Goes on with the tool, now with 3D on (see [requestExitCopyFromImage]). */
    fun dismissCopyExitPrompt() {
        copyExitPrompt = false
    }

    /** Discards the "Copy from image" tool (points/painting or not) without touching disk. */
    fun cancelCopyFromImage() = resetAll()
}
