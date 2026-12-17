# GlassCam

A minimalist camera for Galaxy phones, tuned for the S24 / S25 / S26 Ultra. The layout follows the iOS 26 camera, the controls are Liquid Glass, and live LUTs are applied to the preview, photos and video. A Digicam mode emulates four classes of old digital cameras.

## Install

1. Open the repository's [latest release](https://github.com/trickspert/Clash/releases/latest) on your phone and download `GlassCam-<version>.apk`.
2. Open the APK. Allow "Install unknown apps" for your browser once. Play Protect may warn because the APK is signed with a debug key: tap "Install anyway".
3. Android 12 or newer is required. Glass refraction needs Android 13 or newer; on Android 12 the glass is blur only.

## Using it

| Action | Gesture |
|---|---|
| Change mode (Digicam / Photo / Video) | Tap the mode capsule, or swipe left or right on the viewfinder |
| Jump between lenses | Tap `.6  1×  2  3  5`; the zoom glides in log space with a haptic tick at each lens |
| Fine zoom | Drag sideways on the zoom capsule to open the dial, or pinch |
| Focus and exposure | Tap to focus, then drag up or down to set exposure |
| AE/AF lock | Long-press the viewfinder |
| Camera controls (flash, format, timer, grid, mirror, 4K, date stamp) | Swipe up on the viewfinder or tap the chevron |
| Looks / LUTs | Tap the sparkle button: pick a look, set its intensity, or **Import .cube** |
| Delete an imported LUT | Long-press it |
| Shutter | Shutter button, or either volume key |

### Looks (built in)

Golden, Portrait, Teal Orange, Chrome, Vivid, Faded, Bleach, Neon, Noir and Mono Soft. They are generated procedurally as 33³ LUTs, so the app ships no binary assets. Any 3D `.cube` file (from Resolve, Lightroom packs and similar) can be imported. 1D LUTs are rejected with a message.

### Digicam styles

| Style | Saved size | Character |
|---|---|---|
| CCD Compact (2003) | 2048×1536 | punchy CCD colour, hot highlights, slight magenta |
| Flip Phone (2004) | 640×480 | green cast, smeared detail, JPEG encoded twice at low quality, 15 fps preview |
| Point & Shoot (2007) | 2592×1944 | warm and saturated, orange LED date stamp on by default |
| Webcam (2001) | 320×240 | washed out, blue, heavy vignette, chunky pixels, 15 fps preview |

Photos are saved at the era's real resolution. Movie mode records 480p, at 15 fps for the low-end styles. The values are tuned by eye; they are not measured from specific camera models.

Photos go to `Pictures/GlassCam` and videos to `Movies/GlassCam`.

## How it works

| Part | File |
|---|---|
| CameraX binding per mode, zoom, focus, exposure, capture, recording, orientation | `camera/CameraSession.kt` |
| Lens buttons, labels, log-space zoom easing, dial mapping (pure, unit-tested) | `camera/ZoomMath.kt` |
| Live preview and video grading: CameraX `SurfaceProcessor` + GLES 3 | `gl/LookProcessor.kt`, `gl/LookProgram.kt`, `gl/EglCore.kt` |
| 3D LUT, `.cube` parser/writer, built-in looks, grading maths (pure, unit-tested) | `look/Lut3D.kt`, `look/CubeParser.kt`, `look/BuiltInLuts.kt`, `look/LookMath.kt` |
| Still pipeline: orient, crop, era downscale, LUT/look on all cores, date stamp, JPEG, MediaStore | `look/PhotoPipeline.kt`, `look/ImageMath.kt`, `look/DateStamp.kt` |
| Digicam style definitions | `look/DigicamStyle.kt` |
| Liquid Glass: backdrop recording, blur + AGSL refraction, rim light | `ui/glass/LiquidGlass.kt` |
| Screen, controls, panels | `ui/CameraScreen.kt`, `ui/Controls.kt`, `ui/Panels.kt` |

The GLSL in `LookProgram.kt` mirrors `LookMath.grade` step for step, so the preview matches the saved photo. When no look, no digicam style and no 1:1 crop is active, photos take CameraX's direct-to-Gallery path at full quality.

## Build

```
cd GlassCam
./gradlew testDebugUnitTest assembleRelease
```

The CI workflow (`.github/workflows/glasscam.yml`) runs these on every push that touches `GlassCam/` and keeps the APK as a workflow artifact. To publish a release, bump `versionName` (and `versionCode`) in `app/build.gradle.kts` and update `RELEASE_NOTES.md`; the next push publishes release `glasscam-v<versionName>` with the APK. Pushing a `glasscam-v*` tag does the same.
