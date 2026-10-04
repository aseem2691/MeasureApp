# MeasureApp redesign and rewrite: design spec

**Date:** 2026-10-04
**Branch:** `feature/redesign` (based on `feature/polish-and-history` @ `c13314d`)
**Visual design (approved):** Claude Design canvas: https://claude.ai/artifact/Vm9NiW48wngDLC9MFPgd9m
**Status:** approved in conversation; revised 2026-10-04 with five review changes (single activity, zero-allocation perception, direct `Image` to ML Kit, depth-bleed guard, thermal governor).

## 1. Goal

Rebuild the app so it is clean, modern and fully functional, with measuring that feels as good as iOS Measure: a reticle that sits on surfaces, crisp lines and labels, and edge, corner and rectangle snapping that the user can trust on their Samsung Galaxy S25 Ultra.

The user asked for:
- a redesign of the interface, reticle, lines and measurement labels, using Claude Design;
- a ground-up rewrite that includes the AR engine;
- accurate edge, line and shape detection, verified on the connected S25 Ultra.

Decisions made during brainstorming:

| Topic | Decision |
|---|---|
| Visual direction | The app's own identity at iOS quality, not an iOS clone |
| Rewrite depth | Ground-up, including the AR engine. Placement behaviour the user already approved carries over as tested requirements (§6) |
| Architecture | All Compose, **single activity**. `ARSceneView` is embedded via `AndroidView`. History, Settings and Level are full-screen Compose overlays above a session that keeps running (changed in review, §3) |
| Edges and shapes | Depth + camera-image fusion, plus plane geometry |
| Engine | Pure Kotlin core with JVM unit tests |
| Launch | Camera-first: the app opens straight into AR. The Home tab is removed |
| Accent | Laser Mint `#3EF0C1` |

## 2. Device facts that shape the design (probe of 2026-10-04)

- S25 Ultra, Android 16, ARCore 1.56.262080393. Three camera configs exist, all on `cameraId 0` at 30 fps; their CPU images are 640×480, 1280×720 and 1920×1080.
- **Depth works.** `acquireDepthImage16Bits` succeeds on every tracking frame with all three configs. The map is 160×90 with 100 % valid pixels. Centre depth agrees with ARCore's plane depth within about 1–4 cm.
- `spherical_rectifier ... kUnrectifiedOriginal` errors still appear in logcat but are non-fatal.
- ARCore's own depth hit test (`DepthPoint` results) logs "Invalid depth" at session start. **We unproject the depth image ourselves** rather than rely on `DepthPoint` hits.
- The 160×90 depth map is about 7 mm per pixel at 1 m and bleeds at object boundaries. Depth finds and classifies edges. The camera image (1280×720) positions them precisely.

## 3. Information architecture

```
MeasureActivity  (the only activity: LAUNCHER, portrait, Compose)
 └─ MeasureScreen
     ├─ AR layer (always composed): ARSceneView + overlay canvas + AR chrome
     │    modes Line · Height · Area
     └─ Full-screen overlay (UiState.screen: None | History | Settings | Level)
          shown with AnimatedVisibility (fade + slight slide) over the AR layer
          BackHandler: overlay → None; on None, back exits the app
          Level's mode switch: Line/Height/Area set the mode and close the overlay
```

**Why one activity (review change, 2026-10-04):** if History, Settings or Level lived in a separate activity, the activity would pause, which pauses the ARCore session. On return, tracking drops to `Searching`/`Limited` until ARCore relocalises. Overlays keep `ARSceneView` composed and the session running, so a lock is available immediately after a menu is dismissed. Leaving AR as a NavHost destination would destroy the view, so that is also avoided.

**While an overlay is visible:**
- ARCore tracking and anchor updates keep running.
- `PerceptionWorker`, ML and the rectangle finder are **paused**, and the overlay canvas stops drawing (it is hidden).
- Known trade-off: the camera stays active behind the overlay, so Android's camera-in-use indicator stays on there.

## 4. Visual system (from the canvas)

