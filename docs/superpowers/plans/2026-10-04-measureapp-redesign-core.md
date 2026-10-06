# MeasureApp Redesign — Plan 1: Core Rewrite Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the legacy AR screen and tab shell with the approved camera-first design: a pure-Kotlin measuring engine, a Compose AR screen (reticle, lines, ruler ticks, labels, chrome), and History/Settings/Level as full-screen overlays in a single activity.

**Architecture:** `engine/` is pure Kotlin (no `android.*`, no `com.google.ar.*`) and holds all geometry, hit/snap/placement decisions, the measurement state machine and the overlay builder that turns world state into screen-space primitives. `ar/` adapts ARCore/SceneView to the engine (`FrameController`). `ui/` is Compose: `MeasureScreen` hosts `ARSceneView` via `AndroidView`, draws `OverlayFrame`s on a canvas recorded into a `GraphicsLayer`, and shows overlays with `AnimatedVisibility`.

**Tech Stack:** Kotlin 2.2.20, Jetpack Compose (BOM 2025.10.00, Material3), SceneView `arsceneview` 2.3.0 (ARCore 1.50 API), Hilt + kapt, Room 2.8 (schema v2), DataStore, JUnit4 on the JVM.

**Spec:** `docs/superpowers/specs/2026-10-04-measureapp-redesign-design.md` (§ references below point there). Visual source of truth: https://claude.ai/artifact/Vm9NiW48wngDLC9MFPgd9m

**Scope of this plan:** spec phases 1–2. Perception (depth/image edges, corners, thermal governor), the ML ports and rectangle detection are **Plan 2** (`2026-10-04-measureapp-redesign-perception.md`). Plan 1 already exposes the hooks Plan 2 plugs into (`SnapTargets.addCorner/addEdge`, `LockKind.CORNER/EDGE`, `HitKind.DEPTH_SAMPLE`).

## Global Constraints

- `minSdk` 31, `compileSdk`/`targetSdk` 36, JVM target 11, Kotlin 2.2.20, AGP 9.2.1.
- Annotation processing stays on **kapt** for both Room and Hilt — never add KSP.
- SceneView stays at **2.3.0** (16 KB page alignment); never downgrade.
- New dependencies go in `gradle/libs.versions.toml`, referenced as `libs.*`.
- Room `MeasureDatabase` stays at **version 2** with no new columns (enums are stored as strings).
- Everything under `com.example.measureapp.engine` imports only `kotlin.*`/`java.*` — no Android, no ARCore — and is unit-tested on the JVM.
- Colour tokens (spec §4): Ink 950 `#0B0C0E`, Ink 900 `#141518`, Ink 800 `#1C1D21`, Line `#2E3036`, Paper `#F3F3EF`, Mist `#A6A8AE`, Laser `#3EF0C1`, Laser ink `#03241B`, Coral `#FF7A6B`. Fonts: Geist + Geist Mono.
- Single activity (`MeasureActivity`), portrait only. History/Settings/Level are overlays; the AR session never pauses for them (spec §3).
- Placement invariants (spec §6) are non-negotiable and covered by tests in Tasks 3, 4, 5 and 7.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Run all Gradle commands from the repo root: `/Users/aseemgogte/AndroidStudioProjects/MeasureApp`.

## Review Focus

1. **A finished line that ends up behind the camera** (user turns around) must draw nothing broken — no NaN, no screen-spanning artefacts. → `OverlayBuilderTest.lineCrossingBehindCameraIsClipped` (Task 8).
2. **Rounding at unit boundaries** (99.96 cm, 9.96 mm, 11.96 in, 0.99996 m²) must promote to the next unit instead of printing "100.0 cm". → `MeasureFormatterTest` boundary cases (Task 2).
3. **Undo right after an auto-saved measurement** must remove that History entry, so re-finishing does not create a duplicate. → `SavedMeasurementIndexTest` (Task 15).
4. **Tapping + with no surface, with a lock on the line being drawn, or with tracking limited** must create no anchor and give error feedback. → `PlacementPlannerTest` (Task 7).
5. **Opening History/Settings/Level and coming back** must leave placed points and tracking untouched, and shutter taps while an overlay is up are ignored. → guard in `MeasureViewModel.onShutter` + device smoke step 15.9.

## File Map

```
app/src/main/java/com/example/measureapp/
  engine/math/Vec3.kt                      Task 1   immutable vector
  engine/math/Geometry.kt                  Task 1   segment/plane/area helpers
  engine/format/MeasureFormatter.kt        Task 2   units + FormattedValue
  engine/hit/HitCandidate.kt               Task 3
  engine/hit/HitResolver.kt                Task 3   spec §6.1–6.2
  engine/hit/PlacementStabilizer.kt        Task 3   spec §6.3
  engine/session/HeightSolver.kt           Task 4   spec §6.6
  engine/session/MeasurementSession.kt     Task 5   state machine + events
  engine/overlay/Mat4.kt                   Task 6
  engine/overlay/ScreenProjector.kt        Task 6   VP projection + near clipping
  engine/snap/Snap.kt                      Task 7   LockKind, Lock, SnapTargets, SnapResolver
  engine/snap/SnapTargetsBuilder.kt        Task 7
  engine/session/PlacementPlanner.kt       Task 7   what a shutter tap does
  engine/overlay/OverlayFrame.kt           Task 8   pooled screen primitives (+ double buffer)
  engine/overlay/OverlayBuilder.kt         Task 8   world → primitives, ticks, reticle, lattice
  engine/overlay/LabelLayout.kt            Task 8
  ui/theme/{Color,Type,Theme}.kt           Task 9
  ui/components/Chrome.kt                  Task 9   glass buttons, capsule, mode switch, shutter, toast
  ui/measure/MeasureUiState.kt             Task 9   pure UI state
  ui/measure/StatusCopy.kt                 Task 9   pure copy rules
  data/storage/ThumbnailStore.kt           Task 10
  ui/history/{HistoryGrouping,HistoryViewModel,HistoryScreen}.kt   Task 11
  ui/settings/{ArDeviceStatus,SettingsViewModel,SettingsScreen}.kt Task 12
  ui/level/{LevelMath,LevelSensor,LevelViewModel,LevelScreen}.kt   Task 13
  ar/{ArSessionSetup,PlaneRegistry,ArHitSource,AnchorStore,FrameController,SnapshotCapture}.kt  Task 14
  ui/measure/{SavedMeasurementIndex,MeasureViewModel,OverlayRenderer,MeasureScreen,PermissionGate}.kt Task 15
  ar/MeasureActivity.kt                    Task 15  (rewritten)
app/src/test/java/com/example/measureapp/... mirrors the engine/ui packages
```

Deleted in Task 15: `MainActivity`, `navigation/`, `viewmodel/`, `domain/`, `ui/screens/`, `level/`, `permissions/`, `ar/helpers/`, legacy `ar/*.kt` (everything except `ar/ml/`, which Plan 2 ports), `res/layout/*`, legacy drawables, unused dependencies.

---

### Task 1: Engine math — `Vec3` and `Geometry`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/math/Vec3.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/math/Geometry.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/math/GeometryTest.kt`

**Interfaces:**
- Produces: `data class Vec3(x, y, z)` with `plus/minus/times/unaryMinus/dot/cross/length/distanceTo/normalized/lerp`, `Vec3.ZERO`, `Vec3.UP`; `object Geometry { closestPointOnSegment(p,a,b): Vec3; rayPlaneT(origin, dir, planePoint, normal): Float?; polygonArea(List<Vec3>): Float; perimeter(List<Vec3>, closed): Float; centroid(List<Vec3>): Vec3; anyPerpendicular(n): Vec3 }`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/math/GeometryTest.kt`
```kotlin
package com.example.measureapp.engine.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeometryTest {

    private fun assertVec(expected: Vec3, actual: Vec3, eps: Float = 1e-4f) {
        assertEquals(expected.x, actual.x, eps)
        assertEquals(expected.y, actual.y, eps)
        assertEquals(expected.z, actual.z, eps)
    }

    @Test fun vectorBasics() {
        val a = Vec3(1f, 2f, 3f)
        val b = Vec3(4f, 6f, 3f)
        assertEquals(5f, a.distanceTo(b), 1e-5f)
        assertVec(Vec3(0f, 0f, 1f), Vec3(1f, 0f, 0f) cross Vec3(0f, 1f, 0f))
        assertEquals(1f, Vec3(3f, 0f, 4f).normalized().length(), 1e-5f)
        assertVec(Vec3.ZERO, Vec3.ZERO.normalized())
        assertVec(Vec3(2.5f, 4f, 3f), a.lerp(b, 0.5f))
    }

    @Test fun closestPointIsClampedToSegment() {
        val a = Vec3(0f, 0f, 0f)
        val b = Vec3(1f, 0f, 0f)
        assertVec(Vec3(0.3f, 0f, 0f), Geometry.closestPointOnSegment(Vec3(0.3f, 0.5f, 0f), a, b))
        assertVec(a, Geometry.closestPointOnSegment(Vec3(-2f, 1f, 0f), a, b))
        assertVec(b, Geometry.closestPointOnSegment(Vec3(5f, 1f, 0f), a, b))
        assertVec(a, Geometry.closestPointOnSegment(Vec3(5f, 1f, 0f), a, a))
    }

    @Test fun rayPlaneIntersection() {
        val t = Geometry.rayPlaneT(Vec3(0f, 1f, 0f), Vec3(0f, -1f, 0f), Vec3.ZERO, Vec3.UP)
        assertEquals(1f, t!!, 1e-5f)
        assertNull(Geometry.rayPlaneT(Vec3(0f, 1f, 0f), Vec3(1f, 0f, 0f), Vec3.ZERO, Vec3.UP))
        assertNull(Geometry.rayPlaneT(Vec3(0f, 1f, 0f), Vec3(0f, 1f, 0f), Vec3.ZERO, Vec3.UP))
    }

    @Test fun newellAreaOfFlatAndTiltedSquares() {
        val flat = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f), Vec3(0f, 0f, 1f))
        assertEquals(1f, Geometry.polygonArea(flat), 1e-5f)
        val s = 0.70710677f
        val tilted = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, s, s), Vec3(0f, s, s))
        assertEquals(1f, Geometry.polygonArea(tilted), 1e-4f)
        val triangle = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
        assertEquals(0.5f, Geometry.polygonArea(triangle), 1e-5f)
        assertEquals(0f, Geometry.polygonArea(triangle.take(2)), 0f)
    }

    @Test fun perimeterAndCentroid() {
        val square = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f), Vec3(0f, 0f, 1f))
        assertEquals(4f, Geometry.perimeter(square, closed = true), 1e-5f)
        assertEquals(3f, Geometry.perimeter(square, closed = false), 1e-5f)
        assertVec(Vec3(0.5f, 0f, 0.5f), Geometry.centroid(square))
    }

    @Test fun anyPerpendicularIsOrthogonalUnit() {
        for (n in listOf(Vec3.UP, Vec3(1f, 0f, 0f), Vec3(0.3f, 0.2f, -0.9f))) {
            val p = Geometry.anyPerpendicular(n)
            assertEquals(1f, p.length(), 1e-4f)
            assertTrue(abs(p dot n.normalized()) < 1e-4f)
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.math.GeometryTest"`
Expected: FAIL — compilation error, `Unresolved reference: Vec3`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/math/Vec3.kt`
```kotlin
package com.example.measureapp.engine.math

import kotlin.math.sqrt

/** Immutable 3D vector in ARCore world space (metres, +Y up). */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    infix fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length(): Float = sqrt(this dot this)
    fun distanceTo(o: Vec3): Float = (this - o).length()
    fun normalized(): Vec3 {
        val l = length()
        return if (l < 1e-9f) ZERO else this * (1f / l)
    }
    fun lerp(o: Vec3, t: Float) = Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t)

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
    }
}
```

`app/src/main/java/com/example/measureapp/engine/math/Geometry.kt`
```kotlin
package com.example.measureapp.engine.math

import kotlin.math.abs
import kotlin.math.sqrt

/** Pure geometry helpers in world space (metres). */
object Geometry {

    fun closestPointOnSegment(p: Vec3, a: Vec3, b: Vec3): Vec3 {
        val ab = b - a
        val lenSq = ab dot ab
        if (lenSq < 1e-12f) return a
        val t = (((p - a) dot ab) / lenSq).coerceIn(0f, 1f)
        return a + ab * t
    }

    /** Parameter t >= 0 where `origin + dir * t` meets the plane, or null when parallel or behind. */
    fun rayPlaneT(origin: Vec3, dir: Vec3, planePoint: Vec3, normal: Vec3): Float? {
        val denom = dir dot normal
        if (abs(denom) < 1e-6f) return null
        val t = ((planePoint - origin) dot normal) / denom
        return if (t < 0f) null else t
    }

    /** Area of a near-planar polygon via Newell's method (exact when planar, robust to small noise). */
    fun polygonArea(points: List<Vec3>): Float {
        if (points.size < 3) return 0f
        var nx = 0f
        var ny = 0f
        var nz = 0f
        for (i in points.indices) {
            val p = points[i]
            val q = points[(i + 1) % points.size]
            nx += p.y * q.z - p.z * q.y
            ny += p.z * q.x - p.x * q.z
            nz += p.x * q.y - p.y * q.x
        }
        return 0.5f * sqrt(nx * nx + ny * ny + nz * nz)
    }

    fun perimeter(points: List<Vec3>, closed: Boolean): Float {
        if (points.size < 2) return 0f
        var sum = 0f
        for (i in 0 until points.size - 1) sum += points[i].distanceTo(points[i + 1])
        if (closed && points.size > 2) sum += points.last().distanceTo(points.first())
        return sum
    }

    fun centroid(points: List<Vec3>): Vec3 {
        if (points.isEmpty()) return Vec3.ZERO
        var x = 0f
        var y = 0f
        var z = 0f
        for (p in points) {
            x += p.x; y += p.y; z += p.z
        }
        val n = points.size.toFloat()
        return Vec3(x / n, y / n, z / n)
    }

