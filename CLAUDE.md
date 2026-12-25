# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Run

This is an Android Studio project — a single-module app (`:app`) using Kotlin DSL, AGP 9.2.1, Kotlin 2.2.20, JDK 11, `minSdk` 31, `targetSdk` 36.

- Debug build: `./gradlew :app:assembleDebug`
- Release build: `./gradlew :app:assembleRelease` (R8 + resource shrinking on)
- Install on connected device: `./gradlew :app:installDebug` — installs as `com.example.measureapp.debug` ("Measure DEBUG") **beside** the release app. The release app is signed with another key: never uninstall it to make a debug install work, that wipes the owner's History.
- Lint: `./gradlew :app:lintDebug`
- Unit tests: `./gradlew :app:testDebugUnitTest`
- Single unit test: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.session.MeasurementSessionTest"`
- Instrumented (device required): `./gradlew :app:connectedDebugAndroidTest` — note it **uninstalls the app** afterwards; reinstall with `installDebug`.

The measuring engine has ~250 JVM unit tests under `app/src/test` (engine incl. motion, status copy, history grouping and selection, level maths, thumbnail store). `app/src/androidTest` has an on-device test that renders the real overlay canvas.

A device with ARCore support and a rear camera is required to actually run the app. The manifest declares `android.hardware.camera.ar` as required and `com.google.ar.core` as required meta-data. The owner tests on a Samsung S25 Ultra over adb.

Dependency versions live in `gradle/libs.versions.toml` (version catalog). Add libraries there rather than hardcoding versions in `app/build.gradle.kts` when a catalog entry would fit.

Design and plans: spec `docs/superpowers/specs/2026-10-04-measureapp-redesign-design.md`, plans in `docs/superpowers/plans/`. Visual source of truth: the Claude Design canvas linked from the spec (tokens: Ink 950 `#0B0C0E` … Laser `#3EF0C1`; fonts Geist / Geist Mono in `res/font`).

## High-level architecture

### Single activity, camera first

`ar.MeasureActivity` is the only activity and the `LAUNCHER` (a Compose `ComponentActivity`, `@AndroidEntryPoint`). It wraps `ui.measure.MeasureScreen` in `CameraPermissionGate` and `ArCoreGate`. History, Settings and Level are **full-screen Compose overlays** (`Overlay` in `MeasureUiState`, `AnimatedVisibility`, `BackHandler`) — never separate activities — so the ARCore session keeps running and anchors stay put. While an overlay is open, `FrameController.smartPaused` stops perception and ML and hides the overlay canvas. `configChanges` in the manifest keeps the activity (and its session) alive across theme/size changes.

`di.MeasureApplication` (`@HiltAndroidApp`) plants Timber in debug builds.

### Layers

- **`engine/`** — pure Kotlin, no `android.*` or `com.google.ar.*` imports, unit-tested on the JVM. `math` (Vec3, Geometry), `format` (MeasureFormatter: units, boundary promotion), `hit` (HitResolver, PlacementStabilizer), `session` (MeasurementSession state machine, HeightSolver, PlacementPlanner), `snap` (SnapTargets, SnapResolver, SnapTargetsBuilder), `overlay` (Mat4, ScreenProjector, OverlayFrame/OverlayBuilder, LabelLayout, ReticleAnimator), `perception` (EdgeDetector2D, EdgeAnalyzer, EdgeTracker, QuadFinder/QuadTracker, ThermalPolicy).
- **`ar/`** — ARCore/SceneView adapters: `FrameController` (per-frame orchestration), `ArHitSource`, `PlaneRegistry`, `AnchorStore`, `ArSessionSetup`, `SnapshotCapture`, `ThermalGovernor`, `QaLog`; `ar/perception/` (CameraImageHub, DepthSampler, PerceptionWorker, PerceptionPipeline); `ar/ml/` (ML Kit consumers + SmartSuggestions).
- **`ui/`** — Compose: `theme` (MeasureColors, MeasureType, MeasureTheme), `components/Chrome.kt` (glass buttons, status capsule, mode switcher, shutter, toast, suggestion pill), `measure` (MeasureScreen, MeasureViewModel, OverlayRenderer, StatusCopy, gates), `history`, `settings`, `level`.
- **`data/`** — Room + DataStore (below).

### Per-frame pipeline (`FrameController.onFrame`, main thread from `ARSceneView.onSessionUpdated`)

