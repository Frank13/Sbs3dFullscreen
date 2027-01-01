import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.hypot

// Same sign convention as Exif3dInfoPanel's InfoPanelShiftPercent/Playlist's titleZPercent
// (negative = toward the viewer): a small negative shift makes the cursor read as floating just
// in front of the screen, matching a real pointer resting above the photo rather than pinned to
// the glass. This is only the DEFAULT depth, used when the cursor isn't hovering a registered
// panel/dialog - see CursorDepthRegistry/cursor3DDepthTarget for the "match the control's own
// depth while hovering it" override under "3D mode".
private const val CursorShiftPercent = -0.01f

/** Where the left half's cursor dot is drawn over the photo, for the cursor position [pos] given by [Stereo3DCursorHost]'s callbacks. */
fun leftCursorDot(pos: Offset, halfWidthPx: Float, stereoWindowShift: Float) =
    Offset(pos.x - halfWidthPx * (CursorShiftPercent + stereoWindowShift) / 2, pos.y)

private const val CURSOR_IDLE_HIDE_MS = 2000L
private val CursorRadius = 8.dp
private val CursorClickSlop = 6.dp

/**
 * Registry of the real (left-half) screen-space rectangles of every clickable overlay control
 * currently in composition, keyed by an opaque id. [Modifier.cursor3DClickTarget] registers into
 * this; [Stereo3DCursorHost] consults it to resolve a click.
 *
 * Plain mutable list rather than Compose state: it's only ever read from the raw pointer-event
 * loop below (never drives recomposition on its own), same spirit as Main.kt's
 * manualAlignKeyPressStart/Remainder maps.
 */
class CursorHitRegistry {
    private data class Target(val id: Long, var rect: Rect, val onClick: () -> Unit)

    private val targets = mutableListOf<Target>()
    private var nextId = 0L

    fun register(rect: Rect, onClick: () -> Unit): Long {
        val id = nextId++
        targets.add(Target(id, rect, onClick))
        return id
    }

    fun updateRect(id: Long, rect: Rect) {
        targets.find { it.id == id }?.rect = rect
    }

    fun unregister(id: Long) {
        targets.removeAll { it.id == id }
    }

    /** Most-recently-registered (topmost) target whose rect contains [position], if any. */
    fun hitTest(position: Offset): (() -> Unit)? = targets.lastOrNull { it.rect.contains(position) }?.onClick
}

val LocalCursorHitRegistry = compositionLocalOf<CursorHitRegistry?> { null }

/**
 * Registry of scrub-bar-like overlay targets (currently just VideoScreen's progress bar) that
 * resolve a press+drag to a `[0,1]` fraction across the target's own rect, rather than a plain
 * click. [Modifier.cursor3DScrubTarget] registers into this; [Stereo3DCursorHost] consults it
 * before falling back to [CursorHitRegistry]/[rectDragActive] resolution, same left-half-only
 * registration convention as [CursorHitRegistry] (see [Modifier.cursor3DClickTarget]'s doc).
 */
class CursorScrubRegistry {
    data class Hit(val rect: Rect, val onScrub: (Float) -> Unit, val onScrubEnd: (Float) -> Unit)
    private data class Target(val id: Long, var rect: Rect, val onScrub: (Float) -> Unit, val onScrubEnd: (Float) -> Unit)

    private val targets = mutableListOf<Target>()
    private var nextId = 0L

    fun register(rect: Rect, onScrub: (Float) -> Unit, onScrubEnd: (Float) -> Unit): Long {
        val id = nextId++
        targets.add(Target(id, rect, onScrub, onScrubEnd))
        return id
    }

    fun updateRect(id: Long, rect: Rect) {
        targets.find { it.id == id }?.rect = rect
    }

    fun unregister(id: Long) {
        targets.removeAll { it.id == id }
    }

    fun hitTest(position: Offset): Hit? =
        targets.lastOrNull { it.rect.contains(position) }?.let { Hit(it.rect, it.onScrub, it.onScrubEnd) }
}

val LocalCursorScrubRegistry = compositionLocalOf<CursorScrubRegistry?> { null }

/**
 * Registry of panels the user can move around ([CopyBrushPicker], [CropRatioPicker]).
 * [Modifier.cursor3DDragTarget] registers into this. Consulted before every other registry on press,
 * so nothing a movable panel happens to cover (e.g. InfoPanel's Cancel button) can be clicked
 * through it - hence such a panel resolves its own buttons from onTap instead of using
 * [Modifier.cursor3DClickTarget], and must be drawn on top of the other controls.
 */
class CursorDragRegistry {
    /** [onDrag] gets the total displacement since the press, [onTap] the press position (window space). */
    class Target(val onDragStart: (pressPos: Offset) -> Unit, val onDrag: (total: Offset) -> Unit, val onTap: (Offset) -> Unit) {
        var rect: Rect = Rect.Zero
    }

    private val targets = mutableListOf<Target>()

    fun register(target: Target) {
        targets.add(target)
    }

    fun unregister(target: Target) {
        targets.remove(target)
    }

    fun hitTest(position: Offset): Target? = targets.lastOrNull { it.rect.contains(position) }
}

val LocalCursorDragRegistry = compositionLocalOf<CursorDragRegistry?> { null }

