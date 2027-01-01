<#
.SYNOPSIS
    Copies the portable (Android-free) source files shared with CameraSync3D into this repo.

.DESCRIPTION
    CameraSync3D (the companion Android app) is the source of truth for these files: the EXIF3D
    metadata format, EXIF formatting helpers, the playlist YAML format, the Playlist/PlaylistItem
    domain model + storage abstraction, and the OpenCV auto-align algorithm core. Each is kept free
    of android.* imports on the Android side specifically so it can be copied here verbatim.

    Run this manually after changing any of those files in CameraSync3D. It is a plain file copy
    (no text rewriting) - both copies must declare the same package, so the destination mirrors the
    source's package-relative path.

    Also warns if these have drifted between the two projects:
      - kotlinx-serialization-json and snakeyaml-engine: they parse the EXIF3D JSON (Desc3d.kt) and the playlist
        YAML (YamlPlaylistFormat.kt), which both apps must read the same way.
      - OpenCV: AutoAlignCore.kt and SpmAlignCore.kt call OpenCV 5-specific packages (org.opencv.features,
        org.opencv.geometry); a version drift could mean mismatched APIs or algorithm behavior
        between the two apps' auto-align results.
      - Kotlin: the synced .kt files must compile under both projects' Kotlin toolchains.
      - autoalign2d.kt / autoalignByHomography.kt: these can't be synced verbatim (Android-Bitmap
        saturated), so desktop's AutoAlign.kt hand-ports their algorithms instead. This script
        hashes the live Android files and compares them against SOURCE_HASH comments recorded in
        AutoAlign.kt, warning if the Android algorithm changed since the last hand-port.

.PARAMETER AndroidProjectPath
    Path to the CameraSync3D checkout. Defaults to the path used throughout this port.
#>
param(
    [string]$AndroidProjectPath = "C:\Users\frank\Documents\AndroidStudioProjects\CameraSync3D"
)

$ErrorActionPreference = "Stop"

$androidSrc = Join-Path $AndroidProjectPath "app\src\main\java"
$repoRoot = Split-Path -Parent $PSScriptRoot