    /** A unit vector perpendicular to [n]; [n] need not be normalised. */
    fun anyPerpendicular(n: Vec3): Vec3 {
        val unit = n.normalized()
        val helper = if (abs(unit.y) < 0.9f) Vec3.UP else Vec3(1f, 0f, 0f)
        return (unit cross helper).normalized()
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.math.GeometryTest"`
Expected: PASS (6 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/math app/src/test/java/com/example/measureapp/engine/math
git commit -m "Add engine math: Vec3 and Geometry

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: `MeasureFormatter`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/format/MeasureFormatter.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/format/MeasureFormatterTest.kt`

**Interfaces:**
- Produces: `enum class Units { METRIC, IMPERIAL }`; `data class FormattedValue(value: String, unit: String) { val text: String }`; `object MeasureFormatter { distance(meters: Float, units: Units): FormattedValue; area(squareMeters: Float, units: Units): FormattedValue }`.
- Rules (spec §5): metric = mm below 1 cm, cm with one decimal below 1 m, m with two decimals; imperial = inches with one decimal below 1 ft, then feet + whole inches (`5′ 10″`, unit ""); area = cm² (integer) below 1 m² then m² (two decimals); in² below 1 ft² then ft². Rounding that reaches the next unit promotes.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/format/MeasureFormatterTest.kt`
```kotlin
package com.example.measureapp.engine.format

import org.junit.Assert.assertEquals
import org.junit.Test

class MeasureFormatterTest {

    private fun d(m: Float, u: Units = Units.METRIC) = MeasureFormatter.distance(m, u)
    private fun a(m2: Float, u: Units = Units.METRIC) = MeasureFormatter.area(m2, u)

    @Test fun metricDistance() {
        assertEquals(FormattedValue("4", "mm"), d(0.004f))
        assertEquals(FormattedValue("14.8", "cm"), d(0.148f))
        assertEquals(FormattedValue("21.0", "cm"), d(0.21f))
        assertEquals(FormattedValue("2.03", "m"), d(2.031f))
        assertEquals(FormattedValue("14.8", "cm"), d(-0.148f))
    }

    @Test fun metricBoundariesPromote() {
        assertEquals(FormattedValue("1.0", "cm"), d(0.00996f))
        assertEquals(FormattedValue("1.00", "m"), d(0.9996f))
        assertEquals(FormattedValue("99.9", "cm"), d(0.9994f))
    }

    @Test fun imperialDistance() {
        assertEquals(FormattedValue("5.8", "in"), d(0.148f, Units.IMPERIAL))
        assertEquals(FormattedValue("5′ 10″", ""), d(1.778f, Units.IMPERIAL))
        assertEquals(FormattedValue("1′", ""), d(0.3038f, Units.IMPERIAL))
        assertEquals("5′ 10″", d(1.778f, Units.IMPERIAL).text)
    }

    @Test fun area() {
        assertEquals(FormattedValue("311", "cm²"), a(0.03108f))
        assertEquals(FormattedValue("2.41", "m²"), a(2.41f))
        assertEquals(FormattedValue("1.00", "m²"), a(0.99996f))
        assertEquals(FormattedValue("48", "in²"), a(0.031f, Units.IMPERIAL))
        assertEquals(FormattedValue("25.94", "ft²"), a(2.41f, Units.IMPERIAL))
    }

    @Test fun textJoinsValueAndUnit() {
        assertEquals("14.8 cm", d(0.148f).text)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.format.MeasureFormatterTest"`
Expected: FAIL — `Unresolved reference: MeasureFormatter`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/format/MeasureFormatter.kt`
```kotlin
package com.example.measureapp.engine.format

import kotlin.math.abs
import kotlin.math.roundToInt

enum class Units { METRIC, IMPERIAL }

data class FormattedValue(val value: String, val unit: String) {
    val text: String get() = if (unit.isEmpty()) value else "$value $unit"
}

/** Unit formatting per spec §5. String building is manual, so output never depends on Locale. */
object MeasureFormatter {
    private const val INCHES_PER_METER = 39.370079f
    private const val SQ_FEET_PER_SQ_METER = 10.76391f

    fun distance(meters: Float, units: Units): FormattedValue {
        val m = abs(meters)
        return when (units) {
            Units.METRIC -> metricDistance(m)
            Units.IMPERIAL -> imperialDistance(m * INCHES_PER_METER)
        }
    }

    fun area(squareMeters: Float, units: Units): FormattedValue {
        val a = abs(squareMeters)
        return when (units) {
            Units.METRIC -> {
                val cm2 = (a * 10_000f).roundToInt()
                if (cm2 < 10_000) FormattedValue(cm2.toString(), "cm²")
                else FormattedValue(twoDecimals((a * 100f).roundToInt()), "m²")
            }
            Units.IMPERIAL -> {
                val ft2 = a * SQ_FEET_PER_SQ_METER
                val in2 = (ft2 * 144f).roundToInt()
                if (in2 < 144) FormattedValue(in2.toString(), "in²")
                else FormattedValue(twoDecimals((ft2 * 100f).roundToInt()), "ft²")
            }
        }
    }

    private fun metricDistance(m: Float): FormattedValue {
        val mm = (m * 1000f).roundToInt()
        if (mm < 10) return FormattedValue(mm.toString(), "mm")
        // A millimetre is a tenth of a centimetre.
        if (mm < 1000) return FormattedValue(oneDecimal(mm), "cm")
        return FormattedValue(twoDecimals((m * 100f).roundToInt()), "m")
    }

    private fun imperialDistance(inches: Float): FormattedValue {
        val tenths = (inches * 10f).roundToInt()
        if (tenths < 120) return FormattedValue(oneDecimal(tenths), "in")
        val total = inches.roundToInt()
        val feet = total / 12
        val rem = total % 12
        return FormattedValue(if (rem == 0) "$feet′" else "$feet′ $rem″", "")
    }

    private fun oneDecimal(tenths: Int) = "${tenths / 10}.${tenths % 10}"

    private fun twoDecimals(hundredths: Int) =
        "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.format.MeasureFormatterTest"`
Expected: PASS (5 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/format app/src/test/java/com/example/measureapp/engine/format
git commit -m "Add MeasureFormatter with unit-boundary promotion

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: `HitResolver` and `PlacementStabilizer`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/hit/HitCandidate.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/hit/HitResolver.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/hit/PlacementStabilizer.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/hit/HitResolverTest.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/hit/PlacementStabilizerTest.kt`

**Interfaces:**
- Consumes: `Vec3` (Task 1).
- Produces: `enum class HitKind { PLANE, DEPTH_POINT, DEPTH_SAMPLE, FEATURE }`; `class HitCandidate(kind, position: Vec3, normal: Vec3, distance: Float, planeId: Long = NO_PLANE, handle: Any? = null)`; `HitCandidate.NO_PLANE = -1L`; `class HitResolver { fun resolve(samples: List<List<HitCandidate>>, lockedPlaneId: Long): HitCandidate? }` (samples[0] = centre); `class PlacementStabilizer { add(p: Vec3); reset(); stablePosition(): Vec3? }`.

- [ ] **Step 1: Write the failing tests**

`app/src/test/java/com/example/measureapp/engine/hit/HitResolverTest.kt`
```kotlin
package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HitResolverTest {

    private val resolver = HitResolver()

    private fun hit(kind: HitKind, distance: Float, planeId: Long = HitCandidate.NO_PLANE) =
        HitCandidate(kind, Vec3(0f, 0f, -distance), Vec3.UP, distance, planeId)

    @Test fun planeOnlyWins() {
        val plane = hit(HitKind.PLANE, 1f, planeId = 1)
        assertSame(plane, resolver.resolve(listOf(listOf(plane)), HitCandidate.NO_PLANE))
    }

    @Test fun depthSlightlyCloserLosesToPlane() {
        val plane = hit(HitKind.PLANE, 1.00f, planeId = 1)
        val depth = hit(HitKind.DEPTH_POINT, 0.97f)
        assertSame(plane, resolver.resolve(listOf(listOf(plane, depth)), HitCandidate.NO_PLANE))
    }

    @Test fun depthClearlyInFrontBeatsPlane() {
        val plane = hit(HitKind.PLANE, 1.00f, planeId = 1)
        val depth = hit(HitKind.DEPTH_POINT, 0.94f)
        assertSame(depth, resolver.resolve(listOf(listOf(plane, depth)), HitCandidate.NO_PLANE))
    }

    @Test fun lockedPlaneIsPreferredButForegroundStillWins() {
        val nearPlane = hit(HitKind.PLANE, 0.90f, planeId = 7)
        val lockedPlane = hit(HitKind.PLANE, 1.00f, planeId = 3)
        assertSame(lockedPlane, resolver.resolve(listOf(listOf(nearPlane, lockedPlane)), 3))
        val depth = hit(HitKind.DEPTH_SAMPLE, 0.80f)
        assertSame(depth, resolver.resolve(listOf(listOf(nearPlane, lockedPlane, depth)), 3))
    }

    @Test fun offsetSampleMustBeatCentreByMargin() {
        val centre = hit(HitKind.PLANE, 1.00f, planeId = 1)
        val slightlyCloser = hit(HitKind.FEATURE, 0.97f)
        assertSame(centre, resolver.resolve(listOf(listOf(centre), listOf(slightlyCloser)), HitCandidate.NO_PLANE))
        val muchCloser = hit(HitKind.FEATURE, 0.94f)
        assertSame(muchCloser, resolver.resolve(listOf(listOf(centre), listOf(muchCloser)), HitCandidate.NO_PLANE))
    }

    @Test fun outOfRangeIsRejected() {
        assertNull(resolver.resolve(listOf(listOf(hit(HitKind.PLANE, 0.05f, 1))), HitCandidate.NO_PLANE))
        assertNull(resolver.resolve(listOf(listOf(hit(HitKind.PLANE, 12f, 1))), HitCandidate.NO_PLANE))
        assertNull(resolver.resolve(emptyList(), HitCandidate.NO_PLANE))
    }

    @Test fun depthPointPreferredOverDepthSampleOverFeature() {
        val feature = hit(HitKind.FEATURE, 0.5f)
        val sample = hit(HitKind.DEPTH_SAMPLE, 0.6f)
        val point = hit(HitKind.DEPTH_POINT, 0.7f)
        assertSame(point, resolver.resolve(listOf(listOf(feature, sample, point)), HitCandidate.NO_PLANE))
        assertSame(sample, resolver.resolve(listOf(listOf(feature, sample)), HitCandidate.NO_PLANE))
        assertSame(feature, resolver.resolve(listOf(listOf(feature)), HitCandidate.NO_PLANE))
    }
}
```

`app/src/test/java/com/example/measureapp/engine/hit/PlacementStabilizerTest.kt`
```kotlin
package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlacementStabilizerTest {

    @Test fun needsFourSamples() {
        val s = PlacementStabilizer()
        repeat(3) { s.add(Vec3(0f, 0f, 0f)) }
        assertNull(s.stablePosition())
        s.add(Vec3(0f, 0f, 0f))
        assertNotNull(s.stablePosition())
    }

    @Test fun returnsComponentMedianOfTightCluster() {
        val s = PlacementStabilizer()
        listOf(0.000f, 0.004f, 0.010f, 0.002f, 0.006f, 0.008f).forEach { s.add(Vec3(it, 1f, -it)) }
        val p = s.stablePosition()!!
        assertEquals(0.006f, p.x, 1e-6f) // sorted [0,.002,.004,.006,.008,.010], index 3
        assertEquals(1f, p.y, 1e-6f)
        assertEquals(-0.004f, p.z, 1e-6f) // sorted [-.010,-.008,-.006,-.004,-.002,0], index 3
    }

    @Test fun rejectsSpreadOverTwoCentimetres() {
        val s = PlacementStabilizer()
        listOf(0f, 0f, 0f, 0.03f).forEach { s.add(Vec3(it, 0f, 0f)) }
        assertNull(s.stablePosition())
    }

    @Test fun windowEvictsOldSamples() {
        val s = PlacementStabilizer()
        s.add(Vec3(0.5f, 0f, 0f))
        repeat(6) { s.add(Vec3(0f, 0f, 0f)) }
        assertEquals(0f, s.stablePosition()!!.x, 0f)
    }

    @Test fun resetClears() {
        val s = PlacementStabilizer()
        repeat(6) { s.add(Vec3.ZERO) }
        s.reset()
        assertNull(s.stablePosition())
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.hit.*"`
Expected: FAIL — `Unresolved reference: HitResolver`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/hit/HitCandidate.kt`
```kotlin
package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3

enum class HitKind { PLANE, DEPTH_POINT, DEPTH_SAMPLE, FEATURE }

/**
 * One platform hit-test result in engine terms. [handle] carries the opaque platform object
 * (an ARCore HitResult) so the adapter can create an anchor on the right trackable.
 */
class HitCandidate(
    val kind: HitKind,
    val position: Vec3,
    val normal: Vec3,
    val distance: Float,
    val planeId: Long = NO_PLANE,
    val handle: Any? = null,
) {
    companion object {
        const val NO_PLANE = -1L
    }
}
```

`app/src/main/java/com/example/measureapp/engine/hit/HitResolver.kt`
```kotlin
package com.example.measureapp.engine.hit

/**
 * Chooses the surface point under the aim (spec §6.1–6.2).
 *
 * Per sample: a depth/feature hit beats the plane hit only when it is clearly in front of it
 * (foreground bias against depth bleed at object boundaries). Across samples the closest wins,
 * but an offset sample must beat the current best by a margin so the centre ray is preferred.
 * The plane a measurement started on is preferred as that sample's plane candidate, without
 * winning outright — a raised object in front still takes the point.
 */
class HitResolver(
    private val foregroundMargin: Float = 0.05f,
    private val sampleMargin: Float = 0.05f,
    private val minDistance: Float = 0.1f,
    private val maxDistance: Float = 10f,
) {
    fun resolve(samples: List<List<HitCandidate>>, lockedPlaneId: Long): HitCandidate? {
        var best: HitCandidate? = null
        var bestDistance = Float.MAX_VALUE
        for (index in samples.indices) {
            val candidate = chooseForSample(samples[index], lockedPlaneId) ?: continue
            val margin = if (index == 0) 0f else sampleMargin
            val d = candidate.distance
            if (d >= minDistance && d <= maxDistance && d < bestDistance - margin) {
                best = candidate
                bestDistance = d
            }
        }
        return best
    }

    private fun chooseForSample(hits: List<HitCandidate>, lockedPlaneId: Long): HitCandidate? {
        var locked: HitCandidate? = null
        var plane: HitCandidate? = null
        var depthPoint: HitCandidate? = null
        var depthSample: HitCandidate? = null
        var feature: HitCandidate? = null
        for (i in hits.indices) {
            val h = hits[i]
            when (h.kind) {
                HitKind.PLANE -> {
                    if (plane == null) plane = h
                    if (locked == null && lockedPlaneId != HitCandidate.NO_PLANE && h.planeId == lockedPlaneId) locked = h
                }
                HitKind.DEPTH_POINT -> if (depthPoint == null) depthPoint = h
                HitKind.DEPTH_SAMPLE -> if (depthSample == null) depthSample = h
                HitKind.FEATURE -> if (feature == null) feature = h
            }
        }
        val surface = locked ?: plane
        val depth = depthPoint ?: depthSample ?: feature
        return when {
            surface == null -> depth
            depth == null -> surface
            depth.distance < surface.distance - foregroundMargin -> depth
            else -> surface
        }
    }
}
```

`app/src/main/java/com/example/measureapp/engine/hit/PlacementStabilizer.kt`
```kotlin
package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3

/**
 * Tap-time jitter filter (spec §6.3): the component-wise median of the last [window] surface
 * samples, when at least [minSamples] exist and they all lie within [maxSpread] metres per axis.
 * Allocation-free except for the returned Vec3.
 */
class PlacementStabilizer(
    private val window: Int = 6,
    private val minSamples: Int = 4,
    private val maxSpread: Float = 0.02f,
) {
    private val xs = FloatArray(window)
    private val ys = FloatArray(window)
    private val zs = FloatArray(window)
    private val scratch = FloatArray(window)
    private var head = 0
    private var count = 0

    fun add(p: Vec3) {
        xs[head] = p.x
        ys[head] = p.y
        zs[head] = p.z
        head = (head + 1) % window
        if (count < window) count++
    }

    fun reset() {
        count = 0
        head = 0
    }

    fun stablePosition(): Vec3? {
        if (count < minSamples) return null
        val mx = medianIfTight(xs) ?: return null
        val my = medianIfTight(ys) ?: return null
        val mz = medianIfTight(zs) ?: return null
        return Vec3(mx, my, mz)
    }

    private fun medianIfTight(values: FloatArray): Float? {
        System.arraycopy(values, 0, scratch, 0, count)
        java.util.Arrays.sort(scratch, 0, count)
        if (scratch[count - 1] - scratch[0] > maxSpread) return null
        return scratch[count / 2]
    }
}
```

Note: with a full window the ring buffer holds exactly the last `window` samples, so copying `0 until count` is correct both before and after it wraps.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.hit.*"`
Expected: PASS (12 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/hit app/src/test/java/com/example/measureapp/engine/hit
git commit -m "Add HitResolver and PlacementStabilizer (spec 6.1-6.3)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: `HeightSolver`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/session/HeightSolver.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/session/HeightSolverTest.kt`

**Interfaces:**
- Consumes: `Vec3`.
- Produces: `object HeightSolver { data class Result(top: Vec3, heightMeters: Float); fun solve(base: Vec3, rayOrigin: Vec3, rayDir: Vec3): Result? }`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/session/HeightSolverTest.kt`
```kotlin
package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeightSolverTest {

    @Test fun rayElevationAtTheBaseDistanceGivesHeight() {
        val base = Vec3(0f, 0f, -2f)
        val origin = Vec3(0f, 1.2f, 0f)
        val dir = (Vec3(0f, 0.8f, -2f) - origin).normalized()
        val r = HeightSolver.solve(base, origin, dir)!!
        assertEquals(0.8f, r.heightMeters, 1e-4f)
        assertEquals(0.8f, r.top.y, 1e-4f)
        assertEquals(0f, r.top.x, 1e-6f)
        assertEquals(-2f, r.top.z, 1e-6f)
    }

    @Test fun belowBaseIsNegativeButReportedAsDistance() {
        val base = Vec3(0f, 1f, -2f)
        val origin = Vec3(0f, 1.2f, 0f)
        val dir = (Vec3(0f, 0.5f, -2f) - origin).normalized()
        val r = HeightSolver.solve(base, origin, dir)!!
        assertEquals(0.5f, r.heightMeters, 1e-4f)
        assertEquals(0.5f, r.top.y, 1e-4f)
    }

    @Test fun lookingStraightDownBails() {
        assertNull(HeightSolver.solve(Vec3(0f, 0f, -1f), Vec3(0f, 1f, 0f), Vec3(0f, -1f, 0f)))
    }

    @Test fun baseBehindCameraBails() {
        assertNull(HeightSolver.solve(Vec3(0f, 0f, 2f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, -1f)))
    }

    @Test fun heightIsClampedToEightMetres() {
        val base = Vec3(0f, 0f, -0.2f)
        val origin = Vec3(0f, 1f, 0f)
        val dir = Vec3(0f, 0.9999f, -0.0141f).normalized()
        val r = HeightSolver.solve(base, origin, dir)!!
        assertEquals(8f, r.heightMeters, 1e-4f)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.session.HeightSolverTest"`
Expected: FAIL — `Unresolved reference: HeightSolver`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/session/HeightSolver.kt`
```kotlin
package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Height mode geometry (spec §6.6): intersect the camera ray with the vertical plane through
 * the base whose normal is the camera's horizontal forward direction. Depth-independent, and
 * the measured point stays at the base's distance so errors stay bounded.
 */
object HeightSolver {
    data class Result(val top: Vec3, val heightMeters: Float)

    fun solve(base: Vec3, rayOrigin: Vec3, rayDir: Vec3): Result? {
        val horizontal = sqrt(rayDir.x * rayDir.x + rayDir.z * rayDir.z)
        if (horizontal < 1e-3f) return null
        val normal = Vec3(rayDir.x / horizontal, 0f, rayDir.z / horizontal)
        val denom = rayDir dot normal
        if (abs(denom) < 1e-4f) return null
        val t = ((base - rayOrigin) dot normal) / denom
        if (t < 0.05f || t > 15f) return null
        val hitY = rayOrigin.y + rayDir.y * t
        val height = (hitY - base.y).coerceIn(-1f, 8f)
        return Result(Vec3(base.x, base.y + height, base.z), abs(height))
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.session.HeightSolverTest"`
Expected: PASS (5 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/session/HeightSolver.kt app/src/test/java/com/example/measureapp/engine/session/HeightSolverTest.kt
git commit -m "Add HeightSolver (spec 6.6)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 5: `MeasurementSession` state machine

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/session/MeasurementSession.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/session/MeasurementSessionTest.kt`

**Interfaces:**
- Consumes: `Vec3`, `Geometry` (Task 1).
- Produces:
  - `enum class MeasureMode { LINE, HEIGHT, AREA }`
  - `@JvmInline value class PointId(val value: Long)`
  - `class SessionPoint(id: PointId, position: Vec3, normal: Vec3)` — `position` is `var` with internal setter.
  - `sealed interface Measurement { id: Long; pointIds: List<PointId> }` with `LineMeasurement(id, start, end)`, `HeightMeasurement(id, base, top)`, `AreaMeasurement(id, corners)`.
  - `sealed interface SessionEvent`: `PointAdded(id)`, `PointRemoved(id)`, `Completed(measurement)`, `Reopened(measurement)`, `Cleared`, `Rejected`.
  - `data class LivePreview(mode, value: Float, perimeter: Float? = null)`
  - `class MeasurementSession`: `mode`, `measurements`, `draft`, `liveEnd`, `hasContent`, `point(id)`, `position(id)`, `allPoints()`, `updatePosition(id, p)`, `updateLive(p?)`, `closeCandidate(): PointId?`, `setMode(mode): List<SessionEvent>`, `placeNew(id, position, normal)`, `placeExisting(id)`, `closeArea()`, `undo()`, `clear()`, `valueOf(m): Float`, `perimeterOf(area): Float`, `livePreview(): LivePreview?`, `MIN_SEGMENT_METERS = 0.002f`.
- Rules (spec §5): Line and Height complete on their second point. Area completes via `placeExisting(firstCorner)` (CLOSE) or `closeArea()` with ≥3 corners. `undo()` pops the last draft point; with an empty draft it reopens the last measurement (Line/Height drop their end point, Area returns all corners). Points are only removed (event `PointRemoved`) when nothing references them any more. `setMode()` completes an open Area with ≥3 corners and discards any other draft.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/session/MeasurementSessionTest.kt`
```kotlin
package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementSessionTest {

    private var next = 1L
    private fun id() = PointId(next++)
    private fun v(x: Float, y: Float = 0f, z: Float = 0f) = Vec3(x, y, z)

    private fun MeasurementSession.add(p: Vec3): Pair<PointId, List<SessionEvent>> {
        val id = id()
        return id to placeNew(id, p, Vec3.UP)
    }

    @Test fun lineCompletesOnSecondPoint() {
        val s = MeasurementSession()
        val (a, e1) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.PointAdded(a)), e1)
        val (b, e2) = s.add(v(0.148f))
        val completed = e2.filterIsInstance<SessionEvent.Completed>().single().measurement
        assertEquals(LineMeasurement(1, a, b), completed)
        assertTrue(s.draft.isEmpty())
        assertEquals(0.148f, s.valueOf(completed), 1e-6f)
    }

    @Test fun chainingStartsFromExistingEndpoint() {
        val s = MeasurementSession()
        val (_, _) = s.add(v(0f))
        val (b, _) = s.add(v(1f))
        assertTrue(s.placeExisting(b).isEmpty())
        val (c, e) = s.add(v(1f, 0f, 1f))
        val line = e.filterIsInstance<SessionEvent.Completed>().single().measurement as LineMeasurement
        assertEquals(b, line.start)
        assertEquals(c, line.end)
        assertEquals(2, s.measurements.size)
    }

    @Test fun zeroLengthLinesAreRejected() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.Rejected), s.placeExisting(a))
        val (_, e) = s.add(v(0.001f))
        assertEquals(listOf(SessionEvent.Rejected), e)
        assertEquals(1, s.draft.size)
    }

    @Test fun heightIsVerticalDistance() {
        val s = MeasurementSession()
        assertTrue(s.setMode(MeasureMode.HEIGHT).isEmpty())
        s.add(v(0f, 0f, -1f))
        val (_, e) = s.add(v(0f, 0.12f, -1f))
        val m = e.filterIsInstance<SessionEvent.Completed>().single().measurement
        assertTrue(m is HeightMeasurement)
        assertEquals(0.12f, s.valueOf(m), 1e-6f)
    }

    @Test fun areaClosesOnFirstCorner() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        val (a, _) = s.add(v(0f))
        s.add(v(1f))
        assertNull(s.closeCandidate())
        s.add(v(0f, 0f, 1f))
        assertEquals(a, s.closeCandidate())
        val m = s.placeExisting(a).filterIsInstance<SessionEvent.Completed>().single().measurement
        assertTrue(m is AreaMeasurement)
        assertEquals(0.5f, s.valueOf(m), 1e-6f)
        assertEquals(1f + 1f + 1.4142135f, s.perimeterOf(m as AreaMeasurement), 1e-5f)
    }

    @Test fun closeAreaNeedsThreeCorners() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        s.add(v(0f)); s.add(v(1f))
        assertTrue(s.closeArea().isEmpty())
        s.add(v(1f, 0f, 1f)); s.add(v(0f, 0f, 1f))
        val m = s.closeArea().filterIsInstance<SessionEvent.Completed>().single().measurement
        assertEquals(1f, s.valueOf(m), 1e-6f)
    }

    @Test fun undoInDraftRemovesPoint() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.PointRemoved(a)), s.undo())
        assertFalse(s.hasContent)
    }

    @Test fun undoAfterLineReopensIt() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        val (b, _) = s.add(v(1f))
        val events = s.undo()
        assertTrue(events.first() is SessionEvent.Reopened)
        assertTrue(SessionEvent.PointRemoved(b) in events)
        assertEquals(listOf(a), s.draft)
        assertTrue(s.measurements.isEmpty())
    }

    @Test fun undoKeepsSharedVertex() {
        val s = MeasurementSession()
        s.add(v(0f))
        val (b, _) = s.add(v(1f))   // line 1 ends at b
        s.add(v(2f))
        s.placeExisting(b)          // line 2: c -> b
        val events = s.undo()       // reopen line 2, end b is still used by line 1
        assertTrue(events.first() is SessionEvent.Reopened)
        assertTrue(events.none { it is SessionEvent.PointRemoved })
        assertEquals(1, s.measurements.size)
    }

    @Test fun undoAfterClosedAreaReturnsAllCorners() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        val (a, _) = s.add(v(0f)); s.add(v(1f)); s.add(v(0f, 0f, 1f))
        s.placeExisting(a)
        s.setMode(MeasureMode.LINE)
        val events = s.undo()
        assertEquals(1, events.size)
        assertEquals(MeasureMode.AREA, s.mode)
        assertEquals(3, s.draft.size)
    }

    @Test fun setModeDiscardsIncompleteDraftAndClosesArea() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.PointRemoved(a)), s.setMode(MeasureMode.AREA))
        s.add(v(0f)); s.add(v(1f)); s.add(v(0f, 0f, 1f))
        val e = s.setMode(MeasureMode.LINE)
        assertTrue(e.single() is SessionEvent.Completed)
    }

    @Test fun clearRemovesEverything() {
        val s = MeasurementSession()
        s.add(v(0f)); s.add(v(1f))
        val e = s.clear()
        assertEquals(3, e.size)
        assertEquals(SessionEvent.Cleared, e.last())
        assertFalse(s.hasContent)
        assertTrue(s.allPoints().isEmpty())
    }

    @Test fun livePreviewTracksLiveEnd() {
        val s = MeasurementSession()
        assertNull(s.livePreview())
        s.add(v(0f))
        s.updateLive(v(0.5f))
        assertEquals(0.5f, s.livePreview()!!.value, 1e-6f)
        s.setMode(MeasureMode.AREA)
        s.add(v(0f)); s.add(v(1f))
        s.updateLive(v(1f, 0f, 1f))
        val p = s.livePreview()!!
        assertEquals(0.5f, p.value, 1e-6f)
        assertEquals(2f + 1.4142135f, p.perimeter!!, 1e-5f)
    }

    @Test fun positionUpdatesFlowIntoValues() {
        val s = MeasurementSession()
        s.add(v(0f))
        val (b, e) = s.add(v(1f))
        val m = e.filterIsInstance<SessionEvent.Completed>().single().measurement
        s.updatePosition(b, v(2f))
        assertEquals(2f, s.valueOf(m), 1e-6f)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.session.MeasurementSessionTest"`
Expected: FAIL — `Unresolved reference: MeasurementSession`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/session/MeasurementSession.kt`
```kotlin
package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Geometry
import com.example.measureapp.engine.math.Vec3
import kotlin.math.abs

enum class MeasureMode { LINE, HEIGHT, AREA }

@JvmInline
value class PointId(val value: Long)

class SessionPoint internal constructor(val id: PointId, position: Vec3, val normal: Vec3) {
    var position: Vec3 = position
        internal set
}

sealed interface Measurement {
    val id: Long
    val pointIds: List<PointId>
}

data class LineMeasurement(override val id: Long, val start: PointId, val end: PointId) : Measurement {
    override val pointIds: List<PointId> get() = listOf(start, end)
}

data class HeightMeasurement(override val id: Long, val base: PointId, val top: PointId) : Measurement {
    override val pointIds: List<PointId> get() = listOf(base, top)
}

data class AreaMeasurement(override val id: Long, val corners: List<PointId>) : Measurement {
    override val pointIds: List<PointId> get() = corners
}

sealed interface SessionEvent {
    data class PointAdded(val id: PointId) : SessionEvent
    data class PointRemoved(val id: PointId) : SessionEvent
    data class Completed(val measurement: Measurement) : SessionEvent
    data class Reopened(val measurement: Measurement) : SessionEvent
    data object Cleared : SessionEvent
    data object Rejected : SessionEvent
}

data class LivePreview(val mode: MeasureMode, val value: Float, val perimeter: Float? = null)

/**
 * The measuring state machine (spec §5). Owns points, finished measurements and the draft being
 * drawn; knows nothing about ARCore. Callers turn [SessionEvent]s into anchors, haptics and
 * persistence.
 */
class MeasurementSession {

    var mode: MeasureMode = MeasureMode.LINE
        private set

    private val points = LinkedHashMap<PointId, SessionPoint>()
    private val completed = ArrayList<Measurement>()
    private val draftIds = ArrayList<PointId>()
    private var nextMeasurementId = 1L

    val measurements: List<Measurement> get() = completed
    val draft: List<PointId> get() = draftIds

    var liveEnd: Vec3? = null
        private set

    val hasContent: Boolean get() = completed.isNotEmpty() || draftIds.isNotEmpty()

    fun point(id: PointId): SessionPoint? = points[id]
    fun position(id: PointId): Vec3? = points[id]?.position
    fun allPoints(): Collection<SessionPoint> = points.values

    fun updatePosition(id: PointId, position: Vec3) {
        points[id]?.position = position
    }

    fun updateLive(end: Vec3?) {
        liveEnd = end
    }

    /** The first corner of an open area, once closing would make a valid polygon. */
    fun closeCandidate(): PointId? =
        if (mode == MeasureMode.AREA && draftIds.size >= 3) draftIds.first() else null

    fun setMode(newMode: MeasureMode): List<SessionEvent> {
        if (newMode == mode) return emptyList()
        val events = if (mode == MeasureMode.AREA && draftIds.size >= 3) completeDraft() else discardDraft()
        mode = newMode
        liveEnd = null
        return events
    }

    fun placeNew(id: PointId, position: Vec3, normal: Vec3): List<SessionEvent> {
        require(!points.containsKey(id)) { "Point ${id.value} already exists" }
        if (tooCloseToLast(position)) return listOf(SessionEvent.Rejected)
        points[id] = SessionPoint(id, position, normal)
        draftIds += id
        return listOf<SessionEvent>(SessionEvent.PointAdded(id)) + completeIfReady()
    }

    fun placeExisting(id: PointId): List<SessionEvent> {
        val p = points[id] ?: return listOf(SessionEvent.Rejected)
        if (mode == MeasureMode.AREA && draftIds.size >= 3 && id == draftIds.first()) return completeDraft()
        if (id in draftIds || tooCloseToLast(p.position)) return listOf(SessionEvent.Rejected)
        draftIds += id
        return completeIfReady()
    }

    fun closeArea(): List<SessionEvent> =
        if (mode == MeasureMode.AREA && draftIds.size >= 3) completeDraft() else emptyList()

    fun undo(): List<SessionEvent> {
        if (draftIds.isNotEmpty()) {
            return releaseIfUnreferenced(draftIds.removeAt(draftIds.lastIndex))
        }
        val last = completed.removeLastOrNull() ?: return emptyList()
        val events = ArrayList<SessionEvent>()
        events += SessionEvent.Reopened(last)
        liveEnd = null
        when (last) {
            is LineMeasurement -> {
                mode = MeasureMode.LINE
                draftIds += last.start
                events += releaseIfUnreferenced(last.end)
            }
            is HeightMeasurement -> {
                mode = MeasureMode.HEIGHT
                draftIds += last.base
                events += releaseIfUnreferenced(last.top)
            }
            is AreaMeasurement -> {
                mode = MeasureMode.AREA
                draftIds += last.corners
            }
        }
        return events
    }

    fun clear(): List<SessionEvent> {
        val events = ArrayList<SessionEvent>(points.size + 1)
        for (id in points.keys) events += SessionEvent.PointRemoved(id)
        points.clear()
        completed.clear()
        draftIds.clear()
        liveEnd = null
        events += SessionEvent.Cleared
        return events
    }

    fun valueOf(m: Measurement): Float = when (m) {
        is LineMeasurement -> pos(m.start).distanceTo(pos(m.end))
        is HeightMeasurement -> abs(pos(m.top).y - pos(m.base).y)
        is AreaMeasurement -> Geometry.polygonArea(m.corners.map(::pos))
    }

    fun perimeterOf(m: AreaMeasurement): Float = Geometry.perimeter(m.corners.map(::pos), closed = true)

    fun livePreview(): LivePreview? {
        val end = liveEnd ?: return null
        if (draftIds.isEmpty()) return null
        val placed = draftIds.map(::pos)
        return when (mode) {
            MeasureMode.LINE -> LivePreview(MeasureMode.LINE, placed.last().distanceTo(end))
            MeasureMode.HEIGHT -> LivePreview(MeasureMode.HEIGHT, abs(end.y - placed.first().y))
            MeasureMode.AREA ->
                if (placed.size < 2) {
                    LivePreview(MeasureMode.AREA, 0f, placed.last().distanceTo(end))
                } else {
                    val polygon = placed + end
                    LivePreview(MeasureMode.AREA, Geometry.polygonArea(polygon), Geometry.perimeter(polygon, closed = true))
                }
        }
    }

    private fun tooCloseToLast(p: Vec3): Boolean {
        val last = draftIds.lastOrNull()?.let { points[it]?.position } ?: return false
        return last.distanceTo(p) < MIN_SEGMENT_METERS
    }

    private fun completeIfReady(): List<SessionEvent> = when (mode) {
        MeasureMode.LINE, MeasureMode.HEIGHT -> if (draftIds.size == 2) completeDraft() else emptyList()
        MeasureMode.AREA -> emptyList()
    }

    private fun completeDraft(): List<SessionEvent> {
        val id = nextMeasurementId++
        val m = when (mode) {
            MeasureMode.LINE -> LineMeasurement(id, draftIds[0], draftIds[1])
            MeasureMode.HEIGHT -> HeightMeasurement(id, draftIds[0], draftIds[1])
            MeasureMode.AREA -> AreaMeasurement(id, draftIds.toList())
        }
        completed += m
        draftIds.clear()
        liveEnd = null
        return listOf(SessionEvent.Completed(m))
    }

    private fun discardDraft(): List<SessionEvent> {
        val events = ArrayList<SessionEvent>()
        while (draftIds.isNotEmpty()) events += releaseIfUnreferenced(draftIds.removeAt(draftIds.lastIndex))
        return events
    }

    private fun releaseIfUnreferenced(id: PointId): List<SessionEvent> {
        if (id in draftIds || completed.any { id in it.pointIds }) return emptyList()
        points.remove(id)
        return listOf(SessionEvent.PointRemoved(id))
    }

    private fun pos(id: PointId): Vec3 = points.getValue(id).position

    companion object {
        const val MIN_SEGMENT_METERS = 0.002f
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.session.MeasurementSessionTest"`
Expected: PASS (14 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/session/MeasurementSession.kt app/src/test/java/com/example/measureapp/engine/session/MeasurementSessionTest.kt
git commit -m "Add MeasurementSession state machine

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: `Mat4` and `ScreenProjector`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/overlay/Mat4.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/overlay/ScreenProjector.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/overlay/ScreenProjectorTest.kt`

**Interfaces:**
- Produces: `object Mat4 { identity(out); multiply(out, a, b); perspective(out, fovYDegrees, aspect, near, far) }` (column-major, OpenGL convention — same layout ARCore's `getViewMatrix/getProjectionMatrix` fill); `class ScreenProjector { width; height; isReady; update(view, projection, width, height); project(x, y, z, out, offset = 0): Boolean; project(p: Vec3, out, offset = 0): Boolean; projectSegment(a, b, out): Boolean; depthOf(p): Float; pixelsPerMeter(depth): Float; W_EPSILON = 0.01f }`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/overlay/ScreenProjectorTest.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScreenProjectorTest {

    private val projector = ScreenProjector()
    private val out = FloatArray(4)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 1000f / 2000f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun pointOnAxisProjectsToCentre() {
        assertTrue(projector.project(Vec3(0f, 0f, -2f), out))
        assertEquals(500f, out[0], 1e-3f)
        assertEquals(1000f, out[1], 1e-3f)
    }

    @Test fun upIsUpOnScreen() {
        projector.project(Vec3(0f, 0.1f, -2f), out)
        assertTrue(out[1] < 1000f)
    }

    @Test fun pointBehindCameraIsRejected() {
        assertFalse(projector.project(Vec3(0f, 0f, 1f), out))
    }

    @Test fun pixelsPerMeterMatchesProjection() {
        projector.project(Vec3(0f, 0f, -2f), out, 0)
        projector.project(Vec3(1f, 0f, -2f), out, 2)
        assertEquals(projector.pixelsPerMeter(2f), out[2] - out[0], 1e-2f)
        assertEquals(2f, projector.depthOf(Vec3(0f, 0f, -2f)), 1e-5f)
    }

    @Test fun segmentCrossingBehindCameraIsClipped() {
        assertTrue(projector.projectSegment(Vec3(0.2f, 0f, 1f), Vec3(0.2f, 0f, -2f), out))
        for (v in out) assertTrue("finite", v.isFinite())
        // The far end is unchanged.
        val far = FloatArray(2)
        projector.project(Vec3(0.2f, 0f, -2f), far)
        assertEquals(far[0], out[2], 1e-3f)
        assertEquals(far[1], out[3], 1e-3f)
    }

    @Test fun segmentFullyBehindIsRejected() {
        assertFalse(projector.projectSegment(Vec3(0f, 0f, 1f), Vec3(0f, 1f, 2f), out))
    }

    @Test fun notReadyBeforeUpdate() {
        assertFalse(ScreenProjector().isReady)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.ScreenProjectorTest"`
Expected: FAIL — `Unresolved reference: ScreenProjector`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/overlay/Mat4.kt`
```kotlin
package com.example.measureapp.engine.overlay

import kotlin.math.tan

/** Column-major 4×4 helpers (OpenGL layout — what ARCore fills). */
object Mat4 {
    fun identity(out: FloatArray) {
        out.fill(0f)
        out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
    }

    /** out = a × b. [out] must not alias [a] or [b]. */
    fun multiply(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) sum += a[k * 4 + r] * b[c * 4 + k]
                out[c * 4 + r] = sum
            }
        }
    }

    fun perspective(out: FloatArray, fovYDegrees: Float, aspect: Float, near: Float, far: Float) {
        val f = 1f / tan(Math.toRadians(fovYDegrees / 2.0)).toFloat()
        out.fill(0f)
        out[0] = f / aspect
        out[5] = f
        out[10] = (far + near) / (near - far)
        out[11] = -1f
        out[14] = 2f * far * near / (near - far)
    }
}
```

`app/src/main/java/com/example/measureapp/engine/overlay/ScreenProjector.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.math.Vec3

/**
 * World → screen-pixel projection with near-plane clipping. Updated once per frame from the
 * ARCore camera; allocation-free after construction.
 */
class ScreenProjector {
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val vp = FloatArray(16)
    private val ca = FloatArray(4)
    private val cb = FloatArray(4)

    var width = 0f
        private set
    var height = 0f
        private set
    val isReady: Boolean get() = width > 0f && height > 0f

    fun update(view: FloatArray, projection: FloatArray, width: Float, height: Float) {
        view.copyInto(viewMatrix)
        projection.copyInto(projectionMatrix)
        Mat4.multiply(vp, projectionMatrix, viewMatrix)
        this.width = width
        this.height = height
    }

    fun project(x: Float, y: Float, z: Float, out: FloatArray, offset: Int = 0): Boolean {
        val cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        if (cw <= W_EPSILON) return false
        val cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
        val cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
        out[offset] = (cx / cw + 1f) * 0.5f * width
        out[offset + 1] = (1f - cy / cw) * 0.5f * height
        return true
    }

    fun project(p: Vec3, out: FloatArray, offset: Int = 0): Boolean = project(p.x, p.y, p.z, out, offset)

    /** Projects a segment into out[0..3] (x1, y1, x2, y2), clipping it at the near plane. */
    fun projectSegment(a: Vec3, b: Vec3, out: FloatArray): Boolean =
        projectSegment(a.x, a.y, a.z, b.x, b.y, b.z, out)

    fun projectSegment(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, out: FloatArray): Boolean {
        clip(ax, ay, az, ca)
        clip(bx, by, bz, cb)
        val wa = ca[3]
        val wb = cb[3]
        if (wa <= W_EPSILON && wb <= W_EPSILON) return false
        if (wa <= W_EPSILON) moveToNearPlane(ca, cb) else if (wb <= W_EPSILON) moveToNearPlane(cb, ca)
        out[0] = (ca[0] / ca[3] + 1f) * 0.5f * width
        out[1] = (1f - ca[1] / ca[3]) * 0.5f * height
        out[2] = (cb[0] / cb[3] + 1f) * 0.5f * width
        out[3] = (1f - cb[1] / cb[3]) * 0.5f * height
        return true
    }

    /** Distance in front of the camera along its viewing axis (positive = visible side). */
    fun depthOf(p: Vec3): Float = depthOf(p.x, p.y, p.z)

    fun depthOf(x: Float, y: Float, z: Float): Float =
        -(viewMatrix[2] * x + viewMatrix[6] * y + viewMatrix[10] * z + viewMatrix[14])

    /** Screen pixels covered by one metre parallel to the image plane at [depth] metres. */
    fun pixelsPerMeter(depth: Float): Float =
        if (depth <= 1e-4f) 0f else projectionMatrix[0] * 0.5f * width / depth

    private fun clip(x: Float, y: Float, z: Float, out: FloatArray) {
        for (i in 0 until 4) out[i] = vp[i] * x + vp[4 + i] * y + vp[8 + i] * z + vp[12 + i]
    }

    private fun moveToNearPlane(behind: FloatArray, front: FloatArray) {
        val t = (W_EPSILON - behind[3]) / (front[3] - behind[3])
        for (i in 0 until 4) behind[i] += (front[i] - behind[i]) * t
    }

    companion object {
        const val W_EPSILON = 0.01f
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.ScreenProjectorTest"`
Expected: PASS (7 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/overlay app/src/test/java/com/example/measureapp/engine/overlay
git commit -m "Add Mat4 and ScreenProjector with near-plane clipping

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 7: Snapping and placement planning

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/snap/Snap.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/snap/SnapTargetsBuilder.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/session/PlacementPlanner.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/snap/SnapResolverTest.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/snap/SnapTargetsBuilderTest.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/session/PlacementPlannerTest.kt`

**Interfaces:**
- Consumes: `Vec3`, `ScreenProjector`, `Mat4` (Task 6), `MeasurementSession`/`PointId`/`MeasureMode` (Task 5), `HitCandidate` (Task 3).
- Produces:
  - `enum class LockKind { CLOSE, POINT, CORNER, EDGE }`
  - `enum class TargetKind(lockKind, radiusDp, capMeters, isLine)` with `CLOSE(28dp, 8cm)`, `VERTEX(24dp, 6cm)`, `CORNER(24dp, 6cm)`, `SEGMENT(16dp, 4cm)`, `EDGE(16dp, 4cm)` — priority = declaration order (spec §7.4).
  - `class Lock(kind, target, key, position: Vec3, pointId: PointId?, guideStart: Vec3?, guideEnd: Vec3?)` with `sameTargetAs(other)`.
  - `class SnapTargets(capacity = 256)`: `clear()`, `addClose(id, p)`, `addVertex(id, p)`, `addCorner(key, p)`, `addSegment(key, a, b)`, `addEdge(key, a, b)`, `count`, `kindAt(i)`, `keyAt(i)`, `coord(i, c)`.
  - `class SnapResolver(density, hysteresis = 1.5f)`: `resolve(hit, targets, projector, previous: Lock?, edgesEnabled): Lock?`.
  - `object SnapTargetsBuilder`: `addSessionTargets(session, out)`, `segmentKey(measurementId, index)`, `DRAFT_MEASUREMENT_ID = 0L`.
  - `sealed interface PlacementDecision { Reject; UseExisting(id); CreateAt(position, normal, hit: HitCandidate?) }`; `object PlacementPlanner { plan(mode, draftSize, tracking, hit, lock, stable, heightTop): PlacementDecision }`.

- [ ] **Step 1: Write the failing tests**

`app/src/test/java/com/example/measureapp/engine/snap/SnapResolverTest.kt`
```kotlin
package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.Mat4
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** At 1 m depth this camera maps 1 cm to ~17.3 px; density is 1, so 24 dp = 24 px ≈ 1.39 cm. */
class SnapResolverTest {

    private val projector = ScreenProjector()
    private val targets = SnapTargets()
    private val resolver = SnapResolver(density = 1f)
    private val hit = Vec3(0f, 0f, -1f)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun nearbyVertexLocksWithItsPointId() {
        targets.addVertex(PointId(9), Vec3(0.01f, 0f, -1f))
        val lock = resolver.resolve(hit, targets, projector, null, edgesEnabled = true)!!
        assertEquals(LockKind.POINT, lock.kind)
        assertEquals(PointId(9), lock.pointId)
        assertEquals(0.01f, lock.position.x, 1e-6f)
    }

    @Test fun farVertexDoesNotLock() {
        targets.addVertex(PointId(9), Vec3(0.02f, 0f, -1f))
        assertNull(resolver.resolve(hit, targets, projector, null, true))
    }

    @Test fun closeBeatsVertex() {
        targets.addVertex(PointId(1), Vec3(0.005f, 0f, -1f))
        targets.addClose(PointId(2), Vec3(0.012f, 0f, -1f))
        assertEquals(LockKind.CLOSE, resolver.resolve(hit, targets, projector, null, true)!!.kind)
    }

    @Test fun hysteresisKeepsPreviousLockSlightlyOutsideRadius() {
        targets.addVertex(PointId(4), Vec3(0.02f, 0f, -1f)) // ~34.6 px: outside 24, inside 36
        val previous = Lock(LockKind.POINT, TargetKind.VERTEX, 4, Vec3(0.02f, 0f, -1f), PointId(4))
        assertNotNull(resolver.resolve(hit, targets, projector, previous, true))
        targets.clear()
        targets.addVertex(PointId(4), Vec3(0.023f, 0f, -1f)) // ~39.8 px: outside 36
        assertNull(resolver.resolve(hit, targets, projector, previous, true))
    }

    @Test fun worldCapRejectsTargetsAtOtherDepths() {
        targets.addVertex(PointId(3), Vec3(0f, 0f, -1.1f)) // same pixel, 10 cm away
        assertNull(resolver.resolve(hit, targets, projector, null, true))
    }

    @Test fun cornersAndEdgesRespectTheSetting() {
        targets.addCorner(11, Vec3(0.005f, 0f, -1f))
        assertNull(resolver.resolve(hit, targets, projector, null, edgesEnabled = false))
        assertEquals(LockKind.CORNER, resolver.resolve(hit, targets, projector, null, edgesEnabled = true)!!.kind)
    }

    @Test fun segmentLockProjectsOntoTheLine() {
        targets.addSegment(1, Vec3(-0.5f, 0.005f, -1f), Vec3(0.5f, 0.005f, -1f))
        val lock = resolver.resolve(hit, targets, projector, null, true)!!
        assertEquals(LockKind.POINT, lock.kind)
        assertNull(lock.pointId)
        assertEquals(0.005f, lock.position.y, 1e-6f)
        assertEquals(0f, lock.position.x, 1e-6f)
    }

    @Test fun edgeLockCarriesGuide() {
        targets.addEdge(5, Vec3(-0.2f, 0.004f, -1f), Vec3(0.2f, 0.004f, -1f))
        val lock = resolver.resolve(hit, targets, projector, null, true)!!
        assertEquals(LockKind.EDGE, lock.kind)
        assertEquals(-0.2f, lock.guideStart!!.x, 1e-6f)
        assertEquals(0.2f, lock.guideEnd!!.x, 1e-6f)
    }
}
```

`app/src/test/java/com/example/measureapp/engine/snap/SnapTargetsBuilderTest.kt`
```kotlin
package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapTargetsBuilderTest {

    private fun SnapTargets.kinds() = (0 until count).map { kindAt(it) }
    private fun SnapTargets.keysOf(kind: TargetKind) = (0 until count).filter { kindAt(it) == kind }.map { keyAt(it) }

    @Test fun lineDraftExcludesItsOwnStartPoint() {
        val s = MeasurementSession()
        s.placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(2), Vec3(1f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(3), Vec3(0f, 0f, 1f), Vec3.UP) // new draft starts at 3
        val t = SnapTargets()
        SnapTargetsBuilder.addSessionTargets(s, t)
        assertEquals(listOf(1L, 2L), t.keysOf(TargetKind.VERTEX))
        assertEquals(listOf(SnapTargetsBuilder.segmentKey(1, 0)), t.keysOf(TargetKind.SEGMENT))
        assertEquals(0, t.keysOf(TargetKind.CLOSE).size)
    }

    @Test fun openAreaOffersCloseAndDraftEdges() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        s.placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(2), Vec3(1f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(3), Vec3(1f, 0f, 1f), Vec3.UP)
        val t = SnapTargets()
        SnapTargetsBuilder.addSessionTargets(s, t)
        assertEquals(listOf(1L), t.keysOf(TargetKind.CLOSE))
        assertEquals(0, t.keysOf(TargetKind.VERTEX).size)
        assertEquals(2, t.keysOf(TargetKind.SEGMENT).size)
    }

    @Test fun closedAreaContributesAllEdges() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        s.placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(2), Vec3(1f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(3), Vec3(1f, 0f, 1f), Vec3.UP)
        s.closeArea()
        val t = SnapTargets()
        SnapTargetsBuilder.addSessionTargets(s, t)
        assertEquals(3, t.keysOf(TargetKind.SEGMENT).size)
        assertEquals(3, t.keysOf(TargetKind.VERTEX).size)
    }
}
```

`app/src/test/java/com/example/measureapp/engine/session/PlacementPlannerTest.kt`
```kotlin
package com.example.measureapp.engine.session

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.LockKind
import com.example.measureapp.engine.snap.TargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlacementPlannerTest {

    private val hit = HitCandidate(HitKind.PLANE, Vec3(0f, 0f, -1f), Vec3.UP, 1f, planeId = 4)

    @Test fun rejectsWhenNotTrackingOrNoSurface() {
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.LINE, 0, false, hit, null, null, null))
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.LINE, 0, true, null, null, null, null))
    }

    @Test fun heightTopIsAFreeAnchorAtTheSolvedPoint() {
        val top = Vec3(0f, 0.3f, -1f)
        val d = PlacementPlanner.plan(MeasureMode.HEIGHT, 1, true, null, null, null, top) as PlacementDecision.CreateAt
        assertEquals(top, d.position)
        assertEquals(null, d.hit)
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.HEIGHT, 1, true, hit, null, null, null))
    }

    @Test fun vertexLockReusesThePoint() {
        val lock = Lock(LockKind.POINT, TargetKind.VERTEX, 7, Vec3.ZERO, PointId(7))
        assertEquals(PlacementDecision.UseExisting(PointId(7)), PlacementPlanner.plan(MeasureMode.LINE, 0, true, hit, lock, null, null))
    }

    @Test fun edgeLockAnchorsAtTheLockedPositionOnTheHitTrackable() {
        val lock = Lock(LockKind.EDGE, TargetKind.EDGE, 3, Vec3(0.01f, 0f, -1f), null)
        val d = PlacementPlanner.plan(MeasureMode.LINE, 0, true, hit, lock, Vec3(5f, 5f, 5f), null) as PlacementDecision.CreateAt
        assertEquals(Vec3(0.01f, 0f, -1f), d.position)
        assertSame(hit, d.hit)
    }

    @Test fun surfaceUsesStablePositionWhenAvailable() {
        val stable = Vec3(0.001f, 0f, -1f)
        assertEquals(stable, (PlacementPlanner.plan(MeasureMode.AREA, 2, true, hit, null, stable, null) as PlacementDecision.CreateAt).position)
        assertEquals(hit.position, (PlacementPlanner.plan(MeasureMode.AREA, 2, true, hit, null, null, null) as PlacementDecision.CreateAt).position)
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.snap.*" --tests "com.example.measureapp.engine.session.PlacementPlannerTest"`
Expected: FAIL — `Unresolved reference: SnapTargets`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/snap/Snap.kt`
```kotlin
package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.PointId
import kotlin.math.sqrt

enum class LockKind { CLOSE, POINT, CORNER, EDGE }

/** Snap target classes in priority order (spec §7.4). */
enum class TargetKind(val lockKind: LockKind, val radiusDp: Float, val capMeters: Float, val isLine: Boolean) {
    CLOSE(LockKind.CLOSE, 28f, 0.08f, false),
    VERTEX(LockKind.POINT, 24f, 0.06f, false),
    CORNER(LockKind.CORNER, 24f, 0.06f, false),
    SEGMENT(LockKind.POINT, 16f, 0.04f, true),
    EDGE(LockKind.EDGE, 16f, 0.04f, true),
}

class Lock(
    val kind: LockKind,
    val target: TargetKind,
    val key: Long,
    val position: Vec3,
    val pointId: PointId?,
    val guideStart: Vec3? = null,
    val guideEnd: Vec3? = null,
) {
    fun sameTargetAs(other: Lock?): Boolean = other != null && other.target == target && other.key == key
}

/** Snap candidates for one frame; storage is reused across frames. */
class SnapTargets(private val capacity: Int = 256) {
    private val kinds = arrayOfNulls<TargetKind>(capacity)
    private val keys = LongArray(capacity)
    private val coords = FloatArray(capacity * 6)

    var count = 0
        private set

    fun clear() {
        count = 0
    }

    fun addClose(id: PointId, p: Vec3) = add(TargetKind.CLOSE, id.value, p, p)
    fun addVertex(id: PointId, p: Vec3) = add(TargetKind.VERTEX, id.value, p, p)
    fun addCorner(key: Long, p: Vec3) = add(TargetKind.CORNER, key, p, p)
    fun addSegment(key: Long, a: Vec3, b: Vec3) = add(TargetKind.SEGMENT, key, a, b)
    fun addEdge(key: Long, a: Vec3, b: Vec3) = add(TargetKind.EDGE, key, a, b)

    fun kindAt(i: Int): TargetKind = kinds[i]!!
    fun keyAt(i: Int): Long = keys[i]

    /** c = 0..2 → start x,y,z; 3..5 → end x,y,z (points repeat the start). */
    fun coord(i: Int, c: Int): Float = coords[i * 6 + c]

    private fun add(kind: TargetKind, key: Long, a: Vec3, b: Vec3) {
        if (count >= capacity) return
        val o = count * 6
        coords[o] = a.x; coords[o + 1] = a.y; coords[o + 2] = a.z
        coords[o + 3] = b.x; coords[o + 4] = b.y; coords[o + 5] = b.z
        kinds[count] = kind
        keys[count] = key
        count++
    }
}

/**
 * Picks the lock for this frame (spec §7.4): targets are compared in screen space with a world
 * distance cap, by priority. A previous lock survives out to [hysteresis] × its radius unless a
 * higher-priority target qualifies. Allocates only the returned Lock.
 */
class SnapResolver(private val density: Float, private val hysteresis: Float = 1.5f) {
    private val hitPx = FloatArray(2)
    private val targetPx = FloatArray(2)

    fun resolve(hit: Vec3, targets: SnapTargets, projector: ScreenProjector, previous: Lock?, edgesEnabled: Boolean): Lock? {
        if (!projector.project(hit, hitPx)) return null
        for (kind in ORDER) {
            if (!edgesEnabled && (kind == TargetKind.CORNER || kind == TargetKind.EDGE)) continue
            best(kind, hit, targets, projector, 1f, NO_KEY)?.let { return it }
            if (previous != null && previous.target == kind) {
                best(kind, hit, targets, projector, hysteresis, previous.key)?.let { return it }
            }
        }
        return null
    }

    private fun best(
        kind: TargetKind,
        hit: Vec3,
        targets: SnapTargets,
        projector: ScreenProjector,
        scale: Float,
        onlyKey: Long,
    ): Lock? {
        val radius = kind.radiusDp * density * scale
        val cap = kind.capMeters * scale
        var bestIndex = -1
        var bestDistance = Float.MAX_VALUE
        var bx = 0f
        var by = 0f
        var bz = 0f
        for (i in 0 until targets.count) {
            if (targets.kindAt(i) != kind) continue
            if (onlyKey != NO_KEY && targets.keyAt(i) != onlyKey) continue
            var px = targets.coord(i, 0)
            var py = targets.coord(i, 1)
            var pz = targets.coord(i, 2)
            if (kind.isLine) {
                val ex = targets.coord(i, 3) - px
                val ey = targets.coord(i, 4) - py
                val ez = targets.coord(i, 5) - pz
                val lenSq = ex * ex + ey * ey + ez * ez
                if (lenSq > 1e-12f) {
                    val t = (((hit.x - px) * ex + (hit.y - py) * ey + (hit.z - pz) * ez) / lenSq).coerceIn(0f, 1f)
                    px += ex * t; py += ey * t; pz += ez * t
                }
            }
            val dx = px - hit.x
            val dy = py - hit.y
            val dz = pz - hit.z
            if (dx * dx + dy * dy + dz * dz > cap * cap) continue
            if (!projector.project(px, py, pz, targetPx)) continue
            val sx = targetPx[0] - hitPx[0]
            val sy = targetPx[1] - hitPx[1]
            val d = sqrt(sx * sx + sy * sy)
            if (d <= radius && d < bestDistance) {
                bestDistance = d
                bestIndex = i
                bx = px; by = py; bz = pz
            }
        }
        if (bestIndex < 0) return null
        val key = targets.keyAt(bestIndex)
        val pointId = if (kind == TargetKind.CLOSE || kind == TargetKind.VERTEX) PointId(key) else null
        val isEdge = kind == TargetKind.EDGE
        return Lock(
            kind = kind.lockKind,
            target = kind,
            key = key,
            position = Vec3(bx, by, bz),
            pointId = pointId,
            guideStart = if (isEdge) Vec3(targets.coord(bestIndex, 0), targets.coord(bestIndex, 1), targets.coord(bestIndex, 2)) else null,
            guideEnd = if (isEdge) Vec3(targets.coord(bestIndex, 3), targets.coord(bestIndex, 4), targets.coord(bestIndex, 5)) else null,
        )
    }

    private companion object {
        val ORDER = TargetKind.entries.toTypedArray()
        const val NO_KEY = Long.MIN_VALUE
    }
}
```

`app/src/main/java/com/example/measureapp/engine/snap/SnapTargetsBuilder.kt`
```kotlin
package com.example.measureapp.engine.snap

import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession

/** Adds the session's own geometry (points, lines, close target) to the frame's snap targets. */
object SnapTargetsBuilder {
    const val DRAFT_MEASUREMENT_ID = 0L

    fun segmentKey(measurementId: Long, index: Int): Long = (measurementId shl 16) or index.toLong()

    fun addSessionTargets(session: MeasurementSession, out: SnapTargets) {
        val draft = session.draft
        session.closeCandidate()?.let { id -> session.position(id)?.let { out.addClose(id, it) } }
        // Points of the measurement being drawn are never snap targets (a zero-length line);
        // closing an area is offered through the CLOSE target instead.
        for (p in session.allPoints()) {
            if (p.id !in draft) out.addVertex(p.id, p.position)
        }
        for (m in session.measurements) {
            val ids = m.pointIds
            val n = ids.size
            val segments = if (m is AreaMeasurement) n else n - 1
            for (i in 0 until segments) {
                val a = session.position(ids[i]) ?: continue
                val b = session.position(ids[(i + 1) % n]) ?: continue
                out.addSegment(segmentKey(m.id, i), a, b)
            }
        }
        if (session.mode == MeasureMode.AREA) {
            for (i in 0 until draft.size - 1) {
                val a = session.position(draft[i]) ?: continue
                val b = session.position(draft[i + 1]) ?: continue
                out.addSegment(segmentKey(DRAFT_MEASUREMENT_ID, i), a, b)
            }
        }
    }
}
```

`app/src/main/java/com/example/measureapp/engine/session/PlacementPlanner.kt`
```kotlin
package com.example.measureapp.engine.session

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.snap.Lock

sealed interface PlacementDecision {
    data object Reject : PlacementDecision
    data class UseExisting(val id: PointId) : PlacementDecision
    /** Create an anchor at [position]; on [hit]'s trackable when given, else a free world anchor. */
    data class CreateAt(val position: Vec3, val normal: Vec3, val hit: HitCandidate?) : PlacementDecision
}

/** What one shutter tap does (spec §6.3–6.5). Pure, so every branch is unit-tested. */
object PlacementPlanner {
    fun plan(
        mode: MeasureMode,
        draftSize: Int,
        tracking: Boolean,
        hit: HitCandidate?,
        lock: Lock?,
        stable: Vec3?,
        heightTop: Vec3?,
    ): PlacementDecision {
        if (!tracking) return PlacementDecision.Reject
        if (mode == MeasureMode.HEIGHT && draftSize == 1) {
            return heightTop?.let { PlacementDecision.CreateAt(it, Vec3.UP, null) } ?: PlacementDecision.Reject
        }
        if (hit == null) return PlacementDecision.Reject
        lock?.pointId?.let { return PlacementDecision.UseExisting(it) }
        val position = lock?.position ?: stable ?: hit.position
        return PlacementDecision.CreateAt(position, hit.normal, hit)
    }
}
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.snap.*" --tests "com.example.measureapp.engine.session.PlacementPlannerTest"`
Expected: PASS (16 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/snap app/src/main/java/com/example/measureapp/engine/session/PlacementPlanner.kt app/src/test/java/com/example/measureapp/engine/snap app/src/test/java/com/example/measureapp/engine/session/PlacementPlannerTest.kt
git commit -m "Add snap resolution and placement planning (spec 6.4-6.5, 7.4)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: Overlay frame and builder

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/overlay/OverlayFrame.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/overlay/LabelLayout.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/overlay/OverlayBuilder.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/overlay/OverlayBuilderTest.kt`

**Interfaces:**
- Consumes: Tasks 1, 2, 5, 6, 7.
- Produces:
  - Enums `LineStyle { MEASURED, LIVE, CLOSING, GUIDE, TICK, PLUMB, LEVEL_BAR }`, `DotStyle { ENDPOINT, LATTICE }`, `LabelStyle { VALUE, LIVE_VALUE, SIDE_VALUE, AREA_BADGE, TICK_NUMBER }`, `ReticleStyle { HIDDEN, SEARCHING, SURFACE, LOCKED }`.
  - `class OverlayFrame` — pooled arrays: `lineCount/lineXY/lineStyle`, `dotCount/dotXY/dotRadius/dotAlpha/dotStyle`, `polygonCount/polygonStart/polygonSize/polygonXY`, `labelCount/labelValue/labelUnit/labelXY/labelStyle`, reticle fields (`reticleStyle`, `reticlePointCount`, `reticleXY`, `reticleTickCount`, `reticleTicks`, `reticleCenter`, `reticleRadiusPx`, `lockKind`), `aimMarkVisible`, `aimMark`, `width`, `height`; mutators `reset`, `addLine`, `addDot`, `beginPolygon/addPolygonPoint/endPolygon`, `addLabel`; helpers `countLines(style)`, `countLabels(style)`, `countDots(style)`.
  - `class OverlayFrames { front; back; swap() }`.
  - `class OverlayInput` (mutable, reused): `units, density, reticle, aim, aimNormal, lock, cameraPosition, latticeCenter, latticeNormal, latticeAlpha`.
  - `class OverlayBuilder(session, projector) { fun build(out: OverlayFrame, input: OverlayInput) }`.
- Rules (spec §4): ruler ticks only when 1 step (1 cm / 1 in) spans ≥ 6 dp, long tick every 5 cm / 6 in, numbers at long ticks when there's ≥ 22 dp between them. Reticle radius 13 dp (26 dp ring) on screen, lying in the surface plane; locked = 45 % radius, no ticks. Edge guide extended 3 cm past both ends. Aim mark when the reticle is pulled > 4 dp off centre. Lattice 4 cm pitch, 32 cm radius, radial fade.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/overlay/OverlayBuilderTest.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.LockKind
import com.example.measureapp.engine.snap.TargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OverlayBuilderTest {

    private val projector = ScreenProjector()
    private val session = MeasurementSession()
    private val builder = OverlayBuilder(session, projector)
    private val frame = OverlayFrame()
    private val input = OverlayInput()
    private var nextId = 1L

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
        input.density = 1f
        input.units = Units.METRIC
    }

    private fun place(p: Vec3) = session.placeNew(PointId(nextId++), p, Vec3(0f, 0f, 1f))

    private fun labels(style: LabelStyle) = (0 until frame.labelCount)
        .filter { frame.labelStyle[it] == style }
        .map { frame.labelValue[it] + "|" + frame.labelUnit[it] }

    @Test fun finishedLineDrawsLineEndpointsLabelAndTicks() {
        place(Vec3(-0.074f, 0f, -1f)); place(Vec3(0.074f, 0f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.MEASURED))
        assertEquals(2, frame.countDots(DotStyle.ENDPOINT))
        assertEquals(listOf("14.8|cm"), labels(LabelStyle.VALUE))
        assertEquals(14, frame.countLines(LineStyle.TICK))
        assertEquals(listOf("5|", "10|"), labels(LabelStyle.TICK_NUMBER))
    }

    @Test fun distantLineHasNoTicks() {
        place(Vec3(-0.5f, 0f, -10f)); place(Vec3(0.5f, 0f, -10f))
        builder.build(frame, input)
        assertEquals(0, frame.countLines(LineStyle.TICK))
    }

    @Test fun lineCrossingBehindCameraIsClipped() {
        place(Vec3(0.1f, 0f, 1f)); place(Vec3(0.1f, 0f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.MEASURED))
        for (i in 0 until frame.lineCount * 4) assertTrue(frame.lineXY[i].isFinite())
        assertEquals(1, frame.countDots(DotStyle.ENDPOINT))
    }

    @Test fun areaDrawsFillSidesAndBadge() {
        session.setMode(MeasureMode.AREA)
        place(Vec3(-0.1f, -0.1f, -1f)); place(Vec3(0.1f, -0.1f, -1f)); place(Vec3(0.1f, 0.1f, -1f)); place(Vec3(-0.1f, 0.1f, -1f))
        session.closeArea()
        builder.build(frame, input)
        assertEquals(1, frame.polygonCount)
        assertEquals(4, frame.polygonSize[0])
        assertEquals(4, frame.countLines(LineStyle.MEASURED))
        assertEquals(listOf("400|cm²"), labels(LabelStyle.AREA_BADGE))
        assertEquals(4, labels(LabelStyle.SIDE_VALUE).size)
    }

    @Test fun lineDraftShowsLiveLineAndLabel() {
        place(Vec3(0f, 0f, -1f))
        session.updateLive(Vec3(0.1f, 0f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.LIVE))
        assertEquals(listOf("10.0|cm"), labels(LabelStyle.LIVE_VALUE))
    }

    @Test fun areaDraftShowsClosingEdgeAndPreviewFill() {
        session.setMode(MeasureMode.AREA)
        place(Vec3(-0.1f, -0.1f, -1f)); place(Vec3(0.1f, -0.1f, -1f))
        session.updateLive(Vec3(0.1f, 0.1f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.LIVE))
        assertEquals(1, frame.countLines(LineStyle.CLOSING))
        assertEquals(1, frame.polygonCount)
    }

    @Test fun surfaceReticleLiesInPlaneWithTicks() {
        input.reticle = ReticleStyle.SURFACE
        input.aim = Vec3(0f, -0.2f, -1f)
        input.aimNormal = Vec3.UP
        builder.build(frame, input)
        assertEquals(ReticleStyle.SURFACE, frame.reticleStyle)
        assertEquals(OverlayFrame.RETICLE_SEGMENTS, frame.reticlePointCount)
        assertEquals(4, frame.reticleTickCount)
        val surfaceSpread = spreadX()
        input.reticle = ReticleStyle.LOCKED
        input.lock = Lock(LockKind.CORNER, TargetKind.CORNER, 1, Vec3(0f, -0.2f, -1f), null)
        builder.build(frame, input)
        assertEquals(0, frame.reticleTickCount)
        assertEquals(LockKind.CORNER, frame.lockKind)
        assertTrue(spreadX() < surfaceSpread * 0.6f)
    }

    @Test fun aimMarkShowsWhenLockPullsReticleOffCentre() {
        input.reticle = ReticleStyle.LOCKED
        input.aim = Vec3(0.05f, 0f, -1f)
        input.aimNormal = Vec3(0f, 0f, 1f)
        input.lock = Lock(LockKind.EDGE, TargetKind.EDGE, 1, Vec3(0.05f, 0f, -1f), null, Vec3(0.05f, -0.1f, -1f), Vec3(0.05f, 0.1f, -1f))
        builder.build(frame, input)
        assertTrue(frame.aimMarkVisible)
        assertEquals(1, frame.countLines(LineStyle.GUIDE))
    }

    @Test fun latticeDrawsFadingDots() {
        input.latticeCenter = Vec3(0f, -0.3f, -1f)
        input.latticeNormal = Vec3.UP
        input.latticeAlpha = 1f
        builder.build(frame, input)
        assertTrue(frame.countDots(DotStyle.LATTICE) > 100)
    }

    @Test fun overlappingLabelsAreSeparated() {
        place(Vec3(-0.05f, 0f, -1f)); place(Vec3(0.05f, 0f, -1f))
        place(Vec3(-0.05f, 0.001f, -1f)); place(Vec3(0.05f, 0.001f, -1f))
        builder.build(frame, input)
        val ys = (0 until frame.labelCount).filter { frame.labelStyle[it] == LabelStyle.VALUE }.map { frame.labelXY[it * 2 + 1] }
        assertEquals(2, ys.size)
        assertTrue(kotlin.math.abs(ys[0] - ys[1]) >= 28f)
    }

    private fun spreadX(): Float {
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (k in 0 until frame.reticlePointCount) {
            min = minOf(min, frame.reticleXY[k * 2]); max = maxOf(max, frame.reticleXY[k * 2])
        }
        return max - min
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.OverlayBuilderTest"`
Expected: FAIL — `Unresolved reference: OverlayBuilder`.

- [ ] **Step 3: Write minimal implementation**

`app/src/main/java/com/example/measureapp/engine/overlay/OverlayFrame.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.snap.LockKind

enum class LineStyle { MEASURED, LIVE, CLOSING, GUIDE, TICK, PLUMB, LEVEL_BAR }
enum class DotStyle { ENDPOINT, LATTICE }
enum class LabelStyle { VALUE, LIVE_VALUE, SIDE_VALUE, AREA_BADGE, TICK_NUMBER }
enum class ReticleStyle { HIDDEN, SEARCHING, SURFACE, LOCKED }

/**
 * One frame of screen-space primitives. Arrays are allocated once and reused; the builder
 * resets counts every frame, so drawing allocates nothing on the engine side.
 */
class OverlayFrame {
    var width = 0f
    var height = 0f

    var lineCount = 0
        private set
    val lineXY = FloatArray(MAX_LINES * 4)
    val lineStyle = arrayOfNulls<LineStyle>(MAX_LINES)

    var dotCount = 0
        private set
    val dotXY = FloatArray(MAX_DOTS * 2)
    val dotRadius = FloatArray(MAX_DOTS)
    val dotAlpha = FloatArray(MAX_DOTS)
    val dotStyle = arrayOfNulls<DotStyle>(MAX_DOTS)

    var polygonCount = 0
        private set
    val polygonStart = IntArray(MAX_POLYGONS)
    val polygonSize = IntArray(MAX_POLYGONS)
    val polygonXY = FloatArray(MAX_POLYGON_POINTS * 2)
    private var polygonPoints = 0

    var labelCount = 0
        private set
    val labelValue = arrayOfNulls<String>(MAX_LABELS)
    val labelUnit = arrayOfNulls<String>(MAX_LABELS)
    val labelXY = FloatArray(MAX_LABELS * 2)
    val labelStyle = arrayOfNulls<LabelStyle>(MAX_LABELS)

    var reticleStyle = ReticleStyle.HIDDEN
    var reticlePointCount = 0
    val reticleXY = FloatArray(RETICLE_SEGMENTS * 2)
    var reticleTickCount = 0
    val reticleTicks = FloatArray(16)
    val reticleCenter = FloatArray(2)
    var reticleRadiusPx = 0f
    var lockKind: LockKind? = null

    var aimMarkVisible = false
    val aimMark = FloatArray(2)

    fun reset(width: Float, height: Float) {
        this.width = width
        this.height = height
        lineCount = 0
        dotCount = 0
        polygonCount = 0
        polygonPoints = 0
        labelCount = 0
        reticleStyle = ReticleStyle.HIDDEN
        reticlePointCount = 0
        reticleTickCount = 0
        reticleRadiusPx = 0f
        lockKind = null
        aimMarkVisible = false
    }

    fun addLine(x1: Float, y1: Float, x2: Float, y2: Float, style: LineStyle) {
        if (lineCount >= MAX_LINES) return
        val o = lineCount * 4
        lineXY[o] = x1; lineXY[o + 1] = y1; lineXY[o + 2] = x2; lineXY[o + 3] = y2
        lineStyle[lineCount] = style
        lineCount++
    }

    fun addDot(x: Float, y: Float, radius: Float, style: DotStyle, alpha: Float = 1f) {
        if (dotCount >= MAX_DOTS) return
        dotXY[dotCount * 2] = x
        dotXY[dotCount * 2 + 1] = y
        dotRadius[dotCount] = radius
        dotAlpha[dotCount] = alpha
        dotStyle[dotCount] = style
        dotCount++
    }

    fun beginPolygon(): Boolean {
        if (polygonCount >= MAX_POLYGONS) return false
        polygonStart[polygonCount] = polygonPoints
        polygonSize[polygonCount] = 0
        return true
    }

    fun addPolygonPoint(x: Float, y: Float) {
        if (polygonPoints >= MAX_POLYGON_POINTS) return
        polygonXY[polygonPoints * 2] = x
        polygonXY[polygonPoints * 2 + 1] = y
        polygonSize[polygonCount]++
        polygonPoints++
    }

    /** Keeps the polygon when [keep] and it has at least 3 points; otherwise discards it. */
    fun endPolygon(keep: Boolean = true) {
        if (keep && polygonSize[polygonCount] >= 3) polygonCount++ else polygonPoints -= polygonSize[polygonCount]
    }

    fun addLabel(value: String, unit: String, x: Float, y: Float, style: LabelStyle) {
        if (labelCount >= MAX_LABELS) return
        labelValue[labelCount] = value
        labelUnit[labelCount] = unit
        labelXY[labelCount * 2] = x
        labelXY[labelCount * 2 + 1] = y
        labelStyle[labelCount] = style
        labelCount++
    }

    fun countLines(style: LineStyle): Int = (0 until lineCount).count { lineStyle[it] == style }
    fun countDots(style: DotStyle): Int = (0 until dotCount).count { dotStyle[it] == style }
    fun countLabels(style: LabelStyle): Int = (0 until labelCount).count { labelStyle[it] == style }

    companion object {
        const val MAX_LINES = 1024
        const val MAX_DOTS = 512
        const val MAX_POLYGONS = 32
        const val MAX_POLYGON_POINTS = 512
        const val MAX_LABELS = 128
        const val RETICLE_SEGMENTS = 32
    }
}

/** Double buffer: the builder fills [back], then [swap]s; the canvas draws [front]. */
class OverlayFrames {
    var front = OverlayFrame()
        private set
    var back = OverlayFrame()
        private set

    fun swap() {
        val t = front
        front = back
        back = t
    }
}
```

`app/src/main/java/com/example/measureapp/engine/overlay/LabelLayout.kt`
```kotlin
package com.example.measureapp.engine.overlay

import kotlin.math.abs

/**
 * Greedy de-overlap for value labels: each label keeps its anchor unless it collides with an
 * earlier one, then tries alternating vertical offsets. Sizes are estimates in dp — the
 * renderer measures exact text, this only has to keep pills apart.
 */
class LabelLayout(capacity: Int = OverlayFrame.MAX_LABELS) {
    private val rects = FloatArray(capacity * 4)

    fun resolve(frame: OverlayFrame, density: Float) {
        var placed = 0
        for (i in 0 until frame.labelCount) {
            if (frame.labelStyle[i] == LabelStyle.TICK_NUMBER) continue
            val chars = frame.labelValue[i]!!.length + frame.labelUnit[i]!!.length
            val w = (chars * 8.5f + 26f) * density
            val h = 28f * density
            val x = frame.labelXY[i * 2]
            val anchorY = frame.labelXY[i * 2 + 1]
            var y = anchorY
            var attempt = 0
            while (attempt < 6 && overlaps(x, y, w, h, placed)) {
                attempt++
                val step = (attempt + 1) / 2
                y = anchorY + h * 1.1f * (if (attempt % 2 == 1) step else -step)
            }
            if (overlaps(x, y, w, h, placed)) y = anchorY
            frame.labelXY[i * 2 + 1] = y
            val o = placed * 4
            rects[o] = x; rects[o + 1] = y; rects[o + 2] = w; rects[o + 3] = h
            placed++
        }
    }

    private fun overlaps(x: Float, y: Float, w: Float, h: Float, placed: Int): Boolean {
        for (j in 0 until placed) {
            val o = j * 4
            if (abs(x - rects[o]) < (w + rects[o + 2]) / 2f && abs(y - rects[o + 1]) < (h + rects[o + 3]) / 2f) return true
        }
        return false
    }
}
```

`app/src/main/java/com/example/measureapp/engine/overlay/OverlayBuilder.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.math.Geometry
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.HeightMeasurement
import com.example.measureapp.engine.session.LineMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.Measurement
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.LockKind
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-frame inputs that are not session state. Mutated in place by the frame controller. */
class OverlayInput {
    var units = Units.METRIC
    var density = 1f
    var reticle = ReticleStyle.HIDDEN
    var aim: Vec3? = null
    var aimNormal: Vec3? = null
    var lock: Lock? = null
    var cameraPosition: Vec3 = Vec3.ZERO
    var latticeCenter: Vec3? = null
    var latticeNormal: Vec3? = null
    var latticeAlpha = 0f
}

/** Turns session state into one [OverlayFrame] of screen-space primitives (spec §4). */
class OverlayBuilder(private val session: MeasurementSession, private val projector: ScreenProjector) {
    private val seg = FloatArray(4)
    private val pt = FloatArray(2)
    private val pt2 = FloatArray(2)
    private val labels = LabelCache()
    private val layout = LabelLayout()

    fun build(out: OverlayFrame, input: OverlayInput) {
        out.reset(projector.width, projector.height)
        if (!projector.isReady) return
        for (m in session.measurements) drawMeasurement(out, m, input)
        drawDraft(out, input)
        drawLattice(out, input)
        drawReticle(out, input)
        layout.resolve(out, input.density)
    }

    // ---- finished measurements ----

    private fun drawMeasurement(out: OverlayFrame, m: Measurement, input: OverlayInput) {
        when (m) {
            is LineMeasurement -> drawSegment(out, pos(m.start), pos(m.end), normalOf(m.start, m.end), input,
                LineStyle.MEASURED, LabelStyle.VALUE, labels.distance(m.id shl 8, session.valueOf(m), input.units))
            is HeightMeasurement -> drawSegment(out, pos(m.base), pos(m.top), null, input,
                LineStyle.MEASURED, LabelStyle.VALUE, labels.distance(m.id shl 8, session.valueOf(m), input.units))
            is AreaMeasurement -> drawArea(out, m, input)
        }
    }

    private fun drawSegment(
        out: OverlayFrame, a: Vec3, b: Vec3, normal: Vec3?, input: OverlayInput,
        lineStyle: LineStyle, labelStyle: LabelStyle, label: FormattedValue?,
    ) {
        if (projector.projectSegment(a, b, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], lineStyle)
        appendTicks(out, a, b, normal, input)
        endpoint(out, a, input)
        endpoint(out, b, input)
        if (label != null && projector.project((a.x + b.x) / 2f, (a.y + b.y) / 2f, (a.z + b.z) / 2f, pt)) {
            out.addLabel(label.value, label.unit, pt[0], pt[1], labelStyle)
        }
    }

    private fun drawArea(out: OverlayFrame, m: AreaMeasurement, input: OverlayInput) {
        val corners = m.corners
        fillPolygon(out, corners, null)
        val n = corners.size
        for (i in 0 until n) {
            val a = pos(corners[i])
            val b = pos(corners[(i + 1) % n])
            if (projector.projectSegment(a, b, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.MEASURED)
            sideLabel(out, (m.id shl 8) + 1 + i, a, b, input)
        }
        for (id in corners) endpoint(out, pos(id), input)
        val c = Geometry.centroid(corners.map(::pos))
        if (projector.project(c, pt)) {
            val f = labels.area(m.id shl 8, session.valueOf(m), input.units)
            out.addLabel(f.value, f.unit, pt[0], pt[1], LabelStyle.AREA_BADGE)
        }
    }

    // ---- the measurement being drawn ----

    private fun drawDraft(out: OverlayFrame, input: OverlayInput) {
        val draft = session.draft
        if (draft.isEmpty()) return
        val live = session.liveEnd
        val preview = session.livePreview()
        when (session.mode) {
            MeasureMode.LINE -> {
                val a = pos(draft[0])
                if (live != null) {
                    drawSegment(out, a, live, session.point(draft[0])?.normal, input, LineStyle.LIVE, LabelStyle.LIVE_VALUE,
                        preview?.let { labels.distance(LIVE_KEY, it.value, input.units) })
                } else {
                    endpoint(out, a, input)
                }
            }
            MeasureMode.HEIGHT -> {
                val base = pos(draft[0])
                if (live != null) {
                    drawSegment(out, base, live, null, input, LineStyle.LIVE, LabelStyle.LIVE_VALUE,
                        preview?.let { labels.distance(LIVE_KEY, it.value, input.units) })
                    drawHeightMarkers(out, base, live, input)
                } else {
                    endpoint(out, base, input)
                }
            }
            MeasureMode.AREA -> {
                for (i in 0 until draft.size - 1) {
                    val a = pos(draft[i])
                    val b = pos(draft[i + 1])
                    if (projector.projectSegment(a, b, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.MEASURED)
                    sideLabel(out, DRAFT_SIDE_KEY + i, a, b, input)
                }
                if (live != null) {
                    val last = pos(draft.last())
                    if (projector.projectSegment(last, live, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.LIVE)
                    if (draft.size >= 2) {
                        if (projector.projectSegment(live, pos(draft[0]), seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.CLOSING)
                        fillPolygon(out, draft, live)
                    }
                }
                for (id in draft) endpoint(out, pos(id), input)
            }
        }
    }

    private fun drawHeightMarkers(out: OverlayFrame, base: Vec3, top: Vec3, input: OverlayInput) {
        // Level bar across the live top, perpendicular to the view direction.
        val toCam = input.cameraPosition - top
        val side = (toCam cross Vec3.UP).normalized()
        val bar = side * 0.02f
        if (projector.projectSegment(top - bar, top + bar, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.LEVEL_BAR)
        val plumbLength = max(0.03f, kotlin.math.abs(top.y - base.y) * 0.4f)
        val dir = if (top.y >= base.y) 1f else -1f
        if (projector.projectSegment(top, Vec3(top.x, top.y + plumbLength * dir, top.z), seg)) {
            out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.PLUMB)
        }
    }

    // ---- shared pieces ----

    private fun endpoint(out: OverlayFrame, p: Vec3, input: OverlayInput) {
        if (projector.project(p, pt)) out.addDot(pt[0], pt[1], ENDPOINT_RADIUS_DP * input.density, DotStyle.ENDPOINT)
    }

    private fun sideLabel(out: OverlayFrame, key: Long, a: Vec3, b: Vec3, input: OverlayInput) {
        if (!projector.project((a.x + b.x) / 2f, (a.y + b.y) / 2f, (a.z + b.z) / 2f, pt)) return
        val f = labels.distance(key, a.distanceTo(b), input.units)
        out.addLabel(f.value, f.unit, pt[0], pt[1], LabelStyle.SIDE_VALUE)
    }

    /** Fills the polygon through [ids] (+ [extra]); skipped when any corner is behind the camera. */
    private fun fillPolygon(out: OverlayFrame, ids: List<PointId>, extra: Vec3?) {
        if (!out.beginPolygon()) return
        var ok = true
        for (id in ids) {
            if (projector.project(pos(id), pt)) out.addPolygonPoint(pt[0], pt[1]) else ok = false
        }
        if (extra != null) {
            if (projector.project(extra, pt)) out.addPolygonPoint(pt[0], pt[1]) else ok = false
        }
        out.endPolygon(keep = ok)
    }

    private fun appendTicks(out: OverlayFrame, a: Vec3, b: Vec3, normal: Vec3?, input: OverlayInput) {
        val metric = input.units == Units.METRIC
        val step = if (metric) 0.01f else 0.0254f
        val majorEvery = if (metric) 5 else 6
        val length = a.distanceTo(b)
        if (length < step * 2f) return
        val dx = (b.x - a.x) / length
        val dy = (b.y - a.y) / length
        val dz = (b.z - a.z) / length
        val mx = (a.x + b.x) / 2f
        val my = (a.y + b.y) / 2f
        val mz = (a.z + b.z) / 2f
        if (!projector.project(mx, my, mz, pt) || !projector.project(mx + dx * step, my + dy * step, mz + dz * step, pt2)) return
        val spacing = hypot(pt2[0] - pt[0], pt2[1] - pt[1])
        if (spacing < MIN_TICK_SPACING_DP * input.density) return

        // Ticks lie in the measured surface, perpendicular to the line; fall back to facing the camera.
        var nx: Float; var ny: Float; var nz: Float
        if (normal != null) {
            nx = normal.x; ny = normal.y; nz = normal.z
        } else {
            nx = input.cameraPosition.x - mx; ny = input.cameraPosition.y - my; nz = input.cameraPosition.z - mz
        }
        var sx = dy * nz - dz * ny
        var sy = dz * nx - dx * nz
        var sz = dx * ny - dy * nx
        var sl = sqrt(sx * sx + sy * sy + sz * sz)
        if (sl < 1e-3f) {
            nx = input.cameraPosition.x - mx; ny = input.cameraPosition.y - my; nz = input.cameraPosition.z - mz
            sx = dy * nz - dz * ny; sy = dz * nx - dx * nz; sz = dx * ny - dy * nx
            sl = sqrt(sx * sx + sy * sy + sz * sz)
            if (sl < 1e-6f) return
        }
        sx /= sl; sy /= sl; sz /= sl
        if (projector.project(mx + sx * 0.01f, my + sy * 0.01f, mz + sz * 0.01f, pt2) && pt2[1] > pt[1]) {
            sx = -sx; sy = -sy; sz = -sz
        }

        val showNumbers = spacing * majorEvery >= MIN_NUMBER_SPACING_DP * input.density
        val count = min((length / step).toInt(), MAX_TICKS)
        for (i in 1..count) {
            val along = i * step
            if (along >= length - step * 0.25f) break
            val major = i % majorEvery == 0
            val tickLength = if (major) 0.0125f else 0.006f
            val bx = a.x + dx * along
            val by = a.y + dy * along
            val bz = a.z + dz * along
            if (projector.projectSegment(
                    bx + sx * TICK_GAP, by + sy * TICK_GAP, bz + sz * TICK_GAP,
                    bx + sx * (TICK_GAP + tickLength), by + sy * (TICK_GAP + tickLength), bz + sz * (TICK_GAP + tickLength), seg,
                )
            ) {
                out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.TICK)
            }
            if (major && showNumbers) {
                val off = TICK_GAP + tickLength + 0.008f
                if (projector.project(bx + sx * off, by + sy * off, bz + sz * off, pt)) {
                    out.addLabel(tickNumber(i), "", pt[0], pt[1], LabelStyle.TICK_NUMBER)
                }
            }
        }
    }

    private fun drawLattice(out: OverlayFrame, input: OverlayInput) {
        val alpha = input.latticeAlpha
        if (alpha <= 0.01f) return
        val c = input.latticeCenter ?: return
        val n = (input.latticeNormal ?: Vec3.UP).normalized()
        val u = Geometry.anyPerpendicular(n)
        val v = n cross u
        for (i in -LATTICE_STEPS..LATTICE_STEPS) {
            for (j in -LATTICE_STEPS..LATTICE_STEPS) {
                val a = i * LATTICE_PITCH
                val b = j * LATTICE_PITCH
                val d = sqrt(a * a + b * b)
                if (d > LATTICE_RADIUS) continue
                val x = c.x + u.x * a + v.x * b
                val y = c.y + u.y * a + v.y * b
                val z = c.z + u.z * a + v.z * b
                if (!projector.project(x, y, z, pt)) continue
                val ppm = projector.pixelsPerMeter(projector.depthOf(x, y, z))
                val radius = max(1.2f * input.density, 0.0019f * ppm)
                out.addDot(pt[0], pt[1], radius, DotStyle.LATTICE, alpha * (1f - d / LATTICE_RADIUS) * 0.85f)
            }
        }
    }

    private fun drawReticle(out: OverlayFrame, input: OverlayInput) {
        when (input.reticle) {
            ReticleStyle.HIDDEN -> return
            ReticleStyle.SEARCHING -> {
                out.reticleStyle = ReticleStyle.SEARCHING
                out.reticleCenter[0] = projector.width / 2f
                out.reticleCenter[1] = projector.height / 2f
                out.reticleRadiusPx = SEARCHING_RADIUS_DP * input.density
                return
            }
            ReticleStyle.SURFACE, ReticleStyle.LOCKED -> Unit
        }
        val aim = input.aim ?: return
        if (!projector.project(aim, out.reticleCenter)) return
        val ppm = projector.pixelsPerMeter(projector.depthOf(aim))
        if (ppm <= 0f) return
        val locked = input.reticle == ReticleStyle.LOCKED
        val baseRadius = RETICLE_RADIUS_DP * input.density / ppm
        val r = if (locked) baseRadius * LOCKED_SCALE else baseRadius
        val n = (input.aimNormal ?: (input.cameraPosition - aim)).normalized()
        val u = Geometry.anyPerpendicular(n)
        val v = n cross u
        var count = 0
        for (k in 0 until OverlayFrame.RETICLE_SEGMENTS) {
            val theta = (2.0 * Math.PI * k / OverlayFrame.RETICLE_SEGMENTS).toFloat()
            val cu = cos(theta) * r
            val sv = sin(theta) * r
            if (projector.project(aim.x + u.x * cu + v.x * sv, aim.y + u.y * cu + v.y * sv, aim.z + u.z * cu + v.z * sv, out.reticleXY, count * 2)) count++
        }
        out.reticlePointCount = count
        out.reticleRadiusPx = RETICLE_RADIUS_DP * input.density * (if (locked) LOCKED_SCALE else 1f)
        out.reticleStyle = input.reticle
        out.lockKind = input.lock?.kind
        if (!locked) {
            var t = 0
            for (q in 0 until 4) {
                val du = when (q) { 0 -> 1f; 2 -> -1f; else -> 0f }
                val dv = when (q) { 1 -> 1f; 3 -> -1f; else -> 0f }
                val ix = aim.x + (u.x * du + v.x * dv) * r * 1.22f
                val iy = aim.y + (u.y * du + v.y * dv) * r * 1.22f
                val iz = aim.z + (u.z * du + v.z * dv) * r * 1.22f
                val ox = aim.x + (u.x * du + v.x * dv) * r * 1.55f
                val oy = aim.y + (u.y * du + v.y * dv) * r * 1.55f
                val oz = aim.z + (u.z * du + v.z * dv) * r * 1.55f
                if (projector.projectSegment(ix, iy, iz, ox, oy, oz, seg)) {
                    seg.copyInto(out.reticleTicks, t * 4)
                    t++
                }
            }
            out.reticleTickCount = t
        }
        val lock = input.lock ?: return
        val cx = projector.width / 2f
        val cy = projector.height / 2f
        if (hypot(out.reticleCenter[0] - cx, out.reticleCenter[1] - cy) > AIM_MARK_MIN_DP * input.density) {
            out.aimMarkVisible = true
            out.aimMark[0] = cx
            out.aimMark[1] = cy
        }
        val gs = lock.guideStart
        val ge = lock.guideEnd
        if (lock.kind == LockKind.EDGE && gs != null && ge != null) {
            val dir = (ge - gs).normalized() * GUIDE_EXTENSION
            if (projector.projectSegment(gs - dir, ge + dir, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.GUIDE)
        }
    }

    private fun normalOf(a: PointId, b: PointId): Vec3? {
        val na = session.point(a)?.normal ?: return null
        val nb = session.point(b)?.normal ?: return na
        val sum = na + nb
        return if (sum.length() < 1e-3f) na else sum.normalized()
    }

    private fun pos(id: PointId): Vec3 = session.position(id)!!

    private fun hypot(x: Float, y: Float) = sqrt(x * x + y * y)

    private fun tickNumber(i: Int): String = if (i < TICK_NUMBERS.size) TICK_NUMBERS[i] else i.toString()

    private companion object {
        const val LIVE_KEY = -1L
        const val DRAFT_SIDE_KEY = -1000L
        const val ENDPOINT_RADIUS_DP = 4.5f
        const val RETICLE_RADIUS_DP = 13f
        const val SEARCHING_RADIUS_DP = 23f
        const val LOCKED_SCALE = 0.45f
        const val AIM_MARK_MIN_DP = 4f
        const val GUIDE_EXTENSION = 0.03f
        const val MIN_TICK_SPACING_DP = 6f
        const val MIN_NUMBER_SPACING_DP = 22f
        const val TICK_GAP = 0.0025f
        const val MAX_TICKS = 300
        const val LATTICE_PITCH = 0.04f
        const val LATTICE_RADIUS = 0.32f
        const val LATTICE_STEPS = 8
        val TICK_NUMBERS = Array(401) { it.toString() }
    }
}

/** Formatted label cache keyed by a Long, re-formatting only when the value visibly changes. */
private class LabelCache(private val capacity: Int = 1024) {
    private val keys = LongArray(capacity)
    private val values = FloatArray(capacity)
    private val units = arrayOfNulls<Units>(capacity)
    private val area = BooleanArray(capacity)
    private val formatted = arrayOfNulls<FormattedValue>(capacity)
    private val used = BooleanArray(capacity)

    fun distance(key: Long, meters: Float, u: Units): FormattedValue = get(key, meters, u, false)
    fun area(key: Long, squareMeters: Float, u: Units): FormattedValue = get(key, squareMeters, u, true)

    private fun get(key: Long, value: Float, u: Units, isArea: Boolean): FormattedValue {
        var slot = ((key xor (key ushr 32)).toInt() and Int.MAX_VALUE) % capacity
        repeat(capacity) {
            if (!used[slot] || keys[slot] == key) {
                val current = formatted[slot]
                if (used[slot] && current != null && units[slot] == u && area[slot] == isArea &&
                    kotlin.math.abs(values[slot] - value) < 5e-5f
                ) return current
                val f = if (isArea) MeasureFormatter.area(value, u) else MeasureFormatter.distance(value, u)
                used[slot] = true; keys[slot] = key; values[slot] = value; units[slot] = u; area[slot] = isArea; formatted[slot] = f
                return f
            }
            slot = (slot + 1) % capacity
        }
        return if (isArea) MeasureFormatter.area(value, u) else MeasureFormatter.distance(value, u)
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.*"`
Expected: PASS (17 tests: 7 projector + 10 builder).

- [ ] **Step 5: Run the whole engine suite and commit**

Run: `./gradlew :app:testDebugUnitTest`
Expected: PASS (all engine tests; the template `ExampleUnitTest` too).

```bash
git add app/src/main/java/com/example/measureapp/engine/overlay app/src/test/java/com/example/measureapp/engine/overlay
git commit -m "Add overlay frame, label layout and overlay builder (reticle, ticks, lattice)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 9: Theme, fonts, chrome components and status copy

**Files:**
- Create: `app/src/main/res/font/geist.ttf`, `app/src/main/res/font/geist_mono.ttf`, `app/src/main/assets/licenses/OFL-Geist.txt` (downloaded)
- Modify: `gradle/libs.versions.toml` (add `androidx-lifecycle-runtime-compose`), `app/build.gradle.kts` (add it)
- Create: `app/src/main/java/com/example/measureapp/ui/theme/Color.kt`, `ui/theme/Type.kt`
- Replace: `app/src/main/java/com/example/measureapp/ui/theme/Theme.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/TrackingStatus.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/measure/MeasureUiState.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/measure/StatusCopy.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/components/Chrome.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/UnitsMapping.kt`
- Test: `app/src/test/java/com/example/measureapp/ui/measure/StatusCopyTest.kt`

**Interfaces:**
- Consumes: `MeasureMode` (Task 5), `LockKind` (Task 7), `Units` (Task 2).
- Produces:
  - `object MeasureColors` (tokens), `val Geist`, `val GeistMono`, `object MeasureType` (text styles), `@Composable fun MeasureTheme(content)`; `MeasureAppTheme` kept as a thin alias until Task 15 deletes its last caller.
  - `enum class TrackingPhase { STARTING, LIMITED, SEARCHING, READY }`, `enum class LimitReason { MOTION, LIGHT, FEATURES, OTHER }` (in `com.example.measureapp.ar`).
  - `enum class ToolMode { LINE, HEIGHT, AREA, LEVEL }`, `enum class Overlay { NONE, HISTORY, SETTINGS, LEVEL }`, `data class Readout(value, unit)`, `data class ToastMessage(id, title, subtitle)`, `data class MeasureUiState(...)` with `toolMode`, `showCoach`; `fun ToolMode.toMeasureMode(): MeasureMode?`.
  - `data class StatusCopy(title, caption, readoutValue, readoutUnit)` + `object StatusCopyBuilder { fun build(state: MeasureUiState): StatusCopy }`.
  - Composables: `Modifier.glass(shape, strong)`, `GlassIconButton`, `GlassTextButton`, `StatusCapsule`, `ModeSwitcher`, `Shutter`, `LaserCircleButton`, `ToastPill`, `CoachCard`, `SolidIconButton`.
  - `fun UnitType.toEngineUnits(): Units`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/ui/measure/StatusCopyTest.kt`
```kotlin
package com.example.measureapp.ui.measure

import com.example.measureapp.ar.LimitReason
import com.example.measureapp.ar.TrackingPhase
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.snap.LockKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusCopyTest {

    private fun copy(state: MeasureUiState) = StatusCopyBuilder.build(state)

    @Test fun startingAndLimited() {
        assertEquals("Finding surfaces", copy(MeasureUiState()).title)
        assertEquals("Move more slowly", copy(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.MOTION)).title)
        assertEquals("More light needed", copy(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.LIGHT)).title)
        assertEquals("Point at something with more detail", copy(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.FEATURES)).title)
    }

    @Test fun searching() {
        assertEquals("Aim at a surface", copy(MeasureUiState(phase = TrackingPhase.SEARCHING)).title)
    }

    @Test fun readyWithoutDraftDependsOnModeAndLock() {
        val ready = MeasureUiState(phase = TrackingPhase.READY)
        assertEquals(StatusCopy("Aim at a starting point", "Tap + to place", null, null), copy(ready))
        assertEquals("Aim at the base", copy(ready.copy(mode = MeasureMode.HEIGHT)).title)
        assertEquals("Aim at the first corner", copy(ready.copy(mode = MeasureMode.AREA)).title)
        assertEquals(StatusCopy("Edge locked", "Tap + to place on the edge", null, null), copy(ready.copy(lock = LockKind.EDGE)))
        assertEquals("Corner locked", copy(ready.copy(lock = LockKind.CORNER)).title)
        assertEquals("Point locked", copy(ready.copy(lock = LockKind.POINT)).title)
    }

    @Test fun readoutWhileDrawing() {
        val drawing = MeasureUiState(phase = TrackingPhase.READY, draftSize = 1, readout = Readout("14.8", "cm"))
        val c = copy(drawing.copy(lock = LockKind.CORNER))
        assertEquals("14.8", c.readoutValue)
        assertEquals("cm", c.readoutUnit)
        assertEquals("Corner locked · tap + to finish", c.caption)
        assertEquals("Tap + to finish", copy(drawing).caption)
        assertEquals("Height above the base · tap + to finish", copy(drawing.copy(mode = MeasureMode.HEIGHT)).caption)
    }

    @Test fun areaReadout() {
        val area = MeasureUiState(mode = MeasureMode.AREA, phase = TrackingPhase.READY, draftSize = 3, readout = Readout("311", "cm²"), perimeter = "71.6 cm")
        assertEquals("Perimeter 71.6 cm · add corners", copy(area).caption)
        assertEquals("Perimeter 71.6 cm · tap + to close", copy(area.copy(lock = LockKind.CLOSE)).caption)
    }

    @Test fun drawingWithoutSurfaceStillShowsLastReadoutHint() {
        val c = copy(MeasureUiState(phase = TrackingPhase.SEARCHING, draftSize = 1))
        assertEquals("Aim at a surface", c.title)
        assertNull(c.readoutValue)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.measure.StatusCopyTest"`
Expected: FAIL — `Unresolved reference: MeasureUiState`.

- [ ] **Step 3: Fonts and dependency**

Run:
```bash
mkdir -p app/src/main/res/font app/src/main/assets/licenses
curl -fsSL -o app/src/main/res/font/geist.ttf "https://github.com/google/fonts/raw/main/ofl/geist/Geist%5Bwght%5D.ttf"
curl -fsSL -o app/src/main/res/font/geist_mono.ttf "https://github.com/google/fonts/raw/main/ofl/geistmono/GeistMono%5Bwght%5D.ttf"
curl -fsSL -o app/src/main/assets/licenses/OFL-Geist.txt "https://github.com/google/fonts/raw/main/ofl/geist/OFL.txt"
```
Expected: three files, the TTFs ~170 KB each.

In `gradle/libs.versions.toml` under `[libraries]`, after `androidx-lifecycle-viewmodel-compose`, add:
```toml
androidx-lifecycle-runtime-compose = { group = "androidx.lifecycle", name = "lifecycle-runtime-compose", version.ref = "lifecycle" }
```
In `app/build.gradle.kts`, after `implementation(libs.androidx.lifecycle.viewmodel.compose)`, add:
```kotlin
    implementation(libs.androidx.lifecycle.runtime.compose)
```

- [ ] **Step 4: Write the implementation**

`app/src/main/java/com/example/measureapp/ui/theme/Color.kt`
```kotlin
package com.example.measureapp.ui.theme

import androidx.compose.ui.graphics.Color

/** Design tokens from the approved canvas (spec §4). */
object MeasureColors {
    val Ink950 = Color(0xFF0B0C0E)
    val Ink900 = Color(0xFF141518)
    val Ink800 = Color(0xFF1C1D21)
    val Hairline = Color(0xFF26282D)
    val Line = Color(0xFF2E3036)
    val Paper = Color(0xFFF3F3EF)
    val Mist = Color(0xFFA6A8AE)
    val Laser = Color(0xFF3EF0C1)
    val LaserInk = Color(0xFF03241B)
    val LaserSoft = Color(0xFF9CF7DD)
    val Coral = Color(0xFFFF7A6B)
    val Glass = Color(0x940E0F12)
    val GlassStrong = Color(0xB80E0F12)
    val GlassBorder = Color(0x1FFFFFFF)
    val LabelGlass = Color(0xCC0C0D10)
    val LaserGlass = Color(0xD103241B)
    val Shadow = Color(0x61000000)
}
```

`app/src/main/java/com/example/measureapp/ui/theme/Type.kt`
```kotlin
package com.example.measureapp.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.measureapp.R

/** Geist variable fonts: Compose sets the `wght` axis from each Font's weight. */
val Geist = FontFamily(
    Font(R.font.geist, FontWeight.Normal),
    Font(R.font.geist, FontWeight.Medium),
    Font(R.font.geist, FontWeight.SemiBold),
    Font(R.font.geist, FontWeight.Bold),
)

val GeistMono = FontFamily(
    Font(R.font.geist_mono, FontWeight.Medium),
    Font(R.font.geist_mono, FontWeight.SemiBold),
)

object MeasureType {
    val LargeTitle = TextStyle(fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.64).sp)
    val Readout = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.68).sp, fontFeatureSettings = "tnum")
    val ReadoutUnit = TextStyle(fontFamily = Geist, fontWeight = FontWeight.Medium, fontSize = 17.sp, fontFeatureSettings = "tnum")
    val Headline = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp)
    val Title = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
    val Body = TextStyle(fontFamily = Geist, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp)
    val Callout = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp)
    val Caption = TextStyle(fontFamily = Geist, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp)
    val Tag = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 1.2.sp)
    val Mono = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight.Medium, fontSize = 13.sp)
    val LabelValue = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, fontFeatureSettings = "tnum")
    val LabelUnit = TextStyle(fontFamily = Geist, fontWeight = FontWeight.Medium, fontSize = 12.sp)
}
```

`app/src/main/java/com/example/measureapp/ui/theme/Theme.kt`
```kotlin
package com.example.measureapp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ColorScheme = darkColorScheme(
    primary = MeasureColors.Laser,
    onPrimary = MeasureColors.LaserInk,
    secondary = MeasureColors.Paper,
    onSecondary = MeasureColors.Ink950,
    background = MeasureColors.Ink950,
    onBackground = MeasureColors.Paper,
    surface = MeasureColors.Ink900,
    onSurface = MeasureColors.Paper,
    surfaceVariant = MeasureColors.Ink800,
    onSurfaceVariant = MeasureColors.Mist,
    surfaceContainer = MeasureColors.Ink900,
    surfaceContainerHigh = MeasureColors.Ink800,
    outline = MeasureColors.Line,
    outlineVariant = MeasureColors.Hairline,
    error = MeasureColors.Coral,
)

private val AppTypography = Typography(
    headlineMedium = MeasureType.LargeTitle,
    titleLarge = MeasureType.Headline,
    titleMedium = MeasureType.Title,
    bodyLarge = MeasureType.Body,
    bodyMedium = MeasureType.Body,
    labelLarge = MeasureType.Callout,
    labelMedium = MeasureType.Caption,
)

/** Dark-first: the app always uses the graphite palette. */
@Composable
fun MeasureTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ColorScheme, typography = AppTypography, content = content)
}

@Deprecated("Use MeasureTheme", ReplaceWith("MeasureTheme(content)"))
@Composable
fun MeasureAppTheme(content: @Composable () -> Unit) = MeasureTheme(content)
```

`app/src/main/java/com/example/measureapp/ar/TrackingStatus.kt`
```kotlin
package com.example.measureapp.ar

/** Where ARCore tracking stands this frame, from the measuring point of view. */
enum class TrackingPhase { STARTING, LIMITED, SEARCHING, READY }

enum class LimitReason { MOTION, LIGHT, FEATURES, OTHER }
```

`app/src/main/java/com/example/measureapp/ui/measure/MeasureUiState.kt`
```kotlin
package com.example.measureapp.ui.measure

import com.example.measureapp.ar.LimitReason
import com.example.measureapp.ar.TrackingPhase
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.snap.LockKind

enum class ToolMode { LINE, HEIGHT, AREA, LEVEL }

enum class Overlay { NONE, HISTORY, SETTINGS, LEVEL }

data class Readout(val value: String, val unit: String)

data class ToastMessage(val id: Long, val title: String, val subtitle: String?)

data class MeasureUiState(
    val mode: MeasureMode = MeasureMode.LINE,
    val overlay: Overlay = Overlay.NONE,
    val phase: TrackingPhase = TrackingPhase.STARTING,
    val limitReason: LimitReason? = null,
    val lock: LockKind? = null,
    val draftSize: Int = 0,
    val readout: Readout? = null,
    val perimeter: String? = null,
    val hasContent: Boolean = false,
    val shutterEnabled: Boolean = false,
    val shutterLocked: Boolean = false,
    val showDone: Boolean = false,
    val toast: ToastMessage? = null,
) {
    val toolMode: ToolMode
        get() = if (overlay == Overlay.LEVEL) ToolMode.LEVEL else when (mode) {
            MeasureMode.LINE -> ToolMode.LINE
            MeasureMode.HEIGHT -> ToolMode.HEIGHT
            MeasureMode.AREA -> ToolMode.AREA
        }

    val showCoach: Boolean get() = phase == TrackingPhase.STARTING
}

fun ToolMode.toMeasureMode(): MeasureMode? = when (this) {
    ToolMode.LINE -> MeasureMode.LINE
    ToolMode.HEIGHT -> MeasureMode.HEIGHT
    ToolMode.AREA -> MeasureMode.AREA
    ToolMode.LEVEL -> null
}
```

`app/src/main/java/com/example/measureapp/ui/measure/StatusCopy.kt`
```kotlin
package com.example.measureapp.ui.measure

import com.example.measureapp.ar.LimitReason
import com.example.measureapp.ar.TrackingPhase
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.snap.LockKind

/** What the status capsule says: an instruction (title + caption) or a live readout. */
data class StatusCopy(
    val title: String,
    val caption: String?,
    val readoutValue: String?,
    val readoutUnit: String?,
) {
    val isReadout: Boolean get() = readoutValue != null
}

/** Copy rules for the status capsule (spec §4, §10). Pure, so it is unit-tested. */
object StatusCopyBuilder {
    fun build(state: MeasureUiState): StatusCopy = when (state.phase) {
        TrackingPhase.STARTING -> StatusCopy("Finding surfaces", "Point at a table or the floor", null, null)
        TrackingPhase.LIMITED -> when (state.limitReason) {
            LimitReason.MOTION -> StatusCopy("Move more slowly", "Tracking catches up in a moment", null, null)
            LimitReason.LIGHT -> StatusCopy("More light needed", "Turn on a light or move somewhere brighter", null, null)
            LimitReason.FEATURES -> StatusCopy("Point at something with more detail", "Plain walls and glossy surfaces are hard to track", null, null)
            LimitReason.OTHER, null -> StatusCopy("Tracking limited", "Hold steady for a moment", null, null)
        }
        TrackingPhase.SEARCHING -> StatusCopy("Aim at a surface", "Move closer or sweep slowly", null, null)
        TrackingPhase.READY -> ready(state)
    }

    private fun ready(state: MeasureUiState): StatusCopy {
        val readout = state.readout
        if (state.draftSize > 0 && readout != null) {
            return StatusCopy(readout.value + " " + readout.unit, drawingCaption(state), readout.value, readout.unit)
        }
        return when (state.lock) {
            LockKind.CORNER -> StatusCopy("Corner locked", "Tap + to place", null, null)
            LockKind.EDGE -> StatusCopy("Edge locked", "Tap + to place on the edge", null, null)
            LockKind.POINT -> StatusCopy("Point locked", "Tap + to start from here", null, null)
            LockKind.CLOSE, null -> when (state.mode) {
                MeasureMode.LINE -> StatusCopy("Aim at a starting point", "Tap + to place", null, null)
                MeasureMode.HEIGHT -> StatusCopy("Aim at the base", "Tap + where it meets the floor or table", null, null)
                MeasureMode.AREA -> StatusCopy("Aim at the first corner", "Tap + on each corner", null, null)
            }
        }
    }

    private fun drawingCaption(state: MeasureUiState): String = when (state.mode) {
        MeasureMode.LINE -> when (state.lock) {
            LockKind.CORNER -> "Corner locked · tap + to finish"
            LockKind.EDGE -> "Edge locked · tap + to finish"
            LockKind.POINT -> "Point locked · tap + to finish"
            else -> "Tap + to finish"
        }
        MeasureMode.HEIGHT -> "Height above the base · tap + to finish"
        MeasureMode.AREA -> {
            val perimeter = state.perimeter?.let { "Perimeter $it" } ?: "Add corners"
            if (state.lock == LockKind.CLOSE) "$perimeter · tap + to close" else if (state.perimeter != null) "$perimeter · add corners" else perimeter
        }
    }
}
```

`app/src/main/java/com/example/measureapp/ui/UnitsMapping.kt`
```kotlin
package com.example.measureapp.ui

import com.example.measureapp.data.models.UnitType
import com.example.measureapp.engine.format.Units

fun UnitType.toEngineUnits(): Units = if (this == UnitType.IMPERIAL) Units.IMPERIAL else Units.METRIC

fun Units.toUnitType(): UnitType = if (this == Units.IMPERIAL) UnitType.IMPERIAL else UnitType.METRIC
```

`app/src/main/java/com/example/measureapp/ui/components/Chrome.kt`
```kotlin
package com.example.measureapp.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.measureapp.ui.measure.StatusCopy
import com.example.measureapp.ui.measure.ToolMode
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType

fun Modifier.glass(shape: Shape = CircleShape, strong: Boolean = false): Modifier =
    this.clip(shape)
        .background(if (strong) MeasureColors.GlassStrong else MeasureColors.Glass, shape)
        .border(1.dp, MeasureColors.GlassBorder, shape)

@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    Box(
        modifier
            .size(size)
            .glass()
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(size * 0.46f))
    }
}

/** Opaque round button for full-screen pages (History, Settings, Level). */
@Composable
fun SolidIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MeasureColors.Ink800)
            .border(1.dp, MeasureColors.Line, CircleShape)
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun GlassTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(44.dp)
            .glass(RoundedCornerShape(22.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MeasureType.Title, color = MeasureColors.Paper)
    }
}

@Composable
fun StatusCapsule(copy: StatusCopy, onReadoutClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(24.dp)
    if (copy.isReadout) {
        Column(
            modifier
                .glass(shape)
                .clickable(role = Role.Button, onClickLabel = "Copy measurement", onClick = onReadoutClick)
                .padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(copy.readoutValue.orEmpty(), style = MeasureType.Readout, color = MeasureColors.Paper)
                if (!copy.readoutUnit.isNullOrEmpty()) {
                    Spacer(Modifier.width(5.dp))
                    Text(copy.readoutUnit, style = MeasureType.ReadoutUnit, color = MeasureColors.Paper.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 5.dp))
                }
            }
            copy.caption?.let { Text(it, style = MeasureType.Caption, color = MeasureColors.Mist) }
        }
    } else {
        Column(
            modifier
                .widthIn(max = 300.dp)
                .glass(RoundedCornerShape(22.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(copy.title, style = MeasureType.Title, color = MeasureColors.Paper, textAlign = TextAlign.Center)
            copy.caption?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, style = MeasureType.Caption, color = MeasureColors.Mist, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun ModeSwitcher(selected: ToolMode, onSelect: (ToolMode) -> Unit, modifier: Modifier = Modifier, solid: Boolean = false) {
    val shape = RoundedCornerShape(22.dp)
    val container = if (solid) {
        modifier.clip(shape).background(MeasureColors.Ink900).border(1.dp, MeasureColors.Hairline, shape)
    } else {
        modifier.glass(shape)
    }
    Row(container.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (mode in ToolMode.entries) {
            val isSelected = mode == selected
            Box(
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isSelected) MeasureColors.Paper else MeasureColors.Glass.copy(alpha = 0f))
                    .clickable(role = Role.Tab) { onSelect(mode) }
                    .semantics { this.selected = isSelected }
                    .padding(horizontal = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    mode.label,
                    style = MeasureType.Callout,
                    color = if (isSelected) MeasureColors.Ink950 else MeasureColors.Paper,
                )
            }
        }
    }
}

private val ToolMode.label: String
    get() = when (this) {
        ToolMode.LINE -> "Line"
        ToolMode.HEIGHT -> "Height"
        ToolMode.AREA -> "Area"
        ToolMode.LEVEL -> "Level"
    }

/** 80 dp camera-style shutter; the disc turns Laser when the tap will land on a lock. */
@Composable
fun Shutter(enabled: Boolean, locked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val disc by animateColorAsState(if (locked) MeasureColors.Laser else MeasureColors.Paper, label = "shutterDisc")
    val ink by animateColorAsState(if (locked) MeasureColors.LaserInk else MeasureColors.Ink950, label = "shutterInk")
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, label = "shutterScale")
    Box(
        modifier
            .size(80.dp)
            .scale(scale)
            .clip(CircleShape)
            .border(3.dp, MeasureColors.Paper.copy(alpha = if (enabled) 1f else 0.4f), CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = "Add point", onClick = onClick)
            .semantics { contentDescription = if (enabled) "Add point" else "Add point, unavailable until a surface is found" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(disc.copy(alpha = if (enabled) 1f else 0.4f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = ink, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
fun LaserCircleButton(icon: ImageVector = Icons.Rounded.Check, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(MeasureColors.Laser)
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MeasureColors.LaserInk, modifier = Modifier.size(26.dp))
    }
}

@Composable
fun ToastPill(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Row(
        modifier
            .glass(RoundedCornerShape(20.dp), strong = true)
            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(MeasureColors.Laser), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = MeasureColors.LaserInk, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MeasureType.Callout, color = MeasureColors.Paper)
            subtitle?.let { Text(it, style = MeasureType.Caption, color = MeasureColors.Mist) }
        }
    }
}

@Composable
fun CoachCard(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(
        modifier
            .width(260.dp)
            .glass(RoundedCornerShape(18.dp), strong = true)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MeasureColors.Paper.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MeasureType.Caption.copy(lineHeight = MeasureType.Body.lineHeight), color = MeasureColors.Paper)
    }
}
```

- [ ] **Step 5: Run the test and a compile check**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.measure.StatusCopyTest" :app:compileDebugKotlin`
Expected: PASS (6 tests) and `BUILD SUCCESSFUL` (legacy screens still compile through the `MeasureAppTheme` alias).

- [ ] **Step 6: Commit**

```bash
git add gradle/libs.versions.toml app/build.gradle.kts app/src/main/res/font app/src/main/assets/licenses app/src/main/java/com/example/measureapp/ui app/src/main/java/com/example/measureapp/ar/TrackingStatus.kt app/src/test/java/com/example/measureapp/ui
git commit -m "Add design tokens, Geist fonts, chrome components and status copy

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 10: Data layer updates and `ThumbnailStore`

**Files:**
- Modify: `app/src/main/java/com/example/measureapp/data/models/Measurement.kt` (add `HEIGHT` to `MeasurementType`)
- Modify: `app/src/main/java/com/example/measureapp/data/repository/PreferencesRepository.kt`
- Modify: `app/src/main/java/com/example/measureapp/data/local/dao/MeasurementDaos.kt`
- Modify: `app/src/main/java/com/example/measureapp/data/repository/MeasurementRepository.kt`
- Modify: `app/src/main/java/com/example/measureapp/di/AppModule.kt`, `di/DatabaseModule.kt`
- Create: `app/src/main/java/com/example/measureapp/data/storage/ThumbnailStore.kt`
- Test: `app/src/test/java/com/example/measureapp/data/storage/ThumbnailStoreTest.kt`

**Interfaces:**
- Produces: `MeasurementType.HEIGHT`; `PreferencesRepository.edgeSnappingEnabled: Flow<Boolean>` (default true) + `setEdgeSnapping(Boolean)`; defaults `personDetectionEnabled` → false, `soundEnabled` → false (spec §8); `class ThumbnailStore(dir: File) { fileFor(id); write(id, jpeg): File; delete(id); deleteAll() }`; `MeasurementRepository.setImageUri(id, uri)`, `deleteById(id)`, and thumbnail cleanup in `deleteMeasurement`/`deleteAllMeasurements`; `MeasurementDao.updateImageUri(id, uri)`, `deleteById(id)`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/data/storage/ThumbnailStoreTest.kt`
```kotlin
package com.example.measureapp.data.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThumbnailStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun writesReadsAndDeletes() {
        val dir = File(tmp.root, "thumbs")
        val store = ThumbnailStore(dir)
        val f = store.write(42, byteArrayOf(1, 2, 3))
        assertEquals(File(dir, "42.jpg"), f)
        assertArrayEquals(byteArrayOf(1, 2, 3), f.readBytes())
        store.delete(42)
        assertFalse(f.exists())
    }

    @Test fun deleteAllEmptiesTheDirectory() {
        val store = ThumbnailStore(File(tmp.root, "thumbs"))
        store.write(1, byteArrayOf(1))
        store.write(2, byteArrayOf(2))
        store.deleteAll()
        assertTrue(store.fileFor(1).exists().not() && store.fileFor(2).exists().not())
    }

    @Test fun deletingMissingFileIsHarmless() {
        ThumbnailStore(File(tmp.root, "none")).delete(7)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.data.storage.ThumbnailStoreTest"`
Expected: FAIL — `Unresolved reference: ThumbnailStore`.

- [ ] **Step 3: Write the implementation**

`app/src/main/java/com/example/measureapp/data/storage/ThumbnailStore.kt`
```kotlin
package com.example.measureapp.data.storage

import java.io.File

/** 256 px JPEG thumbnails for History, one file per measurement id (spec §8). */
class ThumbnailStore(private val dir: File) {
    fun fileFor(measurementId: Long): File = File(dir, "$measurementId.jpg")

    fun write(measurementId: Long, jpeg: ByteArray): File {
        dir.mkdirs()
        return fileFor(measurementId).apply { writeBytes(jpeg) }
    }

    fun delete(measurementId: Long) {
        fileFor(measurementId).delete()
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
```

In `app/src/main/java/com/example/measureapp/data/models/Measurement.kt`, change the enum to:
```kotlin
enum class MeasurementType {
    POINT_TO_POINT,
    RECTANGLE,
    PERSON_HEIGHT,
    PATH,
    AREA,
    LEVEL,
    HEIGHT
}
```

In `MeasurementDaos.kt`, inside `interface MeasurementDao`, after `deleteAllMeasurements()`, add:
```kotlin
    @Query("DELETE FROM measurements WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE measurements SET imageUri = :uri WHERE id = :id")
    suspend fun updateImageUri(id: Long, uri: String?)
```

In `MeasurementRepository.kt`: add `private val thumbnails: ThumbnailStore` as the last constructor parameter (import `com.example.measureapp.data.storage.ThumbnailStore`), replace `deleteMeasurement` and `deleteAllMeasurements`, and add two methods:
```kotlin
    /**
     * Delete measurement (points will cascade delete) and its thumbnail
     */
    suspend fun deleteMeasurement(measurement: MeasurementEntity) {
        measurementDao.deleteMeasurement(measurement)
        thumbnails.delete(measurement.id)
    }

    suspend fun deleteById(id: Long) {
        measurementDao.deleteById(id)
        thumbnails.delete(id)
    }

    /**
     * Delete all measurements and thumbnails
     */
    suspend fun deleteAllMeasurements() {
        measurementDao.deleteAllMeasurements()
        thumbnails.deleteAll()
    }

    suspend fun setImageUri(id: Long, uri: String?) {
        measurementDao.updateImageUri(id, uri)
    }
```

In `di/AppModule.kt`, add a provider (imports `java.io.File`, `com.example.measureapp.data.storage.ThumbnailStore`):
```kotlin
    @Provides
    @Singleton
    fun provideThumbnailStore(@ApplicationContext context: Context): ThumbnailStore =
        ThumbnailStore(File(context.filesDir, "thumbs"))
```

In `di/DatabaseModule.kt`, change `provideMeasurementRepository` to:
```kotlin
    @Provides
    @Singleton
    fun provideMeasurementRepository(
        measurementDao: MeasurementDao,
        pointDao: PointDao,
        database: MeasureDatabase,
        thumbnails: com.example.measureapp.data.storage.ThumbnailStore
    ): com.example.measureapp.data.repository.MeasurementRepository {
        return com.example.measureapp.data.repository.MeasurementRepository(measurementDao, pointDao, database, thumbnails)
    }
```

In `PreferencesRepository.kt`: add `private val EDGE_SNAPPING_KEY = booleanPreferencesKey("edge_snapping")` to the companion; change the `soundEnabled` default `?: true` → `?: false` and the `personDetectionEnabled` default `?: true` → `?: false`; add before `clearAll()`:
```kotlin
    /** Edge and corner lock from depth + camera edges (spec §7.4); default on. */
    val edgeSnappingEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[EDGE_SNAPPING_KEY] ?: true
    }

    suspend fun setEdgeSnapping(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[EDGE_SNAPPING_KEY] = enabled
        }
    }
```

- [ ] **Step 4: Run tests and compile**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.data.storage.ThumbnailStoreTest" :app:compileDebugKotlin`
Expected: PASS (3 tests), `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/data app/src/main/java/com/example/measureapp/di app/src/test/java/com/example/measureapp/data
git commit -m "Add HEIGHT type, edge-snapping pref, thumbnail store and repository helpers

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 11: History overlay

**Files:**
- Create: `app/src/main/java/com/example/measureapp/ui/history/HistoryGrouping.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/history/HistoryViewModel.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/history/HistoryScreen.kt`
- Test: `app/src/test/java/com/example/measureapp/ui/history/HistoryGroupingTest.kt`

**Interfaces:**
- Consumes: `MeasurementRepository.getAllMeasurements()/getMeasurementCount()/deleteById()` (Task 10), `PreferencesRepository.unitType`, `MeasureFormatter`, `UnitType.toEngineUnits()`, chrome components (Task 9).
- Produces: `enum class HistoryFilter(label)`, `enum class HistoryKind`, `data class HistoryItem(id, title, subtitle, value: FormattedValue, kind, thumbnailPath)`, `data class HistorySection(header, items)`, `object HistoryGrouping { kindOf(type); matches(filter, kind); build(entities, filter, units, zone, now, locale) }`; `@HiltViewModel class HistoryViewModel`; `@Composable fun HistoryScreen(onBack: () -> Unit, viewModel: HistoryViewModel = hiltViewModel())`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/ui/history/HistoryGroupingTest.kt`
```kotlin
package com.example.measureapp.ui.history

import com.example.measureapp.data.local.entities.MeasurementEntity
import com.example.measureapp.data.models.MeasurementType
import com.example.measureapp.data.models.UnitType
import com.example.measureapp.engine.format.Units
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class HistoryGroupingTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 10, 4, 15, 0).atZone(zone).toInstant()

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun entity(id: Long, type: MeasurementType, value: Float, ts: Long, label: String = "", image: String? = null) =
        MeasurementEntity(id = id, type = type, value = value, unit = UnitType.METRIC, label = label, imageUri = image, timestamp = ts)

    private val rows = listOf(
        entity(1, MeasurementType.POINT_TO_POINT, 0.21f, at(2026, 10, 4, 14, 41), label = "Notebook", image = "/t/1.jpg"),
        entity(2, MeasurementType.AREA, 0.86f, at(2026, 10, 4, 14, 38)),
        entity(3, MeasurementType.HEIGHT, 2.03f, at(2026, 10, 3, 18, 12), label = "Doorway"),
        entity(4, MeasurementType.PERSON_HEIGHT, 1.78f, at(2025, 9, 30, 17, 58)),
    )

    @Test fun groupsByDayNewestFirst() {
        val sections = HistoryGrouping.build(rows, HistoryFilter.ALL, Units.METRIC, zone, now, Locale.US)
        assertEquals(listOf("TODAY", "YESTERDAY", "SEP 30, 2025"), sections.map { it.header })
        val first = sections[0].items[0]
        assertEquals("Notebook", first.title)
        assertEquals("Line · 2:41 PM", first.subtitle)
        assertEquals("21.0 cm", first.value.text)
        assertEquals("/t/1.jpg", first.thumbnailPath)
        val area = sections[0].items[1]
        assertEquals("Area", area.title)
        assertEquals("2:38 PM", area.subtitle)
        assertEquals("8600 cm²", area.value.text)
    }

    @Test fun filtersByKind() {
        val heights = HistoryGrouping.build(rows, HistoryFilter.HEIGHTS, Units.METRIC, zone, now, Locale.US)
        assertEquals(listOf(3L), heights.flatMap { it.items }.map { it.id })
        val people = HistoryGrouping.build(rows, HistoryFilter.PEOPLE, Units.METRIC, zone, now, Locale.US)
        assertEquals(listOf(4L), people.flatMap { it.items }.map { it.id })
    }

    @Test fun formatsInCurrentUnits() {
        val sections = HistoryGrouping.build(rows, HistoryFilter.HEIGHTS, Units.IMPERIAL, zone, now, Locale.US)
        assertEquals("6′ 8″", sections[0].items[0].value.text)
    }

    @Test fun sameYearDatesOmitTheYear() {
        val older = listOf(entity(9, MeasurementType.POINT_TO_POINT, 1f, at(2026, 9, 28, 9, 5)))
        assertEquals("SEP 28", HistoryGrouping.build(older, HistoryFilter.ALL, Units.METRIC, zone, now, Locale.US)[0].header)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.history.HistoryGroupingTest"`
Expected: FAIL — `Unresolved reference: HistoryGrouping`.

- [ ] **Step 3: Write the implementation**

`app/src/main/java/com/example/measureapp/ui/history/HistoryGrouping.kt`
```kotlin
package com.example.measureapp.ui.history

import com.example.measureapp.data.local.entities.MeasurementEntity
import com.example.measureapp.data.models.MeasurementType
import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class HistoryFilter(val label: String) { ALL("All"), LINES("Lines"), AREAS("Areas"), HEIGHTS("Heights"), PEOPLE("People") }

enum class HistoryKind(val label: String) { LINE("Line"), AREA("Area"), HEIGHT("Height"), PERSON("Person") }

data class HistoryItem(
    val id: Long,
    val title: String,
    val subtitle: String,
    val value: FormattedValue,
    val kind: HistoryKind,
    val thumbnailPath: String?,
)

data class HistorySection(val header: String, val items: List<HistoryItem>)

/** Turns stored rows into day sections for the History overlay. Pure, so it is unit-tested. */
object HistoryGrouping {

    fun kindOf(type: MeasurementType): HistoryKind = when (type) {
        MeasurementType.POINT_TO_POINT, MeasurementType.PATH, MeasurementType.LEVEL -> HistoryKind.LINE
        MeasurementType.AREA, MeasurementType.RECTANGLE -> HistoryKind.AREA
        MeasurementType.HEIGHT -> HistoryKind.HEIGHT
        MeasurementType.PERSON_HEIGHT -> HistoryKind.PERSON
    }

    fun matches(filter: HistoryFilter, kind: HistoryKind): Boolean = when (filter) {
        HistoryFilter.ALL -> true
        HistoryFilter.LINES -> kind == HistoryKind.LINE
        HistoryFilter.AREAS -> kind == HistoryKind.AREA
        HistoryFilter.HEIGHTS -> kind == HistoryKind.HEIGHT
        HistoryFilter.PEOPLE -> kind == HistoryKind.PERSON
    }

    fun build(
        entities: List<MeasurementEntity>,
        filter: HistoryFilter,
        units: Units,
        zone: ZoneId,
        now: Instant,
        locale: Locale,
    ): List<HistorySection> {
        val today = now.atZone(zone).toLocalDate()
        val time = DateTimeFormatter.ofPattern("h:mm a", locale)
        val sameYear = DateTimeFormatter.ofPattern("MMM d", locale)
        val otherYear = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
        return entities
            .map { it to kindOf(it.type) }
            .filter { matches(filter, it.second) }
            .sortedByDescending { it.first.timestamp }
            .groupBy { Instant.ofEpochMilli(it.first.timestamp).atZone(zone).toLocalDate() }
            .map { (date, rows) ->
                HistorySection(
                    header = header(date, today, sameYear, otherYear, locale),
                    items = rows.map { (e, kind) ->
                        val clock = time.format(Instant.ofEpochMilli(e.timestamp).atZone(zone))
                        HistoryItem(
                            id = e.id,
                            title = e.label.ifBlank { kind.label },
                            subtitle = if (e.label.isBlank()) clock else "${kind.label} · $clock",
                            value = if (kind == HistoryKind.AREA) MeasureFormatter.area(e.value, units) else MeasureFormatter.distance(e.value, units),
                            kind = kind,
                            thumbnailPath = e.imageUri,
                        )
                    },
                )
            }
    }

    private fun header(date: LocalDate, today: LocalDate, sameYear: DateTimeFormatter, otherYear: DateTimeFormatter, locale: Locale): String = when {
        date == today -> "TODAY"
        date == today.minusDays(1) -> "YESTERDAY"
        date.year == today.year -> sameYear.format(date).uppercase(locale)
        else -> otherYear.format(date).uppercase(locale)
    }
}
```

`app/src/main/java/com/example/measureapp/ui/history/HistoryViewModel.kt`
```kotlin
package com.example.measureapp.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.data.repository.MeasurementRepository
import com.example.measureapp.data.repository.PreferencesRepository
import com.example.measureapp.ui.toEngineUnits
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: MeasurementRepository,
    preferences: PreferencesRepository,
) : ViewModel() {

    private val filter = MutableStateFlow(HistoryFilter.ALL)
    val selectedFilter: StateFlow<HistoryFilter> = filter.asStateFlow()

    val sections: StateFlow<List<HistorySection>> =
        combine(repository.getAllMeasurements(), filter, preferences.unitType) { rows, f, unit ->
            HistoryGrouping.build(rows, f, unit.toEngineUnits(), ZoneId.systemDefault(), Instant.now(), Locale.getDefault())
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val count: StateFlow<Int> = repository.getMeasurementCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setFilter(value: HistoryFilter) {
        filter.value = value
    }

    fun delete(id: Long) {
        viewModelScope.launch { repository.deleteById(id) }
    }
}
```

`app/src/main/java/com/example/measureapp/ui/history/HistoryScreen.kt`
```kotlin
package com.example.measureapp.ui.history

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SquareFoot
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.ui.components.SolidIconButton
import com.example.measureapp.ui.components.ToastPill
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun HistoryScreen(onBack: () -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    val count by viewModel.count.collectAsStateWithLifecycle()
    val filter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1_800)
            copied = null
        }
    }

    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
        ) {
            item(key = "header") { Header(onBack, count) }
            item(key = "filters") { FilterRow(filter, viewModel::setFilter) }
            if (sections.isEmpty()) {
                item(key = "empty") { EmptyState() }
            }
            for (section in sections) {
                item(key = "h-${section.header}") {
                    Text(
                        section.header,
                        style = MeasureType.Tag.copy(fontSize = MeasureType.Caption.fontSize),
                        color = MeasureColors.Mist,
                        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
                    )
                }
                item(key = "g-${section.header}") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MeasureColors.Ink900)
                            .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(18.dp)),
                    ) {
                        section.items.forEachIndexed { index, item ->
                            if (index > 0) {
                                Box(Modifier.padding(start = 74.dp).fillMaxWidth().height(1.dp).background(MeasureColors.Hairline))
                            }
                            SwipeRow(
                                item = item,
                                onDelete = { viewModel.delete(item.id) },
                                onClick = {
                                    clipboard.setText(AnnotatedString(item.value.text))
                                    copied = item.value.text
                                },
                            )
                        }
                    }
                }
            }
            if (sections.isNotEmpty()) {
                item(key = "hint") {
                    Text(
                        "Tap to copy · swipe left to delete",
                        style = MeasureType.Caption,
                        color = MeasureColors.Mist,
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = copied != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
        ) {
            ToastPill("Copied", copied)
        }
    }
}

@Composable
private fun Header(onBack: () -> Unit, count: Int) {
    Column(Modifier.statusBarsPadding().padding(top = 8.dp)) {
        SolidIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back to camera", onBack)
        Spacer(Modifier.height(12.dp))
        Text("History", style = MeasureType.LargeTitle, color = MeasureColors.Paper, modifier = Modifier.padding(start = 4.dp))
        Text(
            if (count == 1) "1 measurement · saved on this phone" else "$count measurements · saved on this phone",
            style = MeasureType.Body.copy(fontSize = MeasureType.Callout.fontSize),
            color = MeasureColors.Mist,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        )
    }
}

@Composable
private fun FilterRow(selected: HistoryFilter, onSelect: (HistoryFilter) -> Unit) {
    Row(
        Modifier.padding(top = 16.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (f in HistoryFilter.entries) {
            val isSelected = f == selected
            val shape = RoundedCornerShape(17.dp)
            Box(
                Modifier
                    .height(34.dp)
                    .clip(shape)
                    .background(if (isSelected) MeasureColors.Paper else MeasureColors.Ink900)
                    .border(1.dp, if (isSelected) MeasureColors.Paper else MeasureColors.Line, shape)
                    .clickable(role = Role.Tab) { onSelect(f) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(f.label, style = MeasureType.Callout, color = if (isSelected) MeasureColors.Ink950 else MeasureColors.Paper)
            }
        }
    }
}

@Composable
private fun SwipeRow(item: HistoryItem, onDelete: () -> Unit, onClick: () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.EndToStart) onDelete()
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MeasureColors.Coral).padding(end = 22.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MeasureColors.Ink950)
            }
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MeasureColors.Ink900)
                .clickable(onClickLabel = "Copy ${item.value.text}", onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnail(item)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MeasureType.Headline.copy(fontSize = MeasureType.Body.fontSize.times(16f / 15f)), color = MeasureColors.Paper)
                Text(item.subtitle, style = MeasureType.Caption.copy(fontSize = MeasureType.Callout.fontSize.times(13f / 14f)), color = MeasureColors.Mist)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(item.value.value, style = MeasureType.LabelValue.copy(fontSize = MeasureType.Headline.fontSize.times(18f / 17f)), color = MeasureColors.Paper)
                if (item.value.unit.isNotEmpty()) {
                    Spacer(Modifier.width(3.dp))
                    Text(item.value.unit, style = MeasureType.Caption.copy(fontSize = MeasureType.Callout.fontSize.times(13f / 14f)), color = MeasureColors.Mist, modifier = Modifier.padding(bottom = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(item: HistoryItem) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, item.thumbnailPath) {
        value = item.thumbnailPath?.let { path ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
        }
    }
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(MeasureColors.Ink800),
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        if (b != null) {
            Image(b, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(item.kind.icon, contentDescription = null, tint = MeasureColors.Mist, modifier = Modifier.size(22.dp))
        }
    }
}

private val HistoryKind.icon: ImageVector
    get() = when (this) {
        HistoryKind.LINE -> Icons.Rounded.Straighten
        HistoryKind.AREA -> Icons.Rounded.SquareFoot
        HistoryKind.HEIGHT -> Icons.Rounded.Height
        HistoryKind.PERSON -> Icons.Rounded.Person
    }

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MeasureColors.Ink900), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.History, contentDescription = null, tint = MeasureColors.Mist, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Measurements you finish show up here", style = MeasureType.Title, color = MeasureColors.Paper)
        Text("They stay on this phone", style = MeasureType.Caption, color = MeasureColors.Mist)
    }
}
```

- [ ] **Step 4: Run test and compile**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.history.HistoryGroupingTest" :app:compileDebugKotlin`
Expected: PASS (4 tests), `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/ui/history app/src/test/java/com/example/measureapp/ui/history
git commit -m "Add History overlay: day sections, filters, copy, swipe to delete, thumbnails

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 12: Settings overlay

**Files:**
- Create: `app/src/main/java/com/example/measureapp/ui/settings/ArDeviceStatus.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/settings/SettingsViewModel.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/settings/SettingsScreen.kt`

**Interfaces:**
- Consumes: `PreferencesRepository` setters (`setUnitType`, `setEdgeSnapping`, `setRectangleDetection`, `setSmartMeasure`, `setPersonDetection`, `setHapticFeedback`, `setSoundEnabled`, `setAutoSave`), `MeasurementRepository.deleteAllMeasurements()`.
- Produces: `enum class DepthStatus { UNKNOWN, AVAILABLE, UNAVAILABLE }`; `@Singleton class ArDeviceStatus { val depth: MutableStateFlow<DepthStatus> }` (written by the AR screen in Task 15); `data class SettingsUiState`; `@HiltViewModel class SettingsViewModel` (package `ui.settings`); `@Composable fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel())`.

There is no pure logic here worth a JVM test; verification is the compile check plus the device smoke test (Task 15).

- [ ] **Step 1: Write the implementation**

`app/src/main/java/com/example/measureapp/ui/settings/ArDeviceStatus.kt`
```kotlin
package com.example.measureapp.ui.settings

import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class DepthStatus { UNKNOWN, AVAILABLE, UNAVAILABLE }

/** What the running AR session learned about this phone; shown in Settings › This phone. */
@Singleton
class ArDeviceStatus @Inject constructor() {
    val depth = MutableStateFlow(DepthStatus.UNKNOWN)
}
```

`app/src/main/java/com/example/measureapp/ui/settings/SettingsViewModel.kt`
```kotlin
package com.example.measureapp.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.data.models.UnitType
import com.example.measureapp.data.repository.MeasurementRepository
import com.example.measureapp.data.repository.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val units: UnitType = UnitType.METRIC,
    val edgeSnapping: Boolean = true,
    val rectangles: Boolean = false,
    val objectSuggestions: Boolean = true,
    val personHeight: Boolean = false,
    val haptics: Boolean = true,
    val sounds: Boolean = false,
    val autoSave: Boolean = true,
    val depth: DepthStatus = DepthStatus.UNKNOWN,
    val arcoreVersion: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: PreferencesRepository,
    private val repository: MeasurementRepository,
    deviceStatus: ArDeviceStatus,
    @ApplicationContext context: Context,
) : ViewModel() {

    private val arcoreVersion: String? = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo("com.google.ar.core", 0).versionName
    }.getOrNull()?.split('.')?.take(2)?.joinToString(".")

    private val assist = combine(
        prefs.unitType,
        prefs.edgeSnappingEnabled,
        prefs.rectangleDetectionEnabled,
        prefs.smartMeasureEnabled,
        prefs.personDetectionEnabled,
    ) { units, edges, rectangles, objects, person ->
        SettingsUiState(units = units, edgeSnapping = edges, rectangles = rectangles, objectSuggestions = objects, personHeight = person)
    }

    val state: StateFlow<SettingsUiState> = combine(
        assist,
        prefs.hapticFeedbackEnabled,
        prefs.soundEnabled,
        prefs.autoSaveEnabled,
        deviceStatus.depth,
    ) { s, haptics, sounds, autoSave, depth ->
        s.copy(haptics = haptics, sounds = sounds, autoSave = autoSave, depth = depth, arcoreVersion = arcoreVersion)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(arcoreVersion = arcoreVersion))

    fun setUnits(value: UnitType) = launch { prefs.setUnitType(value) }
    fun setEdgeSnapping(value: Boolean) = launch { prefs.setEdgeSnapping(value) }
    fun setRectangles(value: Boolean) = launch { prefs.setRectangleDetection(value) }
    fun setObjectSuggestions(value: Boolean) = launch { prefs.setSmartMeasure(value) }
    fun setPersonHeight(value: Boolean) = launch { prefs.setPersonDetection(value) }
    fun setHaptics(value: Boolean) = launch { prefs.setHapticFeedback(value) }
    fun setSounds(value: Boolean) = launch { prefs.setSoundEnabled(value) }
    fun setAutoSave(value: Boolean) = launch { prefs.setAutoSave(value) }
    fun clearHistory() = launch { repository.deleteAllMeasurements() }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
```

`app/src/main/java/com/example/measureapp/ui/settings/SettingsScreen.kt`
```kotlin
package com.example.measureapp.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.data.models.UnitType
import com.example.measureapp.ui.components.SolidIconButton
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MeasureColors.Ink950)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 40.dp),
    ) {
        SolidIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back to camera", onBack)
        Spacer(Modifier.height(12.dp))
        Text("Settings", style = MeasureType.LargeTitle, color = MeasureColors.Paper, modifier = Modifier.padding(start = 4.dp))

        SectionLabel("UNITS")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MeasureColors.Ink900)
                .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(14.dp))
                .padding(4.dp),
        ) {
            UnitSegment("Metric · cm, m", s.units == UnitType.METRIC) { viewModel.setUnits(UnitType.METRIC) }
            UnitSegment("Imperial · in, ft", s.units == UnitType.IMPERIAL) { viewModel.setUnits(UnitType.IMPERIAL) }
        }