- **Colour tokens:** Ink 950 `#0B0C0E` (background), Ink 900 `#141518` (surfaces), Ink 800 `#1C1D21` (raised), Line `#2E3036`, Paper `#F3F3EF` (text, AR lines), Mist `#A6A8AE` (secondary), Laser `#3EF0C1` (lock, snap, primary action), Laser ink `#03241B` (content on Laser), Coral `#FF7A6B` (destructive).
- **Glass:** `rgba(14,15,18,0.58)` with a 1 dp `rgba(255,255,255,0.12)` border. Use Compose blur where it is cheap, and translucency alone over the camera.
- **Type:** Geist and Geist Mono (OFL), bundled as variable TTFs in `res/font`.
  - Large title 32/700
  - Readout 34/600 with tabular figures
  - Headline 17/600
  - Body 15/400
  - Caption 12/500
  - Tag (Geist Mono) 10/600, +0.12 em, uppercase
- **AR primitives:**
  - **Line:** a 2 dp Paper stroke over a 4.5 dp shadow stroke at 38 % black.
  - **Endpoint:** 4.5 dp Paper dot with a 1.5 dp dark ring.
  - **Label pill:** glass, 15/600 value with a 12/500 unit, centred on the line.
  - **Ruler ticks:** drawn when 1 cm on screen is at least 6 dp. Long tick every 5 cm (every 6 in for imperial). Numbers at long ticks when there is room.
  - **Area:** Laser fill at 14 %. The area badge is a Laser pill at the live centroid.
  - **Reticle:** a 26 dp ring that lies in the hit surface's plane, projected so it foreshortens, with four in-plane ticks and a centre dot.
    - Searching: dashed and screen-flat.
    - Locked: shrinks to a Laser marker with a halo and a tag chip (`CORNER`, `EDGE`, `POINT`, `CLOSE`, or `VERTICAL` for height).
  - **Edge guide:** dashed Laser line along the locked edge, extended about 3 cm past its ends.
  - **Screen-fixed aim mark:** a faint "+" at the true screen centre while the reticle is pulled onto a lock target.
  - **Plane discovery:** SceneView's own plane renderer is disabled. While surfaces are being found, and for 2 s after a new plane starts tracking, the overlay draws a dot lattice on that plane: 4 cm pitch, fading radially from the aim point. The lattice is never drawn while a measurement is in progress.
- **Chrome:**
  - Top row: Settings (left); Undo and "Clear" (right, only once something is placed).
  - Status capsule at the top centre. It becomes a large live readout while measuring.
  - Toast and suggestion pills sit below it.
  - Mode switch: Line · Height · Area · Level.
  - Bottom row: History · shutter (80 dp: white ring with a white disc, or a Laser disc when the tap will land on a lock; 40 % opacity when unavailable) · Capture, which becomes ✓ while an Area is open.

## 5. Interaction model

- **Line:** tap + places the start; the second tap places the end and completes the line. Lines are chained by starting a new line on an existing endpoint (vertex lock). The old multi-segment "chain + Done" flow is removed.
- **Height:** tap + places a base on a surface. The live top is the intersection of the camera ray with the vertical plane through the base, facing the camera (§6.6). The second tap completes the measurement.
- **Area:** tap + places corners. Locking onto the first corner (`CLOSE`) and tapping closes the shape, as does ✓. Live area and perimeter show while the shape is open. Requires 3 or more corners.
- **Rectangle found** (Line mode, nothing in progress): tap + adds all four sides as one Area measurement. The sides are labelled and the area badge is shown.
- **Object suggestion:** the pill "Measure its width · 10.0 cm" places the footprint line in one tap.
- **Person height** (opt-in, off by default): a vertical indicator plus a pill. Tapping the pill saves the height.
- **Undo** removes the most recently placed point. If that point ended a completed measurement, the measurement reopens with its live end following the reticle. **Clear** removes everything (with haptic confirmation).
- **Completion:** saved automatically to History (setting, default on) with an ML label and a thumbnail. A toast shows "Saved to History · Notebook · 21.0 cm". Tapping the status readout copies the value.
- **Haptics:** light when a lock is acquired, medium when a point is placed, success when a measurement completes, error when a tap has no surface.
- **Units:** metric shows mm below 1 cm, cm to one decimal below 1 m, and m to two decimals above. Imperial shows inches to one decimal below 1 ft, and feet with inches above.