/**
 * Registry of text-field-like overlay targets (currently just [StereoBlinkingCaretTextField]) that
 * resolve a press to a caret position rather than a plain click. [Modifier.cursor3DTextClickTarget]
 * registers into this with a callback that receives the press position local to the registered
 * rect's own top-left; [Stereo3DCursorHost] consults it on press, same left-half-only registration
 * convention as [CursorHitRegistry]/[CursorScrubRegistry].
 */
class CursorTextClickRegistry {
    data class Hit(val rect: Rect, val onClick: (Offset) -> Unit)
    private data class Target(val id: Long, var rect: Rect, val onClick: (Offset) -> Unit)

    private val targets = mutableListOf<Target>()
    private var nextId = 0L

    fun register(rect: Rect, onClick: (Offset) -> Unit): Long {
        val id = nextId++
        targets.add(Target(id, rect, onClick))
        return id
    }

    fun updateRect(id: Long, rect: Rect) {
        targets.find { it.id == id }?.rect = rect
    }

    fun unregister(id: Long) {
        targets.removeAll { it.id == id }
    }

    fun hitTest(position: Offset): Hit? =
        targets.lastOrNull { it.rect.contains(position) }?.let { Hit(it.rect, it.onClick) }
}

val LocalCursorTextClickRegistry = compositionLocalOf<CursorTextClickRegistry?> { null }

/**
 * Registry of the real (left-half) screen-space rectangles of every "3D mode" panel/dialog
 * currently in composition (the settings menu, Exif3dInfoPanel, Stereo3DAlertDialog's card, ...),
 * each tagged with the depth ([shiftPercent], same sign convention as every other overlay - see
 * CLAUDE.md's "Stereo (SBS) display and depth-shift overlays" note) that panel itself renders at.
 * [Modifier.cursor3DDepthTarget] registers into this; [Stereo3DCursorHost] consults it while
 * [AppViewModel.mode3D] is on so the cursor dots render at the SAME depth as whatever
 * control they're currently hovering, instead of always floating at the fixed [CursorShiftPercent] -
 * without this a cursor hovering a panel at a different depth than the cursor's own default reads as
 * detached from the control it's about to click. Falls back to [CursorShiftPercent] wherever the
 * cursor isn't over any registered panel. Same left-half-only registration convention and
 * plain-mutable-list rationale as [CursorHitRegistry].
 */
class CursorDepthRegistry {
    private data class Target(val id: Long, var rect: Rect, var shiftPercent: Float)

    private val targets = mutableListOf<Target>()
    private var nextId = 0L

    fun register(rect: Rect, shiftPercent: Float): Long {
        val id = nextId++
        targets.add(Target(id, rect, shiftPercent))
        return id
    }

    fun update(id: Long, rect: Rect, shiftPercent: Float) {
        targets.find { it.id == id }?.let { it.rect = rect; it.shiftPercent = shiftPercent }
    }

    fun unregister(id: Long) {
        targets.removeAll { it.id == id }
    }

    /** Most-recently-registered (topmost) target's own depth whose rect contains [position], if any. */
    fun hitTest(position: Offset): Float? = targets.lastOrNull { it.rect.contains(position) }?.shiftPercent
}

/**
 * Depth of the photo behind the overlays, as a fraction of half the screen width, 0 or negative (its stereoscopic window, see
 * Desc3d.stereoWindowZPercent; 0 with 3D mode off). Every overlay of the 3D interface adds it to its own depth, to stay in
 * front of the photo. Provided by [Stereo3DCursorHost].
 */
val LocalStereoWindowShift = compositionLocalOf { 0f }

val LocalCursorDepthRegistry = compositionLocalOf<CursorDepthRegistry?> { null }

/**
 * Registry of the popup panels (the settings menu) to close on a click outside them.
 * [Modifier.cursor3DOutsideClickTarget] registers into this. Both halves' copies of a panel register,
 * so a press only counts as outside when it misses all of them.
 */
class CursorOutsideClickRegistry {
    class Target(val onOutsideClick: () -> Unit) {
        var rect: Rect = Rect.Zero
    }

    private val targets = mutableListOf<Target>()

    fun register(target: Target) {
        targets.add(target)
    }

    fun unregister(target: Target) {
        targets.remove(target)
    }

    /** The panels to close for a press at [position]: none if it's inside one of them. */
    fun targetsToClose(position: Offset): List<Target> =
        if (targets.any { it.rect.contains(position) }) emptyList() else targets.toList()
}

val LocalCursorOutsideClickRegistry = compositionLocalOf<CursorOutsideClickRegistry?> { null }

/**
 * Registry of the controls that must not auto-hide while the cursor rests on them (the video controls).
 * [Modifier.cursor3DKeepVisibleTarget] registers into this.
 */
class CursorKeepVisibleRegistry {
    class Target {
        var rect: Rect = Rect.Zero
    }

    private val targets = mutableListOf<Target>()

    fun register(target: Target) {
        targets.add(target)
    }

    fun unregister(target: Target) {
        targets.remove(target)
    }

    fun contains(position: Offset): Boolean = targets.any { it.rect.contains(position) }
}

val LocalCursorKeepVisibleRegistry = compositionLocalOf<CursorKeepVisibleRegistry?> { null }

/** Whether the 3D cursor dots are currently shown (see [Stereo3DCursorHost]'s idle-hide timer). Lets
 * content (e.g. VideoScreen's progress bar) show/hide overlays in sync with the cursor instead of
 * running its own separate idle timer. */
val LocalCursorVisible = compositionLocalOf { false }

