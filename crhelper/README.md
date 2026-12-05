# CR Helper (Sandbox)

An Android app (API 29+, Kotlin) that watches the screen with MediaProjection, reads the arena with
on-device computer vision, and draws a real-time placement recommendation in a touch-through
overlay: `{card, tile_x, tile_y, confidence, reason}`.

> **Safety / ToS note.** This is a sandbox / educational design artifact. Using it during real
> Clash Royale matches violates Supercell's Terms of Service (third-party tools that give an
> advantage) and can get the account banned. Run it in **Synthetic** mode or against your own
> recordings and test setups. The app never taps, never injects input, never reads or writes game
> memory, never touches network traffic, needs no root and uses no accessibility service: it only
> looks at pixels and draws on top.

## Build

You need JDK 17+ and an Android SDK with platform 35 and build-tools 35.

```bash
cd crhelper
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:testDebugUnitTest      # pure-logic unit tests
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Dependencies: Compose BOM 2025.05.01, OpenCV 4.10.0 (`org.opencv:opencv`, Maven Central),
TensorFlow Lite 2.16.1, ML Kit Text Recognition 16.0.1 (bundled Latin model), coroutines 1.10.2.

## Run

1. Open the app, grant **Display over other apps** when asked, and allow notifications.
2. Pick a deck: Hog 2.6, Golem Beatdown or Log Bait.
3. Tap **Synthetic** first. A simulated match drives the engine and the overlay with no capture
   and no model, so you can check the FSM, the arrows, the ghost sprite and the cooldown ring.
4. **Start capture** asks for screen-capture consent, starts the foreground service and shows the
   overlay. The notification has **Hide/Show**, **Dump frame** and **Stop**.
5. Drag the panel by its header, resize it with the bottom-right handle, and hide only the guide
   layer with ◐.

## Calibrate (required before capture mode means anything)

The screen ROIs in `assets/layout.json` are **unverified placeholders**. To calibrate them:

1. Start capture, open the game screen you want to model, then tap **Dump frame**.
   `adb pull /sdcard/Android/data/com.sandbox.crhelper/files/dumps/`
2. Measure the arena grid, elixir bar, elixir digit, the 4 hand slots, the timer and the 6 tower
   labels as fractions of the frame's width and height. Set `"calibrated": true`.
3. `adb push layout.json /data/local/tmp/ && adb shell run-as com.sandbox.crhelper cp /data/local/tmp/layout.json files/`
   (`files/layout.json` overrides the asset; the same works for `files/decks.json`).
4. Turn on **Show screen ROIs** and check that the cyan rectangles sit on the right things.
5. Crop card art from the dumps into `assets/cards/<card_id>.png` (hand recognition + ghost sprite).
6. Train a YOLOv8-nano on labelled arena crops, export it to TFLite and drop it in
   `assets/models/` (see `assets/models/README.md`). Without it, the engine sees no units.

## Layout

```
crhelper/
├── settings.gradle.kts, build.gradle.kts, gradle.properties, gradlew
├── tools/gen_decks.py                   # regenerates assets/decks.json (heatmaps, counters, scripts)
└── app/
    ├── build.gradle.kts
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml       # FOREGROUND_SERVICE(_MEDIA_PROJECTION), SYSTEM_ALERT_WINDOW, POST_NOTIFICATIONS
        │   ├── assets/decks.json         # 3 decks + 39-card catalog
        │   ├── assets/layout.json        # screen ROIs (calibrate!)
        │   ├── assets/models/, cards/    # your detector + card templates (not bundled)
        │   └── java/com/sandbox/crhelper/
        │       ├── MainActivity.kt       # permissions, MediaProjection consent, start/stop
        │       ├── LiveEngine.kt         # process-wide hub: deck, engine, StateFlows
        │       ├── capture/  ScreenCaptureService.kt, SyntheticStateInjector.kt, ScreenSize.kt
        │       ├── vision/   VisionPipeline.kt, YoloDetector.kt, YoloDecoder.kt, CardMatcher.kt,
        │       │             TextOcr.kt, TextParsers.kt, ScreenLayout.kt, FrameState.kt
        │       ├── deck/     DeckContextRepository.kt, DeckParser.kt, DeckModels.kt
        │       ├── decision/ DecisionEngine.kt, ModeFsm.kt, Kalman.kt, Tracker.kt,
        │       │             PathPredictor.kt, ElixirModel.kt
        │       ├── overlay/  OverlayService.kt, GuideView.kt, PanelView.kt
        │       └── ui/       SettingsScreen.kt (Compose), Prefs.kt
        └── test/java/com/sandbox/crhelper/  DecisionEngineTest.kt, VisionMathTest.kt
```

## Data path

```
MediaProjection ─► VirtualDisplay ─► ImageReader (RGBA, ≤720 px wide, 15–30 FPS throttle)
   └─► capture thread: latest image → Bitmap (row padding handled); dropped if the analyzer is busy
        └─► analysis thread: VisionPipeline.process()
              ├─ OpenCV  : elixir-bar HSV fill, health-bar team colour
              ├─ TFLite  : YOLOv8n on the arena crop → letterbox unmap → tile coords (17×32)
              ├─ OpenCV  : hand slots × deck templates (TM_CCOEFF_NORMED, unique assignment)
              └─ ML Kit  : one OCR call on a composite strip (elixir digit, timer, 6 towers), every 300 ms
            ─► FrameState ─► DecisionEngine.recommend(frame, deck) ─► Placement
                                                               └─► StateFlow ─► OverlayService (Canvas)