## 6. Placement behaviour carried over (must be covered by unit tests)

These are user-validated behaviours from earlier rounds. The rewrite must keep them:

1. **Multi-sample, distance-based hit choice.** Sample the centre plus four points at ±12 dp. For each sample, a depth or feature hit beats the plane hit only if it is more than **5 cm closer** to the camera. Across samples, the closest wins, but a non-centre sample must beat the current best by **5 cm**. Valid range is 0.1–10 m.
2. **Plane lock.** After the first point, hits on the plane the measurement started on are preferred as that sample's plane candidate. They do not win outright: rule 1 still applies, so a raised object in front still wins.
3. **Tap-time stabilisation.** For a plain-surface placement, use the component-wise median of the last 6 surface samples when there are at least 4 and their spread is at most 2 cm. Otherwise use the raw hit.
4. **Anchor where the lock is.** For any lock (edge, corner, rectangle), create the anchor at the **locked pose** on that trackable, not at the raw hit. Fallbacks, in order: the trackable anchor, then a session anchor, then the raw hit's anchor.
5. **Explicit placement API.** One-tap placements (object suggestion, rectangle) bypass the per-frame lock state entirely. This removes the old `SnappedVertex` redirect bug by construction.
6. **Height math.** The vertical plane through the base has normal equal to the camera's horizontal forward direction. The ray parameter t must lie in [0.05, 15]. Height is clamped to [−1, 8] m. The calculation bails when looking straight up or down (horizontal component < 1e-3) or when the denominator is below 1e-4.
7. **Area.** Newell's method on the corner positions (exact for planar shapes, robust to small out-of-plane noise).
8. **ML scheduling.** At most one CPU-image acquisition per frame. Pose detection and object detection alternate (frame % 10 == 0 and == 5) to stay within the CPU budget.
9. **Object width.** Hit-test the detected box's bottom corners against the same horizontal-upward plane. Width must be 3 cm–3 m. Show a suggestion once there are at least 4 of 5 samples with a spread of at most 3 cm.

## 7. Architecture

### 7.1 Packages