1. Refresh anchor poses into the session (drift correction).
2. Hit-test the screen centre plus four ±12 dp samples (`ArHitSource`) → `HitResolver`: a depth/feature hit beats the plane only when **> 5 cm closer** (foreground bias against depth bleed); offset samples must beat the centre by 5 cm; the plane a measurement started on is preferred (plane lock) but a raised object in front still wins. Plane hits are kept inside the plane's **extents**, not only its polygon: the polygon has holes where objects hide the surface, and dropping those hits let ARCore DepthPoints 20–27 cm below the desk win beside a laptop. The resolved hit's normal then comes from `SurfaceNormal` (plane normal, else the tracked plane it lies on, else flat/camera-facing) — **never from a DepthPoint pose**, whose orientation ARCore leaves undefined (measured 66° off vertical, ~9°/100 ms jitter).
3. Build snap targets: own points/lines and the area CLOSE target (`SnapTargetsBuilder`), confirmed edges/corners (`EdgeTracker`), and the rectangle when offered. `SnapResolver` picks a lock in **screen space** with world caps and 1.5× hysteresis; priority CLOSE > POINT > CORNER > segment > EDGE. Raised edges/corners and the user's own points (not lines) may also lock **in front of** the surface hit, measured from the aim ray (at a silhouette the hit is on the far background), within 28 dp and with the world cap applied sideways from that ray; nothing behind the hit locks beyond its cap. Such a lock is `Lock.free`: it gets a session anchor, never the background's trackable, normal or plane lock, and it works with no surface hit at all. For a raised lock that is not on a detected plane, `ParallelDepth` slides the point along the line of sight to where the live line is parallel (≤ 3°, ≤ 1.5 cm) to one already measured: even raw depth is 10–40 % off at some silhouettes, while the direction from the image is exact. When nothing locks, `AlignSnapper` turns the live line parallel or perpendicular to an existing line within 3°. The current lock is checked first within its own priority, so only a higher-priority target, or one of the same kind at least 8 dp nearer, can take it (spec §7.4 — any nearer same-kind target used to steal it, causing flicker; when none could, the lock stuck to a display's corner beside the lid's). `EdgeTracker` confirms at 3 of 4 analyses and keeps a track confirmed until it is dropped.
4. Height mode (base placed): the live top is the camera ray ∩ the vertical plane through the base facing the camera (`HeightSolver`) — depth-independent by design.
5. `OverlayBuilder` writes screen-space primitives into the back buffer of `OverlayFrames`; the Compose canvas redraws on a frame counter read only in its draw phase (no recomposition per frame).
6. Schedule perception/ML at the thermal level's rates (`PerformanceLevel`: edges every 2nd frame, ML every 10th, rectangles every 6th by default).

Shutter taps go through `PlacementPlanner`: reuse a locked existing point, else anchor **at the locked/stable position on the hit's trackable** (`trackable.createAnchor(pose)` → session anchor → raw hit), never the raw hit when a lock exists. A quick tap uses the aim captured at press-down (`FrameController.holdAim`), because pressing nudges the phone; `TapGuard` drops accidental double taps. Tap-time jitter uses the median of the last 6 surface samples when they cluster within 2 cm.

**Rendering model (important)**: lines, labels, ticks and the reticle are NOT 3D nodes. They are projected from live anchor poses every frame and drawn as 2D primitives (with near-plane clipping in `ScreenProjector`). This keeps them crisp and drift-corrected; it replaced an older `CylinderNode` approach that produced shaded tubes and ghost-line bugs. SceneView's own plane renderer is disabled; the overlay draws its own plane-discovery lattice.

**Motion is display only**: `ReticleAnimator` (driven by `nowMs` from `FrameController`, frame-rate independent, allocation-free) glides the drawn reticle onto a new lock, springs its size between surface and locked, pulses a new lock and pops placed points. `place()` and every readout use the true hit/lock positions — never read the animator for placement. Glides only cover ≤ 10 cm and snap after a > 250 ms frame gap.

### Perception (edges, corners, rectangles)