```

Every vision stage degrades on its own. Whatever can't be read becomes `null` and is listed in
`FrameState.notes`, which the panel shows.

## Decision engine

- **Tracking:** greedy nearest-neighbour association per (card, team) with speed gating, plus a
  constant-velocity **Kalman filter** per unit in tile space. Swarm units seen within 1.5 s and 4
  tiles of each other count as one deployment, so enemy elixir is deducted once.
- **Push prediction:** Kalman speed, plus a lane model (ground units cross at the bridge, then go
  for the lane's princess tower or the king if it's down; flyers blend the observed heading in).
  Output is a predicted path and an ETA.
- **Threats:** enemy units on our half, within 2 tiles of the river, or with ETA ≤ 7 s, grouped
  per lane. Score = elixir value / (1 + ETA/3).
- **Counter choice:** the deck's `counters[threat]` (or attribute-based generic counters), scored
  with effectiveness, expected elixir trade (`eff × covered elixir − cost`, where spells cover
  every unit in their radius at impact time), heatmap value, wait-for-elixir time and a penalty
  for spending the win condition on defense.
- **Tiles:** anchors (`CENTER_PULL`, `INTERCEPT`, `ON_TARGET`, `TOWER_FRONT`, `BRIDGE`,
  `BACK_CORNER`, `ENEMY_TOWER`, …) are refined within 0–2 tiles toward the deck heatmap. Only
  deployable tiles are used (own half, a pocket once an enemy princess tower is down, anywhere for
  spells and Goblin Barrel).
- **Timing:** `placeInMs`. A pull building drops about 1 s before the unit crosses the river, and
  anything unaffordable waits for elixir. The overlay's cooldown ring counts this down to "NOW".
- **FSM:** `DEFEND` (entered immediately on a threat), `COUNTERPUSH` (after DEFEND while ≥ 3
  elixir of own troops push, max 8 s), `SPELL_CYCLE` (calm), `OVERTIME` (absorbing). Calm
  transitions need 700 ms of agreement to stop flicker.
- **Win-condition scripts:** ordered rules in `decks.json` (`when` mode / elixir / enemy elixir /
  time / card in hand / tower HP / ally value → `do` PUSH / SPELL / CYCLE / WAIT with card,
  anchor and lane). Examples: Hog at the bridge with 7+ elixir, Golem in the back at 10 or in
  double elixir, Rocket the damaged tower in overtime.
- **Elixir model:** 1 per 2.8 s, ×2 in the last minute and in overtime, ×3 in the last minute of
  overtime. These are sandbox constants in `ElixirModel`; verify them against the game version
  you model.

## decks.json schema (v1)

```jsonc
{
  "schema_version": 1,
  "cards": { "<id>": { "name", "elixir", "type": "troop|building|spell", "flying", "hits_air",
             "buildings_only", "splash", "swarm", "tank", "deploy_anywhere",
             "speed" /*tiles/s*/, "threat" /*1-10*/, "spell_radius", "spell_delay_s" } },
  "decks": [ {
    "deck_id", "name", "archetype", "cards": [8 ids],
    "elixir_thresholds": { "defend_min", "push_min", "spell_cycle_min", "leak_warn" },
    "counters": { "<enemy id>": [ { "card", "anchor", "effectiveness" } ] },
    "placement_heatmap": [17][32],            // x-major, y=1 own king … y=32 enemy king, 0..1
    "win_condition": { "primary", "summary", "script": [ { "when": {…}, "do": {…}, "reason" } ] }
  } ]
}
```

Speeds, threat scores, effectiveness values, spell radii and heatmaps are hand-tuned simulator
heuristics, not game data. Elixir costs are the public card costs.

## Overlay details

- **Guide layer:** full screen, `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
  FLAG_LAYOUT_NO_LIMITS`, so every tap reaches the game. Android 12+ blocks touches through an
  untrusted overlay whose opacity is above 0.8, so the window alpha is capped at 0.8 there.
- **Panel:** `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_NO_LIMITS` (touchable,
  non-modal), with drag, resize and position saved across runs.
- Hide/show from the notification. The panel's ◐ hides only the guide layer.
- MediaProjection also captures our own overlay. Vision drops detections under the panel, and the
  guide layer draws thin strokes and translucent fills only. Keep the panel off the arena.

## Latency

`DecisionEngine.recommend` costs < 10 ms per frame on a desktop JVM (measured in the unit test,
including first-call JIT). The panel shows per-stage timings (`det`, `ocr`, `dec`) from the
device. The < 200 ms budget is mainly YOLO on the CPU: measure it on your device, and if it is too
slow, lower the model input size (`imgsz=320`) or the capture FPS.

## Verification status

| What | Status |
|---|---|
| Pure logic (deck parser, geometry, YOLO decode/NMS, OCR parsers, Kalman, tracker, FSM, engine, simulator) | 19 JVM unit tests pass; 5-minute synthetic matches for all 3 decks hit every FSM state, max decide time < 10 ms |
| Android services, overlay, vision (OpenCV / TFLite) | Type-checked against the Android 14 framework, OpenCV 4.10.0 and TFLite 2.16.1 |
| `MainActivity`, `SettingsScreen` (Compose), `TextOcr` (ML Kit) | Not compiled here (Google Maven unreachable from the build container) |
| APK build, device behaviour, ROI accuracy, detector accuracy | Not verified. Build locally with the steps above |