```
com.example.measureapp
├─ MeasureApplication (Hilt, Timber)                         [di/ — kept]
├─ engine/        PURE KOTLIN — no android.*, no com.google.ar.*
│   ├─ math/      Vec3, Mat4 (column-major, matches ARCore), Ray, Geometry
│   │             (segment projection, ray/plane, closest points, Newell, 2D line intersection)
│   ├─ hit/       HitCandidate, HitResolver (§6.1–6.2), PlacementStabilizer (§6.3)
│   ├─ snap/      SnapTarget (Vertex, Corner, Segment, Edge, RectEdge, RectCorner, Close),
│   │             SnapResolver (priority + screen-space radius + hysteresis)
│   ├─ session/   MeasureMode, PointId, MeasurePoint, Measurement (Line|Height|Area),
│   │             MeasurementSession (state machine: place/undo/clear/close/complete, events),
│   │             HeightSolver (§6.6)
│   ├─ perception/ EdgeDetector2D (Sobel + small Hough on a Y window), EdgeTracker (3D temporal
│   │             confirmation + hysteresis), DepthEdgeClassifier (discontinuity / foreground side),
│   │             QuadFinder (lines → quads)
│   ├─ overlay/   ScreenProjector (VP matrix, near-plane clipping), OverlayBuilder
│   │             (session + reticle + edges + rect → OverlayFrame of screen-space primitives),
│   │             RulerTicks, LabelLayout (greedy de-overlap), ReticleAnimator (smoothing/spring)
│   └─ format/    MeasureFormatter (units, §5)
├─ ar/            ANDROID/ARCORE ADAPTERS
│   ├─ MeasureActivity            permission, ARCore availability, ARSceneView, setContent
│   ├─ ArSessionSetup             config: planes H+V, depth AUTOMATIC if supported, focus AUTO,
│   │                             light estimation DISABLED, cloud anchors DISABLED,
│   │                             camera config = 1280×720 CPU image (fallback: default)
│   ├─ FrameProcessor             per-frame orchestration on the GL/main callback
│   ├─ ArHitSource                frame.hitTest → HitCandidate (plane id, type, normal, distance)
│   ├─ AnchorStore                PointId ↔ Anchor; refreshes positions each frame; detach on remove
│   ├─ CameraImageHub             ≤1 acquireCameraImage per frame, shared by its consumers:
│   │                             copies the Y window for edges into a reused buffer, then hands
│   │                             the YUV_420_888 Image itself to ML Kit (InputImage.fromMediaImage,
│   │                             no NV21 conversion), which closes it when inference completes.
│   │                             At most ONE ML inference in flight; otherwise the Image is
│   │                             closed immediately (ARCore limits how many CPU images an app holds)
│   ├─ ThermalGovernor            PowerManager thermal listener → PerformanceLevel (§7.6)
│   ├─ DepthSampler               depth image → view/texture mapping → unprojection (texture
│   │                             intrinsics scaled to depth size, sensor pose)
│   ├─ PerceptionWorker           single background thread for edge/quad analysis
│   ├─ ml/ PersonHeightEstimator, ObjectMeasureSuggester, MeasurementAutoLabeler (ported to the hub)
│   ├─ capture/ SnapshotCapture   PixelCopy(SurfaceView) + overlay GraphicsLayer → bitmap;
│   │                             share JPEG to MediaStore; 256 px thumbnail to filesDir/thumbs
│   └─ QaLog                      tag MEASURE_QA: one line per tap / lock change (debug builds)
├─ ui/
│   ├─ theme/     tokens (Color, Type with Geist, Shape), MeasureTheme
│   ├─ components/ GlassIconButton, StatusCapsule, ModeSwitcher, Shutter, SnapChip, Toast,
│   │             SuggestionPill, CoachCard, GroupedSection, ToggleRow, Segmented
│   ├─ measure/   MeasureScreen, MeasureViewModel (UiState: StateFlow), OverlayCanvas
│   │             (DrawScope renderer of OverlayFrame, recorded into a GraphicsLayer)
│   ├─ history/   HistoryScreen, HistoryViewModel        (full-screen overlays inside MeasureScreen)
│   ├─ settings/  SettingsScreen, SettingsViewModel
│   └─ level/     LevelScreen, LevelViewModel, LevelSensor
└─ data/          Room (MeasureDatabase v2, entities, DAOs), MeasurementRepository,
                  PreferencesRepository — KEPT; extended per §8
```

### 7.2 Per-frame data flow

```
ARSceneView.onSessionUpdated(session, frame)            [main thread, ~30 Hz]
  └─ FrameProcessor.onFrame
       1. tracking state → TrackingStatus (Searching / Limited(reason) / Tracking)
       2. AnchorStore.refresh() → engine point positions (drift-corrected)
       3. ArHitSource: hits for 5 samples → HitResolver (+ locked plane) → ResolvedHit?
            (+ DepthSampler foreground candidate at the aim pixel)
       4. CameraImageHub.onFrame: if this is an edge frame (every 2nd, see §7.6) or an ML frame
          (%10 == 0 pose | == 5 object, if none in flight), acquire the image ONCE; copy a
          160×160 Y window around the aim point into the worker's input buffer; pass the Image
          to ML Kit (it closes it later), or close it now
       5. PerceptionWorker.latest() → 2D lines/corners (from an earlier frame) → lift to 3D
          (plane ray-cast, or depth for raised edges) → EdgeTracker → confirmed edges/corners
       6. SnapResolver(resolvedHit, targets, screen projector, previous lock) → AimState
          (Surface | Locked(kind, pose, target) | None) + reticle normal
       7. MeasurementSession.updateLive(aim)  (Height: HeightSolver from the camera ray)
       8. OverlayBuilder writes into the back buffer of a double-buffered OverlayFrame, swaps,
          and bumps a `mutableLongStateOf` frame counter
       9. UiState (status text, readout, lock kind, shutter state, can-undo …) when changed
Compose: OverlayCanvas reads the frame counter in its draw phase only (no recomposition per
frame) and draws the front buffer; chrome recomposes only on UiState changes. While a
full-screen overlay is open, steps 4–5 and the rectangle finder are skipped and the canvas
is hidden.
```