# Each entry: source path (relative to $androidSrc), destination source set (commonMain/desktopMain).
# Destination path always mirrors the source's package-relative path under that source set.
# All of these are grouped under commonMain - even AutoAlignCore.kt, whose org.opencv.* types are
# only available once OpenCV is vendored (see build.gradle.kts's commonMain dependencies block) -
# so every file synced from CameraSync3D lives in one place rather than being split across source
# sets by which platform types it happens to need. desktopMain is reserved for genuinely
# desktop-only code (video playback, EXIF I/O, ...) that has no Android counterpart to sync from.
$filesToSync = @(
    @{ Path = "fr\camera3d\camera\shared\Desc3d.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\shared\ExifFormatting.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\shared\FilenameIncrement.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\shared\SideBySideLikeliness.kt"; SourceSet = "commonMain" }
    # Second test of the photos SideBySideLikeliness suspects (and the point matching it uses, also used by the
    # desktop-only PointDisparity.kt / DepthMap.kt).
    @{ Path = "fr\camera3d\camera\shared\SideBySideCheck.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\shared\HomologousPoints.kt"; SourceSet = "commonMain" }
    # Which eyes can be kept and which files go when deleting a stereo video or a photo.
    @{ Path = "fr\camera3d\camera\shared\StereoDelete.kt"; SourceSet = "commonMain" }
    # "raw"/"edited"/"L/R videos" label of the gallery and the fullscreen viewer, from the filename.
    @{ Path = "fr\camera3d\camera\shared\RawEditedLabel.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\service\yamlImporter\YamlPlaylistFormat.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\domain\Playlist.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\domain\PlaylistItem.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\domain\PlaylistStorage.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\domain\TextStyleConfig.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\domain\PlaylistFonts.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\domain\GoogleFontsCatalog.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\service\googleFonts\GoogleFontsStore.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\AutoAlignCore.kt"; SourceSet = "commonMain" }
    # SPM-like auto-alignment (Mat-in/Mat-out; autoalignSpm.kt is only its Android Bitmap wrapper) and
    # the pure-Kotlin 3x3 / focal length helpers it uses.
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\SpmAlignCore.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\PhantogramV2Geometry.kt"; SourceSet = "commonMain" }
    # Eye disparity and stereo window options of the auto alignments, and their panel.
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\AutoAlignOptions.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\PortableAutoAlignOptionsPanel.kt"; SourceSet = "commonMain" }
    # Rules and measure of the global disparity saved in the EXIF (Desc3d.globalDisparityPercent).
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\GlobalDisparity.kt"; SourceSet = "commonMain" }
    # Alignment of the left and right videos into a side-by-side one. The decoder and the encoder are behind
    # interfaces, implemented on desktop by VlcFrameReader.kt / MediaFoundationWriter.kt.
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\StereoVideoAligner.kt"; SourceSet = "commonMain" }
    # Options of this alignment (and the size of the video they give), and their panel.
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\VideoAlignOptions.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\PortableVideoAlignOptionsPanel.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\AlignmentTrack.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\VideoColors.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\Mp4.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_edit\videoalign\Mp4Metadata.kt"; SourceSet = "commonMain" }
    # The 3D EXIF of a stereo video as metadata keys of its mp4 (desc3d.*), used by Mp4Metadata.kt.
    @{ Path = "fr\camera3d\camera\shared\Video3dMetadata.kt"; SourceSet = "commonMain" }
    # Color matching of one eye on the other (Mat-in/Mat-out; colorMatch.kt is only its Android Bitmap wrapper).
    @{ Path = "fr\camera3d\camera\feature_edit\colormatch\ColorMatchCore.kt"; SourceSet = "commonMain" }
    # Icon of the 2 "Match colors" options (Canvas-drawn, mirrored for RIGHT; previews in Android-only ColorMatchIconPreview.kt).
    @{ Path = "fr\camera3d\camera\feature_gallery\ui\ColorMatchIcon.kt"; SourceSet = "commonMain" }
    # Names of the 3 files of a stereo video (left video, right video, first frames).
    @{ Path = "fr\camera3d\camera\feature_camera\video\VideoNaming.kt"; SourceSet = "commonMain" }
    # Portable Compose UI shared with the playlist editor screen (PlaylistScreen.kt on desktop /
    # PlaylistFragment.kt on Android). See PortablePlaylistUiAtoms.kt's header comment for why these
    # are separate from (not modifications of) the widely-used originals in the same directories.
    @{ Path = "fr\camera3d\camera\common\ui_components\PortablePlaylistUiAtoms.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\common\ui_components\ScreenWith3dotMenuAndSnackbar.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\common\ui_components\AnimatedSnackbarHost.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\common\ui_components\snackbar.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\common\ui_components\Text3D.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PlaylistScreenStrings.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PlaylistFieldsComposables.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PlaylistItemRow.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PlaylistItemScreenStrings.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PlaylistItemFieldsComposables.kt"; SourceSet = "commonMain" }
    # The whole playlist / playlist item editor screen layouts (PlaylistScreen.kt / PlaylistItemScreen.kt
    # on desktop are thin wrappers around them, passing only the platform-specific slots).
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PortablePlaylistScreen.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PortablePlaylistItemScreen.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PortableSlideshowSlides.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PortableFullscreenScroll.kt"; SourceSet = "commonMain" }
    # Stereo window of an image in front of the screen, used by PortableFullscreenScroll.kt.
    @{ Path = "fr\camera3d\camera\common\ui_components\PortableStereoWindow.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\StyledPositionedText.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\ComposableTextStyleEditor.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PortableGoogleFontPicker.kt"; SourceSet = "commonMain" }
    @{ Path = "fr\camera3d\camera\feature_playlists\ui\PortableCreditsRoll.kt"; SourceSet = "commonMain" }
)

# Java resources read by the files above, copied verbatim (src/main/resources -> src/commonMain/resources).
$resourcesToSync = @(
    "google_fonts\catalog.tsv" # font list of GoogleFontsCatalog.kt, see Android's tools/update-google-fonts-catalog.py
)

