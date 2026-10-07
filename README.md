# MeasureApp 📏

A free, ad-free AR measuring app for Android, built to feel as good as Apple's Measure — with its own look, on ARCore.

Point the camera at the world and measure real things: lengths, heights, areas, rectangles and people. Measurements stay anchored in 3D, the reticle locks onto real edges and corners, and everything you finish is saved to History with a thumbnail.

## Features

### Measuring
- **Line** — tap + at the start, tap + at the end. Chain lines by starting on an existing endpoint. Ruler ticks appear when you get close.
- **Height** — tap the base of an object, aim at its top. Pure ray geometry, so it works on any surface.
- **Area** — tap each corner; lock back onto the first corner (or tap ✓) to close the shape. Live area and perimeter while you draw.
- **Rectangle found** — paper, books, screens and doors are detected from the camera image; tap + to add all four sides at once.
- **Edge and corner lock** — the reticle lies flat on the surface and snaps onto physical edges and corners (camera-image lines lifted to 3D with depth or plane geometry), your own points and lines, and the shape you are closing. A small tag says what it locked onto: `CORNER`, `EDGE`, `POINT`, `CLOSE`.
- **Undo** reopens the last measurement; **Clear** removes everything.

### On-device AI (ML Kit)
- **Object suggestions** — point at an object on a table and get its width in one tap.
- **Person height** — point at a person; tap the pill to save their height.
- **Auto-labels** — finished measurements are named ("Table", "Door", "Laptop"…) in History.

### App
- **History** — grouped by day, filters, thumbnails, tap to copy, swipe to delete, or Select several and delete them together.
- **Level** — flat and edge modes with zero calibration.
- **Photo** — save the AR view with measurements to the gallery and share it.
- **Settings** — units, smart-assist toggles, haptics, sounds, depth status.
- Camera-first, single screen: History, Settings and Level open over the camera without pausing AR, so your measurements stay put.

## Requirements

- Android 12+ (`minSdk 31`)
- An [ARCore-supported device](https://developers.google.com/ar/devices) with Google Play Services for AR
- Camera permission

The APK is fully **16 KB page-size aligned** (Google Play requirement for Android 15+ devices).

## Building

```bash
./gradlew :app:testDebugUnitTest   # JVM tests for the measuring engine
./gradlew :app:installDebug        # install on a connected device
./gradlew :app:assembleRelease     # minified release build
```

A physical ARCore device is required to run the app.

## Tech stack

| Layer | Tech |
|---|---|
| AR | ARCore 1.50 API + [SceneView](https://github.com/SceneView/sceneview-android) 2.3 (Filament) |
| Measuring engine | Pure Kotlin (`engine/`): geometry, hit resolution, snapping, measurement state machine, overlay builder, edge/rectangle detection — unit-tested on the JVM |
| ML | ML Kit pose detection, object detection, image labeling (on-device) |
| UI | Jetpack Compose + Material 3, Geist / Geist Mono |
| DI / storage | Hilt, Room, DataStore |

### How measuring works

Every frame, ARCore hit tests at the aim go through a distance-based resolver (a depth or feature hit only beats the plane when it is clearly in front), then a screen-space snap resolver with hysteresis. Lines, labels, ticks and the reticle are 2D primitives projected from live ARCore anchor poses, so they stay sharp and follow ARCore's refinements.

Edges come from a small Sobel + Hough line finder on the camera image near the aim. Each line is lifted to 3D: across a depth step it uses the flat foreground depth (with a guard against the depth map smearing over the drop-off), otherwise it is projected onto the surface plane. An edge only becomes a lock target after it shows up in the same place in 3 of the last 4 analyses. Perception runs on its own thread without allocating, and backs off when the phone gets hot.

## Accuracy notes

Phone AR measures with camera, motion tracking and ML depth — not LiDAR. For best results:

- Sweep slowly over a textured surface (wood, tiles, fabric) until it locks on.
- Measure flat objects from above, and aim at where raised objects meet the surface.
- Use **Height** for vertical spans.
- Expect about ±1 cm on well-tracked surfaces at arm's length.

## Project structure

```
app/src/main/java/com/example/measureapp/
├── engine/        # pure Kotlin: math, format, hit, snap, session, overlay, perception
├── ar/            # ARCore adapters: MeasureActivity, FrameController, anchors, capture,
│   ├── perception/#   camera-image hub, depth sampler, background perception worker
│   └── ml/        #   ML Kit consumers and smart suggestions
├── ui/            # Compose: theme, components, measure screen, history, settings, level
├── data/          # Room entities/DAOs, repositories, DataStore, thumbnails
└── di/            # Hilt modules
```