/**
 * Marks a clickable overlay element (gear icon, a switch, a menu row, an Exif3dInfoPanel button,
 * ...) as a target the 3D cursor can trigger. Only the LEFT half's copy of each duplicated overlay
 * needs this - see [Stereo3DCursorHost] for why: every click is resolved against the left half's
 * logical position regardless of where the real mouse physically is, so registering the right
 * half's copies too would just add unreachable (never-hit) entries. Applying it uniformly to both
 * halves' copies anyway is harmless and simpler than threading a "is this the left half" flag
 * through every call site.
 *
 * The real Modifier.clickable()/Switch/Button on these elements still exists and still renders
 * normal visuals, but never actually fires: Stereo3DCursorHost consumes every pointer event before
 * it reaches them (see its pointerInput's PointerEventPass.Initial), so this registry is the only
 * path a click actually takes. [onClick] is read through a remembered holder kept fresh via
 * SideEffect, so a stale closure (e.g. capturing the previous photo's `file`) is never invoked even
 * though the registry entry itself is only created once.
 */
@Composable
fun Modifier.cursor3DClickTarget(onClick: () -> Unit): Modifier {
    val registry = LocalCursorHitRegistry.current ?: return this
    val latestOnClick = remember { mutableStateOf(onClick) }
    SideEffect { latestOnClick.value = onClick }
    var id by remember { mutableStateOf(-1L) }
    DisposableEffect(Unit) {
        onDispose { if (id != -1L) registry.unregister(id) }
    }
    return this.onGloballyPositioned { coords ->
        val rect = coords.boundsInWindow()
        if (id == -1L) {
            id = registry.register(rect) { latestOnClick.value() }
        } else {
            registry.updateRect(id, rect)
        }
    }
}

/**
 * Marks an overlay element (currently just VideoScreen's progress bar track) as a scrub target:
 * a press anywhere on it starts dragging a handle along it, reporting the `[0,1]` fraction of the
 * press/drag position across the target's own width. [onScrub] fires on press and every subsequent
 * move (live preview, e.g. moving a handle and/or updating a "currently displayed" position);
 * [onScrubEnd] fires once on release (commit the seek). Both are read through SideEffect-refreshed
 * holders, same rationale as [Modifier.cursor3DClickTarget]'s latestOnClick.
 *
 * Like [Modifier.cursor3DClickTarget], only the LEFT half's copy needs this in a stereo-duplicated
 * overlay - applying it to both halves' copies anyway is harmless, see that function's doc.
 */
@Composable
fun Modifier.cursor3DScrubTarget(onScrub: (Float) -> Unit, onScrubEnd: (Float) -> Unit): Modifier {
    val registry = LocalCursorScrubRegistry.current ?: return this
    val latestOnScrub = remember { mutableStateOf(onScrub) }
    SideEffect { latestOnScrub.value = onScrub }
    val latestOnScrubEnd = remember { mutableStateOf(onScrubEnd) }
    SideEffect { latestOnScrubEnd.value = onScrubEnd }
    var id by remember { mutableStateOf(-1L) }
    DisposableEffect(Unit) {
        onDispose { if (id != -1L) registry.unregister(id) }
    }
    return this.onGloballyPositioned { coords ->
        val rect = coords.boundsInWindow()
        if (id == -1L) {
            id = registry.register(rect, { latestOnScrub.value(it) }, { latestOnScrubEnd.value(it) })
        } else {
            registry.updateRect(id, rect)
        }
    }
}

/**
 * Marks a panel's outer container as movable with the 3D cursor: pressing anywhere on it and moving
 * past the click slop fires [onDragStart] once (with the press position, window space) then [onDrag] with the total displacement since the
 * press; a press released before that fires [onTap] with its window-space position. See
 * [CursorDragRegistry] for its priority over the other targets. Apply it to the LEFT half's copy only.
 */
@Composable
fun Modifier.cursor3DDragTarget(onDragStart: (pressPos: Offset) -> Unit, onDrag: (total: Offset) -> Unit, onTap: (Offset) -> Unit): Modifier {
    val registry = LocalCursorDragRegistry.current ?: return this
    val latestOnDragStart = remember { mutableStateOf(onDragStart) }
    val latestOnDrag = remember { mutableStateOf(onDrag) }
    val latestOnTap = remember { mutableStateOf(onTap) }
    SideEffect {
        latestOnDragStart.value = onDragStart
        latestOnDrag.value = onDrag
        latestOnTap.value = onTap
    }
    val target = remember {
        CursorDragRegistry.Target({ latestOnDragStart.value(it) }, { latestOnDrag.value(it) }, { latestOnTap.value(it) })
    }
    DisposableEffect(registry) {
        registry.register(target)
        onDispose { registry.unregister(target) }
    }
    return this.onGloballyPositioned { target.rect = it.boundsInWindow() }
}

/**
 * Calls [onOutsideClick] after a click (or drag) that started outside this panel, once whatever was
 * clicked has handled it: a click on the menu button, which toggles the panel, must still close it
 * rather than reopen it. So [onOutsideClick] must close the panel, not toggle it. Place it before any
 * padding, for the panel's edges to count as inside. No-op without a [Stereo3DCursorHost].
 */
@Composable
fun Modifier.cursor3DOutsideClickTarget(onOutsideClick: () -> Unit): Modifier {
    val registry = LocalCursorOutsideClickRegistry.current ?: return this
    val latestOnOutsideClick = remember { mutableStateOf(onOutsideClick) }
    SideEffect { latestOnOutsideClick.value = onOutsideClick }
    val target = remember { CursorOutsideClickRegistry.Target { latestOnOutsideClick.value() } }
    DisposableEffect(registry) {
        registry.register(target)
        onDispose { registry.unregister(target) }
    }
    return this.onGloballyPositioned { target.rect = it.boundsInWindow() }
}