# Vector drawables backing the Exif3d info panel's icons (3D characteristic glyph, legend bubbles).
# Unlike $filesToSync above, these are NOT copied verbatim: Android vector XML allows two things
# Compose Multiplatform's resource system can't resolve at runtime (throws IllegalArgumentException
# from painterResource) - android:tint on the root <vector> and @android:color/* references on
# <path android:fillColor=...> - so both are rewritten below before being written to destination.
# Tint is dropped (the desktop Icon() composables tint these themselves) and @android:color/white
# becomes a literal #FFFFFFFF. Re-run this script after adding/changing any of these in CameraSync3D;
# a source path with attributes this rewrite doesn't know about fails loudly instead of shipping
# a drawable that crashes painterResource() at runtime.
$drawablesToSync = @(
    "ic_add_comment.xml"
    "ic_text_comment.xml"
    "ic_image_comment.xml"
    "outline_3d_24.xml"
)

if (-not (Test-Path $androidSrc)) {
    throw "CameraSync3D source root not found at '$androidSrc'. Pass -AndroidProjectPath if it's elsewhere."
}

# --- Forbidden-import check ---
# Compose Multiplatform mirrors AndroidX Compose's package names exactly (androidx.compose.animation.*,
# androidx.compose.foundation.*, androidx.compose.material3.*, androidx.compose.material.icons.*,
# androidx.compose.runtime.*, androidx.compose.ui.*), which is what makes syncing Compose UI files at
# all possible - so those import prefixes are allowed. Two androidx.compose.ui subpackages are
# Android-resource-only and stay forbidden despite the prefix match: androidx.compose.ui.res
# (stringResource(Int)/colorResource(Int)/painterResource(Int), which resolve Android R ids - Compose
# Multiplatform's desktop equivalent is org.jetbrains.compose.resources.stringResource(StringResource),
# a different API) and androidx.compose.ui.tooling (only Android Studio actually renders @Preview).
# Anything under bare android.* or any other androidx.* (hilt, navigation, activity, fragment,
# lifecycle, documentfile, core, ...) stays forbidden as before.
function Test-ForbiddenImportLine([string]$line) {
    if ($line -notmatch '^\s*import\s+(android\.|androidx\.)') { return $false }
    if ($line -match '^\s*import\s+android\.') { return $true }
    if ($line -match '^\s*import\s+androidx\.compose\.ui\.res(\.|$)') { return $true }
    if ($line -match '^\s*import\s+androidx\.compose\.ui\.tooling(\.|$)') { return $true }
    if ($line -match '^\s*import\s+androidx\.compose\.(animation|foundation|material3|material\.icons|runtime|ui)(\.|$)') { return $false }
    return $true
}

# --- JSON and YAML parsers version check ---
# CameraSync3D declares its dependencies through the Gradle version catalog
# (gradle\libs.versions.toml) rather than as inline "group:name:version" strings, so resolve
# "group:name" -> version from there.
function Get-AndroidCatalogLibraries([string]$projectPath) {
    $libs = @{}
    $tomlPath = Join-Path $projectPath "gradle\libs.versions.toml"
    if (-not (Test-Path $tomlPath)) { return $libs }
    $content = Get-Content -Path $tomlPath -Raw
    $versionRefs = @{}
    foreach ($m in [regex]::Matches($content, '(?m)^\s*([\w.-]+)\s*=\s*"([^"]+)"\s*$')) {
        $versionRefs[$m.Groups[1].Value] = $m.Groups[2].Value
    }
    foreach ($m in [regex]::Matches($content, '(?m)^\s*[\w.-]+\s*=\s*\{[^}]*group\s*=\s*"([^"]+)"[^}]*name\s*=\s*"([^"]+)"[^}]*version\.ref\s*=\s*"([^"]+)"[^}]*\}')) {
        $ref = $m.Groups[3].Value
        if ($versionRefs.ContainsKey($ref)) { $libs["$($m.Groups[1].Value):$($m.Groups[2].Value)"] = $versionRefs[$ref] }
    }
    return $libs
}
$androidCatalog = Get-AndroidCatalogLibraries $AndroidProjectPath

$androidBuildFile = Join-Path $AndroidProjectPath "app\build.gradle"
$desktopBuildFile = Join-Path $repoRoot "build.gradle.kts"
# sbs3Dfullscreen also declares its dependencies in gradle\libs.versions.toml (same catalog format).
$desktopCatalog = Get-AndroidCatalogLibraries $repoRoot