**Allocation rules (review change, 2026-10-04).** GC pauses are the main cause of AR micro-stutter, so:
- **PerceptionWorker: zero steady-state allocation.** Every buffer is allocated once when the worker is created and reused: the Y window (`ByteArray`), Sobel gx/gy/magnitude (`IntArray`), the Hough accumulator (`IntArray`), and line/corner result slots (fixed-capacity arrays of primitives). No `List`, data class, boxing or lambda capture per analysis.
- **Per-frame engine path** (`HitResolver`, `SnapResolver`, `EdgeTracker`, `OverlayBuilder`, `ScreenProjector`): reuse scratch `FloatArray`s and the pooled primitives in the back-buffer `OverlayFrame`. No per-frame collections.
- **Unavoidable allocations are accepted only at the ARCore boundary.** `frame.hitTest` returns a new list, and `Pose`/`Anchor` accessors allocate.
- **Verification:** an allocation-count unit test for the worker (ThreadMXBean `getThreadAllocatedBytes` around 100 analyses must stay flat), plus a device check that GC logs show no per-frame churn.

### 7.3 Edge and corner detection (fusion)

1. **Image lines.** Copy a 160×160 px window of the Y plane around the aim pixel (`VIEW → IMAGE_PIXELS`). On the worker: 3×3 Sobel, gradient-magnitude threshold (adaptive: the 85th percentile, at least 24), then a Hough transform at 2° θ / 1 px ρ, voting only with pixels whose gradient direction agrees with θ (±15°). Take the top 4 lines after non-maximum suppression. A line needs a support run of at least 40 px and a mean contrast of at least 18 grey levels.
2. **Corners.** Two lines whose angle differs by 35°–145° and whose intersection lies within 24 px of the window centre.
3. **Lift to 3D.** For each line, take two image points ±30 px from the foot of the perpendicular from the aim point, convert them to view coordinates, and:
   - If depth on the line's two sides (sampled 2 depth px away) differs by more than max(15 mm, 3 %), the edge is **occluding**. Use the **foreground** side's depth to unproject both points (raised edge).
   - **Depth-bleed guard (review change).** The 160×90 map smooths across physical drop-offs, so a sample 2 px from the edge often lands on the interpolated slope ("flying pixels") rather than the real surface. For each foreground sample, compute the depth variance of its 3×3 patch. If the variance is above the flatness threshold (max(4 mm², (0.5 % of depth)²)), step the sample 1 px further inward, away from the edge and along the edge normal, and re-check, up to 3 px total. If it never flattens, drop that line's raised-edge lift for this analysis.
   - Otherwise ray-cast both points onto the resolved hit's plane (the ARCore plane, or a local plane fitted to the depth patch when there is no ARCore plane) (surface edge).
4. **Confirmation.** `EdgeTracker` matches each new 3D line to existing tracks (offset ≤ 1 cm, angle ≤ 5°). A track is **confirmed** after 3 of the last 4 analyses and is dropped about 500 ms after it was last seen. Only confirmed tracks become snap targets. This stops guides flickering and rejects edges that are not consistent in 3D.
5. **Budget.** At most about 3 ms on the worker per analysis, and nothing heavy on the main thread.

### 7.4 Snap resolution

Each target is checked against the resolved hit in **screen space**, using `ScreenProjector`, with a world-distance cap. Priority, highest first:

| Priority | Target | Radius (screen dp) | World cap |
|---|---|---|---|
| 1 | Area first corner (`CLOSE`), AREA mode only | 28 | 8 cm |
| 2 | Existing vertices (`POINT`) | 24 | 6 cm |
| 3 | Confirmed corners and rectangle corners (`CORNER`) | 24 | 6 cm |
| 4 | Existing segments (`POINT`, on the line) | 16 | 4 cm |
| 5 | Confirmed edges and rectangle edges (`EDGE`) | 16 | 4 cm |

Anything else is a plain surface hit (no lock).

**Hysteresis:** a lock persists until the hit is more than 1.5× the radius away from the target, or a higher-priority target qualifies. The Edge-and-corner-lock setting disables priorities 3 and 5.

### 7.6 Thermal governor (review change, 2026-10-04)