        SectionLabel("SMART ASSIST")
        Group {
            ToggleRow("Edge and corner lock", "Uses depth and camera edges", s.edgeSnapping, viewModel::setEdgeSnapping)
            Divider()
            ToggleRow("Rectangle detection", "Doors, frames, paper, screens", s.rectangles, viewModel::setRectangles)
            Divider()
            ToggleRow("Object suggestions", "One tap to measure a detected object", s.objectSuggestions, viewModel::setObjectSuggestions)
            Divider()
            ToggleRow("Person height", "Shows height when someone is in view", s.personHeight, viewModel::setPersonHeight)
        }

        SectionLabel("FEEDBACK AND HISTORY")
        Group {
            ToggleRow("Haptics", null, s.haptics, viewModel::setHaptics)
            Divider()
            ToggleRow("Sounds", null, s.sounds, viewModel::setSounds)
            Divider()
            ToggleRow("Save measurements to History", null, s.autoSave, viewModel::setAutoSave)
            Divider()
            Text(
                "Clear History…",
                style = MeasureType.Title,
                color = MeasureColors.Coral,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { confirmClear = true }
                    .padding(14.dp),
            )
        }

        SectionLabel("THIS PHONE")
        Group {
            InfoRow("Depth sensing") {
                val (label, dot) = when (s.depth) {
                    DepthStatus.AVAILABLE -> "Available" to MeasureColors.Laser
                    DepthStatus.UNAVAILABLE -> "Unavailable" to MeasureColors.Coral
                    DepthStatus.UNKNOWN -> "Checking…" to MeasureColors.Mist
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MeasureType.Body.copy(fontSize = MeasureType.Callout.fontSize), color = MeasureColors.Mist)
            }
            Divider()
            InfoRow("AR engine") {
                Text(s.arcoreVersion?.let { "ARCore $it" } ?: "Not installed", style = MeasureType.Mono, color = MeasureColors.Mist)
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear History?") },
            text = { Text("This deletes every saved measurement and its photo. It can't be undone.") },
            confirmButton = {
                TextButton(onClick = { viewModel.clearHistory(); confirmClear = false }) {
                    Text("Delete all", color = MeasureColors.Coral)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = MeasureColors.Paper) } },
            containerColor = MeasureColors.Ink800,
            titleContentColor = MeasureColors.Paper,
            textContentColor = MeasureColors.Mist,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MeasureType.Tag.copy(fontSize = MeasureType.Caption.fontSize),
        color = MeasureColors.Mist,
        modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp),
    )
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MeasureColors.Ink900)
            .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(18.dp)),
        content = content,
    )
}

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 14.dp).fillMaxWidth().height(1.dp).background(MeasureColors.Hairline))
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.UnitSegment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MeasureColors.Paper else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MeasureType.Title, color = if (selected) MeasureColors.Ink950 else MeasureColors.Paper)
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MeasureType.Title, color = MeasureColors.Paper)
            subtitle?.let { Text(it, style = MeasureType.Caption, color = MeasureColors.Mist) }
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MeasureColors.Laser,
                checkedThumbColor = MeasureColors.LaserInk,
                checkedBorderColor = MeasureColors.Laser,
                uncheckedTrackColor = MeasureColors.Line,
                uncheckedThumbColor = MeasureColors.Mist,
                uncheckedBorderColor = MeasureColors.Line,
            ),
        )
    }
}