# Desc3d.kt/YamlPlaylistFormat.kt parse the data exchanged between the two apps with these libraries, so a drift here
# is worth flagging even though it can't break the sync/copy itself.
foreach ($coord in @("org.jetbrains.kotlinx:kotlinx-serialization-json", "org.snakeyaml:snakeyaml-engine")) {
    $androidVersion = $androidCatalog[$coord]
    $desktopVersion = $desktopCatalog[$coord]
    if (-not $androidVersion) {
        Write-Warning "${coord} not found in CameraSync3D's gradle\libs.versions.toml - skipping its version check."
    } elseif (-not $desktopVersion) {
        Write-Warning "${coord} ($androidVersion) is declared in CameraSync3D but not in sbs3Dfullscreen's gradle\libs.versions.toml."
    } elseif ($androidVersion -ne $desktopVersion) {
        Write-Warning "Version mismatch for ${coord}: CameraSync3D uses $androidVersion, sbs3Dfullscreen uses $desktopVersion. Update gradle\libs.versions.toml to match - otherwise EXIF3D/playlist YAML data written by one app may not round-trip through the other."
    } else {
        Write-Host "Version OK: $coord = $androidVersion"
    }
}

# --- OpenCV version check ---
# Android declares a real Maven version; desktop vendors a local jar (no Maven coordinate to
# read), so this compares Android's declared version against the vendored jar's filename, which
# encodes the version by OpenCV's own convention (5.1.0 -> opencv-510.jar - see libs/opencv/README.md).
function Get-AndroidOpenCvVersion([string]$buildFilePath) {
    if (-not (Test-Path $buildFilePath)) { return $null }
    $content = Get-Content -Path $buildFilePath -Raw
    $m = [regex]::Match($content, 'org\.opencv:opencv:(\d+)\.(\d+)\.(\d+)(?:\.\d+)?')
    if (-not $m.Success) { return $null }
    return [PSCustomObject]@{
        Full  = $m.Value.Substring($m.Value.LastIndexOf(':') + 1)
        Major = $m.Groups[1].Value
        Minor = $m.Groups[2].Value
        Patch = $m.Groups[3].Value
    }
}

$androidOpenCv = Get-AndroidOpenCvVersion (Join-Path $AndroidProjectPath "app\build.gradle")
if (-not $androidOpenCv -and $androidCatalog.ContainsKey('org.opencv:opencv')) {
    $cv = [regex]::Match($androidCatalog['org.opencv:opencv'], '^(\d+)\.(\d+)\.(\d+)')
    if ($cv.Success) {
        $androidOpenCv = [PSCustomObject]@{ Full = $androidCatalog['org.opencv:opencv']; Major = $cv.Groups[1].Value; Minor = $cv.Groups[2].Value; Patch = $cv.Groups[3].Value }
    }
}
$opencvDir = Join-Path $repoRoot "libs\opencv"
if (-not $androidOpenCv) {
    Write-Warning "Could not find an org.opencv:opencv:<version> declaration in CameraSync3D's app\build.gradle or gradle\libs.versions.toml - skipping OpenCV version check."
} else {
    $expectedJarName = "opencv-$($androidOpenCv.Major)$($androidOpenCv.Minor)$($androidOpenCv.Patch).jar"
    $expectedJarPath = Join-Path $opencvDir $expectedJarName
    $existingJars = if (Test-Path $opencvDir) { Get-ChildItem $opencvDir -Filter "opencv-*.jar" } else { @() }

    if (Test-Path $expectedJarPath) {
        Write-Host "OpenCV version OK: CameraSync3D uses $($androidOpenCv.Full), found matching $expectedJarName"
    } elseif ($existingJars.Count -gt 0) {
        Write-Warning "OpenCV version mismatch: CameraSync3D uses $($androidOpenCv.Full) (expects $expectedJarName), but libs\opencv\ has $(($existingJars.Name) -join ', ') instead. Re-vendor the matching OpenCV Windows build - see libs/opencv/README.md."
    } else {
        Write-Host "OpenCV not vendored yet ($expectedJarName expected once you do - see libs/opencv/README.md)."
    }
}