/**
 * Marks an overlay text field (currently just [StereoBlinkingCaretTextField]'s decoration box) as a
 * target whose press position should drive caret placement instead of a plain click - a real
 * TextField would place the caret under the pointer itself, but under "3D mode" every press
 * is consumed by [Stereo3DCursorHost] before it ever reaches the field (see
 * [Modifier.cursor3DClickTarget]'s doc), so without this the field's own caret-from-tap logic never
 * runs at all and the caret silently stays wherever the field's [TextFieldValue.selection] happens
 * to already be. [onClick] receives the press position local to this element's own top-left (not
 * window space), read through a SideEffect-refreshed holder, same rationale as
 * [Modifier.cursor3DClickTarget]'s latestOnClick.
 */
@Composable
fun Modifier.cursor3DTextClickTarget(onClick: (Offset) -> Unit): Modifier {
    val registry = LocalCursorTextClickRegistry.current ?: return this
    val latestOnClick = remember { mutableStateOf(onClick) }
    SideEffect { latestOnClick.value = onClick }
    var id by remember { mutableStateOf(-1L) }
    DisposableEffect(Unit) {
        onDispose { if (id != -1L) registry.unregister(id) }
    }
    return this.onGloballyPositioned { coords ->
        val rect = coords.boundsInWindow()
        if (id == -1L) {
            id = registry.register(rect) { latestOnClick.value(it) }
        } else {
            registry.updateRect(id, rect)
        }
    }
}

/**
 * Marks a "3D mode" panel/dialog's own outer container (the settings menu's gear button and
 * its expanded panel, Exif3dInfoPanel's panel Box, Stereo3DAlertDialog's card) as a target whose own
 * depth the 3D cursor should adopt while hovering it - see [CursorDepthRegistry]'s doc for why. Pass
 * the SAME `*ShiftPercent` constant that panel's own duplicated-per-half copies are offset by (e.g.
 * `SettingsMenuShiftPercent`, `InfoPanelShiftPercent`), so the cursor lands exactly on top of the
 * control it's rendered against. Like [Modifier.cursor3DClickTarget], only the LEFT half's copy of a
 * duplicated panel needs this - applying it to both halves' copies anyway is harmless, see that
 * function's doc for why.
 *
 * [LocalStereoWindowShift] is added here: pass the panel's own depth only.
 */
@Composable
fun Modifier.cursor3DDepthTarget(shiftPercent: Float): Modifier {
    val registry = LocalCursorDepthRegistry.current ?: return this
    @Suppress("NAME_SHADOWING") val shiftPercent = shiftPercent + LocalStereoWindowShift.current
    var id by remember { mutableStateOf(-1L) }
    DisposableEffect(Unit) {
        onDispose { if (id != -1L) registry.unregister(id) }
    }
    return this.onGloballyPositioned { coords ->
        val rect = coords.boundsInWindow()
        if (id == -1L) {
            id = registry.register(rect, shiftPercent)
        } else {
            registry.update(id, rect, shiftPercent)
        }
    }
}

/** Keeps the cursor, and so what is only shown along with it ([LocalCursorVisible]), visible while it rests on this element. */
@Composable
fun Modifier.cursor3DKeepVisibleTarget(): Modifier {
    val registry = LocalCursorKeepVisibleRegistry.current ?: return this
    val target = remember { CursorKeepVisibleRegistry.Target() }
    DisposableEffect(registry) {
        registry.register(target)
        onDispose { registry.unregister(target) }
    }
    return this.onGloballyPositioned { coords -> target.rect = coords.boundsInWindow() }
}

/**
 * Wraps [content] (an ImageScreen/VideoScreen's usual full-bleed stereo content) with a 3D mouse
 * cursor: the real OS cursor is hidden completely (same hidden-custom-cursor trick as the old
 * CursorAutoHide.autoHideCursor) and replaced by two small dots, one per half, offset apart by
 * [CursorShiftPercent] like every other overlay in this codebase - a single copy would only appear
 * in one eye and read as pinned to the screen glass rather than floating.
 *
 * The window is double-wide (left half + right half), but on a Full-SBS 3D monitor a Full-SBS
 * source is fused by the viewer into a single perceived image the size of ONE half (see CLAUDE.md's
 * "Stereo (SBS) display and depth-shift overlays" note). So the real mouse's raw window-x is
 * clamped into [0, halfWidth] before doing anything else with it: past the midline, the cursor just
 * pins at the right edge of the perceived image rather than jumping across it. Every click is then
 * resolved with that same clamped, left-half-local position against [CursorHitRegistry] - never
 * against wherever the real OS pointer physically landed - so it always matches what's actually
 * rendered on screen, even when the real mouse has strayed into the right half.
 *
 * When [rectDragActive] is true (see Exif3dInfoPanel's Crop/"Spot stereo issues" buttons and
 * ImageScreen's cropMode/spotIssuesMode drawing state - both draw a rectangle by drag, so they
 * share this one mechanism), a press that does NOT land on a registered [CursorHitRegistry] target
 * starts a drag routed to [onRectDragChange] (fired on every press/move, with the live
 * start/current clamped left-half-local position, and `null, null` on release/exit) and
 * [onRectDragEnd] (fired once on release with the final start/end position) instead of the normal
 * click-vs-drag-slop resolution - drawing a rectangle needs the raw drag, not a click. A press that
 * DOES land on a registered target (Exif3dInfoPanel's Cancel/Save buttons, most commonly) is always
 * resolved as an ordinary click instead, regardless of [rectDragActive] - otherwise those buttons
 * would be permanently unreachable while a drag tool stays active for multiple rectangles (see
 * spotIssuesMode, and cropMode, whose rectangle can then be resized, moved or redrawn). Both drag callbacks are read through a SideEffect-refreshed holder, same rationale as
 * [Modifier.cursor3DClickTarget]'s latestOnClick. Unlike the click registry, which tool is active
 * (if any) is entirely the caller's responsibility - ImageScreen.kt dispatches
 * [onRectDragChange]/[onRectDragEnd] to whichever of its tools is currently active, since only
 * one can be at a time. The "Copy from image" tool's brush also rides on this drag: it just paints
 * along each successive `current` position instead of reading it as a rectangle corner.
 */