@Composable
private fun InfoRow(title: String, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MeasureType.Title, color = MeasureColors.Paper, modifier = Modifier.weight(1f))
        trailing()
    }
}
```

- [ ] **Step 2: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/example/measureapp/ui/settings
git commit -m "Add Settings overlay with smart-assist toggles and device status

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 13: Level overlay

**Files:**
- Create: `app/src/main/java/com/example/measureapp/ui/level/LevelMath.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/level/LevelSensor.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/level/LevelViewModel.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/level/LevelScreen.kt`
- Test: `app/src/test/java/com/example/measureapp/ui/level/LevelMathTest.kt`

**Interfaces:**
- Consumes: `ModeSwitcher`, `SolidIconButton` (Task 9), `ToolMode`.
- Produces: `enum class LevelOrientation { FLAT, EDGE }`, `data class LevelZero(orientation, a, b)`, `data class LevelReading(orientation, angleDegrees, pitchDegrees, rollDegrees, bubbleX, bubbleY) { isLevel; NONE }`, `object LevelMath { read(gx, gy, gz, zero); zeroFor(gx, gy, gz) }`; `class LevelSensor { fun gravity(): Flow<FloatArray> }`; `@HiltViewModel class LevelViewModel`; `@Composable fun LevelScreen(onToolSelected: (ToolMode) -> Unit, onSettings: () -> Unit, viewModel: LevelViewModel = hiltViewModel())`.
- Device axes follow Android sensor convention: x right, y toward the top edge, z out of the screen; at rest the gravity sensor reads +9.81 on the axis pointing up.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/ui/level/LevelMathTest.kt`
```kotlin
package com.example.measureapp.ui.level

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LevelMathTest {
    private val g = 9.81f
    private fun rad(d: Float) = Math.toRadians(d.toDouble()).toFloat()

    @Test fun flatOnTableIsLevel() {
        val r = LevelMath.read(0f, 0f, g, null)
        assertEquals(LevelOrientation.FLAT, r.orientation)
        assertEquals(0f, r.angleDegrees, 1e-4f)
        assertTrue(r.isLevel)
    }

    @Test fun flatTiltIsMeasured() {
        val r = LevelMath.read(g * sin(rad(2f)), 0f, g * cos(rad(2f)), null)
        assertEquals(2f, r.angleDegrees, 1e-3f)
        assertEquals(2f, r.rollDegrees, 1e-3f)
        assertFalse(r.isLevel)
        assertTrue(r.bubbleX > 0f)
    }

    @Test fun uprightEdgeMode() {
        val upright = LevelMath.read(0f, g, 0f, null)
        assertEquals(LevelOrientation.EDGE, upright.orientation)
        assertEquals(0f, upright.angleDegrees, 1e-4f)
        val tilted = LevelMath.read(g * sin(rad(3f)), g * cos(rad(3f)), 0f, null)
        assertEquals(3f, tilted.angleDegrees, 1e-3f)
    }

    @Test fun landscapeEdgeIsAlsoLevel() {
        assertEquals(0f, LevelMath.read(g, 0f, 0f, null).angleDegrees, 1e-4f)
        assertEquals(0f, LevelMath.read(-g, 0f, 0f, null).angleDegrees, 1e-4f)
    }

    @Test fun zeroCalibrationSubtractsReference() {
        val gx = g * sin(rad(4f))
        val gz = g * cos(rad(4f))
        val zero = LevelMath.zeroFor(gx, 0f, gz)
        assertEquals(0f, LevelMath.read(gx, 0f, gz, zero).angleDegrees, 1e-3f)
        val edgeZero = LevelMath.zeroFor(g * sin(rad(5f)), g * cos(rad(5f)), 0f)
        assertEquals(0f, LevelMath.read(g * sin(rad(5f)), g * cos(rad(5f)), 0f, edgeZero).angleDegrees, 1e-3f)
    }

    @Test fun noGravityReturnsNone() {
        assertEquals(LevelReading.NONE, LevelMath.read(0f, 0f, 0f, null))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.level.LevelMathTest"`