# --- Kotlin version check ---
function Get-AndroidKotlinVersion([string]$rootBuildFilePath) {
    # The version catalog's `kotlin = "x"` is what the Kotlin plugins actually build with (see
    # `alias libs.plugins.jetbrains.kotlin.android` in build.gradle): prefer it over build.gradle's
    # legacy ext.kotlin_version, which can go stale without affecting the build at all.
    $tomlPath = Join-Path (Split-Path -Parent $rootBuildFilePath) "gradle\libs.versions.toml"
    if (Test-Path $tomlPath) {
        $m = [regex]::Match((Get-Content -Path $tomlPath -Raw), '(?m)^\s*kotlin\s*=\s*"([\d.]+)"')
        if ($m.Success) { return $m.Groups[1].Value }
    }
    if (-not (Test-Path $rootBuildFilePath)) { return $null }
    $content = Get-Content -Path $rootBuildFilePath -Raw
    $m = [regex]::Match($content, "kotlin_version\s*=\s*['""]([\d.]+)['""]")
    if ($m.Success) { return $m.Groups[1].Value }
    return $null
}

$androidKotlin = Get-AndroidKotlinVersion (Join-Path $AndroidProjectPath "build.gradle")
# Same catalog format on both sides: read the `kotlin = "x"` entry of each gradle\libs.versions.toml.
$desktopKotlin = Get-AndroidKotlinVersion $desktopBuildFile
if (-not $androidKotlin -or -not $desktopKotlin) {
    Write-Warning "Could not determine Kotlin version for one or both projects - skipping Kotlin version check."
} elseif ($androidKotlin -ne $desktopKotlin) {
    Write-Warning "Kotlin version mismatch: CameraSync3D uses $androidKotlin, sbs3Dfullscreen uses $desktopKotlin. The synced files should still compile across adjacent versions, but keeping them aligned avoids subtle language/stdlib differences."
} else {
    Write-Host "Kotlin version OK: $androidKotlin"
}

# --- Hand-ported (non-syncable) auto-align files drift check ---
# autoalign2d.kt and autoalignByHomography.kt can't be synced verbatim (see $filesToSync's
# comment): they're saturated with android.graphics.Bitmap / org.opencv.android.Utils calls that
# don't exist on desktop JVM, so the forbidden-import check below would refuse them anyway.
# Instead, AutoAlign.kt's alignAndCrop/alignAndCropHomography are hand-ported copies of their
# algorithms (matcher choice, RANSAC/homography estimation, crop-rect math), recorded via a
# SOURCE_HASH comment in AutoAlign.kt at the time they were last hand-updated. This compares that
# recorded hash against the live Android file so a future algorithm change there doesn't silently
# drift out of sync on desktop.
$filesToWarnIfChanged = @(
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\autoalign2d.kt"; SourceHashName = "autoalign2d.kt" }
    @{ Path = "fr\camera3d\camera\feature_edit\autoalign\autoalignByHomography.kt"; SourceHashName = "autoalignByHomography.kt" }
)
$autoAlignKtPath = Join-Path $repoRoot "src\desktopMain\kotlin\AutoAlign.kt"
$autoAlignKtContent = if (Test-Path $autoAlignKtPath) { Get-Content -Path $autoAlignKtPath -Raw } else { $null }

foreach ($entry in $filesToWarnIfChanged) {
    $sourcePath = Join-Path $androidSrc $entry.Path
    if (-not (Test-Path $sourcePath)) {
        Write-Warning "Skipping drift check for missing source file: $sourcePath"
        continue
    }
    if (-not $autoAlignKtContent) {
        Write-Warning "Cannot check drift for $($entry.SourceHashName): AutoAlign.kt not found at $autoAlignKtPath"
        continue
    }
    $recordedMatch = [regex]::Match($autoAlignKtContent, "SOURCE_HASH $([regex]::Escape($entry.SourceHashName)):\s*([0-9A-Fa-f]{64})")
    if (-not $recordedMatch.Success) {
        Write-Warning "AutoAlign.kt has no 'SOURCE_HASH $($entry.SourceHashName): <sha256>' comment to check drift against."
        continue
    }
    $recordedHash = $recordedMatch.Groups[1].Value
    $liveHash = (Get-FileHash -Path $sourcePath -Algorithm SHA256).Hash
    if ($liveHash -ieq $recordedHash) {
        Write-Host "Drift check OK: $($entry.SourceHashName) unchanged since AutoAlign.kt was last hand-updated."
    } else {
        Write-Warning "$($entry.SourceHashName) has changed in CameraSync3D since AutoAlign.kt was last hand-updated (source hash mismatch). Review the diff in $sourcePath and update AutoAlign.kt's alignAndCrop/alignAndCropHomography by hand to match, then refresh its SOURCE_HASH comment to $liveHash."
    }
}