Sustained depth sampling, edge analysis and ML heat the phone. If the OS throttles the CPU, frame rate falls below 30 fps and ARCore tracking quality drops, which causes anchor drift. `ThermalGovernor` registers `PowerManager.addThermalStatusListener` (API 29+; minSdk is 31) in `MeasureActivity` and maps the status to a `PerformanceLevel` that `FrameProcessor` reads every frame:

| Thermal status | Edge analysis | ML (pose / object / labeler) | Rectangle finder | User notice |
|---|---|---|---|---|
| NONE / LIGHT | every 2nd frame | every 10th (alternating) | every 6th | none |
| MODERATE | every 2nd frame | every 20th | every 12th | none |
| SEVERE | **every 4th frame** | every 20th | every 12th | none |
| CRITICAL / EMERGENCY / SHUTDOWN | every 4th frame | **suspended** | **suspended** | toast: "Phone is hot, so smart detection is paused" |

The governor recovers one level at a time when the status drops. ARCore tracking and rendering are never throttled. Debug builds log the current level under `MEASURE_QA`.

### 7.5 Rectangle detection

Runs every 6th frame on a 320×180 downsample of the full Y plane, on the worker, and only in Line mode with nothing in progress:
1. Hough lines become segments.
2. Pairs of approximately opposite segments are combined into candidate quads using their 4 intersections.
3. Each corner is ray-cast onto a single ARCore plane, or a depth-fitted plane.
4. The 3D quad must have angles of 90° ± 8°, sides between 5 cm and 3 m, and image coverage of at least 2 % of the frame.
5. The quad must be stable over 3 analyses (corners ≤ 1.5 cm).

The best quad (closest to the screen centre) is shown. Its corners and edges join the snap targets. **The default for the setting is decided after the on-device accuracy round:** ON if the false-positive rate is acceptable, otherwise OFF and labelled experimental.

## 8. Data and settings changes

- `MeasurementType`: add `HEIGHT`. Enums are stored as strings, so this needs **no schema change**. Area measurements use `AREA`, lines use `POINT_TO_POINT`, and people use `PERSON_HEIGHT`. `PATH`, `RECTANGLE` and `LEVEL` are kept so existing rows still read correctly.
- **Thumbnails:** a 256 px JPEG stored in `filesDir/thumbs/<id>.jpg`, with the path saved in the existing `imageUri` column. Files are deleted when their measurement is deleted.
- **Preferences** (DataStore `measure_preferences`): add `edge_snapping` (default **true**). Change the defaults to `person_detection` **false** and `sound_enabled` **false** (as in the design). Keep the other keys. `rectangle_detection` is decided per §7.5.
- **Room:** stays at version 2 with no new columns. `fallbackToDestructiveMigration` is unchanged.

## 9. What gets deleted

Legacy and dead code:
- `ArSessionManager`, `ArCoreSessionManager`, `SimpleArRenderer`, `PlaneRenderer`, `PointRenderer`, `BackgroundRenderer`, `HitTestManager`, `AnchorManager`, `PlaneDetector`, `ArSurfaceView`, `ar/helpers/*`, `permissions/CameraPermissionHandler`.

Replaced by the rewrite:
- `MeasureViewModel` (the old one), `MeasurementManager`, `OverlayView`, `DepthEdgeSnapper`, `RectangleDetector`, `MeasurementCapture`, `navigation/AppNavigation`, `MainActivity`, `ui/screens/*`, `level/*`, `viewmodel/*`, `domain/*`, and `util/` or `utils/` once their remaining uses have moved.
- XML layouts and drawables: `activity_measure.xml`, label layouts, shutter/segment/reticle drawables.

Unused dependencies:
- CameraX (`camera-*`), Accompanist (`permissions`, `systemuicontroller`), TensorFlow Lite (`tensorflow-lite*`), `cardview`, `lifecycle-livedata`, the OpenCV catalog entry, and `appcompat`/`material` once no AppCompat theme remains. The manifest theme becomes a platform `Theme.Material.NoActionBar` derivative with an Ink 950 window background.

Kept as is: Hilt, Room, DataStore, ML Kit (versions pinned together, per the CLAUDE.md gotcha) and SceneView 2.3.0 (16 KB alignment).

## 10. Error and edge states