`CameraImageHub` acquires **at most one CPU image per frame** (1280×720 config) and copies a 160 px Y window around the aim (and a 320×180 subsample for rectangles) into preallocated snapshots; `DepthSampler` copies the same 64×64 window of `acquireDepthImage16Bits()` and `acquireRawDepthImage16Bits()` (16-bit mm). `PerceptionWorker` (one `HandlerThread`, preallocated Runnables, **zero steady-state allocation** — tests check this with `ThreadMXBean`) runs `EdgeAnalyzer`: Sobel + gradient-aligned Hough lines over their **full run**, each lifted to 3D. Depth is sampled at 9 places along the line on both sides, walking up to 16 depth px away until the slope is one a real surface can have (≤ 63°; border smear is steeper), then extrapolated back and fitted as inverse depth along the line, so receding edges keep their slant. Against a far background (> 1.5× the near depth) a slant is kept only when nearly every reading agrees; otherwise the edge is level at the median, because border smear near corners tilted edges 10 cm away. ARCore's **smoothed** depth can smear a silhouette across the whole window (a screen 0.33 m away read 0.5 m), and that often looks flat. So a silhouette's distance comes from the **raw** depth map first (`fitRaw`: sharp at edges but noisy, with confidence near 0 on objects that read correctly, so it takes the nearest distance many readings agree on). When raw depth gives no agreement: smear only adds distance, so once a line is started the edge goes onto the **upright plane through its start point** (`uprightHolds`) whenever that plane is nearer than the reading: always when the line goes mostly up or down, and sideways only from a start that floats above every tracked plane. With no usable depth and no started line the edge is dropped. A raised edge goes onto a tracked plane when its near side lies on it and the background does not; a surface edge onto the plane under the aim, or, for runs ≥ 100 px, from depth when there is no plane. Corners need both lines to come within 1.5 cm of meeting, which allows rounded corners. `EdgeTracker` confirms a line/corner only after 3 of the last 4 analyses (≤ 1 cm, ≤ 5°; raised edges ≤ 1 cm sideways but ≤ 4 cm along the line of sight, ≤ 15°, because the image places them exactly and depth does not; one line per track per analysis), keeps a confirmed one through 500 ms of misses, smooths only sideways offset and direction, and grows the track along its line so a lock can slide. `QuadFinder` builds rectangles from parallel line pairs whose corners land on one plane at 90° ± 8°; `QuadTracker` confirms after 3 consistent detections, then a shutter tap adds the rectangle as one Area (`MeasurementSession.addRectangle`).

### On-device ML (`ar/ml/`)

`MlCoordinator` hands the shared YUV `Image` straight to ML Kit (`InputImage.fromMediaImage`, no NV21 copy); the consumer closes it when inference completes, and **only one inference is in flight**. Pose and object detection alternate on `frame % 10 == 0` / `== 5`; a pending auto-label request jumps the queue. `SmartSuggestions` turns detections into suggestions with plane geometry: object width from the box's bottom corners on the same horizontal-upward plane (median of 5, spread ≤ 3 cm), person height from the floor under the feet to the nose + 12 cm (median of 6, stable when spread < 8 cm). Person wins when both are present. **ML Kit version skew gotcha**: `pose-detection` pulls a newer `vision-common`; `image-labeling`/`object-detection` must stay on versions compiled against the same interfaces or you get "Cannot access 'Detector'" compile errors — versions are pinned individually in the catalog; bump them together.

### Thermal

`ThermalGovernor` maps `PowerManager` thermal status to `PerformanceLevel` (spec §7.6): MODERATE halves ML, SEVERE halves edge analysis, CRITICAL suspends ML and rectangles (with a one-time toast). It escalates immediately and recovers one level every 10 s. ARCore tracking and rendering are never throttled.

### Depth on the S25 Ultra

As of ARCore 1.56 (probe 2026-10-04) depth works on the owner's S25 Ultra: dense 160×90 maps that agree with plane depth within ~1–4 cm, even though `spherical_rectifier ... kUnrectifiedOriginal` errors still appear in logcat — they are non-fatal. ARCore's own `DepthPoint` hit test logs "Invalid depth" around session start, which is why perception reads the depth image directly.

### Data layer

- **Room** `MeasureDatabase` (version 2, `exportSchema = true` → `app/schemas/`): `MeasurementEntity`, `PointEntity` (FK + CASCADE), `ProjectEntity`. `Converters` store enums as strings, so adding `MeasurementType` values (e.g. `HEIGHT`) needs no schema change. Uses `fallbackToDestructiveMigration(true)` — bump the version and the DB wipes on next install.
- **`MeasurementRepository`** wraps the DAOs (`database.withTransaction` for measurement + points) and deletes thumbnails with their rows. Thumbnails are 256 px JPEGs from `ThumbnailStore` (`filesDir/thumbs/<id>.jpg`, path in `imageUri`).
- **`PreferencesRepository`** (DataStore `measure_preferences`): unit type, haptics, sound (default off), auto-save, person detection (default off), rectangle detection, smart measure (object suggestions), edge snapping (default on).
- Undo after an auto-saved measurement deletes its History row (`SavedMeasurementIndex`, which also handles undo landing before the save finishes).

### QA logging

Debug builds also keep the last 400 edge-analysis inputs (`SnapshotDump`: grey crop, depth, camera, planes; at most 2/s) in `/sdcard/Android/data/com.example.measureapp.debug/files/snaps`, to replay through `EdgeAnalyzer` on the JVM.