$copied = 0
foreach ($entry in $filesToSync) {
    $sourcePath = Join-Path $androidSrc $entry.Path
    $destPath = Join-Path $repoRoot "src\$($entry.SourceSet)\kotlin\$($entry.Path)"

    if (-not (Test-Path $sourcePath)) {
        Write-Warning "Skipping missing source file: $sourcePath"
        continue
    }


    # Fail loudly rather than silently sync a file that picked up an Android-only import -
    # these files are shared verbatim, so this would break the desktop build.
    $forbiddenImports = Get-Content -Path $sourcePath | Where-Object { Test-ForbiddenImportLine $_ }
    if ($forbiddenImports) {
        Write-Error "Refusing to sync $($entry.Path): contains Android-only imports:`n$($forbiddenImports -join "`n")"
        continue
    }

    New-Item -ItemType Directory -Force -Path (Split-Path $destPath) | Out-Null
    if ($entry.Downgrade) {
        # Synced with a few API-level swaps (see the entry's comment). Refuse to sync rather than ship a
        # half-patched file if Android's code no longer matches a swap.
        $content = [System.IO.File]::ReadAllText($sourcePath)
        $unmatched = $entry.Downgrade | Where-Object { -not [regex]::IsMatch($content, $_.Pattern) }
        if ($unmatched) {
            Write-Error "Refusing to sync $($entry.Path): its Downgrade patterns no longer match the Android file - update them in this script:`n$(($unmatched | ForEach-Object { $_.Pattern }) -join "`n")"
            continue
        }
        foreach ($swap in $entry.Downgrade) { $content = [regex]::Replace($content, $swap.Pattern, $swap.Replacement) }
        [System.IO.File]::WriteAllText($destPath, $content, (New-Object System.Text.UTF8Encoding $false))
        Write-Host "Synced (downgraded for Compose 1.12) $($entry.Path) -> src\$($entry.SourceSet)\kotlin\$($entry.Path)"
    } else {
        Copy-Item -Path $sourcePath -Destination $destPath -Force
        Write-Host "Synced $($entry.Path) -> src\$($entry.SourceSet)\kotlin\$($entry.Path)"
    }
    $copied++
}

Write-Host "`nDone: $copied/$($filesToSync.Count) files synced."

# --- Java resources sync (verbatim) ---
$resourcesCopied = 0
foreach ($name in $resourcesToSync) {
    $sourcePath = Join-Path $AndroidProjectPath "app\src\main\resources\$name"
    $destPath = Join-Path $repoRoot "src\commonMain\resources\$name"
    if (-not (Test-Path $sourcePath)) {
        Write-Warning "Skipping missing resource: $sourcePath"
        continue
    }
    New-Item -ItemType Directory -Force -Path (Split-Path $destPath) | Out-Null
    Copy-Item -Path $sourcePath -Destination $destPath -Force
    Write-Host "Synced $name -> src\commonMain\resources\$name"
    $resourcesCopied++
}
Write-Host "Done: $resourcesCopied/$($resourcesToSync.Count) resources synced."

# --- Drawable sync (rewritten, not verbatim - see $drawablesToSync's comment above) ---
$androidDrawableDir = Join-Path $AndroidProjectPath "app\src\main\res\drawable"
$destDrawableDir = Join-Path $repoRoot "src\commonMain\composeResources\drawable"