| State | Handling |
|---|---|
| Camera permission denied | Full-screen explainer with "Allow camera" (re-request) or "Open settings" if permanently denied |
| ARCore missing or outdated | SceneView/ARCore install flow. If the user declines, the explainer offers "Install Google Play Services for AR" |
| Tracking limited | Status capsule shows the reason: "Move more slowly", "More light needed", or "Point at something with more detail". Shutter disabled |
| No surface under the aim | Searching reticle; the shutter is shown at 40 % opacity, and tapping it gives error haptics and a hint |
| Depth unavailable at runtime | Edge detection falls back to image + plane only (no raised-edge lift). Settings › This phone shows "Depth sensing: Unavailable" |
| Session failure | Toast plus Timber log; offer "Restart AR" |
| Device hot (thermal ≥ CRITICAL) | Smart detection paused per §7.6, with a toast once per episode; core measuring still works |
| History empty | Empty state with an illustration and the line "Measurements you finish show up here" |

## 11. Testing and verification

**JVM unit tests** (`app/src/test`), written test-first per component:
- geometry, `HitResolver` (every rule in §6.1–6.2), `PlacementStabilizer` (§6.3), `HeightSolver` (§6.6);
- `MeasurementSession` (Line, Height and Area flows, close-on-first-corner, undo reopening a line, clear, events);
- `SnapResolver` (priority, radii, hysteresis, the setting gate);
- `ScreenProjector` (projection, near-plane clipping), `RulerTicks` (6 dp threshold, unit steps), `LabelLayout`;
- `MeasureFormatter`;
- `EdgeDetector2D` on synthetic Y windows (a line or corner is recovered within 1 px / 1°, and noise yields no line), `EdgeTracker` confirmation and expiry, `DepthEdgeClassifier` on synthetic depth, `QuadFinder` on synthetic quads.

**Build gates:**
- `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` passes;
- `assembleRelease` builds (R8);
- `check_16kb_alignment.py` passes on the APK.

**On-device (S25 Ultra) rounds,** each driven over adb and graded from `MEASURE_QA` logcat lines:
1. Smoke test: launch, permission, every chrome state reachable, and History, Settings and Level overlays. Tracking must stay `TRACKING` and placed points must stay put while an overlay is opened and closed.
2. Accuracy, against known objects:
   - A5 notebook (14.8 × 21.0 cm), A4 paper (21.0 × 29.7 cm)
   - laptop base (30.4 × 21.5 cm), trackpad (~13 × 8 cm)
   - a box height

   Targets: on-surface edges within ±1 cm at 30–60 cm; raised edges within ±2 cm; Height within ±2 cm for objects under 1 m.
3. Stability: locks must not flicker while the phone is held still for 5 s, and there must be no ghost guides across 60 s of slow sweeping.
4. Rectangle false-positive check (decides the §7.5 default).

## 12. Delivery phases

Each phase ends with a green build, its tests, and a device check where marked 📱.

1. **Foundations.** Theme, fonts and tokens; the engine (math, hit, snap, session, format, overlay builder), all test-first. Delete dead code and dependencies.
2. **AR screen.** `MeasureActivity` host, `FrameProcessor`, `AnchorStore`, overlay renderer and chrome; Line, Height and Area flows; persistence, toast and thumbnails; History, Settings and Level as full-screen overlays with `BackHandler`. 📱 smoke test, including that tracking stays `TRACKING` across opening and closing an overlay.
3. **Perception.** `DepthSampler`, `CameraImageHub`, `PerceptionWorker`, `EdgeDetector2D`, the 3D lift, `EdgeTracker`; locks wired in; `QaLog`. 📱 accuracy and stability rounds.
4. **ML port.** Person height, object suggestion and auto-label run through the hub. 📱
5. **Rectangle detection.** `QuadFinder` and its integration. 📱 false-positive check, then set the default.
6. **Polish and release.** Motion (reticle spring, point pop, lock pulse), coach card, error states, release build, 16 KB check, README and CLAUDE.md updates, mempalace notes.

## 13. Out of scope

New measure modes (angle, polyline area, volume), cloud sync, accounts, renaming the package or applicationId, a Play Store listing, tablet or landscape layouts, and LiDAR-class accuracy for vertical glossy surfaces (a known physical limit).