@Composable
fun Stereo3DCursorHost(
    rectDragActive: Boolean = false,
    onRectDragChange: (start: Offset?, current: Offset?) -> Unit = { _, _ -> },
    onRectDragEnd: (start: Offset, end: Offset) -> Unit = { _, _ -> },
    // Like rectDragActive, but for a single click instead of a drag (see ClickAlign's "click
    // matching points" tool, the one caller that needs to tell the two physical halves apart -
    // every other overlay in this app assumes mirrored content, see CursorHitRegistry's doc).
    // A press+release within click slop that misses every registered CursorHitRegistry target
    // fires onRawClick with the position *within whichever physical half was actually pressed*
    // (unclamped, unlike the mirrored left-half-local position every other callback here uses) and
    // whether that half was the right one. Registry hits still take priority, same precedence
    // rectDragActive already uses, so Cancel/Save buttons stay reachable while this is active.
    // When rectDragActive is on too, a press starts the drag as usual, but a release within click
    // slop fires onRawClick instead of onRectDragEnd (zoomed click align: drag pans, click places).
    rawClickActive: Boolean = false,
    onRawClick: (halfLocal: Offset, isRightHalf: Boolean) -> Unit = { _, _ -> },
    // When non-null, a click with Alt held (not AltGr, which is Ctrl+Alt) that misses every control goes here, with the
    // half-local position of the left half's cursor dot, as drawn. It wins over both tools above.
    onAltClick: ((leftDot: Offset) -> Unit)? = null,
    // Fired with the raw vertical scroll delta of a mouse wheel event (positive = wheel scrolled
    // down/backward, negative = up/forward, same sign PointerInputChange.scrollDelta.y reports) -
    // see ImageScreen's use to alias the wheel to the Next/Previous arrow keys. Consumed the same
    // way every other pointer event here is (see the consume() call below), so it never also
    // triggers native Compose scroll behavior on whatever's underneath.
    onScroll: (delta: Float) -> Unit = {},
    // When non-null, a wheel event with Ctrl held goes here instead of onScroll, along with the
    // clamped left-half-local cursor position (see ImageScreen's Ctrl+wheel zoom, anchored on it).
    onCtrlScroll: ((delta: Float, at: Offset) -> Unit)? = null,
    // Fired with the clamped left-half-local cursor position on every move/press, and null once the
    // pointer leaves the window - see ImageScreen's "Copy from image" brush outline, which follows it.
    // overTarget = whether that position hovers a registered click/scrub/text/drag target (a control),
    // overPanel = whether it hovers (or is dragging) a movable panel (see CursorDragRegistry).
    onCursorMove: (pos: Offset?, overTarget: Boolean, overPanel: Boolean) -> Unit = { _, _, _ -> },
    // Mirrors AppViewModel.mode3D (see Mode3D.kt's shrinkHorizontally): when on,
    // every other overlay control is squeezed horizontally by 2, so the cursor dots get the same
    // treatment for visual consistency - squeezed around their own center, which just turns the
    // circle into a narrower ellipse without moving where it's pointing.
    mode3D: Boolean = false,
    // Whether CursorDepthRegistry is actually consulted (see its doc below) - defaults to mirroring
    // mode3D (its original, only use case), but ImageScreen.kt overrides this to also apply
    // while the click-align tool is active, so the cursor matches the 0%-depth image/crosshairs it's
    // hovering there even when "3D mode" itself is off.
    useDepthRegistry: Boolean = mode3D,
    // Draws the cursor dots as a hollow white ring instead of a filled disc - see ImageScreen.kt's
    // alignment tools, where a filled dot would hide the exact image detail being lined up.
    outlineOnly: Boolean = false,
    // Hides the cursor dots except while hovering a registered click/scrub/text/drag target - see
    // ImageScreen.kt's "Copy from image" painting phase, where the brush outline replaces the dot
    // over the photo but the dot is still needed to aim at the Save/Cancel buttons.
    hideDotOffTargets: Boolean = false,
    // The window is being viewed in plain 2D, both halves side by side (ImageScreen.kt's "Copy from
    // image" tool on a 2D screen): the cursor is then a single dot that roams over the whole window, and
    // every "left-half-local" position above is the real, unclamped window position instead.
    flat: Boolean = false,
    // See LocalStereoWindowShift, which it provides to [content]; the cursor adds it to its own depth too.
    stereoWindowShift: Float = 0f,
    content: @Composable () -> Unit,
) {
    val registry = remember { CursorHitRegistry() }
    val scrubRegistry = remember { CursorScrubRegistry() }
    val textClickRegistry = remember { CursorTextClickRegistry() }
    val depthRegistry = remember { CursorDepthRegistry() }
    val dragRegistry = remember { CursorDragRegistry() }
    val outsideClickRegistry = remember { CursorOutsideClickRegistry() }
    val keepVisibleRegistry = remember { CursorKeepVisibleRegistry() }
    // The movable panel being pressed/dragged, if any.
    var activeDrag by remember { mutableStateOf<CursorDragRegistry.Target?>(null) }
    val density = LocalDensity.current
    val latestRectDragActive = remember { mutableStateOf(rectDragActive) }
    SideEffect { latestRectDragActive.value = rectDragActive }
    val latestOnRectDragChange = remember { mutableStateOf(onRectDragChange) }
    SideEffect { latestOnRectDragChange.value = onRectDragChange }
    val latestOnRectDragEnd = remember { mutableStateOf(onRectDragEnd) }
    SideEffect { latestOnRectDragEnd.value = onRectDragEnd }
    val latestRawClickActive = remember { mutableStateOf(rawClickActive) }
    SideEffect { latestRawClickActive.value = rawClickActive }
    val latestOnRawClick = remember { mutableStateOf(onRawClick) }
    SideEffect { latestOnRawClick.value = onRawClick }
    val latestOnAltClick = remember { mutableStateOf(onAltClick) }
    SideEffect { latestOnAltClick.value = onAltClick }
    val latestFlat = remember { mutableStateOf(flat) }
    SideEffect { latestFlat.value = flat }
    val latestStereoWindowShift = remember { mutableStateOf(stereoWindowShift) }
    SideEffect { latestStereoWindowShift.value = stereoWindowShift }
    val latestOnScroll = remember { mutableStateOf(onScroll) }
    SideEffect { latestOnScroll.value = onScroll }
    val latestOnCtrlScroll = remember { mutableStateOf(onCtrlScroll) }
    SideEffect { latestOnCtrlScroll.value = onCtrlScroll }
    val latestOnCursorMove = remember { mutableStateOf(onCursorMove) }
    SideEffect { latestOnCursorMove.value = onCursorMove }
    // A dragged panel counts even when the cursor is off it: it stops at the edges, the mouse doesn't.
    fun isOverTarget(pos: Offset) =
        activeDrag != null || dragRegistry.hitTest(pos) != null ||
            registry.hitTest(pos) != null || scrubRegistry.hitTest(pos) != null || textClickRegistry.hitTest(pos) != null
    fun isOverPanel(pos: Offset) = activeDrag != null || dragRegistry.hitTest(pos) != null
    CompositionLocalProvider(
        LocalStereoWindowShift provides stereoWindowShift,
        LocalCursorHitRegistry provides registry,
        LocalCursorScrubRegistry provides scrubRegistry,
        LocalCursorTextClickRegistry provides textClickRegistry,
        LocalCursorDepthRegistry provides depthRegistry,
        LocalCursorDragRegistry provides dragRegistry,
        LocalCursorOutsideClickRegistry provides outsideClickRegistry,
        LocalCursorKeepVisibleRegistry provides keepVisibleRegistry,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val halfWidthDp = maxWidth / 2
            var halfWidthPx by remember { mutableStateOf(0f) }
            SideEffect { halfWidthPx = with(density) { halfWidthDp.toPx() } }
            // Where a cursor position is among the registered controls: these are the left half's copies, moved by the
            // stereoscopic window like the left dot is.
            fun onControls(pos: Offset) = Offset(pos.x - halfWidthPx * latestStereoWindowShift.value / 2, pos.y)

            // Left-half-local logical position (already clamped, see the doc above), or null
            // while the pointer hasn't been seen yet / has left the window.
            var cursorPos by remember { mutableStateOf<Offset?>(null) }
            var cursorVisible by remember { mutableStateOf(false) }
            var lastMoveTick by remember { mutableStateOf(0) }

            LaunchedEffect(lastMoveTick) {
                if (cursorPos == null) return@LaunchedEffect
                cursorVisible = true
                // Checked again and again: the mouse can leave the window, or the control move away, without any Move.
                do delay(CURSOR_IDLE_HIDE_MS) while (cursorPos?.let { keepVisibleRegistry.contains(onControls(it)) } == true)
                cursorVisible = false
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerHoverIcon(hiddenCursor)
                    .pointerInput(Unit) {
                        val clickSlopPx = CursorClickSlop.toPx()
                        // Where the real mouse last was. Compose sends a synthetic Move at the same position after
                        // each layout change: it must not count as a mouse move, or hiding the cursor (and what is
                        // shown along with it, e.g. the video controls) would bring it right back.
                        var lastRawPos: Offset? = null
                        var pressStart: Offset? = null
                        var altPressStart: Offset? = null
                        // Unlike pressStart (mirrored/clamped into [0, halfWidthPx] - see logical
                        // below), this is the actual position within whichever physical half was
                        // pressed, unclamped - onRawClick needs real positional fidelity in the
                        // right half too, not just "pinned at the edge" (see its doc above).
                        var pressRawHalfLocal: Offset? = null
                        var pressWasRightHalf = false
                        var rectDragStart: Offset? = null
                        var activeScrub: CursorScrubRegistry.Hit? = null
                        var dragPressPos = Offset.Zero
                        var dragMoved = false
                        // Popup panels the current press landed outside of, closed on release.
                        var panelsToClose = emptyList<CursorOutsideClickRegistry.Target>()
                        fun scrubFraction(hit: CursorScrubRegistry.Hit, logical: Offset) =
                            ((logical.x - hit.rect.left) / hit.rect.width).coerceIn(0f, 1f)
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull()
                                if (change != null) {
                                    val logical = if (latestFlat.value) change.position
                                        else Offset(change.position.x.coerceIn(0f, halfWidthPx), change.position.y)
                                    val controlPos = onControls(logical)
                                    when (event.type) {
                                        PointerEventType.Move -> {
                                            // The release went elsewhere, e.g. to a 2D dialog opened during the drag.
                                            if (rectDragStart != null && !change.pressed) {
                                                rectDragStart = null
                                                pressRawHalfLocal = null
                                                latestOnRectDragChange.value(null, null)
                                            }
                                            cursorPos = logical
                                            if (change.position != lastRawPos) lastMoveTick++
                                            lastRawPos = change.position
                                            latestOnCursorMove.value(logical, isOverTarget(controlPos), isOverPanel(controlPos))
                                            val scrub = activeScrub
                                            val drag = activeDrag
                                            if (drag != null) {
                                                val total = controlPos - dragPressPos
                                                if (!dragMoved && total.getDistance() > clickSlopPx) {
                                                    dragMoved = true
                                                    drag.onDragStart(dragPressPos)
                                                }
                                                if (dragMoved) drag.onDrag(total)
                                            } else if (scrub != null) {
                                                scrub.onScrub(scrubFraction(scrub, controlPos))
                                            } else if (rectDragStart != null) {
                                                latestOnRectDragChange.value(rectDragStart, logical)
                                            }
                                        }
                                        PointerEventType.Press -> {
                                            panelsToClose = outsideClickRegistry.targetsToClose(controlPos)
                                            cursorPos = logical
                                            lastRawPos = change.position
                                            lastMoveTick++
                                            latestOnCursorMove.value(logical, isOverTarget(controlPos), isOverPanel(controlPos))
                                            // A press on a movable panel wins over whatever it
                                            // covers (see CursorDragRegistry). Otherwise:
                                            // A press that lands on a registered scrub target (the
                                            // video progress bar) starts scrubbing; a press on a
                                            // registered text-click target (StereoBlinkingCaretTextField)
                                            // places the caret under the press instead; else a press
                                            // on a registered click target (a Cancel/Save button, a
                                            // switch, ...) is always resolved as a click, even while
                                            // a drag tool is active - otherwise Exif3dInfoPanel's
                                            // Cancel/Save buttons would be permanently unreachable
                                            // while cropMode/spotIssuesMode is on, since every press
                                            // would be swallowed into starting a rectangle drag
                                            // instead. Only a press that misses every registered
                                            // target starts a rectangle drag.
                                            val scrubHit = scrubRegistry.hitTest(controlPos)
                                            val textClickHit = textClickRegistry.hitTest(controlPos)
                                            val dragHit = dragRegistry.hitTest(controlPos)
                                            if (dragHit != null) {
                                                activeDrag = dragHit
                                                dragPressPos = controlPos
                                                dragMoved = false
                                            } else if (scrubHit != null) {
                                                activeScrub = scrubHit
                                                scrubHit.onScrub(scrubFraction(scrubHit, controlPos))
                                            } else if (textClickHit != null) {
                                                textClickHit.onClick(controlPos - textClickHit.rect.topLeft)
                                            } else if (latestOnAltClick.value != null && event.keyboardModifiers.isAltPressed &&
                                                !event.keyboardModifiers.isCtrlPressed && registry.hitTest(controlPos) == null
                                            ) {
                                                altPressStart = logical
                                            } else if (latestRectDragActive.value && registry.hitTest(controlPos) == null) {
                                                rectDragStart = logical
                                                latestOnRectDragChange.value(logical, logical)
                                                // Both active at once (ImageScreen's click-align tool
                                                // while zoomed: drag pans, click places a point) - also
                                                // record the raw press so a release within click slop
                                                // can still resolve as onRawClick (see Release below).
                                                if (latestRawClickActive.value) {
                                                    pressWasRightHalf = change.position.x >= halfWidthPx
                                                    pressRawHalfLocal = Offset(
                                                        if (pressWasRightHalf) change.position.x - halfWidthPx else change.position.x,
                                                        change.position.y,
                                                    )
                                                }
                                            } else {
                                                pressStart = logical
                                                pressWasRightHalf = change.position.x >= halfWidthPx
                                                pressRawHalfLocal = Offset(
                                                    if (pressWasRightHalf) change.position.x - halfWidthPx else change.position.x,
                                                    change.position.y,
                                                )
                                            }
                                        }
                                        PointerEventType.Release -> {
                                            val scrub = activeScrub
                                            val drag = activeDrag
                                            val altStart = altPressStart
                                            altPressStart = null
                                            if (altStart != null) {
                                                if ((logical - altStart).getDistance() <= clickSlopPx) {
                                                    latestOnAltClick.value?.invoke(leftCursorDot(altStart, halfWidthPx, latestStereoWindowShift.value))
                                                }
                                            } else if (drag != null) {
                                                activeDrag = null
                                                if (!dragMoved) drag.onTap(dragPressPos)
                                                // A drag released off the panel: no longer over it.
                                                latestOnCursorMove.value(logical, isOverTarget(controlPos), isOverPanel(controlPos))
                                            } else if (scrub != null) {
                                                activeScrub = null
                                                scrub.onScrubEnd(scrubFraction(scrub, controlPos))
                                            } else if (rectDragStart != null) {
                                                val start = rectDragStart
                                                val rawHalfLocal = pressRawHalfLocal
                                                rectDragStart = null
                                                pressRawHalfLocal = null
                                                latestOnRectDragChange.value(null, null)
                                                val isClick = start != null &&
                                                    hypot((logical.x - start.x).toDouble(), (logical.y - start.y).toDouble()) <= clickSlopPx
                                                if (isClick && latestRawClickActive.value && rawHalfLocal != null) {
                                                    latestOnRawClick.value(rawHalfLocal, pressWasRightHalf)
                                                } else if (start != null) {
                                                    latestOnRectDragEnd.value(start, logical)
                                                }
                                            } else {
                                                val start = pressStart
                                                val rawHalfLocal = pressRawHalfLocal
                                                pressStart = null
                                                pressRawHalfLocal = null
                                                if (start != null && hypot((logical.x - start.x).toDouble(), (logical.y - start.y).toDouble()) <= clickSlopPx) {
                                                    val hit = registry.hitTest(controlPos)
                                                    if (hit != null) {
                                                        hit.invoke()
                                                    } else if (latestRawClickActive.value && rawHalfLocal != null) {
                                                        latestOnRawClick.value(rawHalfLocal, pressWasRightHalf)
                                                    }
                                                }
                                            }
                                            // Last, see cursor3DOutsideClickTarget.
                                            panelsToClose.forEach { it.onOutsideClick() }
                                            panelsToClose = emptyList()
                                        }
                                        PointerEventType.Scroll -> {
                                            val onCtrl = latestOnCtrlScroll.value
                                            if (onCtrl != null && event.keyboardModifiers.isCtrlPressed) {
                                                onCtrl(change.scrollDelta.y, logical)
                                            } else {
                                                latestOnScroll.value(change.scrollDelta.y)
                                            }
                                        }
                                        PointerEventType.Exit -> {
                                            cursorPos = null
                                            lastRawPos = null
                                            activeDrag = null
                                            panelsToClose = emptyList()
                                            latestOnCursorMove.value(null, false, false)
                                            pressStart = null
                                            altPressStart = null
                                            pressRawHalfLocal = null
                                            activeScrub = null
                                            if (rectDragStart != null) {
                                                rectDragStart = null
                                                latestOnRectDragChange.value(null, null)
                                            }
                                        }
                                        else -> {}
                                    }
                                }
                                // Consumed here (before any descendant - gear icon, switches,
                                // Exif3dInfoPanel buttons, ... - sees it via the default Main
                                // pass) so the real per-half duplicated controls never fire
                                // natively: every click is instead resolved above via
                                // registry.hitTest() at the clamped left-half-local position. See
                                // Modifier.cursor3DClickTarget's doc for why that's necessary.
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
            ) {
                CompositionLocalProvider(LocalCursorVisible provides cursorVisible) {
                    content()
                }
                val pos = cursorPos
                if (cursorVisible && pos != null && (!hideDotOffTargets || isOverTarget(onControls(pos)))) {
                    // Only consulted under "3D mode" - cursor3DDepthTarget call sites
                    // register unconditionally (harmless either way, same rationale as
                    // cursor3DClickTarget's callers), so gating happens here instead.
                    val hoverShiftPercent = (if (useDepthRegistry) depthRegistry.hitTest(onControls(pos)) else null) ?: (CursorShiftPercent + stereoWindowShift)
                    if (flat) {
                        CursorDot(with(density) { pos.x.toDp() }, with(density) { pos.y.toDp() }, mode3D, outlineOnly)
                    } else {
                        StereoCursorOverlay(pos, halfWidthDp, mode3D, hoverShiftPercent, outlineOnly)
                    }
                }
            }
        }
    }
}