$drawablesCopied = 0
foreach ($name in $drawablesToSync) {
    $sourcePath = Join-Path $androidDrawableDir $name
    $destPath = Join-Path $destDrawableDir $name

    if (-not (Test-Path $sourcePath)) {
        Write-Warning "Skipping missing drawable: $sourcePath"
        continue
    }

    $content = Get-Content -Path $sourcePath -Raw
    $rewritten = $content -replace '\s+android:tint="[^"]*"', '' -replace '@android:color/white', '#FFFFFFFF'

    # Any other @android:... or @color/... reference has no known-safe literal to substitute -
    # fail loudly rather than ship a drawable that will throw at painterResource() runtime.
    if ($rewritten -match '@(android:)?color/') {
        Write-Error "Refusing to sync $name`: contains an unhandled color reference this script doesn't know how to rewrite (only @android:color/white -> #FFFFFFFF is handled)."
        continue
    }

    New-Item -ItemType Directory -Force -Path $destDrawableDir | Out-Null
    Set-Content -Path $destPath -Value $rewritten -NoNewline
    Write-Host "Synced (rewritten) $name -> src\commonMain\composeResources\drawable\$name"
    $drawablesCopied++
}

Write-Host "Done: $drawablesCopied/$($drawablesToSync.Count) drawables synced."

# --- Shared strings sync (rewritten, not verbatim) ---
# CameraSync3D keeps every string the shared composables need (PlaylistScreenStrings,
# PlaylistItemScreenStrings, TextStyleEditorStrings, ...) in res/values{,-fr}/strings_shared.xml,
# so each text is written once. Android requires \' and \" escapes; Compose Multiplatform shows
# the backslash literally, so both are un-escaped here. Android-only constructs that Compose
# Multiplatform can't resolve (@string/ references, \@ / \? escapes, plurals, string-arrays,
# xliff/tools attributes) fail the sync loudly. A key that also exists in this repo's own
# strings.xml would be a duplicate resource (resource generation fails) - also refused, with the
# fix being to delete the desktop copy and use the shared key.
$stringsSynced = 0
foreach ($suffix in @("", "-fr")) {
    $sourcePath = Join-Path $AndroidProjectPath "app\src\main\res\values$suffix\strings_shared.xml"
    $destDir = Join-Path $repoRoot "src\commonMain\composeResources\values$suffix"
    $destPath = Join-Path $destDir "strings_shared.xml"
    $desktopOwnPath = Join-Path $destDir "strings.xml"

    if (-not (Test-Path $sourcePath)) {
        Write-Warning "Skipping missing shared strings file: $sourcePath"
        continue
    }
    $content = [IO.File]::ReadAllText($sourcePath)

    $withoutComments = [regex]::Replace($content, '(?s)<!--.*?-->', '')
    $unsupported = [regex]::Matches($withoutComments, '@string/|\\@|\\\?|<plurals|<string-array|xliff:|tools:')
    if ($unsupported.Count -gt 0) {
        Write-Error "Refusing to sync values$suffix\strings_shared.xml: contains Android-only constructs Compose Multiplatform can't resolve: $(($unsupported | ForEach-Object Value | Sort-Object -Unique) -join ', ')"
        continue
    }

    $sharedKeys = [regex]::Matches($content, '<string name="([^"]+)"') | ForEach-Object { $_.Groups[1].Value }
    if (Test-Path $desktopOwnPath) {
        $desktopKeys = [regex]::Matches([IO.File]::ReadAllText($desktopOwnPath), '<string name="([^"]+)"') | ForEach-Object { $_.Groups[1].Value }
        $duplicates = $sharedKeys | Where-Object { $desktopKeys -contains $_ }
        if ($duplicates) {
            Write-Error "Refusing to sync values$suffix\strings_shared.xml: these keys also exist in src\commonMain\composeResources\values$suffix\strings.xml - delete them there and use the shared key: $($duplicates -join ', ')"
            continue
        }
    }

    $rewritten = $content.Replace("\'", "'").Replace('\"', '"')
    $rewritten = $rewritten -replace '(<\?xml[^>]*\?>\r?\n)', "`$1<!-- GENERATED by tools/sync-from-android.ps1 from CameraSync3D's res/values$suffix/strings_shared.xml. Never edit this copy. -->`n"
    New-Item -ItemType Directory -Force -Path $destDir | Out-Null
    [IO.File]::WriteAllText($destPath, $rewritten, [Text.UTF8Encoding]::new($false))
    Write-Host "Synced (rewritten) values$suffix\strings_shared.xml ($($sharedKeys.Count) strings) -> src\commonMain\composeResources\values$suffix\strings_shared.xml"
    $stringsSynced++
}
Write-Host "Done: $stringsSynced/2 shared strings files synced."
