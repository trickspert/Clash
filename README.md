# GlassCam + Arena Coach

This repository holds two Android apps.

| App | What it is | Download |
|---|---|---|
| **GlassCam** | Minimalist camera for Galaxy phones: iOS 26-style layout, Liquid Glass controls, live LUTs, Digicam mode | [Latest release](https://github.com/trickspert/Clash/releases/latest) |
| Arena Coach | Records a match and gives post-match coaching | `dist/ArenaCoach-1.0.0.apk` |

## GlassCam

Tuned for the Galaxy S24 / S25 / S26 Ultra; runs on Android 12+.

- Liquid Glass buttons that blur and refract the live preview
- Smooth lens zoom (.6 / 1 / 2 / 3 / 5) with a fine zoom dial and haptic lens ticks
- 10 built-in looks and `.cube` LUT import, graded live in preview, video and photos
- Digicam mode: CCD Compact 2003, Flip Phone 2004, Point & Shoot 2007 with date stamp, Webcam 2001

**Install:** open [Releases](https://github.com/trickspert/Clash/releases/latest) on your phone, download `GlassCam-<version>.apk`, open it and allow "Install unknown apps" once.

Source, build steps and how it works: [`GlassCam/README.md`](GlassCam/README.md). A new release is published automatically when `versionName` in `GlassCam/app/build.gradle.kts` is bumped.

---

## Arena Coach

An Android app that records your screen while you play a match, then reviews the recording afterwards and tells you what you could have done better: which defenses to use, where to place them, when to place them, and how you spent your elixir.

It **only watches**. It never taps, places cards or touches the game in any way, and analysis runs only after the match is over. That keeps it within the game's rules: a bot that plays for you during a live match is not allowed and gets accounts banned.

### Install

1. Download `dist/ArenaCoach-1.0.0.apk` to your phone (Android 10 or newer).
2. Open it. If asked, allow "Install unknown apps" for your browser or file manager.
3. The APK is signed with a debug key, so Play Protect may warn you. Tap "Install anyway".

### Use

1. **Settings → Anthropic API key.** Sign in at console.anthropic.com, go to API keys, and create one. The key is stored only on your phone and is sent only to `api.anthropic.com`.
2. On the home screen, type your 8-card deck.
3. Tap **Start recording**, then allow screen capture. The app moves to the background. Open the game and play.
4. Right after you lose a bad trade or tower, pull down the notification and tap **Mark mistake**. The coach takes extra frames around each mark.
5. When the match ends, tap **Stop** in the notification. The match review screen opens.
6. Optionally add a note (for example "got crushed by a tank push on the left"), then tap **Analyze**.

The report contains:
- **Summary** and the likely result.
- **Cards seen**: yours and your opponent's.
- **Key moments**: worst first, each with the frame, what happened, the better play and an exact placement tip.
- **How to defend what you faced**: for each opponent threat, the best answer from your deck, where to place it and when.
- **Elixir** management notes, plus your **top tips** to practise.

### How it works

| Part | File |
|---|---|
| Screen recording: MediaProjection + MediaRecorder, foreground service with Mark and Stop actions | `app/src/main/java/com/aero/arenacoach/record/RecorderService.kt` |
| Recording size and frame-sampling plan, extra frames around marks (pure, unit-tested) | `record/RecordMath.kt` |
| Frame extraction to JPEG | `analysis/FrameExtractor.kt` |
| Claude request: Claude Opus 5.5, images plus a structured JSON report schema, server-side fallback | `analysis/CoachClient.kt` |
| Report schema and parser | `analysis/Report.kt` |
| UI (Jetpack Compose) | `ui/Screens.kt`, `ui/MainViewModel.kt` |

Each recording is kept in the app's private storage at `files/matches/<id>/`, which holds `video.mp4`, `meta.json`, `report.json` and `frames/`.

Cost: one analysis with 30 frames sends roughly 30–40k input tokens. That works out to a few cents to roughly $0.30 per match at current Claude Opus 5.5 prices. You can change the frame count in Settings (8–60).

### Build

You need JDK 17+ and an Android SDK with platform 35 and build-tools 35.

```
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:testDebugUnitTest :app:assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

Before you share the app publicly, replace the debug signing in `app/build.gradle.kts` with your own keystore.