Debug builds log one line per tap, finished measurement, rectangle and thermal change under tag `MEASURE_QA` (`ar/QaLog.kt`); grade device rounds with `adb logcat -s MEASURE_QA`.

`MEASURE_DIAG` (`ar/DiagLog.kt`, debug only) adds anchor sources and tracking-state changes, tracking phases, lock changes, and a ~5 Hz aim sample: hit kind, normal, true vs drawn aim, anchor states, tracked plane count, `ext=1` for extent-only plane hits, `dup=n/6` repeated camera frames, and `edge=N dp@depth` for the nearest raised edge. `edges kept=` lines list every image line with its outcome, settled depth on both sides and distance from the aim. For a debugging round: `adb logcat -v threadtime` to a file plus `adb shell screenrecord`, then read video time = log time − the `createVirtualDisplay:name(ScreenRecorder)` timestamp. Never send adb taps while the owner is holding the phone.

## Gotchas

- **`kapt`** is used for both Room and Hilt — KSP migration hasn't happened. Don't mix the two annotation processors.
- **`logcat_file`** at the repo root is a gitignored local log dump the owner refreshes when sharing device logs for debugging — read it when asked about test runs, never commit it.
- **Schema export path**: `app/schemas/` is set via `kapt arguments` (`room.schemaLocation`). When you bump `MeasureDatabase` version, a new JSON appears there — commit it.
- **`namespace = "com.example.measureapp"`** and `applicationId` are still on the placeholder; renaming touches the `BuildConfig` imports (`MeasureApplication`, `QaLog`) and the manifest.
- **Lint disables `PermissionLaunchedDuringComposition`** in `app/build.gradle.kts` — `CameraPermissionGate` launches the request from a `LaunchedEffect`, which the check flags spuriously.
- **Don't downgrade SceneView below 2.3.0** — earlier versions bundle Filament `.so`s without 16 KB page alignment (Play requirement); the gitignored local helper `check_16kb_alignment.py <apk>` verifies compliance.
- **Compose `GraphicsLayer.record` inside `drawWithContent`**: use the overload with an explicit `Density(density, fontScale)`; the node scope's default `record {}` makes the inner scope's density delegate to itself (StackOverflowError on the first density read). See `OverlayCanvas` in `MeasureScreen.kt`.
- **JVM unit tests compile against `android.jar`**, which lacks `java.lang.management`; allocation tests reach `ThreadMXBean` by reflection (`engine/perception/Allocations.kt`).
- **Restart AR remounts the AR view**: `ArViewport` sits under `key(ui.arGeneration)`; SceneView 2.3.0 calls `destroy()` in `onDetachedFromWindow` (and `onRelease` calls it again, idempotently), which releases the camera before the new `ARSceneView` opens it. Never keep two `ARSceneView`s alive.
- **Design parity**: the Claude Design canvas is the visual source of truth; Plan 3 (`docs/superpowers/plans/2026-10-07-…`) lists the board-by-board audit. When changing an AR primitive, check the matching board (AR-1 … AR-9) first.
- **Silhouetted edges** (e.g. the top of a laptop screen against the floor): ARCore's depth is unusable there. Two fixes that changed the surface hit were tried on device and reverted (2026-10-08): a depth-image candidate never triggered, and preferring the nearest depth cluster made plain aiming worse. The 2026-12-25 fix leaves hits alone and places the *edge* instead (see `uprightHolds` above). Remaining limits: the **first** point of a line at a silhouette still depends on ARCore's depth, and a lid tilted far back reads slightly off.
- **Known limit — small raised objects** (2026-12-25): the edges of things up to about 2.5 cm high are placed on the surface *under* them (`MIN_STEP_MM`), so seen at an angle they read too long: an LG remote 17.4 cm long and 1.5 cm thick read 19.4 cm. A small earbud case (5.3 cm square) read 5.1–7.7 cm, one corner landing on smeared depth with no lock. Measure such objects from directly above.
- **Known limit — before the first plane is tracked** sizes rest on depth alone and can be several cm off; sweep over the table first.
- **Frame callback ≠ camera frame**: with `UpdateMode.LATEST_CAMERA_IMAGE` the callback runs at the display rate (~57 Hz) and half the frames repeat the last 30 fps camera image. Perception, rectangle and ML cadences are per camera image (`FrameCadence`, by `frame.timestamp`); don't schedule work by callback count.
- **ARCore objects never cross into `engine/`**: hits carry ARCore `HitResult`s only as the opaque `HitCandidate.handle`, used by the adapter to create anchors.