Expected: FAIL — `Unresolved reference: LevelMath`.

- [ ] **Step 3: Write the implementation**

`app/src/main/java/com/example/measureapp/ui/level/LevelMath.kt`
```kotlin
package com.example.measureapp.ui.level

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

enum class LevelOrientation { FLAT, EDGE }

/** Reference angles captured by "Set current angle as zero" (a, b = roll, pitch or edge, 0). */
data class LevelZero(val orientation: LevelOrientation, val a: Float, val b: Float)

data class LevelReading(
    val orientation: LevelOrientation,
    val angleDegrees: Float,
    val pitchDegrees: Float,
    val rollDegrees: Float,
    val bubbleX: Float,
    val bubbleY: Float,
) {
    val isLevel: Boolean get() = abs(angleDegrees) < LEVEL_THRESHOLD

    companion object {
        const val LEVEL_THRESHOLD = 0.5f
        val NONE = LevelReading(LevelOrientation.FLAT, 0f, 0f, 0f, 0f, 0f)
    }
}

/** Spirit-level maths from the gravity vector (device coordinates). Pure, so it is unit-tested. */
object LevelMath {
    private const val FLAT_THRESHOLD = 0.6f      // |gz|/|g| — within ~53° of lying flat
    private const val MAX_BUBBLE_DEGREES = 10f

    fun read(gx: Float, gy: Float, gz: Float, zero: LevelZero?): LevelReading {
        val g = sqrt(gx * gx + gy * gy + gz * gz)
        if (g < 1e-3f) return LevelReading.NONE
        return if (abs(gz) / g >= FLAT_THRESHOLD) {
            var roll = degrees(atan2(gx, abs(gz)))
            var pitch = degrees(atan2(gy, abs(gz)))
            if (zero?.orientation == LevelOrientation.FLAT) {
                roll -= zero.a
                pitch -= zero.b
            }
            LevelReading(
                orientation = LevelOrientation.FLAT,
                angleDegrees = sqrt(roll * roll + pitch * pitch),
                pitchDegrees = pitch,
                rollDegrees = roll,
                bubbleX = (roll / MAX_BUBBLE_DEGREES).coerceIn(-1f, 1f),
                bubbleY = (-pitch / MAX_BUBBLE_DEGREES).coerceIn(-1f, 1f),
            )
        } else {
            var edge = toQuarter(degrees(atan2(gx, gy)))
            if (zero?.orientation == LevelOrientation.EDGE) edge = toQuarter(edge - zero.a)
            LevelReading(LevelOrientation.EDGE, edge, 0f, edge, 0f, 0f)
        }
    }

    fun zeroFor(gx: Float, gy: Float, gz: Float): LevelZero {
        val raw = read(gx, gy, gz, null)
        return if (raw.orientation == LevelOrientation.FLAT) {
            LevelZero(LevelOrientation.FLAT, raw.rollDegrees, raw.pitchDegrees)
        } else {
            LevelZero(LevelOrientation.EDGE, raw.angleDegrees, 0f)
        }
    }

    /** Maps an angle to [-45, 45] around the nearest multiple of 90° (any edge can be the base). */
    private fun toQuarter(degrees: Float): Float {
        var x = degrees % 90f
        if (x > 45f) x -= 90f
        if (x < -45f) x += 90f
        return x
    }

    private fun degrees(radians: Float): Float = Math.toDegrees(radians.toDouble()).toFloat()
}
```