@Composable
private fun StereoCursorOverlay(localPos: Offset, halfWidthDp: Dp, mode3D: Boolean, shiftPercent: Float, outlineOnly: Boolean) {
    val shift = halfWidthDp * shiftPercent
    val density = LocalDensity.current
    val xDp = with(density) { localPos.x.toDp() }
    val yDp = with(density) { localPos.y.toDp() }
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) { CursorDot(xDp - shift / 2, yDp, mode3D, outlineOnly) }
        Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) { CursorDot(xDp + shift / 2, yDp, mode3D, outlineOnly) }
    }
}

@Composable
private fun CursorDot(xDp: Dp, yDp: Dp, mode3D: Boolean, outlineOnly: Boolean) {
    val base = Modifier
        .offset(x = xDp - CursorRadius, y = yDp - CursorRadius)
        .size(CursorRadius * 2)
        .shrinkHorizontally(mode3D, TransformOrigin.Center)
        .clip(CircleShape)
    Box(
        if (outlineOnly) {
            // Dark outer ring with the white ring inset inside it (padding draws the second
            // border within the first), so the cursor stays visible on bright areas too.
            base
                .border(1.dp, Color.Black.copy(alpha = 0.8f), CircleShape)
                .padding(1.dp)
                .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape)
        } else {
            base
                .background(Color.White.copy(alpha = 0.9f))
                .border(1.5.dp, Color.Black.copy(alpha = 0.8f), CircleShape)
        },
    )
}