`app/src/main/java/com/example/measureapp/ui/level/LevelSensor.kt`
```kotlin
package com.example.measureapp.ui.level

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject

/** Gravity vector stream; falls back to a low-passed accelerometer when there is no gravity sensor. */
class LevelSensor @Inject constructor(@ApplicationContext private val context: Context) {

    fun gravity(): Flow<FloatArray> = callbackFlow {
        val manager = context.getSystemService(SensorManager::class.java)
        val gravitySensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val sensor = gravitySensor ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null) {
            close()
            return@callbackFlow
        }
        val filtered = FloatArray(3)
        var primed = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (gravitySensor != null) {
                    trySend(event.values.copyOf(3))
                    return
                }
                for (i in 0 until 3) {
                    filtered[i] = if (primed) filtered[i] + (event.values[i] - filtered[i]) * 0.15f else event.values[i]
                }
                primed = true
                trySend(filtered.copyOf())
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { manager.unregisterListener(listener) }
    }
}
```

`app/src/main/java/com/example/measureapp/ui/level/LevelViewModel.kt`
```kotlin
package com.example.measureapp.ui.level

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class LevelViewModel @Inject constructor(sensor: LevelSensor) : ViewModel() {
    private val zero = MutableStateFlow<LevelZero?>(null)
    private val latest = FloatArray(3)

    val reading: StateFlow<LevelReading> =
        combine(sensor.gravity().onEach { it.copyInto(latest) }, zero) { g, z -> LevelMath.read(g[0], g[1], g[2], z) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), LevelReading.NONE)

    val isZeroed: StateFlow<Boolean> = zero.map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), false)

    fun toggleZero() {
        zero.value = if (zero.value == null) LevelMath.zeroFor(latest[0], latest[1], latest[2]) else null
    }
}
```

`app/src/main/java/com/example/measureapp/ui/level/LevelScreen.kt`
```kotlin
package com.example.measureapp.ui.level

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.ui.components.ModeSwitcher
import com.example.measureapp.ui.components.SolidIconButton
import com.example.measureapp.ui.measure.ToolMode
import com.example.measureapp.ui.theme.Geist
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun LevelScreen(
    onToolSelected: (ToolMode) -> Unit,
    onSettings: () -> Unit,
    viewModel: LevelViewModel = hiltViewModel(),
) {
    val reading by viewModel.reading.collectAsStateWithLifecycle()
    val zeroed by viewModel.isZeroed.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(reading.isLevel) {
        if (reading.isLevel) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val accent by animateColorAsState(if (reading.isLevel) MeasureColors.Laser else MeasureColors.Paper, label = "levelAccent")
    val bubbleX by animateFloatAsState(reading.bubbleX, label = "bubbleX")
    val bubbleY by animateFloatAsState(reading.bubbleY, label = "bubbleY")
    val edgeAngle by animateFloatAsState(reading.angleDegrees, label = "edgeAngle")

    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                SolidIconButton(Icons.Rounded.Tune, "Settings", onSettings)
            }
            Text(
                if (reading.orientation == LevelOrientation.FLAT) "Lay the phone flat on the surface" else "Hold an edge against the surface",
                style = MeasureType.Title,
                color = MeasureColors.Paper,
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(MeasureColors.Ink900)
                    .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(22.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
            Spacer(Modifier.weight(1f))
            Canvas(
                Modifier
                    .size(300.dp)
                    .semantics { contentDescription = "Tilt ${abs(reading.angleDegrees).roundToInt()} degrees" },
            ) {
                val c = center
                val unit = size.minDimension / 2f
                if (reading.orientation == LevelOrientation.FLAT) {
                    drawCircle(MeasureColors.Hairline, radius = unit, center = c, style = Stroke(1.5.dp.toPx()))
                    drawCircle(MeasureColors.Hairline, radius = unit * 0.66f, center = c, style = Stroke(1.5.dp.toPx()))
                    drawLine(MeasureColors.Hairline, Offset(c.x - unit, c.y), Offset(c.x + unit, c.y), 1.5.dp.toPx())
                    drawLine(MeasureColors.Hairline, Offset(c.x, c.y - unit), Offset(c.x, c.y + unit), 1.5.dp.toPx())
                    val discRadius = unit * 0.39f
                    drawCircle(
                        MeasureColors.Laser, radius = discRadius, center = c,
                        style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx()))),
                    )
                    val offset = Offset(c.x + bubbleX * unit * 0.5f, c.y + bubbleY * unit * 0.5f)
                    drawCircle(accent.copy(alpha = 0.94f), radius = discRadius, center = offset)
                    val arm = 10.dp.toPx()
                    drawLine(MeasureColors.Ink950, Offset(offset.x - arm, offset.y), Offset(offset.x + arm, offset.y), 2.dp.toPx())
                    drawLine(MeasureColors.Ink950, Offset(offset.x, offset.y - arm), Offset(offset.x, offset.y + arm), 2.dp.toPx())
                } else {
                    drawLine(MeasureColors.Hairline, Offset(0f, c.y), Offset(size.width, c.y), 1.5.dp.toPx())
                    rotate(-edgeAngle, c) {
                        drawLine(accent, Offset(c.x - unit, c.y), Offset(c.x + unit, c.y), 3.dp.toPx())
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "${abs(reading.angleDegrees).roundToInt()}°",
                style = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 88.sp, letterSpacing = (-3.5).sp, fontFeatureSettings = "tnum"),
                color = accent,
            )
            Text(
                if (reading.orientation == LevelOrientation.FLAT) {
                    "X %.1f°  ·  Y %.1f°".format(reading.rollDegrees, reading.pitchDegrees)
                } else {
                    "EDGE"
                },
                style = MeasureType.Mono.copy(fontSize = 12.sp, letterSpacing = 1.sp),
                color = MeasureColors.Mist,
            )
            Spacer(Modifier.weight(1f))
            ModeSwitcher(selected = ToolMode.LEVEL, onSelect = onToolSelected, solid = true)
            Spacer(Modifier.height(20.dp))
            Text(
                if (zeroed) "Reset zero" else "Set current angle as zero",
                style = MeasureType.Title,
                color = MeasureColors.Paper,
                modifier = Modifier
                    .clip(RoundedCornerShape(26.dp))
                    .background(MeasureColors.Ink800)
                    .border(1.dp, MeasureColors.Line, RoundedCornerShape(26.dp))
                    .clickable(role = Role.Button) { viewModel.toggleZero() }
                    .padding(horizontal = 22.dp, vertical = 15.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
    }
}
```

- [ ] **Step 4: Run test and compile**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.level.LevelMathTest" :app:compileDebugKotlin`
Expected: PASS (6 tests), `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/ui/level app/src/test/java/com/example/measureapp/ui/level
git commit -m "Add Level overlay with flat and edge modes and zero calibration

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 14: ARCore adapters and `FrameController`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/ar/ArSessionSetup.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/PlaneRegistry.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/ArHitSource.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/AnchorStore.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/FrameController.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/SnapshotCapture.kt`

**Interfaces:**
- Consumes: the whole engine (Tasks 1–8), `TrackingPhase`/`LimitReason` (Task 9).
- Produces:
  - `object ArSessionSetup { chooseCameraConfig(session): CameraConfig; configure(session, config) }` — 1280×720 CPU image when offered; planes H+V; depth AUTOMATIC when supported; light estimation, cloud anchors and instant placement off; focus AUTO; LATEST_CAMERA_IMAGE.
  - `class PlaneRegistry { idOf(plane): Long; clear() }` (follows `subsumedBy`).
  - `class ArHitSource(planes) { sample(frame, cameraPose, cx, cy, radiusPx): List<List<HitCandidate>> }` — centre + 4 cross samples, reused lists.
  - `class AnchorStore { newId(); put(id, anchor); refresh(session); remove(id); clear() }`.
  - `class FrameController(session)`: `projector`, `frames`, `density`, `units`, `edgesEnabled`, `phase`, `limitReason`, `lock`, `canPlace`; `onFrame(arSession, frame, width, height, nowMs): Boolean` (true = lock target changed); `place()`, `undo()`, `clear()`, `closeArea()`, `setMode(mode)` → `List<SessionEvent>`; `resetForNewSession()`.
  - `class SnapshotCapture(context) { captureScene(view: SurfaceView): Bitmap?; composite(scene, overlay): Bitmap; thumbnailJpeg(bitmap, width = 256): ByteArray; saveToGallery(bitmap): Uri? }`.

These classes are thin adapters over ARCore types that cannot be constructed on the JVM; every decision they make is delegated to engine classes already under test (`HitResolver`, `SnapResolver`, `PlacementPlanner`, `HeightSolver`, `MeasurementSession`, `OverlayBuilder`). Verification is the compile here and the device smoke test in Task 15.

- [ ] **Step 1: Write the implementation**

`app/src/main/java/com/example/measureapp/ar/ArSessionSetup.kt`
```kotlin
package com.example.measureapp.ar

import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Session

/** Session configuration for measuring (spec §7.1). */
object ArSessionSetup {

    /** Prefer the 1280×720 CPU image: enough detail for edge detection and ML, cheap to process. */
    fun chooseCameraConfig(session: Session): CameraConfig {
        val filter = CameraConfigFilter(session).setFacingDirection(CameraConfig.FacingDirection.BACK)
        val configs = session.getSupportedCameraConfigs(filter)
        return configs.firstOrNull { it.imageSize.width == 1280 && it.imageSize.height == 720 } ?: session.cameraConfig
    }

    fun configure(session: Session, config: Config) {
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
        config.instantPlacementMode = Config.InstantPlacementMode.DISABLED
        config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        config.lightEstimationMode = Config.LightEstimationMode.DISABLED
        config.cloudAnchorMode = Config.CloudAnchorMode.DISABLED
        config.focusMode = Config.FocusMode.AUTO
        config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
            Config.DepthMode.AUTOMATIC
        } else {
            Config.DepthMode.DISABLED
        }
    }
}
```

`app/src/main/java/com/example/measureapp/ar/PlaneRegistry.kt`
```kotlin
package com.example.measureapp.ar

import com.google.ar.core.Plane

/** Stable Long ids for ARCore planes, resolving merged (subsumed) planes to their survivor. */
class PlaneRegistry {
    private val ids = HashMap<Plane, Long>()
    private var next = 1L

    fun idOf(plane: Plane): Long {
        var p = plane
        while (true) p = p.subsumedBy ?: break
        return ids.getOrPut(p) { next++ }
    }

    fun clear() {
        ids.clear()
        next = 1L
    }
}
```

`app/src/main/java/com/example/measureapp/ar/ArHitSource.kt`
```kotlin
package com.example.measureapp.ar

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.math.Vec3
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import kotlin.math.sqrt

/** ARCore hit tests at the aim (centre + 4 cross samples) mapped to engine [HitCandidate]s. */
class ArHitSource(private val planes: PlaneRegistry) {
    private val samples = List(5) { ArrayList<HitCandidate>(8) }

    fun sample(frame: Frame, cameraPose: Pose, cx: Float, cy: Float, radiusPx: Float): List<List<HitCandidate>> {
        for (i in 0 until 5) {
            val list = samples[i]
            list.clear()
            val hits = try {
                frame.hitTest(cx + OFFSETS[i * 2] * radiusPx, cy + OFFSETS[i * 2 + 1] * radiusPx)
            } catch (e: Exception) {
                continue
            }
            for (h in hits) toCandidate(h, cameraPose)?.let(list::add)
        }
        return samples
    }

    private fun toCandidate(hit: HitResult, cam: Pose): HitCandidate? {
        val pose = hit.hitPose
        val dx = pose.tx() - cam.tx()
        val dy = pose.ty() - cam.ty()
        val dz = pose.tz() - cam.tz()
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        val position = Vec3(pose.tx(), pose.ty(), pose.tz())
        val y = pose.yAxis
        val surfaceNormal = Vec3(y[0], y[1], y[2])
        return when (val t = hit.trackable) {
            is Plane ->
                if (t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(pose)) {
                    HitCandidate(HitKind.PLANE, position, surfaceNormal, distance, planes.idOf(t), hit)
                } else {
                    null
                }
            is DepthPoint -> HitCandidate(HitKind.DEPTH_POINT, position, surfaceNormal, distance, HitCandidate.NO_PLANE, hit)
            is Point ->
                if (t.trackingState == TrackingState.TRACKING) {
                    val normal = if (t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL) {
                        surfaceNormal
                    } else {
                        Vec3(-dx, -dy, -dz).normalized()
                    }
                    HitCandidate(HitKind.FEATURE, position, normal, distance, HitCandidate.NO_PLANE, hit)
                } else {
                    null
                }
            else -> null
        }
    }

    private companion object {
        /** Centre first (the resolver gives it priority), then ±x, ±y. */
        val OFFSETS = floatArrayOf(0f, 0f, -1f, 0f, 1f, 0f, 0f, -1f, 0f, 1f)
    }
}
```

`app/src/main/java/com/example/measureapp/ar/AnchorStore.kt`
```kotlin
package com.example.measureapp.ar

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.google.ar.core.Anchor
import com.google.ar.core.TrackingState

/** Owns ARCore anchors for session points and feeds their refined poses back every frame. */
class AnchorStore {
    private val anchors = HashMap<Long, Anchor>()
    private var nextId = 1L

    fun newId(): PointId = PointId(nextId++)

    fun put(id: PointId, anchor: Anchor) {
        anchors[id.value] = anchor
    }

    /** Drift correction: ARCore refines anchor poses as it learns the scene. */
    fun refresh(session: MeasurementSession) {
        for ((id, anchor) in anchors) {
            if (anchor.trackingState == TrackingState.TRACKING) {
                val p = anchor.pose
                session.updatePosition(PointId(id), Vec3(p.tx(), p.ty(), p.tz()))
            }
        }
    }

    fun remove(id: PointId) {
        anchors.remove(id.value)?.let { runCatching { it.detach() } }
    }

    fun clear() {
        for (a in anchors.values) runCatching { a.detach() }
        anchors.clear()
    }
}
```

`app/src/main/java/com/example/measureapp/ar/FrameController.kt`
```kotlin
package com.example.measureapp.ar

import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.hit.HitResolver
import com.example.measureapp.engine.hit.PlacementStabilizer
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.OverlayBuilder
import com.example.measureapp.engine.overlay.OverlayFrames
import com.example.measureapp.engine.overlay.OverlayInput
import com.example.measureapp.engine.overlay.ReticleStyle
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.HeightSolver
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PlacementDecision
import com.example.measureapp.engine.session.PlacementPlanner
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.SnapResolver
import com.example.measureapp.engine.snap.SnapTargets
import com.example.measureapp.engine.snap.SnapTargetsBuilder
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState

/**
 * Per-frame orchestration on the main thread (ARSceneView.onSessionUpdated):
 * ARCore hits → [HitResolver] → [SnapResolver] → session live point → [OverlayBuilder].
 * Shutter taps go through [PlacementPlanner]; anchors live in [AnchorStore].
 */
class FrameController(val session: MeasurementSession) {
    val projector = ScreenProjector()
    val frames = OverlayFrames()

    private val builder = OverlayBuilder(session, projector)
    private val hitResolver = HitResolver()
    private val stabilizer = PlacementStabilizer()
    private val snapTargets = SnapTargets()
    private var snapResolver = SnapResolver(1f)
    private val planes = PlaneRegistry()
    private val hitSource = ArHitSource(planes)
    private val anchors = AnchorStore()
    private val input = OverlayInput()
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val seenPlanes = HashSet<Long>()
    private var latticeUntilMs = 0L

    private var arSession: Session? = null
    private var currentHit: HitCandidate? = null
    private var heightTop: Vec3? = null
    private var lockedPlaneId = HitCandidate.NO_PLANE
    private var everTracked = false

    var density: Float = 1f
        set(value) {
            field = value
            input.density = value
            snapResolver = SnapResolver(value)
        }

    var units: Units
        get() = input.units
        set(value) {
            input.units = value
        }

    var edgesEnabled = true

    var phase = TrackingPhase.STARTING
        private set
    var limitReason: LimitReason? = null
        private set
    var lock: Lock? = null
        private set

    val canPlace: Boolean get() = phase == TrackingPhase.READY

    /** Returns true when the lock target changed this frame (used for the lock haptic). */
    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int, nowMs: Long): Boolean {
        this.arSession = arSession
        val previousLock = lock
        val camera = frame.camera
        anchors.refresh(session)

        if (camera.trackingState != TrackingState.TRACKING || width == 0 || height == 0) {
            val reason = camera.trackingFailureReason
            phase = if (everTracked && reason != TrackingFailureReason.NONE) TrackingPhase.LIMITED else TrackingPhase.STARTING
            limitReason = mapReason(reason)
            clearAim()
            frames.back.reset(width.toFloat(), height.toFloat())
            frames.swap()
            return previousLock != null
        }

        everTracked = true
        limitReason = null
        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projectionMatrix, 0, NEAR, FAR)
        projector.update(viewMatrix, projectionMatrix, width.toFloat(), height.toFloat())
        val camPose = camera.pose
        input.cameraPosition = Vec3(camPose.tx(), camPose.ty(), camPose.tz())

        if (session.mode == MeasureMode.HEIGHT && session.draft.size == 1) {
            updateHeight(camera)
        } else {
            updateSurface(frame, camPose, width, height, nowMs)
        }

        builder.build(frames.back, input)
        frames.swap()
        return !sameTarget(previousLock, lock)
    }

    fun place(): List<SessionEvent> {
        val wasEmpty = session.draft.isEmpty()
        val decision = PlacementPlanner.plan(
            mode = session.mode,
            draftSize = session.draft.size,
            tracking = phase == TrackingPhase.READY,
            hit = currentHit,
            lock = lock,
            stable = stabilizer.stablePosition(),
            heightTop = heightTop,
        )
        val events = when (decision) {
            PlacementDecision.Reject -> listOf(SessionEvent.Rejected)
            is PlacementDecision.UseExisting -> session.placeExisting(decision.id)
            is PlacementDecision.CreateAt -> {
                val anchor = createAnchor(decision) ?: return listOf(SessionEvent.Rejected)
                val id = anchors.newId()
                anchors.put(id, anchor)
                val result = session.placeNew(id, decision.position, decision.normal)
                if (SessionEvent.Rejected in result) anchors.remove(id)
                result
            }
        }
        if (wasEmpty && SessionEvent.Rejected !in events && session.draft.isNotEmpty()) {
            lockedPlaneId = currentHit?.planeId ?: HitCandidate.NO_PLANE
        }
        stabilizer.reset()
        return handled(events)
    }

    fun undo(): List<SessionEvent> = handled(session.undo())
    fun clear(): List<SessionEvent> = handled(session.clear())
    fun closeArea(): List<SessionEvent> = handled(session.closeArea())
    fun setMode(mode: MeasureMode): List<SessionEvent> = handled(session.setMode(mode))

    /** A new ARSceneView means a new ARCore session: old anchors and planes are meaningless. */
    fun resetForNewSession() {
        session.clear()
        anchors.clear()
        planes.clear()
        seenPlanes.clear()
        lock = null
        currentHit = null
        heightTop = null
        lockedPlaneId = HitCandidate.NO_PLANE
        everTracked = false
        phase = TrackingPhase.STARTING
    }

    private fun updateHeight(camera: Camera) {
        val base = session.position(session.draft[0]) ?: return
        val pose = camera.displayOrientedPose
        val dir = pose.rotateVector(FORWARD)
        val result = HeightSolver.solve(base, Vec3(pose.tx(), pose.ty(), pose.tz()), Vec3(dir[0], dir[1], dir[2]))
        heightTop = result?.top
        currentHit = null
        lock = null
        stabilizer.reset()
        session.updateLive(result?.top)
        phase = if (result != null) TrackingPhase.READY else TrackingPhase.SEARCHING
        input.reticle = ReticleStyle.HIDDEN
        input.aim = null
        input.lock = null
        input.latticeAlpha = 0f
    }

    private fun updateSurface(frame: Frame, camPose: Pose, width: Int, height: Int, nowMs: Long) {
        heightTop = null
        val samples = hitSource.sample(frame, camPose, width / 2f, height / 2f, SAMPLE_RADIUS_DP * density)
        val planeLock = if (session.draft.isEmpty()) HitCandidate.NO_PLANE else lockedPlaneId
        val hit = hitResolver.resolve(samples, planeLock)
        currentHit = hit
        if (hit == null) {
            lock = null
            stabilizer.reset()
            session.updateLive(null)
            phase = TrackingPhase.SEARCHING
            input.reticle = ReticleStyle.SEARCHING
            input.aim = null
            input.lock = null
            input.latticeAlpha = 0f
            return
        }

        snapTargets.clear()
        SnapTargetsBuilder.addSessionTargets(session, snapTargets)
        val newLock = snapResolver.resolve(hit.position, snapTargets, projector, lock, edgesEnabled)
        lock = newLock
        if (newLock == null) stabilizer.add(hit.position) else stabilizer.reset()

        val aim = newLock?.position ?: hit.position
        session.updateLive(if (session.draft.isEmpty()) null else aim)
        phase = TrackingPhase.READY
        input.reticle = if (newLock != null) ReticleStyle.LOCKED else ReticleStyle.SURFACE
        input.aim = aim
        input.aimNormal = hit.normal
        input.lock = newLock
        updateLattice(hit, nowMs)
    }

    /** A short dot-lattice flourish when the aim lands on a plane for the first time (spec §4). */
    private fun updateLattice(hit: HitCandidate, nowMs: Long) {
        val idle = session.draft.isEmpty()
        if (idle && hit.kind == HitKind.PLANE && seenPlanes.add(hit.planeId)) latticeUntilMs = nowMs + LATTICE_MS
        val remaining = latticeUntilMs - nowMs
        if (!idle || remaining <= 0) {
            input.latticeAlpha = 0f
            return
        }
        input.latticeCenter = hit.position
        input.latticeNormal = hit.normal
        input.latticeAlpha = (remaining.toFloat() / LATTICE_FADE_MS).coerceIn(0f, 1f)
    }

    private fun createAnchor(d: PlacementDecision.CreateAt): Anchor? {
        val pose = Pose.makeTranslation(d.position.x, d.position.y, d.position.z)
        val arHit = d.hit?.handle as? HitResult
        return runCatching { arHit?.trackable?.createAnchor(pose) }.getOrNull()
            ?: runCatching { arSession?.createAnchor(pose) }.getOrNull()
            ?: runCatching { arHit?.createAnchor() }.getOrNull()
    }

    private fun handled(events: List<SessionEvent>): List<SessionEvent> {
        for (e in events) {
            when (e) {
                is SessionEvent.PointRemoved -> anchors.remove(e.id)
                SessionEvent.Cleared -> anchors.clear()
                else -> Unit
            }
        }
        if (session.draft.isEmpty()) lockedPlaneId = HitCandidate.NO_PLANE
        lock = null
        return events
    }

    private fun clearAim() {
        lock = null
        currentHit = null
        heightTop = null
        stabilizer.reset()
        session.updateLive(null)
        input.reticle = ReticleStyle.HIDDEN
        input.aim = null
        input.lock = null
        input.latticeAlpha = 0f
    }

    private fun sameTarget(a: Lock?, b: Lock?): Boolean = if (a == null || b == null) a == b else a.sameTargetAs(b)

    private fun mapReason(reason: TrackingFailureReason): LimitReason? = when (reason) {
        TrackingFailureReason.NONE -> null
        TrackingFailureReason.EXCESSIVE_MOTION -> LimitReason.MOTION
        TrackingFailureReason.INSUFFICIENT_LIGHT -> LimitReason.LIGHT
        TrackingFailureReason.INSUFFICIENT_FEATURES -> LimitReason.FEATURES
        else -> LimitReason.OTHER
    }

    private companion object {
        const val NEAR = 0.01f
        const val FAR = 100f
        const val SAMPLE_RADIUS_DP = 12f
        const val LATTICE_MS = 2_000L
        const val LATTICE_FADE_MS = 600f
        val FORWARD = floatArrayOf(0f, 0f, -1f)
    }
}
```

`app/src/main/java/com/example/measureapp/ar/SnapshotCapture.kt`
```kotlin
package com.example.measureapp.ar

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Photo of the AR view with the measurement overlay composited on top. */
class SnapshotCapture(private val context: Context) {

    suspend fun captureScene(view: SurfaceView): Bitmap? {
        if (view.width == 0 || view.height == 0) return null
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        return suspendCancellableCoroutine { cont ->
            try {
                PixelCopy.request(view, bitmap, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        cont.resume(bitmap)
                    } else {
                        bitmap.recycle()
                        cont.resume(null)
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) {
                bitmap.recycle()
                cont.resume(null)
            }
        }
    }

    fun composite(scene: Bitmap, overlay: Bitmap?): Bitmap {
        if (overlay == null) return scene
        val software = if (overlay.config == Bitmap.Config.HARDWARE) overlay.copy(Bitmap.Config.ARGB_8888, false) else overlay
        val out = if (scene.isMutable) scene else scene.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(software, null, Rect(0, 0, out.width, out.height), null)
        return out
    }

    fun thumbnailJpeg(bitmap: Bitmap, targetWidth: Int = 256): ByteArray {
        val height = (bitmap.height * targetWidth.toFloat() / bitmap.width).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, height, true)
        return ByteArrayOutputStream().use { stream ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, stream)
            if (scaled !== bitmap) scaled.recycle()
            stream.toByteArray()
        }
    }

    suspend fun saveToGallery(bitmap: Bitmap): Uri? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Measure_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Measure")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        try {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }
}
```

- [ ] **Step 2: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: `BUILD SUCCESSFUL`. (New `ar/` classes coexist with the legacy `ar/*.kt` until Task 15; names don't collide.)

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/example/measureapp/ar/ArSessionSetup.kt app/src/main/java/com/example/measureapp/ar/PlaneRegistry.kt app/src/main/java/com/example/measureapp/ar/ArHitSource.kt app/src/main/java/com/example/measureapp/ar/AnchorStore.kt app/src/main/java/com/example/measureapp/ar/FrameController.kt app/src/main/java/com/example/measureapp/ar/SnapshotCapture.kt
git commit -m "Add ARCore adapters, FrameController and snapshot capture

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 15: Measure screen, activity, legacy removal and device smoke test

**Files:**
- Create: `app/src/main/java/com/example/measureapp/ui/measure/SavedMeasurementIndex.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/measure/MeasureViewModel.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/measure/OverlayRenderer.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/measure/MeasureScreen.kt`
- Create: `app/src/main/java/com/example/measureapp/ui/measure/Gates.kt`
- Replace: `app/src/main/java/com/example/measureapp/ar/MeasureActivity.kt`
- Replace: `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/themes.xml`, `app/src/main/res/values/colors.xml`, `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/java/com/example/measureapp/di/AppModule.kt` (drop calculators), `app/build.gradle.kts`, `gradle/libs.versions.toml`, `app/src/main/java/com/example/measureapp/ui/theme/Theme.kt` (drop alias)
- Delete: legacy code listed in Step 6
- Test: `app/src/test/java/com/example/measureapp/ui/measure/SavedMeasurementIndexTest.kt`

**Interfaces:**
- Consumes: everything above.
- Produces: `class SavedMeasurementIndex { onSaved(measurementId, entityId): Boolean; onReopened(measurementId): Long?; clear() }`; `enum class Feedback { LOCK, PLACE, COMPLETE, ERROR, CLEAR, COPY }`; `@HiltViewModel class MeasureViewModel` (`ui`, `feedback`, `thumbnailRequests`, `frameTick`, `controller`, `hapticsEnabled`, `soundEnabled`, `onFrame`, `onShutter`, `onUndo`, `onClear`, `onDone`, `onToolSelected`, `openOverlay`, `closeOverlay`, `onReadoutCopied`, `onThumbnailCaptured`, `onPhotoSaved`, `onCaptureFailed`, `onNewArSession`, `onSessionConfigured`, `onSessionFailed`, `setDensity`); `class OverlayRenderer(textMeasurer) { fun draw(scope: DrawScope, frame: OverlayFrame) }`; `@Composable MeasureScreen(viewModel)`, `CameraPermissionGate`, `ArCoreGate`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/ui/measure/SavedMeasurementIndexTest.kt`
```kotlin
package com.example.measureapp.ui.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedMeasurementIndexTest {

    @Test fun reopeningASavedMeasurementReturnsItsEntity() {
        val index = SavedMeasurementIndex()
        assertTrue(index.onSaved(measurementId = 1, entityId = 42))
        assertEquals(42L, index.onReopened(1))
        assertNull(index.onReopened(1))
    }

    @Test fun reopenedBeforeSaveFinishesMeansDiscardTheSave() {
        val index = SavedMeasurementIndex()
        assertNull(index.onReopened(7))
        assertFalse(index.onSaved(measurementId = 7, entityId = 99))
        assertNull(index.onReopened(7))
    }

    @Test fun clearForgetsEverything() {
        val index = SavedMeasurementIndex()
        index.onSaved(1, 2)
        index.clear()
        assertNull(index.onReopened(1))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.measure.SavedMeasurementIndexTest"`
Expected: FAIL — `Unresolved reference: SavedMeasurementIndex`.

- [ ] **Step 3: Write the view model layer**

`app/src/main/java/com/example/measureapp/ui/measure/SavedMeasurementIndex.kt`
```kotlin
package com.example.measureapp.ui.measure

/**
 * Maps finished measurements to their History rows so Undo can remove an auto-saved entry
 * (Review Focus 3), including when Undo lands before the save coroutine finishes.
 */
class SavedMeasurementIndex {
    private val entities = HashMap<Long, Long>()
    private val reopenedBeforeSave = HashSet<Long>()

    /** Records a finished save. Returns false when the measurement was already reopened: delete the row. */
    fun onSaved(measurementId: Long, entityId: Long): Boolean {
        if (reopenedBeforeSave.remove(measurementId)) return false
        entities[measurementId] = entityId
        return true
    }

    /** Returns the History row to delete, or null if the save has not finished yet. */
    fun onReopened(measurementId: Long): Long? {
        val entity = entities.remove(measurementId)
        if (entity == null) reopenedBeforeSave.add(measurementId)
        return entity
    }

    fun clear() {
        entities.clear()
        reopenedBeforeSave.clear()
    }
}
```

`app/src/main/java/com/example/measureapp/ui/measure/MeasureViewModel.kt`
```kotlin
package com.example.measureapp.ui.measure

import android.os.SystemClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.ar.FrameController
import com.example.measureapp.data.local.entities.MeasurementEntity
import com.example.measureapp.data.models.MeasurementPoint
import com.example.measureapp.data.models.MeasurementType
import com.example.measureapp.data.models.Vector3
import com.example.measureapp.data.repository.MeasurementRepository
import com.example.measureapp.data.repository.PreferencesRepository
import com.example.measureapp.data.storage.ThumbnailStore
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.HeightMeasurement
import com.example.measureapp.engine.session.LineMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.Measurement
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.ui.settings.ArDeviceStatus
import com.example.measureapp.ui.settings.DepthStatus
import com.example.measureapp.ui.toEngineUnits
import com.example.measureapp.ui.toUnitType
import com.google.ar.core.Frame
import com.google.ar.core.Session
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

enum class Feedback { LOCK, PLACE, COMPLETE, ERROR, CLEAR, COPY }

@HiltViewModel
class MeasureViewModel @Inject constructor(
    private val repository: MeasurementRepository,
    private val preferences: PreferencesRepository,
    private val thumbnails: ThumbnailStore,
    private val deviceStatus: ArDeviceStatus,
) : ViewModel() {

    private val session = MeasurementSession()
    val controller = FrameController(session)

    /** Bumped every AR frame; the overlay canvas reads it in its draw phase only. */
    val frameTick = mutableLongStateOf(0L)

    private val _ui = MutableStateFlow(MeasureUiState())
    val ui: StateFlow<MeasureUiState> = _ui.asStateFlow()

    private val _feedback = MutableSharedFlow<Feedback>(extraBufferCapacity = 16)
    val feedback: SharedFlow<Feedback> = _feedback.asSharedFlow()

    private val _thumbnailRequests = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val thumbnailRequests: SharedFlow<Long> = _thumbnailRequests.asSharedFlow()

    @Volatile var hapticsEnabled = true
        private set
    @Volatile var soundEnabled = false
        private set

    private val saved = SavedMeasurementIndex()
    private var autoSave = true
    private var units = Units.METRIC
    private var toastSeq = 0L

    init {
        viewModelScope.launch { preferences.unitType.collect { units = it.toEngineUnits(); controller.units = units; publish() } }
        viewModelScope.launch { preferences.edgeSnappingEnabled.collect { controller.edgesEnabled = it } }
        viewModelScope.launch { preferences.autoSaveEnabled.collect { autoSave = it } }
        viewModelScope.launch { preferences.hapticFeedbackEnabled.collect { hapticsEnabled = it } }
        viewModelScope.launch { preferences.soundEnabled.collect { soundEnabled = it } }
    }

    fun setDensity(density: Float) {
        controller.density = density
    }

    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int) {
        val lockChanged = controller.onFrame(arSession, frame, width, height, SystemClock.uptimeMillis())
        if (lockChanged && controller.lock != null && _ui.value.overlay == Overlay.NONE) emit(Feedback.LOCK)
        frameTick.longValue++
        publish()
    }

    fun onShutter() {
        if (_ui.value.overlay != Overlay.NONE) return
        handle(controller.place())
    }

    fun onUndo() = handle(controller.undo())
    fun onClear() = handle(controller.clear())
    fun onDone() = handle(controller.closeArea())

    fun onToolSelected(tool: ToolMode) {
        val mode = tool.toMeasureMode()
        if (mode == null) {
            openOverlay(Overlay.LEVEL)
            return
        }
        closeOverlay()
        handle(controller.setMode(mode))
    }

    fun openOverlay(overlay: Overlay) {
        _ui.update { it.copy(overlay = overlay) }
    }

    fun closeOverlay() {
        _ui.update { it.copy(overlay = Overlay.NONE) }
    }

    fun onReadoutCopied(text: String) {
        emit(Feedback.COPY)
        showToast("Copied", text)
    }

    fun onPhotoSaved() = showToast("Photo saved", "Pictures › Measure")

    fun onCaptureFailed() = emit(Feedback.ERROR)

    fun onThumbnailCaptured(entityId: Long, jpeg: ByteArray) {
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { thumbnails.write(entityId, jpeg) }
            repository.setImageUri(entityId, file.absolutePath)
        }
    }

    fun onNewArSession() {
        controller.resetForNewSession()
        saved.clear()
        publish()
    }

    fun onSessionConfigured(depthEnabled: Boolean) {
        deviceStatus.depth.value = if (depthEnabled) DepthStatus.AVAILABLE else DepthStatus.UNAVAILABLE
    }

    fun onSessionFailed(error: Exception) {
        Timber.e(error, "AR session failed")
        showToast("AR stopped working", "Close and reopen the app")
    }

    private fun handle(events: List<SessionEvent>) {
        for (e in events) {
            when (e) {
                is SessionEvent.PointAdded -> emit(Feedback.PLACE)
                is SessionEvent.Completed -> {
                    emit(Feedback.COMPLETE)
                    if (autoSave) persist(e.measurement)
                }
                is SessionEvent.Reopened -> saved.onReopened(e.measurement.id)?.let { id ->
                    viewModelScope.launch { repository.deleteById(id) }
                }
                SessionEvent.Cleared -> emit(Feedback.CLEAR)
                SessionEvent.Rejected -> emit(Feedback.ERROR)
                is SessionEvent.PointRemoved -> Unit
            }
        }
        publish()
    }

    private fun persist(m: Measurement) {
        val value = session.valueOf(m)
        val positions = m.pointIds.mapNotNull { session.position(it) }
        val (type, label) = when (m) {
            is LineMeasurement -> MeasurementType.POINT_TO_POINT to "Line"
            is HeightMeasurement -> MeasurementType.HEIGHT to "Height"
            is AreaMeasurement -> MeasurementType.AREA to "Area"
        }
        val formatted = if (m is AreaMeasurement) MeasureFormatter.area(value, units) else MeasureFormatter.distance(value, units)
        val entity = MeasurementEntity(
            type = type,
            value = value,
            unit = units.toUnitType(),
            rectangleArea = if (m is AreaMeasurement) value else null,
        )
        viewModelScope.launch {
            try {
                val entityId = repository.saveMeasurement(entity, positions.map { MeasurementPoint(Vector3(it.x, it.y, it.z)) })
                if (!saved.onSaved(m.id, entityId)) {
                    repository.deleteById(entityId)
                    return@launch
                }
                _thumbnailRequests.emit(entityId)
                showToast("Saved to History", "$label · ${formatted.text}")
            } catch (e: Exception) {
                Timber.e(e, "Saving measurement failed")
            }
        }
    }

    private fun publish() {
        val preview = session.livePreview()
        var perimeter: String? = null
        val readout = preview?.let { p ->
            val f = when (p.mode) {
                MeasureMode.AREA ->
                    if (session.draft.size >= 2) {
                        perimeter = p.perimeter?.let { MeasureFormatter.distance(it, units).text }
                        MeasureFormatter.area(p.value, units)
                    } else {
                        MeasureFormatter.distance(p.perimeter ?: 0f, units)
                    }
                else -> MeasureFormatter.distance(p.value, units)
            }
            Readout(f.value, f.unit)
        }
        val lock = controller.lock
        _ui.update {
            it.copy(
                mode = session.mode,
                phase = controller.phase,
                limitReason = controller.limitReason,
                lock = lock?.kind,
                draftSize = session.draft.size,
                readout = readout,
                perimeter = perimeter,
                hasContent = session.hasContent,
                shutterEnabled = controller.canPlace,
                shutterLocked = lock != null,
                showDone = session.mode == MeasureMode.AREA && session.draft.size >= 3,
            )
        }
    }

    private fun showToast(title: String, subtitle: String?) {
        val id = ++toastSeq
        _ui.update { it.copy(toast = ToastMessage(id, title, subtitle)) }
        viewModelScope.launch {
            delay(2_500)
            _ui.update { if (it.toast?.id == id) it.copy(toast = null) else it }
        }
    }

    private fun emit(f: Feedback) {
        _feedback.tryEmit(f)
    }
}
```

- [ ] **Step 4: Run the unit test**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.measure.SavedMeasurementIndexTest"`
Expected: PASS (3 tests).

- [ ] **Step 5: Write the renderer, screen, gates and activity**

`app/src/main/java/com/example/measureapp/ui/measure/OverlayRenderer.kt`
```kotlin
package com.example.measureapp.ui.measure

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.example.measureapp.engine.overlay.DotStyle
import com.example.measureapp.engine.overlay.LabelStyle
import com.example.measureapp.engine.overlay.LineStyle
import com.example.measureapp.engine.overlay.OverlayFrame
import com.example.measureapp.engine.overlay.ReticleStyle
import com.example.measureapp.engine.snap.LockKind
import com.example.measureapp.ui.theme.Geist
import com.example.measureapp.ui.theme.GeistMono
import com.example.measureapp.ui.theme.MeasureColors

/** Draws an [OverlayFrame] (spec §4 styling). Reuses paths and caches text layouts. */
class OverlayRenderer(private val textMeasurer: TextMeasurer) {
    private val polygonPath = Path()
    private val reticlePath = Path()
    private val layouts = object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?) = size > 128
    }
    private var effectsDensity = -1f
    private var dashLine: PathEffect? = null
    private var dashGuide: PathEffect? = null
    private var dashPlumb: PathEffect? = null
    private var dashSearch: PathEffect? = null

    private val valueStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = MeasureColors.Paper, fontFeatureSettings = "tnum")
    private val sideStyle = valueStyle.copy(fontSize = 13.sp)
    private val badgeStyle = valueStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MeasureColors.LaserInk)
    private val tickStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight.SemiBold, fontSize = 9.sp, color = MeasureColors.Paper, shadow = Shadow(Color(0x99000000), Offset(0f, 1f), 3f))
    private val chipStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 1.2.sp, color = MeasureColors.Laser)

    fun draw(scope: DrawScope, f: OverlayFrame) = with(scope) {
        ensureEffects(density)
        val dp = density
        drawPolygons(f)
        for (i in 0 until f.lineCount) drawLineShadow(f, i, dp)
        for (i in 0 until f.lineCount) drawLineStroke(f, i, dp)
        drawDots(f, dp)
        for (i in 0 until f.labelCount) drawLabel(f, i, dp)
        drawReticle(f, dp)
        if (f.aimMarkVisible) {
            val c = Offset(f.aimMark[0], f.aimMark[1])
            val arm = 6f * dp
            drawLine(MeasureColors.Paper.copy(alpha = 0.7f), Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), 1.5f * dp, StrokeCap.Round)
            drawLine(MeasureColors.Paper.copy(alpha = 0.7f), Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), 1.5f * dp, StrokeCap.Round)
        }
    }

    private fun ensureEffects(d: Float) {
        if (d == effectsDensity) return
        effectsDensity = d
        dashLine = PathEffect.dashPathEffect(floatArrayOf(6f * d, 5f * d))
        dashGuide = PathEffect.dashPathEffect(floatArrayOf(7f * d, 5f * d))
        dashPlumb = PathEffect.dashPathEffect(floatArrayOf(3f * d, 5f * d))
        dashSearch = PathEffect.dashPathEffect(floatArrayOf(4f * d, 6f * d))
    }

    private fun DrawScope.drawPolygons(f: OverlayFrame) {
        for (p in 0 until f.polygonCount) {
            polygonPath.reset()
            val start = f.polygonStart[p]
            for (k in 0 until f.polygonSize[p]) {
                val x = f.polygonXY[(start + k) * 2]
                val y = f.polygonXY[(start + k) * 2 + 1]
                if (k == 0) polygonPath.moveTo(x, y) else polygonPath.lineTo(x, y)
            }
            polygonPath.close()
            drawPath(polygonPath, MeasureColors.Laser.copy(alpha = 0.14f))
        }
    }

    private fun DrawScope.drawLineShadow(f: OverlayFrame, i: Int, dp: Float) {
        val style = f.lineStyle[i] ?: return
        val width = when (style) {
            LineStyle.TICK -> 3f
            LineStyle.PLUMB -> return
            else -> 4.5f
        } * dp
        val alpha = if (style == LineStyle.CLOSING || style == LineStyle.TICK) 0.3f else 0.38f
        drawLine(Color.Black.copy(alpha = alpha), Offset(f.lineXY[i * 4], f.lineXY[i * 4 + 1]), Offset(f.lineXY[i * 4 + 2], f.lineXY[i * 4 + 3]), width, StrokeCap.Round)
    }

    private fun DrawScope.drawLineStroke(f: OverlayFrame, i: Int, dp: Float) {
        val style = f.lineStyle[i] ?: return
        val (color, width, effect) = when (style) {
            LineStyle.MEASURED, LineStyle.LEVEL_BAR -> Triple(MeasureColors.Paper, 2f, null)
            LineStyle.LIVE -> Triple(MeasureColors.Paper.copy(alpha = 0.92f), 2f, null)
            LineStyle.CLOSING -> Triple(MeasureColors.Paper.copy(alpha = 0.85f), 2f, dashLine)
            LineStyle.GUIDE -> Triple(MeasureColors.Laser, 2f, dashGuide)
            LineStyle.TICK -> Triple(MeasureColors.Paper, 1.4f, null)
            LineStyle.PLUMB -> Triple(MeasureColors.Paper.copy(alpha = 0.55f), 1.5f, dashPlumb)
        }
        drawLine(color, Offset(f.lineXY[i * 4], f.lineXY[i * 4 + 1]), Offset(f.lineXY[i * 4 + 2], f.lineXY[i * 4 + 3]), width * dp, StrokeCap.Round, effect)
    }

    private fun DrawScope.drawDots(f: OverlayFrame, dp: Float) {
        for (i in 0 until f.dotCount) {
            val c = Offset(f.dotXY[i * 2], f.dotXY[i * 2 + 1])
            when (f.dotStyle[i]) {
                DotStyle.ENDPOINT -> {
                    drawCircle(MeasureColors.Paper, f.dotRadius[i], c)
                    drawCircle(Color.Black.copy(alpha = 0.45f), f.dotRadius[i], c, style = Stroke(1.5f * dp))
                }
                DotStyle.LATTICE -> drawCircle(MeasureColors.Paper.copy(alpha = f.dotAlpha[i].coerceIn(0f, 1f)), f.dotRadius[i], c)
                null -> Unit
            }
        }
    }

    private fun DrawScope.drawLabel(f: OverlayFrame, i: Int, dp: Float) {
        val style = f.labelStyle[i] ?: return
        val value = f.labelValue[i] ?: return
        val unit = f.labelUnit[i].orEmpty()
        val layout = layout(style, value, unit)
        val x = f.labelXY[i * 2]
        val y = f.labelXY[i * 2 + 1]
        if (style == LabelStyle.TICK_NUMBER) {
            drawText(layout, topLeft = Offset(x - layout.size.width / 2f, y - layout.size.height / 2f))
            return
        }
        val padH = (if (style == LabelStyle.AREA_BADGE) 13f else if (style == LabelStyle.SIDE_VALUE) 9f else 11f) * dp
        val padV = (if (style == LabelStyle.SIDE_VALUE) 4f else 5f) * dp
        val w = layout.size.width + padH * 2
        val h = layout.size.height + padV * 2
        val topLeft = Offset(x - w / 2f, y - h / 2f)
        val bg = when (style) {
            LabelStyle.AREA_BADGE -> MeasureColors.Laser
            LabelStyle.LIVE_VALUE -> MeasureColors.LabelGlass.copy(alpha = 0.66f)
            else -> MeasureColors.LabelGlass
        }
        drawRoundRect(bg, topLeft, Size(w, h), CornerRadius(h / 2f))
        if (style != LabelStyle.AREA_BADGE) {
            drawRoundRect(MeasureColors.GlassBorder, topLeft, Size(w, h), CornerRadius(h / 2f), style = Stroke(1f * dp))
        }
        drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
    }

    private fun layout(style: LabelStyle, value: String, unit: String): TextLayoutResult {
        val key = "${style.ordinal}|$value|$unit"
        layouts[key]?.let { return it }
        val base = when (style) {
            LabelStyle.SIDE_VALUE -> sideStyle
            LabelStyle.AREA_BADGE -> badgeStyle
            LabelStyle.TICK_NUMBER -> tickStyle
            else -> valueStyle
        }
        val text: AnnotatedString = buildAnnotatedString {
            append(value)
            if (unit.isNotEmpty()) {
                withStyle(
                    SpanStyle(
                        fontSize = if (style == LabelStyle.SIDE_VALUE) 11.sp else 12.sp,
                        fontWeight = if (style == LabelStyle.AREA_BADGE) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (style == LabelStyle.AREA_BADGE) MeasureColors.LaserInk else MeasureColors.Paper.copy(alpha = 0.68f),
                    ),
                ) { append(" $unit") }
            }
        }
        return textMeasurer.measure(text, base).also { layouts[key] = it }
    }

    private fun DrawScope.drawReticle(f: OverlayFrame, dp: Float) {
        val center = Offset(f.reticleCenter[0], f.reticleCenter[1])
        when (f.reticleStyle) {
            ReticleStyle.HIDDEN -> return
            ReticleStyle.SEARCHING -> {
                drawCircle(Color.Black.copy(alpha = 0.25f), f.reticleRadiusPx, center, style = Stroke(4f * dp))
                drawCircle(MeasureColors.Paper.copy(alpha = 0.7f), f.reticleRadiusPx, center, style = Stroke(2f * dp, pathEffect = dashSearch))
                return
            }
            ReticleStyle.SURFACE, ReticleStyle.LOCKED -> Unit
        }
        if (f.reticlePointCount < 3) return
        reticlePath.reset()
        for (k in 0 until f.reticlePointCount) {
            val x = f.reticleXY[k * 2]
            val y = f.reticleXY[k * 2 + 1]
            if (k == 0) reticlePath.moveTo(x, y) else reticlePath.lineTo(x, y)
        }
        reticlePath.close()
        if (f.reticleStyle == ReticleStyle.SURFACE) {
            drawPath(reticlePath, Color.Black.copy(alpha = 0.32f), style = Stroke(4.5f * dp, join = StrokeJoin.Round))
            drawPath(reticlePath, MeasureColors.Paper, style = Stroke(2f * dp, join = StrokeJoin.Round))
            for (t in 0 until f.reticleTickCount) {
                val a = Offset(f.reticleTicks[t * 4], f.reticleTicks[t * 4 + 1])
                val b = Offset(f.reticleTicks[t * 4 + 2], f.reticleTicks[t * 4 + 3])
                drawLine(Color.Black.copy(alpha = 0.32f), a, b, 4f * dp, StrokeCap.Round)
                drawLine(MeasureColors.Paper, a, b, 2f * dp, StrokeCap.Round)
            }
            drawCircle(MeasureColors.Paper, 2.8f * dp, center)
        } else {
            drawPath(reticlePath, MeasureColors.Laser.copy(alpha = 0.22f))
            drawPath(reticlePath, MeasureColors.Laser, style = Stroke(2.5f * dp, join = StrokeJoin.Round))
            drawCircle(MeasureColors.Laser, 3.4f * dp, center)
            drawCircle(MeasureColors.LaserInk, 3.4f * dp, center, style = Stroke(1f * dp))
            f.lockKind?.let { drawChip(it, center, dp) }
        }
    }

    private fun DrawScope.drawChip(kind: LockKind, center: Offset, dp: Float) {
        val label = when (kind) {
            LockKind.CORNER -> "CORNER"
            LockKind.EDGE -> "EDGE"
            LockKind.POINT -> "POINT"
            LockKind.CLOSE -> "CLOSE"
        }
        val layout = layouts.getOrPut("chip|$label") { textMeasurer.measure(label, chipStyle) }
        val padH = 8f * dp
        val padV = 4f * dp
        val w = layout.size.width + padH * 2
        val h = layout.size.height + padV * 2
        val topLeft = Offset(center.x - w / 2f, center.y + 22f * dp)
        drawRoundRect(MeasureColors.LaserGlass, topLeft, Size(w, h), CornerRadius(6f * dp))
        drawRoundRect(MeasureColors.Laser.copy(alpha = 0.45f), topLeft, Size(w, h), CornerRadius(6f * dp), style = Stroke(1f * dp))
        drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
    }
}
```

`app/src/main/java/com/example/measureapp/ui/measure/Gates.kt`
```kotlin
package com.example.measureapp.ui.measure

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import com.google.ar.core.ArCoreApk
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException

/** Shows [content] only with camera permission; otherwise an explainer (spec §10). */
@Composable
fun CameraPermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var hasPermission by remember { mutableStateOf(granted()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission && !asked) launcher.launch(Manifest.permission.CAMERA)
    }
    LifecycleResumeEffect(Unit) {
        hasPermission = granted()
        onPauseOrDispose { }
    }
    if (hasPermission) {
        content()
    } else {
        val permanentlyDenied = asked && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
        Explainer(
            icon = Icons.Rounded.PhotoCamera,
            title = "Camera access needed",
            body = "Measure uses the camera to see surfaces. Nothing leaves your phone.",
            action = if (permanentlyDenied) "Open settings" else "Allow camera",
            onAction = {
                if (permanentlyDenied) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } else {
                    launcher.launch(Manifest.permission.CAMERA)
                }
            },
        )
    }
}

private enum class ArCoreState { CHECKING, READY, DECLINED, UNSUPPORTED }

/** Makes sure Google Play Services for AR is installed and current before AR starts. */
@Composable
fun ArCoreGate(content: @Composable () -> Unit) {
    val activity = LocalActivity.current
    var state by remember { mutableStateOf(ArCoreState.CHECKING) }
    var userRequestedInstall by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        if (state != ArCoreState.READY && activity != null) {
            state = try {
                when (ArCoreApk.getInstance().requestInstall(activity, userRequestedInstall)) {
                    ArCoreApk.InstallStatus.INSTALLED -> ArCoreState.READY
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                        userRequestedInstall = false
                        ArCoreState.CHECKING
                    }
                }
            } catch (e: UnavailableUserDeclinedInstallationException) {
                ArCoreState.DECLINED
            } catch (e: Exception) {
                ArCoreState.UNSUPPORTED
            }
        }
        onPauseOrDispose { }
    }
    when (state) {
        ArCoreState.READY -> content()
        ArCoreState.CHECKING -> Box(Modifier.fillMaxSize().background(MeasureColors.Ink950))
        ArCoreState.DECLINED, ArCoreState.UNSUPPORTED -> Explainer(
            icon = Icons.Rounded.ViewInAr,
            title = if (state == ArCoreState.DECLINED) "Google Play Services for AR is needed" else "This phone can't run AR",
            body = "Measure needs Google Play Services for AR to track surfaces.",
            action = "Install Google Play Services for AR",
            onAction = {
                userRequestedInstall = true
                state = ArCoreState.CHECKING
                activity?.let {
                    runCatching { ArCoreApk.getInstance().requestInstall(it, true) }
                }
            },
        )
    }
}

@Composable
private fun Explainer(icon: ImageVector, title: String, body: String, action: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950).padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MeasureColors.Ink900), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(title, style = MeasureType.Headline, color = MeasureColors.Paper, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(body, style = MeasureType.Body, color = MeasureColors.Mist, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Text(
                action,
                style = MeasureType.Title,
                color = MeasureColors.LaserInk,
                modifier = Modifier
                    .clip(RoundedCornerShape(26.dp))
                    .background(MeasureColors.Laser)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 22.dp, vertical = 15.dp),
            )
        }
    }
}
```

`app/src/main/java/com/example/measureapp/ui/measure/MeasureScreen.kt`
```kotlin
package com.example.measureapp.ui.measure

import android.content.Intent
import android.media.MediaActionSound
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.ar.ArSessionSetup
import com.example.measureapp.ar.SnapshotCapture
import com.example.measureapp.engine.overlay.OverlayFrames
import com.example.measureapp.ui.components.CoachCard
import com.example.measureapp.ui.components.GlassIconButton
import com.example.measureapp.ui.components.GlassTextButton
import com.example.measureapp.ui.components.LaserCircleButton
import com.example.measureapp.ui.components.ModeSwitcher
import com.example.measureapp.ui.components.Shutter
import com.example.measureapp.ui.components.StatusCapsule
import com.example.measureapp.ui.components.ToastPill
import com.example.measureapp.ui.history.HistoryScreen
import com.example.measureapp.ui.level.LevelScreen
import com.example.measureapp.ui.settings.SettingsScreen
import com.example.measureapp.ui.theme.MeasureColors
import com.google.ar.core.Config
import io.github.sceneview.ar.ARSceneView
import kotlinx.coroutines.launch

@Composable
fun MeasureScreen(viewModel: MeasureViewModel) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val overlayLayer = rememberGraphicsLayer()
    val capture = remember { SnapshotCapture(context.applicationContext) }
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var sceneView by remember { mutableStateOf<ARSceneView?>(null) }
    val density = LocalDensity.current.density
    LaunchedEffect(density) { viewModel.setDensity(density) }

    FeedbackEffect(viewModel, view)
    LaunchedEffect(viewModel, sceneView) {
        val sv = sceneView ?: return@LaunchedEffect
        viewModel.thumbnailRequests.collect { entityId ->
            val scene = capture.captureScene(sv) ?: return@collect
            val overlay = runCatching { overlayLayer.toImageBitmap().asAndroidBitmap() }.getOrNull()
            viewModel.onThumbnailCaptured(entityId, capture.thumbnailJpeg(capture.composite(scene, overlay)))
        }
    }

    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950)) {
        ArViewport(viewModel) { sceneView = it }
        if (ui.overlay == Overlay.NONE) {
            OverlayCanvas(viewModel.controller.frames, viewModel.frameTick, overlayLayer)
            MeasureChrome(
                ui = ui,
                onSettings = { viewModel.openOverlay(Overlay.SETTINGS) },
                onUndo = viewModel::onUndo,
                onClear = viewModel::onClear,
                onReadoutClick = { text ->
                    clipboard.setText(AnnotatedString(text))
                    viewModel.onReadoutCopied(text)
                },
                onTool = viewModel::onToolSelected,
                onHistory = { viewModel.openOverlay(Overlay.HISTORY) },
                onShutter = viewModel::onShutter,
                onDone = viewModel::onDone,
                onCapture = {
                    scope.launch {
                        val sv = sceneView
                        val scene = sv?.let { capture.captureScene(it) }
                        if (scene == null) {
                            viewModel.onCaptureFailed()
                            return@launch
                        }
                        val overlay = runCatching { overlayLayer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                        val uri = capture.saveToGallery(capture.composite(scene, overlay))
                        if (uri == null) {
                            viewModel.onCaptureFailed()
                            return@launch
                        }
                        viewModel.onPhotoSaved()
                        val share = Intent(Intent.ACTION_SEND)
                            .setType("image/jpeg")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(share, "Share measurement"))
                    }
                },
            )
        }
        OverlayHost(visible = ui.overlay == Overlay.HISTORY) { HistoryScreen(onBack = viewModel::closeOverlay) }
        OverlayHost(visible = ui.overlay == Overlay.SETTINGS) { SettingsScreen(onBack = viewModel::closeOverlay) }
        OverlayHost(visible = ui.overlay == Overlay.LEVEL) {
            LevelScreen(onToolSelected = viewModel::onToolSelected, onSettings = { viewModel.openOverlay(Overlay.SETTINGS) })
        }
    }
    BackHandler(enabled = ui.overlay != Overlay.NONE) { viewModel.closeOverlay() }
}

@Composable
private fun OverlayHost(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 16 },
        exit = fadeOut() + slideOutVertically { it / 16 },
    ) { content() }
}

@Composable
private fun ArViewport(viewModel: MeasureViewModel, onCreated: (ARSceneView) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            lateinit var sceneView: ARSceneView
            sceneView = ARSceneView(
                context = ctx,
                sessionCameraConfig = ArSessionSetup::chooseCameraConfig,
                sessionConfiguration = { session, config ->
                    ArSessionSetup.configure(session, config)
                    viewModel.onSessionConfigured(config.depthMode == Config.DepthMode.AUTOMATIC)
                },
                onSessionUpdated = { session, frame -> viewModel.onFrame(session, frame, sceneView.width, sceneView.height) },
            )
            sceneView.lifecycle = lifecycle
            sceneView.planeRenderer.isEnabled = false
            sceneView.onSessionFailed = { e -> viewModel.onSessionFailed(e) }
            viewModel.onNewArSession()
            onCreated(sceneView)
            sceneView
        },
    )
}

@Composable
private fun OverlayCanvas(frames: OverlayFrames, tick: MutableLongState, layer: GraphicsLayer) {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val renderer = remember(measurer) { OverlayRenderer(measurer) }
    Spacer(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                tick.longValue // redraw every AR frame without recomposing
                layer.record { renderer.draw(this, frames.front) }
                drawLayer(layer)
            },
    )
}

@Composable
private fun MeasureChrome(
    ui: MeasureUiState,
    onSettings: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onReadoutClick: (String) -> Unit,
    onTool: (ToolMode) -> Unit,
    onHistory: () -> Unit,
    onShutter: () -> Unit,
    onDone: () -> Unit,
    onCapture: () -> Unit,
) {
    val copy = StatusCopyBuilder.build(ui)
    var lastToast by remember { mutableStateOf(ui.toast) }
    LaunchedEffect(ui.toast) { if (ui.toast != null) lastToast = ui.toast }

    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(Icons.Rounded.Tune, "Settings", onSettings)
            if (ui.hasContent) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconButton(Icons.AutoMirrored.Rounded.Undo, "Undo last point", onUndo)
                    GlassTextButton("Clear", onClear)
                }
            }
        }

        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusCapsule(copy, onReadoutClick = { onReadoutClick(copy.title) })
            AnimatedVisibility(visible = ui.toast != null, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut()) {
                (ui.toast ?: lastToast)?.let { ToastPill(it.title, it.subtitle) }
            }
        }

        if (ui.showCoach) {
            CoachCard(
                "Sweep slowly across a table or the floor. Wood, fabric and tiles work best.",
                Icons.Rounded.PhoneAndroid,
                Modifier.align(Alignment.Center).padding(top = 160.dp),
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ModeSwitcher(selected = ui.toolMode, onSelect = onTool)
            Spacer(Modifier.height(26.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(Icons.AutoMirrored.Rounded.FormatListBulleted, "History", onHistory, size = 52.dp)
                Shutter(enabled = ui.shutterEnabled, locked = ui.shutterLocked, onClick = onShutter)
                if (ui.showDone) {
                    LaserCircleButton(contentDescription = "Finish shape", onClick = onDone)
                } else {
                    GlassIconButton(Icons.Rounded.PhotoCamera, "Save photo", onCapture, size = 52.dp)
                }
            }
        }
    }
}

@Composable
private fun FeedbackEffect(viewModel: MeasureViewModel, view: View) {
    val sound = remember { MediaActionSound().apply { load(MediaActionSound.FOCUS_COMPLETE) } }
    DisposableEffect(Unit) { onDispose { sound.release() } }
    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { f ->
            if (viewModel.hapticsEnabled) {
                view.performHapticFeedback(
                    when (f) {
                        Feedback.LOCK -> HapticFeedbackConstants.CLOCK_TICK
                        Feedback.PLACE -> HapticFeedbackConstants.VIRTUAL_KEY
                        Feedback.COMPLETE -> HapticFeedbackConstants.CONFIRM
                        Feedback.ERROR -> HapticFeedbackConstants.REJECT
                        Feedback.CLEAR -> HapticFeedbackConstants.LONG_PRESS
                        Feedback.COPY -> HapticFeedbackConstants.CONTEXT_CLICK
                    },
                )
            }
            if (viewModel.soundEnabled && f == Feedback.PLACE) sound.play(MediaActionSound.FOCUS_COMPLETE)
        }
    }
}
```

`app/src/main/java/com/example/measureapp/ar/MeasureActivity.kt`
```kotlin
package com.example.measureapp.ar

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.measureapp.ui.measure.ArCoreGate
import com.example.measureapp.ui.measure.CameraPermissionGate
import com.example.measureapp.ui.measure.MeasureScreen
import com.example.measureapp.ui.theme.MeasureTheme
import dagger.hilt.android.AndroidEntryPoint

/** The only activity: camera-first measuring, with History/Settings/Level as overlays (spec §3). */
@AndroidEntryPoint
class MeasureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            MeasureTheme {
                CameraPermissionGate {
                    ArCoreGate {
                        MeasureScreen(hiltViewModel())
                    }
                }
            }
        }
    }
}
```

`app/src/main/AndroidManifest.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <uses-permission android:name="android.permission.CAMERA"
        tools:ignore="PermissionImpliesUnsupportedChromeOsHardware" />
    <uses-permission android:name="android.permission.VIBRATE" />
    <uses-feature android:name="android.hardware.camera.ar" android:required="true" />
    <uses-feature android:name="android.hardware.camera" android:required="false" />

    <application
        android:name=".di.MeasureApplication"
        android:allowBackup="true"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:fullBackupContent="@xml/backup_rules"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:theme="@style/Theme.MeasureApp">

        <meta-data android:name="com.google.ar.core" android:value="required" tools:replace="android:value" />

        <!-- Single activity, camera first (spec §3). configChanges keeps the ARCore session and
             its anchors alive across theme/size changes instead of recreating the activity. -->
        <activity
            android:name=".ar.MeasureActivity"
            android:exported="true"
            android:screenOrientation="portrait"
            android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboard|keyboardHidden|navigation|uiMode|density|fontScale|locale|layoutDirection"
            android:theme="@style/Theme.MeasureApp">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>

</manifest>
```

`app/src/main/res/values/themes.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.MeasureApp" parent="android:Theme.Material.NoActionBar">
        <item name="android:windowBackground">@color/ink_950</item>
        <item name="android:windowLightStatusBar">false</item>
    </style>
</resources>
```

`app/src/main/res/values/colors.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ink_950">#FF0B0C0E</color>
    <color name="laser">#FF3EF0C1</color>
</resources>
```

`app/src/main/res/values/strings.xml`
```xml
<resources>
    <string name="app_name">MeasureApp</string>
</resources>
```

- [ ] **Step 6: Remove legacy code, resources and dependencies**

Run:
```bash
cd app/src/main/java/com/example/measureapp
git rm -q MainActivity.kt
git rm -rq navigation viewmodel domain ui/screens level permissions ar/helpers util utils
git rm -q ar/AnchorManager.kt ar/ArCoreSessionManager.kt ar/ArSessionManager.kt ar/ArSurfaceView.kt ar/BackgroundRenderer.kt ar/DepthEdgeSnapper.kt ar/HitTestManager.kt ar/MeasurementCapture.kt ar/MeasurementManager.kt ar/OverlayView.kt ar/PlaneDetector.kt ar/PlaneRenderer.kt ar/PointRenderer.kt ar/RectangleDetector.kt ar/SimpleArRenderer.kt
cd ../../../../res
git rm -rq layout
git rm -q drawable/bg_measure_panel.xml drawable/bottom_gradient.xml drawable/center_circle.xml drawable/circle_button.xml drawable/ic_check.xml drawable/ic_delete.xml drawable/ic_plus.xml drawable/ic_undo.xml drawable/inner_circle_bg.xml drawable/reticle_ring.xml drawable/rounded_background.xml drawable/rounded_corner.xml drawable/segment_selected.xml drawable/shutter_inner.xml drawable/shutter_ring.xml
cd /Users/aseemgogte/AndroidStudioProjects/MeasureApp
```
If `git rm` reports a path as not matching (already removed or never existed), drop that path from the command and continue.

In `di/AppModule.kt`: delete the two calculator providers and their imports (`DistanceCalculator`, `AreaCalculator`).

In `ui/theme/Theme.kt`: delete the deprecated `MeasureAppTheme` alias.

In `app/build.gradle.kts` `dependencies { }`: delete the lines for `libs.androidx.lifecycle.livedata.ktx`, the three `libs.androidx.camera.*`, `libs.accompanist.permissions`, `libs.accompanist.systemuicontroller`, `"com.google.android.material:material:1.12.0"`, and `"androidx.cardview:cardview:1.0.0"` (with its comment).

In `gradle/libs.versions.toml`: delete the `camerax`, `accompanist`, `tensorflowLite`, `opencv` and `material` versions and the library entries that use them (`accompanist-*`, `androidx-camera-*`, `tensorflow-lite*`, `opencv`, `material`), plus `androidx-lifecycle-livedata-ktx`.

Then check that nothing still refers to the removed code:

Run: `grep -rnE "MeasurementManager|OverlayView|DepthEdgeSnapper|RectangleDetector|AppNavigation|MainActivity|viewmodel\.|domain\.|util\.|utils\.|R\.layout|cardview|accompanist|camera\.view" app/src/main --include=*.kt --include=*.xml`
Expected: no output.

- [ ] **Step 7: Full build and tests**

Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
Expected: `BUILD SUCCESSFUL`; all unit tests pass; lint reports no errors (warnings allowed).

- [ ] **Step 8: Commit**

```bash
git add -A app/src gradle/libs.versions.toml app/build.gradle.kts
git commit -m "Rebuild the AR screen in Compose and remove the legacy shell

Single camera-first MeasureActivity with the new overlay renderer, chrome,
History/Settings/Level overlays, permission and ARCore gates. Removes the
legacy activity, tab shell, View-based overlay, old managers and unused
dependencies.

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

- [ ] **Step 9: 📱 Device smoke test (S25 Ultra over adb)**

Run:
```bash
./gradlew :app:installDebug
adb logcat -c
adb shell am start -n com.example.measureapp/.ar.MeasureActivity
```
Then, with the owner holding the phone over a desk:
1. Screenshot (`adb exec-out screencap -p > smoke-1.png`): the status capsule reads "Finding surfaces", then "Aim at a starting point" once a plane is found; the reticle lies flat on the desk; a brief dot lattice appears.
2. Tap the shutter twice (via `adb shell input tap <x> <y>` at the shutter centre, or by hand) across a known edge, e.g. the A5 notebook width: a finished line with an endpoint at each end, a label, and ruler ticks when close; toast "Saved to History · Line · 14.8 cm".
3. Undo: the line reopens and the live end follows the reticle; History no longer contains it.
4. Area mode: three corners, then aim back at the first; the `CLOSE` chip appears and the shutter turns Laser; tap: area badge plus side labels.
5. Height mode: tap the base of a box, aim at its top, tap: a vertical line with a height label.
6. Open History, Settings and Level, then return each time: tracking does not drop (the capsule never shows "Finding surfaces") and placed lines stay put.
7. Check logs: `adb logcat -d | grep -E "FATAL|AndroidRuntime|MeasureApp"` shows no crashes.

Expected: all seven pass. Anything that fails gets fixed with `superpowers:systematic-debugging` before Plan 2 starts.

---

## Self-review notes (plan author)

- **Spec coverage (phases 1–2):** §3 single activity + overlays → Task 15. §4 tokens/type/primitives → Tasks 8, 9, 15 (renderer). §5 interaction model → Tasks 5, 7, 14, 15. §6 invariants → Tasks 3 (6.1–6.3), 7 (6.4–6.5), 4 (6.6), 1/5 (6.7). §6.8–6.9 (ML) → Plan 2. §7.1 packages → this plan's file map. §7.2 data flow and allocation rules → Tasks 6–8, 14. §7.3/7.5/7.6 → Plan 2. §7.4 snapping → Task 7. §8 data → Task 10. §9 deletions → Task 15. §10 error states → Task 15 (gates, limited tracking copy, session failure toast); depth-unavailable and thermal → Plan 2. §11 testing → every task + the device step.
- **Interfaces:** names used across tasks were checked against their defining task (`FrameController.frames/controller.lock/canPlace`, `SnapTargetsBuilder.addSessionTargets`, `OverlayFrame.countLines`, `MeasureUiState.toolMode/showCoach`, `ToolMode.toMeasureMode`, `UnitType.toEngineUnits`, `Units.toUnitType`).
- **Review Focus items:** 1 → `OverlayBuilderTest.lineCrossingBehindCameraIsClipped`; 2 → `MeasureFormatterTest.metricBoundariesPromote`/`area`; 3 → `SavedMeasurementIndexTest`; 4 → `PlacementPlannerTest.rejectsWhenNotTrackingOrNoSurface` + `MeasurementSessionTest.zeroLengthLinesAreRejected`; 5 → `onShutter` guard + smoke step 6.
