# MeasureApp Redesign — Plan 2: Perception, ML, Rectangles, Thermal, Polish

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add the accuracy layer on top of Plan 1: physical edge and corner locks from camera-image lines lifted to 3D with depth or plane geometry, temporal confirmation, image-based rectangle detection, the ML features ported onto a single camera-image hub, a thermal governor, and release polish.

**Architecture:** All perception maths is pure Kotlin in `engine/perception` and runs on a single background thread (`PerceptionWorker`) over a preallocated `PerceptionSnapshot` copied on the GL thread (Y window, depth window, camera matrices, image→view mapping, plane hint). Results are 3D lines/corners that `EdgeTracker` confirms over time before they become snap targets (`SnapTargets.addEdge/addCorner`, already consumed by `SnapResolver` from Plan 1). `CameraImageHub` acquires at most one CPU image per frame and shares it between the edge copy and ML Kit.

**Tech Stack:** Kotlin 2.2.20, ARCore 1.50 API via SceneView 2.3.0, ML Kit (pose 18.0.0-beta5, object 17.0.2, labeling 17.0.9), JUnit4.

**Spec:** `docs/superpowers/specs/2026-10-04-measureapp-redesign-design.md` — §6.8–6.9, §7.2 (allocation rules), §7.3, §7.5, §7.6, §10, §11, §12 phases 3–6. Plan 1: `docs/superpowers/plans/2026-10-04-measureapp-redesign-core.md`.

## Global Constraints

- Everything in `com.example.measureapp.engine` stays free of `android.*`/`com.google.ar.*` and is unit-tested on the JVM.
- **PerceptionWorker: zero steady-state allocation** — buffers allocated once; no `List`, data class, boxing or capturing lambda per analysis (spec §7.2). Verified by `ThreadMXBean` allocation tests.
- At most **one** `acquireCameraImage()` per frame; ML Kit gets the `YUV_420_888` `Image` directly via `InputImage.fromMediaImage`; at most **one** ML inference in flight (spec §7.2, review change 3).
- Depth comes from `acquireDepthImage16Bits()` (16-bit millimetres, sensor-aligned with the CPU image); ARCore `DepthPoint` hit results stay a secondary signal (spec §2).
- Thermal levels per spec §7.6 table; ARCore tracking and rendering are never throttled.
- While a full-screen overlay is open, perception, ML and rectangle finding are paused (spec §3).
- ML Kit versions stay pinned together (CLAUDE.md gotcha). SceneView stays 2.3.0. kapt only.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. **Depth bleed at an occluding edge** (the 160×90 map smears across the drop-off): the lift must use the flat foreground surface or drop the line, never the slope. → `EdgeAnalyzerTest.bleedRampWalksInwardToFlatForeground` and `...neverFlatDropsTheLine` (Task 3).
2. **Edges that only appear for one analysis** (noise, specular glints) must never become lock targets. → `EdgeTrackerTest.singleSightingIsNotConfirmed` (Task 4).
3. **Thermal status dropping straight from CRITICAL to NONE** must step back one level at a time, not jump. → `ThermalPolicyTest.recoversOneLevelAtATime` (Task 5).
4. **A trapezoid that is not a rectangle in 3D** (e.g. a skewed book on a tilted surface edge) must not be offered as a rectangle. → `QuadFinderTest.nonRectangularQuadIsRejected` (Task 6).
5. **Overlay opened mid-measurement**: perception/ML pause and resume without stale results locking the reticle onto old edges. → `EdgeTracker.clear()` on pause + device step 10.4.

---
### Task 1: Matrix inverse and screen-ray unprojection

**Files:**
- Modify: `app/src/main/java/com/example/measureapp/engine/overlay/Mat4.kt` (add `invert`, `unprojectRay`)
- Modify: `app/src/main/java/com/example/measureapp/engine/overlay/ScreenProjector.kt` (keep inverse VP; add `unproject`, `copyInverseViewProjection`, `cameraForward`)
- Test: `app/src/test/java/com/example/measureapp/engine/overlay/UnprojectTest.kt`

**Interfaces:**
- Produces: `Mat4.invert(out, m): Boolean`; `Mat4.unprojectRay(invVp, width, height, sx, sy, out6): Boolean` (out = origin xyz on the near plane, unit direction xyz); `ScreenProjector.unproject(sx, sy, out6)`, `copyInverseViewProjection(out16)`, `cameraForward(out3)`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/overlay/UnprojectTest.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UnprojectTest {
    private val projector = ScreenProjector()
    private val ray = FloatArray(6)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun invertTimesOriginalIsIdentity() {
        val m = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        val inv = FloatArray(16)
        assertTrue(Mat4.invert(inv, m))
        val product = FloatArray(16)
        Mat4.multiply(product, m, inv)
        val identity = FloatArray(16).also { Mat4.identity(it) }
        for (i in 0 until 16) assertEquals(identity[i], product[i], 1e-4f)
    }

    @Test fun centreRayLooksDownMinusZ() {
        assertTrue(projector.unproject(500f, 1000f, ray))
        assertEquals(0f, ray[3], 1e-5f)
        assertEquals(0f, ray[4], 1e-5f)
        assertEquals(-1f, ray[5], 1e-5f)
    }

    @Test fun unprojectThenProjectRoundTrips() {
        projector.unproject(300f, 700f, ray)
        val t = (-2f - ray[2]) / ray[5]
        val p = Vec3(ray[0] + ray[3] * t, ray[1] + ray[4] * t, ray[2] + ray[5] * t)
        val px = FloatArray(2)
        assertTrue(projector.project(p, px))
        assertEquals(300f, px[0], 1e-2f)
        assertEquals(700f, px[1], 1e-2f)
    }

    @Test fun cameraForwardFromViewMatrix() {
        val f = FloatArray(3)
        projector.cameraForward(f)
        assertEquals(-1f, f[2], 1e-6f)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.UnprojectTest"`
Expected: FAIL — `Unresolved reference: invert` / `unproject`.

- [ ] **Step 3: Write the implementation**

Append inside `object Mat4` in `Mat4.kt`:
```kotlin
    /** General 4×4 inverse (cofactor expansion). Returns false for a singular matrix. */
    fun invert(out: FloatArray, m: FloatArray): Boolean {
        val i0 = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        val i4 = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        val i8 = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        val i12 = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        val det = m[0] * i0 + m[1] * i4 + m[2] * i8 + m[3] * i12
        if (kotlin.math.abs(det) < 1e-12f) return false
        val i1 = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        val i5 = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        val i9 = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        val i13 = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        val i2 = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        val i6 = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        val i10 = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        val i14 = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        val i3 = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        val i7 = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        val i11 = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        val i15 = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        val s = 1f / det
        out[0] = i0 * s; out[1] = i1 * s; out[2] = i2 * s; out[3] = i3 * s
        out[4] = i4 * s; out[5] = i5 * s; out[6] = i6 * s; out[7] = i7 * s
        out[8] = i8 * s; out[9] = i9 * s; out[10] = i10 * s; out[11] = i11 * s
        out[12] = i12 * s; out[13] = i13 * s; out[14] = i14 * s; out[15] = i15 * s
        return true
    }

    /**
     * Ray through screen pixel (sx, sy) for an inverse view-projection matrix: out[0..2] = point
     * on the near plane, out[3..5] = unit direction. Allocation-free.
     */
    fun unprojectRay(invVp: FloatArray, width: Float, height: Float, sx: Float, sy: Float, out: FloatArray): Boolean {
        if (width <= 0f || height <= 0f) return false
        val nx = 2f * sx / width - 1f
        val ny = 1f - 2f * sy / height
        val nearW = invVp[3] * nx + invVp[7] * ny - invVp[11] + invVp[15]
        val farW = invVp[3] * nx + invVp[7] * ny + invVp[11] + invVp[15]
        if (kotlin.math.abs(nearW) < 1e-9f || kotlin.math.abs(farW) < 1e-9f) return false
        val n0 = (invVp[0] * nx + invVp[4] * ny - invVp[8] + invVp[12]) / nearW
        val n1 = (invVp[1] * nx + invVp[5] * ny - invVp[9] + invVp[13]) / nearW
        val n2 = (invVp[2] * nx + invVp[6] * ny - invVp[10] + invVp[14]) / nearW
        val f0 = (invVp[0] * nx + invVp[4] * ny + invVp[8] + invVp[12]) / farW
        val f1 = (invVp[1] * nx + invVp[5] * ny + invVp[9] + invVp[13]) / farW
        val f2 = (invVp[2] * nx + invVp[6] * ny + invVp[10] + invVp[14]) / farW
        val dx = f0 - n0
        val dy = f1 - n1
        val dz = f2 - n2
        val len = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-9f) return false
        out[0] = n0; out[1] = n1; out[2] = n2
        out[3] = dx / len; out[4] = dy / len; out[5] = dz / len
        return true
    }
```

In `ScreenProjector.kt`: add a field `private val invVp = FloatArray(16)`; at the end of `update(...)` add `Mat4.invert(invVp, vp)`; and add these members:
```kotlin
    /** Ray through a screen pixel (see [Mat4.unprojectRay]). */
    fun unproject(sx: Float, sy: Float, out: FloatArray): Boolean = Mat4.unprojectRay(invVp, width, height, sx, sy, out)

    fun copyInverseViewProjection(out: FloatArray) {
        invVp.copyInto(out)
    }

    /** World-space viewing direction of the camera. */
    fun cameraForward(out: FloatArray) {
        out[0] = -viewMatrix[2]
        out[1] = -viewMatrix[6]
        out[2] = -viewMatrix[10]
    }
```

- [ ] **Step 4: Run the overlay tests**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.*"`
Expected: PASS (21 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/overlay app/src/test/java/com/example/measureapp/engine/overlay/UnprojectTest.kt
git commit -m "Add matrix inverse and screen-ray unprojection

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: `EdgeDetector2D` — allocation-free line finding

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/perception/EdgeDetector2D.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/perception/EdgeDetector2DTest.kt`
- Test helper: `app/src/test/java/com/example/measureapp/engine/perception/Allocations.kt`

**Interfaces:**
- Produces: `class EdgeDetector2D(maxWidth, maxHeight, maxLines = 4)` with tunables `minSupport = 40`, `minContrast = 18f`, `minMagnitude = 96`; `fun detect(gray: ByteArray, width: Int, height: Int, stride: Int = width): Int`; result arrays `lineX1/lineY1/lineX2/lineY2` (window px), `lineTheta` (normal angle, radians in [0, π)), `lineRho` (signed distance from the window centre along the normal), `lineSupport`, `lineContrast`, `lineCount`.
- Algorithm (spec §7.3 step 1): 3×3 Sobel with L1 magnitude; threshold = max(85th-percentile magnitude, `minMagnitude`); Hough at 2° θ / 1 px ρ, each edge pixel voting only within ±14° of its gradient direction; up to `maxLines` peaks with non-maximum suppression (±3 θ bins, ±8 ρ bins); each peak's extent recovered by walking the line and keeping the longest run with gaps ≤ 4 px; kept when support ≥ `minSupport` and mean cross-line contrast ≥ `minContrast`.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/perception/Allocations.kt`
```kotlin
package com.example.measureapp.engine.perception

/**
 * Bytes allocated by the current thread while running [block]. Unit tests compile against
 * android.jar, which lacks java.lang.management, so the HotSpot ThreadMXBean is reached by
 * reflection at runtime (the tests run on a desktop JVM).
 */
fun allocatedBytes(block: () -> Unit): Long {
    val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
    val read = Class.forName("com.sun.management.ThreadMXBean")
        .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    val id = Thread.currentThread().id
    val before = read.invoke(bean, id) as Long
    block()
    return (read.invoke(bean, id) as Long) - before
}
```

`app/src/test/java/com/example/measureapp/engine/perception/EdgeDetector2DTest.kt`
```kotlin
package com.example.measureapp.engine.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class EdgeDetector2DTest {

    private val w = 160
    private val h = 160

    private fun image(f: (Int, Int) -> Int): ByteArray = ByteArray(w * h) { i -> f(i % w, i / w).coerceIn(0, 255).toByte() }

    @Test fun findsVerticalEdgeAtTheRightPlace() {
        val d = EdgeDetector2D(w, h)
        val n = d.detect(image { x, _ -> if (x < 80) 60 else 180 }, w, h)
        assertEquals(1, n)
        val theta = d.lineTheta[0]
        assertTrue("normal should be horizontal", abs(sin(theta)) < 0.04f)
        assertEquals(79.5f, (d.lineX1[0] + d.lineX2[0]) / 2f, 1.0f)
        assertTrue(d.lineSupport[0] >= 140)
        assertTrue(d.lineContrast[0] >= 100f)
    }

    @Test fun findsDiagonalEdgeAngle() {
        val angle = 30.0 * PI / 180.0 // line direction 30° from the x axis
        val nx = -sin(angle)
        val ny = cos(angle)
        val d = EdgeDetector2D(w, h)
        val n = d.detect(image { x, y -> if ((x - 79.5) * nx + (y - 79.5) * ny < 0) 50 else 200 }, w, h)
        assertEquals(1, n)
        val normalAngle = d.lineTheta[0].toDouble()
        val expected = (angle + PI / 2) % PI
        val diff = abs(normalAngle - expected).let { minOf(it, PI - it) }
        assertTrue("angle off by ${Math.toDegrees(diff)}°", diff < Math.toRadians(2.0))
    }

    @Test fun cornerGivesTwoLines() {
        val d = EdgeDetector2D(w, h)
        val n = d.detect(image { x, y -> if (x >= 80 && y >= 80) 190 else 50 }, w, h)
        assertEquals(2, n)
        assertTrue(abs(cos(d.lineTheta[0] - d.lineTheta[1])) < 0.1f)
    }

    @Test fun noiseYieldsNoLines() {
        val rnd = java.util.Random(7)
        val d = EdgeDetector2D(w, h)
        assertEquals(0, d.detect(image { _, _ -> 120 + rnd.nextInt(21) - 10 }, w, h))
    }

    @Test fun flatImageYieldsNoLines() {
        assertEquals(0, EdgeDetector2D(w, h).detect(image { _, _ -> 128 }, w, h))
    }

    @Test fun steadyStateIsAllocationFree() {
        val d = EdgeDetector2D(w, h)
        val img = image { x, y -> if (x >= 80 && y >= 80) 190 else 50 }
        repeat(3) { d.detect(img, w, h) } // warm up
        val bytes = allocatedBytes { repeat(50) { d.detect(img, w, h) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.EdgeDetector2DTest"`
Expected: FAIL — `Unresolved reference: EdgeDetector2D`.

- [ ] **Step 3: Write the implementation**

`app/src/main/java/com/example/measureapp/engine/perception/EdgeDetector2D.kt`
```kotlin
package com.example.measureapp.engine.perception

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Straight-edge finder for a grayscale window (spec §7.3 step 1). Sobel → adaptive threshold →
 * gradient-aligned Hough → non-maximum suppression → support walk. Every buffer is allocated
 * in the constructor; [detect] allocates nothing.
 */
class EdgeDetector2D(private val maxWidth: Int, private val maxHeight: Int, val maxLines: Int = 4) {

    var minSupport = 40
    var minContrast = 18f
    var minMagnitude = 96

    var lineCount = 0
        private set
    val lineX1 = FloatArray(maxLines)
    val lineY1 = FloatArray(maxLines)
    val lineX2 = FloatArray(maxLines)
    val lineY2 = FloatArray(maxLines)
    val lineTheta = FloatArray(maxLines)
    val lineRho = FloatArray(maxLines)
    val lineSupport = IntArray(maxLines)
    val lineContrast = FloatArray(maxLines)

    private val gx = IntArray(maxWidth * maxHeight)
    private val gy = IntArray(maxWidth * maxHeight)
    private val mag = IntArray(maxWidth * maxHeight)
    private val edgeBin = IntArray(maxWidth * maxHeight)
    private val histogram = IntArray(MAX_MAGNITUDE + 1)
    private val diag = ceil(sqrt((maxWidth * maxWidth + maxHeight * maxHeight).toDouble())).toInt()
    private val rhoBins = 2 * diag + 1
    private val acc = IntArray(THETA_BINS * rhoBins)
    private val cosT = FloatArray(THETA_BINS) { cos(it * THETA_STEP).toFloat() }
    private val sinT = FloatArray(THETA_BINS) { sin(it * THETA_STEP).toFloat() }

    private var gray: ByteArray = ByteArray(0)
    private var stride = 0
    private var width = 0
    private var height = 0
    private var threshold = 0

    fun detect(gray: ByteArray, width: Int, height: Int, stride: Int = width): Int {
        lineCount = 0
        if (width < 8 || height < 8 || width > maxWidth || height > maxHeight) return 0
        this.gray = gray
        this.stride = stride
        this.width = width
        this.height = height
        sobel()
        threshold = max(percentile(0.85f), minMagnitude)
        vote()
        for (k in 0 until maxLines) {
            var best = 0
            var bestIndex = -1
            for (i in acc.indices) {
                if (acc[i] > best) {
                    best = acc[i]
                    bestIndex = i
                }
            }
            if (bestIndex < 0 || best < minSupport) break
            val tBin = bestIndex / rhoBins
            val rBin = bestIndex % rhoBins
            suppress(tBin, rBin)
            extract(tBin, (rBin - diag).toFloat())
        }
        return lineCount
    }

    private fun px(x: Int, y: Int): Int = gray[y * stride + x].toInt() and 0xFF

    private fun sobel() {
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val a = px(x - 1, y - 1); val b = px(x, y - 1); val c = px(x + 1, y - 1)
                val d = px(x - 1, y); val f = px(x + 1, y)
                val g = px(x - 1, y + 1); val hh = px(x, y + 1); val i = px(x + 1, y + 1)
                val sx = (c + 2 * f + i) - (a + 2 * d + g)
                val sy = (g + 2 * hh + i) - (a + 2 * b + c)
                val idx = y * maxWidth + x
                gx[idx] = sx
                gy[idx] = sy
                mag[idx] = minOf(abs(sx) + abs(sy), MAX_MAGNITUDE)
            }
        }
    }

    private fun percentile(p: Float): Int {
        histogram.fill(0)
        var count = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                histogram[mag[y * maxWidth + x]]++
                count++
            }
        }
        val target = (count * p).toInt()
        var acc = 0
        for (m in histogram.indices) {
            acc += histogram[m]
            if (acc >= target) return m
        }
        return MAX_MAGNITUDE
    }

    private fun vote() {
        acc.fill(0)
        val cx = (width - 1) / 2f
        val cy = (height - 1) / 2f
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val idx = y * maxWidth + x
                if (mag[idx] < threshold) {
                    edgeBin[idx] = -1
                    continue
                }
                var phi = atan2(gy[idx].toFloat(), gx[idx].toFloat())
                if (phi < 0f) phi += PI.toFloat()
                if (phi >= PI.toFloat()) phi -= PI.toFloat()
                val bin = (phi / THETA_STEP).roundToInt() % THETA_BINS
                edgeBin[idx] = bin
                val rx = x - cx
                val ry = y - cy
                for (k in -VOTE_SPREAD..VOTE_SPREAD) {
                    val t = (bin + k + THETA_BINS) % THETA_BINS
                    val rho = (rx * cosT[t] + ry * sinT[t]).roundToInt() + diag
                    acc[t * rhoBins + rho]++
                }
            }
        }
    }

    private fun suppress(tBin: Int, rBin: Int) {
        val rho = rBin - diag
        for (dt in -SUPPRESS_THETA..SUPPRESS_THETA) {
            var t = tBin + dt
            var r = rho
            if (t < 0) { t += THETA_BINS; r = -rho } else if (t >= THETA_BINS) { t -= THETA_BINS; r = -rho }
            for (dr in -SUPPRESS_RHO..SUPPRESS_RHO) {
                val rr = r + dr + diag
                if (rr in 0 until rhoBins) acc[t * rhoBins + rr] = 0
            }
        }
    }

    /** Walks the peak line, keeps its longest supported run and stores it when strong enough. */
    private fun extract(tBin: Int, rho: Float) {
        if (lineCount >= maxLines) return
        val nx = cosT[tBin]
        val ny = sinT[tBin]
        val dx = -ny
        val dy = nx
        val cx = (width - 1) / 2f
        val cy = (height - 1) / 2f
        val footX = cx + nx * rho
        val footY = cy + ny * rho

        var bestStart = 0
        var bestEnd = -1
        var bestHits = 0
        var runStart = 0
        var runEnd = -1
        var runHits = 0
        var gap = 0
        var inRun = false
        for (t in -diag..diag) {
            val hit = edgeAt(footX + dx * t, footY + dy * t, nx, ny, tBin)
            if (hit) {
                if (!inRun) {
                    inRun = true
                    runStart = t
                    runHits = 0
                }
                runEnd = t
                runHits++
                gap = 0
            } else if (inRun) {
                gap++
                if (gap > MAX_GAP) {
                    if (runHits > bestHits) { bestHits = runHits; bestStart = runStart; bestEnd = runEnd }
                    inRun = false
                }
            }
        }
        if (inRun && runHits > bestHits) { bestHits = runHits; bestStart = runStart; bestEnd = runEnd }
        if (bestHits < minSupport) return

        var contrastSum = 0f
        var samples = 0
        var t = bestStart
        while (t <= bestEnd) {
            val sx = footX + dx * t
            val sy = footY + dy * t
            val a = sample(sx + nx * CONTRAST_OFFSET, sy + ny * CONTRAST_OFFSET)
            val b = sample(sx - nx * CONTRAST_OFFSET, sy - ny * CONTRAST_OFFSET)
            if (a >= 0 && b >= 0) {
                contrastSum += abs(a - b)
                samples++
            }
            t += 2
        }
        val contrast = if (samples == 0) 0f else contrastSum / samples
        if (contrast < minContrast) return

        val i = lineCount++
        lineX1[i] = footX + dx * bestStart
        lineY1[i] = footY + dy * bestStart
        lineX2[i] = footX + dx * bestEnd
        lineY2[i] = footY + dy * bestEnd
        lineTheta[i] = tBin * THETA_STEP.toFloat()
        lineRho[i] = rho
        lineSupport[i] = bestHits
        lineContrast[i] = contrast
    }

    /** True when an aligned edge pixel lies within ±1 px of (x, y) across the line. */
    private fun edgeAt(x: Float, y: Float, nx: Float, ny: Float, tBin: Int): Boolean {
        for (o in -1..1) {
            val ix = (x + nx * o).roundToInt()
            val iy = (y + ny * o).roundToInt()
            if (ix < 1 || iy < 1 || ix >= width - 1 || iy >= height - 1) continue
            val bin = edgeBin[iy * maxWidth + ix]
            if (bin < 0) continue
            val diff = abs(bin - tBin)
            if (minOf(diff, THETA_BINS - diff) <= VOTE_SPREAD) return true
        }
        return false
    }

    private fun sample(x: Float, y: Float): Int {
        val ix = x.roundToInt()
        val iy = y.roundToInt()
        if (ix < 0 || iy < 0 || ix >= width || iy >= height) return -1
        return px(ix, iy)
    }

    private companion object {
        const val THETA_BINS = 90
        const val THETA_STEP = PI / THETA_BINS
        const val VOTE_SPREAD = 7
        const val SUPPRESS_THETA = 3
        const val SUPPRESS_RHO = 8
        const val MAX_GAP = 4
        const val CONTRAST_OFFSET = 2.5f
        const val MAX_MAGNITUDE = 2040
    }
}
```

Note: the gradient direction of a step edge points across it, which is the line's normal — so the gradient angle *is* the Hough θ. `edgeBin` uses `-1` for non-edge pixels; Sobel never touches the 1-px border, which is never read.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.EdgeDetector2DTest"`
Expected: PASS (6 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/perception/EdgeDetector2D.kt app/src/test/java/com/example/measureapp/engine/perception
git commit -m "Add allocation-free EdgeDetector2D (Sobel + gradient-aligned Hough)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 3: `EdgeAnalyzer` — lift image lines to 3D (with the depth-bleed guard)

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/perception/PerceptionSnapshot.kt`
- Create: `app/src/main/java/com/example/measureapp/engine/perception/EdgeAnalyzer.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/perception/EdgeAnalyzerTest.kt`

**Interfaces:**
- Consumes: `EdgeDetector2D` (Task 2), `Mat4.unprojectRay` (Task 1).
- Produces: `class PerceptionSnapshot(maxWindow = 160, maxDepth = 32)` (gray window + origin in CPU-image px, `imageToView` affine, depth window in mm + origin in depth px + `depthPerImagePixel`, `invViewProjection`, view size, camera position/forward, plane hint, timestamp); `class PerceptionResult(maxLines = 4, maxCorners = 4)` (`lineA/lineB/lineRaised/lineCount`, `corner/cornerCount`, `timestampMs`, `reset()`, `copyFrom()`); `class EdgeAnalyzer(maxWindow = 160) { fun analyze(s, out) }`.
- Rules (spec §7.3 steps 2–3): corners = two kept lines 35°–145° apart meeting within 48 window px of the centre. Each line is lifted from two points ±30 px either side of the foot of the perpendicular from the window centre. If depth 2 depth-px either side differs by more than max(15 mm, 3 %), the edge is occluding: lift at the foreground depth after the bleed guard (3×3 variance ≤ max(4 mm², (0.5 % depth)²), walking up to 3 px further onto the foreground; never flat → drop the line). Otherwise ray-cast onto the plane hint. Corners touching a raised line use that line's depth.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/perception/EdgeAnalyzerTest.kt`
```kotlin
package com.example.measureapp.engine.perception

import com.example.measureapp.engine.overlay.Mat4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Synthetic camera: identity view looking down -Z, 60° vertical FOV, 1000×2000 view whose pixels
 * equal CPU-image pixels. The 160 px window covers view (420..580, 920..1080), centred on the aim.
 * Depth is 1/8 resolution; a vertical edge at window x 79.5 sits at depth x ≈ 62.44.
 */
class EdgeAnalyzerTest {

    private val analyzer = EdgeAnalyzer()
    private val out = PerceptionResult()

    private fun snapshot(gray: (Int, Int) -> Int, depth: ((Int, Int) -> Int)?, plane: Boolean = true): PerceptionSnapshot {
        val s = PerceptionSnapshot()
        s.windowWidth = 160
        s.windowHeight = 160
        for (y in 0 until 160) for (x in 0 until 160) s.gray[y * 160 + x] = gray(x, y).coerceIn(0, 255).toByte()
        s.windowOriginX = 420f
        s.windowOriginY = 920f
        s.imageToView[0] = 1f; s.imageToView[1] = 0f; s.imageToView[2] = 0f
        s.imageToView[3] = 0f; s.imageToView[4] = 1f; s.imageToView[5] = 0f
        if (depth != null) {
            s.hasDepth = true
            s.depthPerImagePixel = 0.125f
            s.depthOriginX = (420 * 0.125f).toInt() - 6
            s.depthOriginY = (920 * 0.125f).toInt() - 6
            s.depthWidth = 32
            s.depthHeight = 32
            for (y in 0 until 32) for (x in 0 until 32) s.depthMm[y * 32 + x] = depth(s.depthOriginX + x, s.depthOriginY + y).toShort()
        }
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        val vp = FloatArray(16).also { Mat4.multiply(it, proj, view) }
        Mat4.invert(s.invViewProjection, vp)
        s.viewWidth = 1000f
        s.viewHeight = 2000f
        s.cameraForward[2] = -1f
        if (plane) {
            s.hasPlane = true
            s.planePoint[2] = -1f
            s.planeNormal[2] = 1f
        }
        return s
    }

    private val verticalEdge: (Int, Int) -> Int = { x, _ -> if (x < 80) 60 else 180 }

    @Test fun surfaceEdgeIsRayCastOntoThePlane() {
        analyzer.analyze(snapshot(verticalEdge, { _, _ -> 1000 }), out)
        assertEquals(1, out.lineCount)
        assertFalse(out.lineRaised[0])
        assertEquals(-1f, out.lineA[2], 1e-4f)
        assertTrue(abs(out.lineA[0]) < 1e-3f)
        assertTrue(abs(out.lineA[1] - out.lineB[1]) > 0.01f) // vertical in the world
    }

    @Test fun noPlaneAndNoDepthMeansNoLine() {
        analyzer.analyze(snapshot(verticalEdge, null, plane = false), out)
        assertEquals(0, out.lineCount)
    }

    @Test fun occludingEdgeIsLiftedAtForegroundDepth() {
        analyzer.analyze(snapshot(verticalEdge, { dx, _ -> if (dx < 62.44f) 500 else 900 }), out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.5f, out.lineA[2], 1e-3f)
        assertEquals(-0.5f, out.lineB[2], 1e-3f)
    }

    @Test fun bleedRampWalksInwardToFlatForeground() {
        val ramp: (Int, Int) -> Int = { dx, _ ->
            when {
                dx < 59 -> 500
                dx <= 65 -> 500 + (dx - 59) * 60
                else -> 900
            }
        }
        analyzer.analyze(snapshot(verticalEdge, ramp), out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.5f, out.lineA[2], 0.01f)
    }

    @Test fun neverFlatDropsTheLine() {
        analyzer.analyze(snapshot(verticalEdge, { dx, _ -> if (dx < 62.44f) 400 + dx * 20 else 2500 }), out)
        assertEquals(0, out.lineCount)
    }

    @Test fun cornerOfTwoSurfaceEdges() {
        analyzer.analyze(snapshot({ x, y -> if (x >= 80 && y >= 80) 190 else 50 }, null), out)
        assertEquals(2, out.lineCount)
        assertEquals(1, out.cornerCount)
        assertEquals(-1f, out.corner[2], 1e-4f)
        assertTrue(abs(out.corner[0]) < 2e-3f)
        assertTrue(abs(out.corner[1]) < 2e-3f)
    }

    @Test fun steadyStateIsAllocationFree() {
        val s = snapshot({ x, y -> if (x >= 80 && y >= 80) 190 else 50 }, { dx, _ -> if (dx < 62.44f) 500 else 900 })
        repeat(3) { analyzer.analyze(s, out) }
        val bytes = allocatedBytes { repeat(30) { analyzer.analyze(s, out) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.EdgeAnalyzerTest"`
Expected: FAIL — `Unresolved reference: EdgeAnalyzer`.

- [ ] **Step 3: Write the implementation**

`app/src/main/java/com/example/measureapp/engine/perception/PerceptionSnapshot.kt`
```kotlin
package com.example.measureapp.engine.perception

/**
 * Everything one edge analysis needs, copied on the GL thread into preallocated storage so the
 * worker never touches ARCore objects (spec §7.2). Coordinates:
 * - window px → CPU-image px: add [windowOriginX]/[windowOriginY];
 * - CPU-image px → view px: the [imageToView] affine `(a b c; d e f)`;
 * - CPU-image px → depth px: multiply by [depthPerImagePixel], subtract the depth origin.
 */
class PerceptionSnapshot(val maxWindow: Int = 160, val maxDepth: Int = 32) {
    val gray = ByteArray(maxWindow * maxWindow)
    var windowWidth = 0
    var windowHeight = 0
    var windowOriginX = 0f
    var windowOriginY = 0f
    val imageToView = FloatArray(6)

    var hasDepth = false
    val depthMm = ShortArray(maxDepth * maxDepth)
    var depthWidth = 0
    var depthHeight = 0
    var depthOriginX = 0
    var depthOriginY = 0
    var depthPerImagePixel = 0.125f

    val invViewProjection = FloatArray(16)
    var viewWidth = 0f
    var viewHeight = 0f
    val cameraPosition = FloatArray(3)
    val cameraForward = FloatArray(3)

    var hasPlane = false
    val planePoint = FloatArray(3)
    val planeNormal = FloatArray(3)

    var timestampMs = 0L
}

/** One analysis: up to [maxLines] world-space lines and [maxCorners] corners. */
class PerceptionResult(val maxLines: Int = 4, val maxCorners: Int = 4) {
    var lineCount = 0
    val lineA = FloatArray(maxLines * 3)
    val lineB = FloatArray(maxLines * 3)
    val lineRaised = BooleanArray(maxLines)
    var cornerCount = 0
    val corner = FloatArray(maxCorners * 3)
    var timestampMs = 0L

    fun reset() {
        lineCount = 0
        cornerCount = 0
    }

    fun copyFrom(o: PerceptionResult) {
        lineCount = o.lineCount
        cornerCount = o.cornerCount
        timestampMs = o.timestampMs
        o.lineA.copyInto(lineA)
        o.lineB.copyInto(lineB)
        o.lineRaised.copyInto(lineRaised)
        o.corner.copyInto(corner)
    }
}
```

`app/src/main/java/com/example/measureapp/engine/perception/EdgeAnalyzer.kt`
```kotlin
package com.example.measureapp.engine.perception

import com.example.measureapp.engine.overlay.Mat4
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns the image lines around the aim into world-space edges and corners (spec §7.3).
 * Occluding edges (a depth step across the line) are lifted at the flat foreground depth;
 * surface edges are ray-cast onto the plane under the aim. Allocation-free.
 */
class EdgeAnalyzer(maxWindow: Int = 160) {
    val detector = EdgeDetector2D(maxWindow, maxWindow, MAX_LINES)

    private val ray = FloatArray(6)
    private val keptTheta = FloatArray(MAX_LINES)
    private val keptRho = FloatArray(MAX_LINES)
    private val keptDepth = FloatArray(MAX_LINES)
    private var keptCount = 0
    private var flatMean = 0f

    fun analyze(s: PerceptionSnapshot, out: PerceptionResult) {
        out.reset()
        out.timestampMs = s.timestampMs
        keptCount = 0
        val n = detector.detect(s.gray, s.windowWidth, s.windowHeight)
        val cx = (s.windowWidth - 1) / 2f
        val cy = (s.windowHeight - 1) / 2f

        for (i in 0 until n) {
            if (out.lineCount >= out.maxLines) break
            val theta = detector.lineTheta[i]
            val rho = detector.lineRho[i]
            val nx = cos(theta)
            val ny = sin(theta)
            val dx = -ny
            val dy = nx
            val footX = cx + nx * rho
            val footY = cy + ny * rho
            val z = foregroundDepthMm(s, footX, footY, nx, ny)
            if (z < 0f) continue
            val o = out.lineCount * 3
            if (!lift(s, footX - dx * HALF_LENGTH_PX, footY - dy * HALF_LENGTH_PX, z, out.lineA, o)) continue
            if (!lift(s, footX + dx * HALF_LENGTH_PX, footY + dy * HALF_LENGTH_PX, z, out.lineB, o)) continue
            val len = distance(out.lineA, out.lineB, o)
            if (len < MIN_LINE_METERS || len > MAX_LINE_METERS) continue
            out.lineRaised[out.lineCount] = z > 0f
            out.lineCount++
            keptTheta[keptCount] = theta
            keptRho[keptCount] = rho
            keptDepth[keptCount] = z
            keptCount++
        }

        for (a in 0 until keptCount) {
            for (b in a + 1 until keptCount) {
                if (out.cornerCount >= out.maxCorners) return
                val ca = cos(keptTheta[a])
                val sa = sin(keptTheta[a])
                val cb = cos(keptTheta[b])
                val sb = sin(keptTheta[b])
                val det = ca * sb - sa * cb
                if (abs(det) < MIN_CORNER_SIN) continue
                val px = (keptRho[a] * sb - keptRho[b] * sa) / det
                val py = (ca * keptRho[b] - cb * keptRho[a]) / det
                if (px * px + py * py > CORNER_RADIUS_PX * CORNER_RADIUS_PX) continue
                val za = keptDepth[a]
                val zb = keptDepth[b]
                val z = if (za > 0f && zb > 0f) min(za, zb) else max(za, zb)
                if (lift(s, cx + px, cy + py, z, out.corner, out.cornerCount * 3)) out.cornerCount++
            }
        }
    }

    /**
     * 0 = surface edge (no depth step or no depth); > 0 = occluding edge, flat foreground depth
     * in mm; -1 = occluding but the foreground never flattens (depth bleed) → drop the line.
     */
    private fun foregroundDepthMm(s: PerceptionSnapshot, fx: Float, fy: Float, nx: Float, ny: Float): Float {
        if (!s.hasDepth) return 0f
        val offset = SIDE_DEPTH_PX / s.depthPerImagePixel
        val dA = depthAt(s, fx + nx * offset, fy + ny * offset)
        val dB = depthAt(s, fx - nx * offset, fy - ny * offset)
        if (dA <= 0 || dB <= 0) return 0f
        val near = min(dA, dB)
        if (abs(dA - dB) <= max(MIN_STEP_MM, RELATIVE_STEP * near)) return 0f
        val sign = if (dA < dB) 1f else -1f
        for (step in 0..MAX_WALK_PX) {
            val dist = (SIDE_DEPTH_PX + step) / s.depthPerImagePixel
            if (isFlat(s, fx + sign * nx * dist, fy + sign * ny * dist)) return flatMean
        }
        return -1f
    }

    private fun depthIndexX(s: PerceptionSnapshot, wx: Float): Int =
        ((s.windowOriginX + wx) * s.depthPerImagePixel - s.depthOriginX).roundToInt()

    private fun depthIndexY(s: PerceptionSnapshot, wy: Float): Int =
        ((s.windowOriginY + wy) * s.depthPerImagePixel - s.depthOriginY).roundToInt()

    private fun depthAt(s: PerceptionSnapshot, wx: Float, wy: Float): Int {
        val x = depthIndexX(s, wx)
        val y = depthIndexY(s, wy)
        if (x < 0 || y < 0 || x >= s.depthWidth || y >= s.depthHeight) return 0
        return s.depthMm[y * s.depthWidth + x].toInt() and 0xFFFF
    }

    /** 3×3 depth patch at a window point is flat (low variance, all valid); mean goes to [flatMean]. */
    private fun isFlat(s: PerceptionSnapshot, wx: Float, wy: Float): Boolean {
        val x0 = depthIndexX(s, wx)
        val y0 = depthIndexY(s, wy)
        if (x0 < 1 || y0 < 1 || x0 >= s.depthWidth - 1 || y0 >= s.depthHeight - 1) return false
        var sum = 0f
        var sumSq = 0f
        for (y in y0 - 1..y0 + 1) {
            for (x in x0 - 1..x0 + 1) {
                val d = (s.depthMm[y * s.depthWidth + x].toInt() and 0xFFFF).toFloat()
                if (d <= 0f) return false
                sum += d
                sumSq += d * d
            }
        }
        val mean = sum / 9f
        val variance = sumSq / 9f - mean * mean
        val allowed = max(MIN_FLAT_VARIANCE, (FLAT_RELATIVE * mean) * (FLAT_RELATIVE * mean))
        if (variance > allowed) return false
        flatMean = mean
        return true
    }

    /** Window point → world point, at [depthMm] along the view axis when > 0, else on the plane hint. */
    private fun lift(s: PerceptionSnapshot, wx: Float, wy: Float, depthMm: Float, out: FloatArray, o: Int): Boolean {
        val ix = s.windowOriginX + wx
        val iy = s.windowOriginY + wy
        val m = s.imageToView
        val vx = m[0] * ix + m[1] * iy + m[2]
        val vy = m[3] * ix + m[4] * iy + m[5]
        if (!Mat4.unprojectRay(s.invViewProjection, s.viewWidth, s.viewHeight, vx, vy, ray)) return false
        val c = s.cameraPosition
        val t: Float
        if (depthMm > 0f) {
            val along = ray[3] * s.cameraForward[0] + ray[4] * s.cameraForward[1] + ray[5] * s.cameraForward[2]
            if (along < 1e-3f) return false
            t = depthMm / 1000f / along
        } else {
            if (!s.hasPlane) return false
            val pn = s.planeNormal
            val denom = ray[3] * pn[0] + ray[4] * pn[1] + ray[5] * pn[2]
            if (abs(denom) < 1e-4f) return false
            val pp = s.planePoint
            t = ((pp[0] - c[0]) * pn[0] + (pp[1] - c[1]) * pn[1] + (pp[2] - c[2]) * pn[2]) / denom
            if (t <= 0f || t > MAX_RANGE_METERS) return false
        }
        out[o] = c[0] + ray[3] * t
        out[o + 1] = c[1] + ray[4] * t
        out[o + 2] = c[2] + ray[5] * t
        return true
    }

    private fun distance(a: FloatArray, b: FloatArray, o: Int): Float {
        val dx = a[o] - b[o]
        val dy = a[o + 1] - b[o + 1]
        val dz = a[o + 2] - b[o + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val MAX_LINES = 4
        const val HALF_LENGTH_PX = 30f
        const val SIDE_DEPTH_PX = 2f
        const val MAX_WALK_PX = 3
        const val MIN_STEP_MM = 15f
        const val RELATIVE_STEP = 0.03f
        const val MIN_FLAT_VARIANCE = 4f
        const val FLAT_RELATIVE = 0.005f
        const val MIN_CORNER_SIN = 0.5736f // sin 35°
        const val CORNER_RADIUS_PX = 48f
        const val MIN_LINE_METERS = 0.01f
        const val MAX_LINE_METERS = 2f
        const val MAX_RANGE_METERS = 10f
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.EdgeAnalyzerTest"`
Expected: PASS (7 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/perception app/src/test/java/com/example/measureapp/engine/perception/EdgeAnalyzerTest.kt
git commit -m "Add EdgeAnalyzer: lift image lines to 3D with plane or depth and a bleed guard

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: `EdgeTracker` — temporal confirmation

**Files:**
- Modify: `app/src/main/java/com/example/measureapp/engine/snap/Snap.kt` (primitive `addEdge`/`addCorner` overloads)
- Create: `app/src/main/java/com/example/measureapp/engine/perception/EdgeTracker.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/perception/EdgeTrackerTest.kt`

**Interfaces:**
- Consumes: `PerceptionResult` (Task 3), `SnapTargets` (Plan 1 Task 7).
- Produces: `SnapTargets.addEdge(key, ax, ay, az, bx, by, bz)`, `SnapTargets.addCorner(key, x, y, z)`; `class EdgeTracker(maxTracks = 8) { update(result, nowMs); addTargets(out: SnapTargets); confirmedEdgeCount(); confirmedCornerCount(); trackCount(); clear() }`.
- Rules (spec §7.3 step 4): match edges by direction (≤ 5°) and midpoint-to-line offset (≤ 1 cm), corners by distance (≤ 1 cm); merge by averaging; confirmed after 3 of the last 4 analyses; dropped 500 ms after last seen or after 4 analyses without a sighting.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/perception/EdgeTrackerTest.kt`
```kotlin
package com.example.measureapp.engine.perception

import com.example.measureapp.engine.snap.SnapTargets
import com.example.measureapp.engine.snap.TargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeTrackerTest {

    private val empty = PerceptionResult()

    private fun result(vararg lines: FloatArray, corners: List<FloatArray> = emptyList()): PerceptionResult {
        val r = PerceptionResult()
        for ((i, l) in lines.withIndex()) {
            for (k in 0 until 3) { r.lineA[i * 3 + k] = l[k]; r.lineB[i * 3 + k] = l[3 + k] }
        }
        r.lineCount = lines.size
        for ((i, c) in corners.withIndex()) for (k in 0 until 3) r.corner[i * 3 + k] = c[k]
        r.cornerCount = corners.size
        return r
    }

    private val edge = floatArrayOf(-0.1f, 0f, -1f, 0.1f, 0f, -1f)

    @Test fun singleSightingIsNotConfirmed() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        assertEquals(0, t.confirmedEdgeCount())
    }

    @Test fun threeOfFourConfirms() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        t.update(result(edge), 66)
        t.update(empty, 132)
        assertEquals(0, t.confirmedEdgeCount())
        t.update(result(edge), 198)
        assertEquals(1, t.confirmedEdgeCount())
    }

    @Test fun jitterMergesIntoOneTrack() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        t.update(result(floatArrayOf(-0.1f, 0.004f, -1f, 0.1f, 0.0f, -1f)), 66)
        t.update(result(floatArrayOf(-0.1f, -0.003f, -1.002f, 0.1f, 0.002f, -1f)), 132)
        assertEquals(1, t.trackCount())
        assertEquals(1, t.confirmedEdgeCount())
    }

    @Test fun distantLineStartsItsOwnTrack() {
        val t = EdgeTracker()
        t.update(result(edge, floatArrayOf(-0.1f, 0.1f, -1f, 0.1f, 0.1f, -1f)), 0)
        assertEquals(2, t.trackCount())
    }

    @Test fun reversedDirectionStillMatches() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        t.update(result(floatArrayOf(0.1f, 0f, -1f, -0.1f, 0f, -1f)), 66)
        assertEquals(1, t.trackCount())
    }

    @Test fun tracksExpire() {
        val t = EdgeTracker()
        repeat(3) { t.update(result(edge), it * 66L) }
        assertEquals(1, t.confirmedEdgeCount())
        t.update(empty, 800)
        assertEquals(0, t.trackCount())
    }

    @Test fun cornersConfirmAndBecomeTargets() {
        val t = EdgeTracker()
        val c = listOf(floatArrayOf(0f, 0f, -1f))
        repeat(3) { t.update(result(edge, corners = c), it * 66L) }
        assertEquals(1, t.confirmedCornerCount())
        val targets = SnapTargets()
        t.addTargets(targets)
        val kinds = (0 until targets.count).map { targets.kindAt(it) }
        assertTrue(TargetKind.EDGE in kinds)
        assertTrue(TargetKind.CORNER in kinds)
    }

    @Test fun clearDropsEverything() {
        val t = EdgeTracker()
        repeat(3) { t.update(result(edge), it * 66L) }
        t.clear()
        assertEquals(0, t.trackCount())
    }

    @Test fun updateIsAllocationFree() {
        val t = EdgeTracker()
        val r = result(edge, corners = listOf(floatArrayOf(0f, 0f, -1f)))
        val targets = SnapTargets()
        repeat(3) { t.update(r, it * 66L) }
        val bytes = allocatedBytes {
            repeat(100) { i ->
                t.update(r, 200L + i * 66L)
                targets.clear()
                t.addTargets(targets)
            }
        }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.EdgeTrackerTest"`
Expected: FAIL — `Unresolved reference: EdgeTracker`.

- [ ] **Step 3: Write the implementation**

In `Snap.kt`, inside `class SnapTargets`, replace the `addCorner`/`addEdge` one-liners with:
```kotlin
    fun addCorner(key: Long, p: Vec3) = addCorner(key, p.x, p.y, p.z)
    fun addEdge(key: Long, a: Vec3, b: Vec3) = addEdge(key, a.x, a.y, a.z, b.x, b.y, b.z)

    fun addCorner(key: Long, x: Float, y: Float, z: Float) = addRaw(TargetKind.CORNER, key, x, y, z, x, y, z)

    fun addEdge(key: Long, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) =
        addRaw(TargetKind.EDGE, key, ax, ay, az, bx, by, bz)

    private fun addRaw(kind: TargetKind, key: Long, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
        if (count >= capacity) return
        val o = count * 6
        coords[o] = ax; coords[o + 1] = ay; coords[o + 2] = az
        coords[o + 3] = bx; coords[o + 4] = by; coords[o + 5] = bz
        kinds[count] = kind
        keys[count] = key
        count++
    }
```
and change the private `add(kind, key, a, b)` body to `addRaw(kind, key, a.x, a.y, a.z, b.x, b.y, b.z)`.

`app/src/main/java/com/example/measureapp/engine/perception/EdgeTracker.kt`
```kotlin
package com.example.measureapp.engine.perception

import com.example.measureapp.engine.snap.SnapTargets
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Temporal confirmation of world-space edges and corners (spec §7.3 step 4): a feature becomes
 * a snap target only after it reappears in the same place in 3 of the last 4 analyses. This is
 * what keeps guides from flickering and rejects one-off false edges. Allocation-free.
 */
class EdgeTracker(private val maxTracks: Int = 8) {

    private val eActive = BooleanArray(maxTracks)
    private val eA = FloatArray(maxTracks * 3)
    private val eB = FloatArray(maxTracks * 3)
    private val eHistory = IntArray(maxTracks)
    private val eLastSeen = LongArray(maxTracks)
    private val eId = LongArray(maxTracks)

    private val cActive = BooleanArray(maxTracks)
    private val cP = FloatArray(maxTracks * 3)
    private val cHistory = IntArray(maxTracks)
    private val cLastSeen = LongArray(maxTracks)
    private val cId = LongArray(maxTracks)

    private var nextId = 1L

    fun update(r: PerceptionResult, nowMs: Long) {
        for (t in 0 until maxTracks) {
            if (eActive[t]) eHistory[t] = (eHistory[t] shl 1) and WINDOW_MASK
            if (cActive[t]) cHistory[t] = (cHistory[t] shl 1) and WINDOW_MASK
        }
        for (i in 0 until r.lineCount) {
            val t = matchEdge(r, i)
            if (t >= 0) mergeEdge(t, r, i, nowMs) else spawnEdge(r, i, nowMs)
        }
        for (i in 0 until r.cornerCount) {
            val t = matchCorner(r, i)
            if (t >= 0) mergeCorner(t, r, i, nowMs) else spawnCorner(r, i, nowMs)
        }
        for (t in 0 until maxTracks) {
            if (eActive[t] && (nowMs - eLastSeen[t] > KEEP_MS || eHistory[t] == 0)) eActive[t] = false
            if (cActive[t] && (nowMs - cLastSeen[t] > KEEP_MS || cHistory[t] == 0)) cActive[t] = false
        }
    }

    fun addTargets(out: SnapTargets) {
        for (t in 0 until maxTracks) {
            if (eActive[t] && confirmed(eHistory[t])) {
                val o = t * 3
                out.addEdge(eId[t], eA[o], eA[o + 1], eA[o + 2], eB[o], eB[o + 1], eB[o + 2])
            }
            if (cActive[t] && confirmed(cHistory[t])) {
                val o = t * 3
                out.addCorner(cId[t], cP[o], cP[o + 1], cP[o + 2])
            }
        }
    }

    fun confirmedEdgeCount(): Int = (0 until maxTracks).count { eActive[it] && confirmed(eHistory[it]) }
    fun confirmedCornerCount(): Int = (0 until maxTracks).count { cActive[it] && confirmed(cHistory[it]) }
    fun trackCount(): Int = (0 until maxTracks).count { eActive[it] }

    fun clear() {
        eActive.fill(false)
        cActive.fill(false)
    }

    private fun confirmed(history: Int) = Integer.bitCount(history) >= CONFIRM_HITS

    private fun matchEdge(r: PerceptionResult, i: Int): Int {
        val o = i * 3
        val ndx = r.lineB[o] - r.lineA[o]
        val ndy = r.lineB[o + 1] - r.lineA[o + 1]
        val ndz = r.lineB[o + 2] - r.lineA[o + 2]
        val nLen = sqrt(ndx * ndx + ndy * ndy + ndz * ndz)
        if (nLen < 1e-6f) return -1
        val mx = (r.lineA[o] + r.lineB[o]) / 2f
        val my = (r.lineA[o + 1] + r.lineB[o + 1]) / 2f
        val mz = (r.lineA[o + 2] + r.lineB[o + 2]) / 2f
        var best = -1
        var bestOffset = MATCH_OFFSET
        for (t in 0 until maxTracks) {
            if (!eActive[t]) continue
            val q = t * 3
            val tdx = eB[q] - eA[q]
            val tdy = eB[q + 1] - eA[q + 1]
            val tdz = eB[q + 2] - eA[q + 2]
            val tLen = sqrt(tdx * tdx + tdy * tdy + tdz * tdz)
            if (tLen < 1e-6f) continue
            val cosAngle = abs(ndx * tdx + ndy * tdy + ndz * tdz) / (nLen * tLen)
            if (cosAngle < MATCH_COS) continue
            // Offset of the new midpoint from the track's infinite line.
            val wx = mx - eA[q]
            val wy = my - eA[q + 1]
            val wz = mz - eA[q + 2]
            val proj = (wx * tdx + wy * tdy + wz * tdz) / tLen
            val offSq = wx * wx + wy * wy + wz * wz - proj * proj
            val offset = sqrt(if (offSq > 0f) offSq else 0f)
            if (offset <= bestOffset) {
                bestOffset = offset
                best = t
            }
        }
        return best
    }

    private fun mergeEdge(t: Int, r: PerceptionResult, i: Int, nowMs: Long) {
        val o = i * 3
        val q = t * 3
        val sameDir = (r.lineB[o] - r.lineA[o]) * (eB[q] - eA[q]) +
            (r.lineB[o + 1] - r.lineA[o + 1]) * (eB[q + 1] - eA[q + 1]) +
            (r.lineB[o + 2] - r.lineA[o + 2]) * (eB[q + 2] - eA[q + 2]) >= 0f
        for (k in 0 until 3) {
            val na = if (sameDir) r.lineA[o + k] else r.lineB[o + k]
            val nb = if (sameDir) r.lineB[o + k] else r.lineA[o + k]
            eA[q + k] = (eA[q + k] + na) * 0.5f
            eB[q + k] = (eB[q + k] + nb) * 0.5f
        }
        eHistory[t] = eHistory[t] or 1
        eLastSeen[t] = nowMs
    }

    private fun spawnEdge(r: PerceptionResult, i: Int, nowMs: Long) {
        val t = freeSlot(eActive, eLastSeen)
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) {
            eA[q + k] = r.lineA[o + k]
            eB[q + k] = r.lineB[o + k]
        }
        eActive[t] = true
        eHistory[t] = 1
        eLastSeen[t] = nowMs
        eId[t] = nextId++
    }

    private fun matchCorner(r: PerceptionResult, i: Int): Int {
        val o = i * 3
        var best = -1
        var bestDist = MATCH_OFFSET
        for (t in 0 until maxTracks) {
            if (!cActive[t]) continue
            val q = t * 3
            val dx = r.corner[o] - cP[q]
            val dy = r.corner[o + 1] - cP[q + 1]
            val dz = r.corner[o + 2] - cP[q + 2]
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d <= bestDist) {
                bestDist = d
                best = t
            }
        }
        return best
    }

    private fun mergeCorner(t: Int, r: PerceptionResult, i: Int, nowMs: Long) {
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) cP[q + k] = (cP[q + k] + r.corner[o + k]) * 0.5f
        cHistory[t] = cHistory[t] or 1
        cLastSeen[t] = nowMs
    }

    private fun spawnCorner(r: PerceptionResult, i: Int, nowMs: Long) {
        val t = freeSlot(cActive, cLastSeen)
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) cP[q + k] = r.corner[o + k]
        cActive[t] = true
        cHistory[t] = 1
        cLastSeen[t] = nowMs
        cId[t] = nextId++
    }

    /** First inactive slot, else the least recently seen one. */
    private fun freeSlot(active: BooleanArray, lastSeen: LongArray): Int {
        var oldest = 0
        for (t in 0 until maxTracks) {
            if (!active[t]) return t
            if (lastSeen[t] < lastSeen[oldest]) oldest = t
        }
        return oldest
    }

    private companion object {
        const val WINDOW_MASK = 0xF // last 4 analyses
        const val CONFIRM_HITS = 3
        const val KEEP_MS = 500L
        const val MATCH_OFFSET = 0.01f
        const val MATCH_COS = 0.9962f // cos 5°
    }
}
```

- [ ] **Step 4: Run tests**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.*" --tests "com.example.measureapp.engine.snap.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine app/src/test/java/com/example/measureapp/engine/perception/EdgeTrackerTest.kt
git commit -m "Add EdgeTracker: confirm edges and corners over 3 of 4 analyses

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: `ThermalPolicy`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/perception/ThermalPolicy.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/perception/ThermalPolicyTest.kt`

**Interfaces:**
- Produces: `enum class PerformanceLevel(edgeEvery, mlEvery, rectEvery) { NORMAL(2, 10, 6), MODERATE(2, 20, 12), SEVERE(4, 20, 12), CRITICAL(4, 0, 0) }` with `smartPaused` (0 = suspended); `object ThermalPolicy { target(status: Int): PerformanceLevel; next(current, status): PerformanceLevel }`. Status codes follow `PowerManager.THERMAL_STATUS_*` (0 NONE … 6 SHUTDOWN) so the engine needs no Android import.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/perception/ThermalPolicyTest.kt`
```kotlin
package com.example.measureapp.engine.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalPolicyTest {

    @Test fun mapsStatusToLevel() {
        assertEquals(PerformanceLevel.NORMAL, ThermalPolicy.target(0))
        assertEquals(PerformanceLevel.NORMAL, ThermalPolicy.target(1))
        assertEquals(PerformanceLevel.MODERATE, ThermalPolicy.target(2))
        assertEquals(PerformanceLevel.SEVERE, ThermalPolicy.target(3))
        assertEquals(PerformanceLevel.CRITICAL, ThermalPolicy.target(4))
        assertEquals(PerformanceLevel.CRITICAL, ThermalPolicy.target(6))
    }

    @Test fun escalatesImmediately() {
        assertEquals(PerformanceLevel.CRITICAL, ThermalPolicy.next(PerformanceLevel.NORMAL, 4))
    }

    @Test fun recoversOneLevelAtATime() {
        var level = PerformanceLevel.CRITICAL
        level = ThermalPolicy.next(level, 0)
        assertEquals(PerformanceLevel.SEVERE, level)
        level = ThermalPolicy.next(level, 0)
        assertEquals(PerformanceLevel.MODERATE, level)
        level = ThermalPolicy.next(level, 0)
        assertEquals(PerformanceLevel.NORMAL, level)
        assertEquals(PerformanceLevel.NORMAL, ThermalPolicy.next(level, 0))
    }

    @Test fun criticalSuspendsSmartFeatures() {
        assertTrue(PerformanceLevel.CRITICAL.smartPaused)
        assertFalse(PerformanceLevel.SEVERE.smartPaused)
        assertEquals(4, PerformanceLevel.SEVERE.edgeEvery)
        assertEquals(20, PerformanceLevel.MODERATE.mlEvery)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.ThermalPolicyTest"`
Expected: FAIL — `Unresolved reference: PerformanceLevel`.

- [ ] **Step 3: Write the implementation**

`app/src/main/java/com/example/measureapp/engine/perception/ThermalPolicy.kt`
```kotlin
package com.example.measureapp.engine.perception

/**
 * How often each smart feature runs, by thermal state (spec §7.6). `*Every` = run on every Nth
 * frame; 0 = suspended. ARCore tracking and rendering are never throttled.
 */
enum class PerformanceLevel(val edgeEvery: Int, val mlEvery: Int, val rectEvery: Int) {
    NORMAL(2, 10, 6),
    MODERATE(2, 20, 12),
    SEVERE(4, 20, 12),
    CRITICAL(4, 0, 0);

    val smartPaused: Boolean get() = mlEvery == 0
}

object ThermalPolicy {
    /** [status] uses PowerManager.THERMAL_STATUS_* codes: 0 NONE, 1 LIGHT, 2 MODERATE, 3 SEVERE, ≥4 CRITICAL+. */
    fun target(status: Int): PerformanceLevel = when {
        status >= 4 -> PerformanceLevel.CRITICAL
        status == 3 -> PerformanceLevel.SEVERE
        status == 2 -> PerformanceLevel.MODERATE
        else -> PerformanceLevel.NORMAL
    }

    /** Escalate straight to the target; recover one level per evaluation. */
    fun next(current: PerformanceLevel, status: Int): PerformanceLevel {
        val target = target(status)
        return if (target.ordinal >= current.ordinal) target else PerformanceLevel.entries[current.ordinal - 1]
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.ThermalPolicyTest"`
Expected: PASS (4 tests).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/perception/ThermalPolicy.kt app/src/test/java/com/example/measureapp/engine/perception/ThermalPolicyTest.kt
git commit -m "Add ThermalPolicy (spec 7.6)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 6: Rectangle detection — `QuadFinder`, `QuadTracker`, `MeasurementSession.addRectangle`

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/perception/QuadFinder.kt`
- Modify: `app/src/main/java/com/example/measureapp/engine/session/MeasurementSession.kt` (add `addRectangle`)
- Test: `app/src/test/java/com/example/measureapp/engine/perception/QuadFinderTest.kt`

**Interfaces:**
- Consumes: `EdgeDetector2D`, `Mat4.unprojectRay`, `SnapTargets`, `MeasurementSession`.
- Produces: `class QuadSnapshot(maxWidth = 320, maxHeight = 180)`; `class QuadFinder { find(s): Boolean; found; corners (12 world floats, ordered); cornersView (8); widthMeters; heightMeters }`; `class QuadTracker { update(finder, found, nowMs); confirmed; corners; widthMeters; heightMeters; addTargets(out); clear() }` with keys `RECT_KEY_BASE + k`; `MeasurementSession.addRectangle(corners: List<Pair<PointId, Vec3>>, normal): List<SessionEvent>`.
- Rules (spec §7.5): ≤ 8 Hough lines; near-parallel pairs (≤ 20°, ≥ 20 px apart); two pairs ≥ 50° apart form a quad; corners inside the frame, convex, area ≥ 2 % of the frame, each edge ≥ 50 % covered by its line's extent; all four corners ray-cast onto the plane under the aim; 3D corner angles 90° ± 8° and sides 5 cm–3 m; best = centroid closest to screen centre. Tracker confirms after 3 consecutive analyses with corners ≤ 1.5 cm apart and drops 1 s after the last sighting.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/perception/QuadFinderTest.kt`
```kotlin
package com.example.measureapp.engine.perception

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.Mat4
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.engine.snap.SnapTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** 320×180 frame mapped onto a 1000×2000 view (×3.125, centred), camera at the origin facing a z = -1 plane. */
class QuadFinderTest {

    private fun snapshot(inside: (Int, Int) -> Boolean): QuadSnapshot {
        val s = QuadSnapshot()
        s.width = 320
        s.height = 180
        for (y in 0 until 180) for (x in 0 until 320) s.gray[y * 320 + x] = (if (inside(x, y)) 200 else 50).toByte()
        val k = 3.125f
        s.imageToView[0] = k; s.imageToView[1] = 0f; s.imageToView[2] = 0f
        s.imageToView[3] = 0f; s.imageToView[4] = k; s.imageToView[5] = (2000f - 180f * k) / 2f
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        val vp = FloatArray(16).also { Mat4.multiply(it, proj, view) }
        Mat4.invert(s.invViewProjection, vp)
        s.viewWidth = 1000f
        s.viewHeight = 2000f
        s.hasPlane = true
        s.planePoint[2] = -1f
        s.planeNormal[2] = 1f
        return s
    }

    @Test fun findsAxisAlignedRectangle() {
        val f = QuadFinder()
        assertTrue(f.find(snapshot { x, y -> x in 100..219 && y in 50..129 }))
        val long = maxOf(f.widthMeters, f.heightMeters)
        val short = minOf(f.widthMeters, f.heightMeters)
        assertEquals(1.5f, long / short, 0.05f)
        assertEquals(375f / 1732f, long, 0.01f)
        for (k in 0 until 4) assertEquals(-1f, f.corners[k * 3 + 2], 1e-3f)
    }

    @Test fun nonRectangularQuadIsRejected() {
        // Parallelogram: both side pairs are parallel in the image, but the corners are ~76°/104°.
        val f = QuadFinder()
        assertFalse(f.find(snapshot { x, y -> y in 50..129 && x >= 100 + (130 - y) / 4 && x <= 220 + (130 - y) / 4 }))
    }

    @Test fun nothingWithoutAPlane() {
        val s = snapshot { x, y -> x in 100..219 && y in 50..129 }
        s.hasPlane = false
        assertFalse(QuadFinder().find(s))
    }

    @Test fun trackerConfirmsAfterThreeConsistentDetections() {
        val f = QuadFinder()
        val s = snapshot { x, y -> x in 100..219 && y in 50..129 }
        val t = QuadTracker()
        f.find(s); t.update(f, true, 0)
        f.find(s); t.update(f, true, 150)
        assertFalse(t.confirmed)
        f.find(s); t.update(f, true, 300)
        assertTrue(t.confirmed)
        val targets = SnapTargets()
        t.addTargets(targets)
        assertEquals(8, targets.count)
        t.update(f, false, 1500)
        assertFalse(t.confirmed)
    }

    @Test fun addRectangleCompletesAnAreaInOneStep() {
        val session = MeasurementSession()
        val pts = listOf(Vec3(0f, 0f, 0f), Vec3(0.2f, 0f, 0f), Vec3(0.2f, 0f, 0.1f), Vec3(0f, 0f, 0.1f))
        val events = session.addRectangle(pts.mapIndexed { i, p -> PointId(i + 1L) to p }, Vec3.UP)
        assertEquals(5, events.size)
        val m = (events.last() as SessionEvent.Completed).measurement as AreaMeasurement
        assertEquals(0.02f, session.valueOf(m), 1e-5f)
        assertEquals(listOf(SessionEvent.Rejected), session.also { it.placeNew(PointId(9), Vec3(1f, 0f, 0f), Vec3.UP) }
            .addRectangle(pts.mapIndexed { i, p -> PointId(i + 20L) to p }, Vec3.UP))
    }

    @Test fun findIsAllocationFree() {
        val f = QuadFinder()
        val s = snapshot { x, y -> x in 100..219 && y in 50..129 }
        repeat(2) { f.find(s) }
        val bytes = allocatedBytes { repeat(10) { f.find(s) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }

    @Suppress("unused")
    private fun dist(a: FloatArray, i: Int, j: Int): Float {
        val dx = a[i * 3] - a[j * 3]
        val dy = a[i * 3 + 1] - a[j * 3 + 1]
        val dz = a[i * 3 + 2] - a[j * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz).also { abs(it) }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.QuadFinderTest"`
Expected: FAIL — `Unresolved reference: QuadFinder`.

- [ ] **Step 3: Write the implementation**

Add to `MeasurementSession` (after `closeArea()`):
```kotlin
    /** Adds a detected rectangle as one finished Area (spec §5). Only when nothing is being drawn. */
    fun addRectangle(corners: List<Pair<PointId, Vec3>>, normal: Vec3): List<SessionEvent> {
        if (corners.size != 4 || draftIds.isNotEmpty()) return listOf(SessionEvent.Rejected)
        val events = ArrayList<SessionEvent>(5)
        for ((id, p) in corners) {
            require(!points.containsKey(id)) { "Point ${id.value} already exists" }
            points[id] = SessionPoint(id, p, normal)
            events += SessionEvent.PointAdded(id)
        }
        val m = AreaMeasurement(nextMeasurementId++, corners.map { it.first })
        completed += m
        events += SessionEvent.Completed(m)
        return events
    }
```

`app/src/main/java/com/example/measureapp/engine/perception/QuadFinder.kt`
```kotlin
package com.example.measureapp.engine.perception

import com.example.measureapp.engine.overlay.Mat4
import com.example.measureapp.engine.snap.SnapTargets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Inputs for one rectangle search over a downsampled full camera frame (copied on the GL thread). */
class QuadSnapshot(val maxWidth: Int = 320, val maxHeight: Int = 180) {
    val gray = ByteArray(maxWidth * maxHeight)
    var width = 0
    var height = 0
    /** view = (a b c; d e f) · (x, y, 1) for downsampled pixel (x, y). */
    val imageToView = FloatArray(6)
    val invViewProjection = FloatArray(16)
    var viewWidth = 0f
    var viewHeight = 0f
    val cameraPosition = FloatArray(3)
    var hasPlane = false
    val planePoint = FloatArray(3)
    val planeNormal = FloatArray(3)
    var timestampMs = 0L
}

/**
 * Image-based rectangle detection (spec §7.5): near-parallel line pairs form quads whose corners
 * must land on the plane under the aim with right angles in 3D. Allocation-free after construction.
 */
class QuadFinder(maxWidth: Int = 320, maxHeight: Int = 180) {
    private val detector = EdgeDetector2D(maxWidth, maxHeight, MAX_LINES).apply {
        minSupport = 24
        minContrast = 16f
    }

    var found = false
        private set
    val corners = FloatArray(12)
    val cornersView = FloatArray(8)
    var widthMeters = 0f
        private set
    var heightMeters = 0f
        private set

    private val pairA = IntArray(MAX_PAIRS)
    private val pairB = IntArray(MAX_PAIRS)
    private var pairCount = 0
    private val ix = FloatArray(4)
    private val iy = FloatArray(4)
    private val vxs = FloatArray(4)
    private val vys = FloatArray(4)
    private val world = FloatArray(12)
    private val ray = FloatArray(6)
    private var cx = 0f
    private var cy = 0f

    fun find(s: QuadSnapshot): Boolean {
        found = false
        if (!s.hasPlane) return false
        val n = detector.detect(s.gray, s.width, s.height)
        if (n < 4) return false
        cx = (s.width - 1) / 2f
        cy = (s.height - 1) / 2f

        pairCount = 0
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (pairCount >= MAX_PAIRS) break
                if (angleDiff(detector.lineTheta[i], detector.lineTheta[j]) > PARALLEL_TOLERANCE) continue
                if (separation(i, j) < MIN_SEPARATION_PX) continue
                pairA[pairCount] = i
                pairB[pairCount] = j
                pairCount++
            }
        }

        var bestScore = Float.MAX_VALUE
        for (p in 0 until pairCount) {
            for (q in p + 1 until pairCount) {
                val a = pairA[p]
                val b = pairB[p]
                val c = pairA[q]
                val d = pairB[q]
                if (a == c || a == d || b == c || b == d) continue
                if (angleDiff(detector.lineTheta[a], detector.lineTheta[c]) < MIN_CROSS_ANGLE) continue
                if (!intersect(a, c, 0) || !intersect(a, d, 1) || !intersect(b, d, 2) || !intersect(b, c, 3)) continue
                if (!inside(s) || !convex()) continue
                if (area() < MIN_AREA_FRACTION * s.width * s.height) continue
                if (!supported(a, 0, 1) || !supported(d, 1, 2) || !supported(b, 2, 3) || !supported(c, 3, 0)) continue
                if (!liftAll(s) || !rectangular()) continue
                var mx = 0f
                var my = 0f
                for (k in 0 until 4) { mx += vxs[k]; my += vys[k] }
                val dx = mx / 4f - s.viewWidth / 2f
                val dy = my / 4f - s.viewHeight / 2f
                val score = dx * dx + dy * dy
                if (score < bestScore) {
                    bestScore = score
                    world.copyInto(corners)
                    for (k in 0 until 4) { cornersView[k * 2] = vxs[k]; cornersView[k * 2 + 1] = vys[k] }
                    widthMeters = (dist(world, 0, 1) + dist(world, 2, 3)) / 2f
                    heightMeters = (dist(world, 1, 2) + dist(world, 3, 0)) / 2f
                    found = true
                }
            }
        }
        return found
    }

    private fun angleDiff(t1: Float, t2: Float): Float {
        var d = abs(t1 - t2) % PI.toFloat()
        if (d > PI.toFloat() / 2f) d = PI.toFloat() - d
        return d
    }

    /** Distance between two near-parallel lines (normals may point opposite ways). */
    private fun separation(i: Int, j: Int): Float {
        val sameWay = cos(detector.lineTheta[i] - detector.lineTheta[j]) >= 0f
        return abs(detector.lineRho[i] - (if (sameWay) detector.lineRho[j] else -detector.lineRho[j]))
    }

    private fun intersect(i: Int, j: Int, k: Int): Boolean {
        val ci = cos(detector.lineTheta[i])
        val si = sin(detector.lineTheta[i])
        val cj = cos(detector.lineTheta[j])
        val sj = sin(detector.lineTheta[j])
        val det = ci * sj - si * cj
        if (abs(det) < 1e-4f) return false
        ix[k] = cx + (detector.lineRho[i] * sj - detector.lineRho[j] * si) / det
        iy[k] = cy + (ci * detector.lineRho[j] - cj * detector.lineRho[i]) / det
        return true
    }

    private fun inside(s: QuadSnapshot): Boolean {
        for (k in 0 until 4) {
            if (ix[k] < -2f || iy[k] < -2f || ix[k] > s.width + 1f || iy[k] > s.height + 1f) return false
        }
        return true
    }

    private fun convex(): Boolean {
        var sign = 0
        for (k in 0 until 4) {
            val k1 = (k + 1) % 4
            val k2 = (k + 2) % 4
            val cross = (ix[k1] - ix[k]) * (iy[k2] - iy[k1]) - (iy[k1] - iy[k]) * (ix[k2] - ix[k1])
            val sg = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
            if (sg == 0) return false
            if (sign == 0) sign = sg else if (sg != sign) return false
        }
        return true
    }

    private fun area(): Float {
        var sum = 0f
        for (k in 0 until 4) {
            val k1 = (k + 1) % 4
            sum += ix[k] * iy[k1] - ix[k1] * iy[k]
        }
        return abs(sum) / 2f
    }

    /** The quad edge k1→k2 must be at least half covered by line [line]'s detected extent. */
    private fun supported(line: Int, k1: Int, k2: Int): Boolean {
        val dx = -sin(detector.lineTheta[line])
        val dy = cos(detector.lineTheta[line])
        val t1 = (ix[k1] - cx) * dx + (iy[k1] - cy) * dy
        val t2 = (ix[k2] - cx) * dx + (iy[k2] - cy) * dy
        val l1 = (detector.lineX1[line] - cx) * dx + (detector.lineY1[line] - cy) * dy
        val l2 = (detector.lineX2[line] - cx) * dx + (detector.lineY2[line] - cy) * dy
        val edge = abs(t2 - t1)
        if (edge < 1f) return false
        val overlap = min(max(t1, t2), max(l1, l2)) - max(min(t1, t2), min(l1, l2))
        return overlap / edge >= MIN_EDGE_SUPPORT
    }

    private fun liftAll(s: QuadSnapshot): Boolean {
        val m = s.imageToView
        val c = s.cameraPosition
        val pn = s.planeNormal
        val pp = s.planePoint
        for (k in 0 until 4) {
            val vx = m[0] * ix[k] + m[1] * iy[k] + m[2]
            val vy = m[3] * ix[k] + m[4] * iy[k] + m[5]
            vxs[k] = vx
            vys[k] = vy
            if (!Mat4.unprojectRay(s.invViewProjection, s.viewWidth, s.viewHeight, vx, vy, ray)) return false
            val denom = ray[3] * pn[0] + ray[4] * pn[1] + ray[5] * pn[2]
            if (abs(denom) < 1e-4f) return false
            val t = ((pp[0] - c[0]) * pn[0] + (pp[1] - c[1]) * pn[1] + (pp[2] - c[2]) * pn[2]) / denom
            if (t <= 0f || t > 10f) return false
            world[k * 3] = c[0] + ray[3] * t
            world[k * 3 + 1] = c[1] + ray[4] * t
            world[k * 3 + 2] = c[2] + ray[5] * t
        }
        return true
    }

    private fun rectangular(): Boolean {
        for (k in 0 until 4) {
            val p = (k + 3) % 4
            val nx = (k + 1) % 4
            val ax = world[p * 3] - world[k * 3]
            val ay = world[p * 3 + 1] - world[k * 3 + 1]
            val az = world[p * 3 + 2] - world[k * 3 + 2]
            val bx = world[nx * 3] - world[k * 3]
            val by = world[nx * 3 + 1] - world[k * 3 + 1]
            val bz = world[nx * 3 + 2] - world[k * 3 + 2]
            val la = sqrt(ax * ax + ay * ay + az * az)
            val lb = sqrt(bx * bx + by * by + bz * bz)
            if (la < MIN_SIDE_METERS || la > MAX_SIDE_METERS || lb < MIN_SIDE_METERS || lb > MAX_SIDE_METERS) return false
            if (abs((ax * bx + ay * by + az * bz) / (la * lb)) > MAX_CORNER_COS) return false
        }
        return true
    }

    private fun dist(a: FloatArray, i: Int, j: Int): Float {
        val dx = a[i * 3] - a[j * 3]
        val dy = a[i * 3 + 1] - a[j * 3 + 1]
        val dz = a[i * 3 + 2] - a[j * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val MAX_LINES = 8
        const val MAX_PAIRS = 28
        const val PARALLEL_TOLERANCE = (20.0 * PI / 180.0).toFloat()
        const val MIN_CROSS_ANGLE = (50.0 * PI / 180.0).toFloat()
        const val MIN_SEPARATION_PX = 20f
        const val MIN_AREA_FRACTION = 0.02f
        const val MIN_EDGE_SUPPORT = 0.5f
        const val MIN_SIDE_METERS = 0.05f
        const val MAX_SIDE_METERS = 3f
        const val MAX_CORNER_COS = 0.1392f // cos 82° → 90° ± 8°
    }
}

/** Confirms a rectangle after 3 consistent detections; drops it 1 s after the last one. */
class QuadTracker {
    var confirmed = false
        private set
    val corners = FloatArray(12)
    var widthMeters = 0f
        private set
    var heightMeters = 0f
        private set

    private val candidate = FloatArray(12)
    private var streak = 0
    private var lastSeenMs = 0L

    fun update(finder: QuadFinder, found: Boolean, nowMs: Long) {
        if (found) {
            streak = if (streak > 0 && matches(finder.corners)) streak + 1 else 1
            finder.corners.copyInto(candidate)
            lastSeenMs = nowMs
            if (streak >= CONFIRM_STREAK) {
                confirmed = true
                candidate.copyInto(corners)
                widthMeters = finder.widthMeters
                heightMeters = finder.heightMeters
            }
        } else {
            streak = 0
            if (nowMs - lastSeenMs > KEEP_MS) confirmed = false
        }
    }

    fun addTargets(out: SnapTargets) {
        if (!confirmed) return
        for (k in 0 until 4) {
            val o = k * 3
            val n = ((k + 1) % 4) * 3
            out.addCorner(RECT_KEY_BASE + k, corners[o], corners[o + 1], corners[o + 2])
            out.addEdge(RECT_KEY_BASE + 4 + k, corners[o], corners[o + 1], corners[o + 2], corners[n], corners[n + 1], corners[n + 2])
        }
    }

    fun clear() {
        confirmed = false
        streak = 0
    }

    private fun matches(next: FloatArray): Boolean {
        for (k in 0 until 4) {
            var best = Float.MAX_VALUE
            for (j in 0 until 4) {
                val dx = next[k * 3] - candidate[j * 3]
                val dy = next[k * 3 + 1] - candidate[j * 3 + 1]
                val dz = next[k * 3 + 2] - candidate[j * 3 + 2]
                best = min(best, dx * dx + dy * dy + dz * dz)
            }
            if (best > MATCH_METERS * MATCH_METERS) return false
        }
        return true
    }

    companion object {
        const val RECT_KEY_BASE = 1L shl 40
        private const val CONFIRM_STREAK = 3
        private const val KEEP_MS = 1_000L
        private const val MATCH_METERS = 0.015f
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.perception.QuadFinderTest" --tests "com.example.measureapp.engine.session.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine app/src/test/java/com/example/measureapp/engine/perception/QuadFinderTest.kt
git commit -m "Add image-based rectangle detection and one-tap rectangle areas

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 7: Overlay primitives for rectangles, object brackets and person height

**Files:**
- Modify: `app/src/main/java/com/example/measureapp/engine/overlay/OverlayFrame.kt`
- Modify: `app/src/main/java/com/example/measureapp/engine/overlay/OverlayBuilder.kt`
- Modify: `app/src/main/java/com/example/measureapp/ui/measure/OverlayRenderer.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/overlay/OverlayExtrasTest.kt`

**Interfaces:**
- Produces: `enum class PolygonStyle { AREA, RECTANGLE }` + `OverlayFrame.polygonStyle`, `beginPolygon(style = AREA)`; new `LineStyle` values `RECT_EDGE, RECT_BRACKET, OBJECT_BRACKET, PERSON, PERSON_STABLE`; new `LabelStyle.RECT_DIMS`; `OverlayInput.rectangle: FloatArray?` (12 world floats) + `rectangleWidth/rectangleHeight`, `objectBox: FloatArray?` (left, top, right, bottom in view px), `person: FloatArray?` (head x/y, feet x/y in view px) + `personLabel: FormattedValue?` + `personStable`.
- Visuals per the canvas (artboards 8 and 9): rectangle = Laser fill 12 % + thin Laser outline + 3.5 dp Laser corner brackets (2.4 cm arms) + a Laser-glass dims pill (`14.8 × 21.0 cm`); object = white viewfinder L-brackets; person = vertical line with caps and a value label, Laser when stable.

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/example/measureapp/engine/overlay/OverlayExtrasTest.kt`
```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class OverlayExtrasTest {
    private val projector = ScreenProjector()
    private val session = MeasurementSession()
    private val builder = OverlayBuilder(session, projector)
    private val frame = OverlayFrame()
    private val input = OverlayInput()

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    private val rect = floatArrayOf(-0.074f, -0.105f, -1f, 0.074f, -0.105f, -1f, 0.074f, 0.105f, -1f, -0.074f, 0.105f, -1f)

    @Test fun rectangleOfferDrawsFillOutlineBracketsAndDims() {
        input.rectangle = rect
        input.rectangleWidth = 0.148f
        input.rectangleHeight = 0.21f
        builder.build(frame, input)
        assertEquals(1, frame.polygonCount)
        assertEquals(PolygonStyle.RECTANGLE, frame.polygonStyle[0])
        assertEquals(4, frame.countLines(LineStyle.RECT_EDGE))
        assertEquals(8, frame.countLines(LineStyle.RECT_BRACKET))
        val i = (0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }
        assertEquals("14.8 × 21.0", frame.labelValue[i])
        assertEquals("cm", frame.labelUnit[i])
    }

    @Test fun rectangleHiddenWhileDrawing() {
        session.placeNew(PointId(1), Vec3(0f, 0f, -1f), Vec3.UP)
        input.rectangle = rect
        input.rectangleWidth = 0.148f
        input.rectangleHeight = 0.21f
        builder.build(frame, input)
        assertEquals(0, frame.countLines(LineStyle.RECT_EDGE))
    }

    @Test fun mixedUnitDimsSpellBothOut() {
        input.rectangle = rect
        input.rectangleWidth = 1.2f
        input.rectangleHeight = 0.85f
        builder.build(frame, input)
        val i = (0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }
        assertEquals("1.20 m × 85.0 cm", frame.labelValue[i])
        assertEquals("", frame.labelUnit[i])
    }

    @Test fun objectBoxDrawsFourLBrackets() {
        input.objectBox = floatArrayOf(300f, 800f, 700f, 1200f)
        builder.build(frame, input)
        assertEquals(8, frame.countLines(LineStyle.OBJECT_BRACKET))
    }

    @Test fun personIndicatorDrawsLineCapsAndLabel() {
        input.person = floatArrayOf(500f, 400f, 500f, 1600f)
        input.personLabel = FormattedValue("1.78", "m")
        input.personStable = true
        builder.build(frame, input)
        assertEquals(3, frame.countLines(LineStyle.PERSON_STABLE))
        assertEquals(1, frame.countLabels(LabelStyle.VALUE))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.OverlayExtrasTest"`
Expected: FAIL — `Unresolved reference: PolygonStyle`.

- [ ] **Step 3: Write the implementation**

In `OverlayFrame.kt`:
- change `enum class LineStyle { MEASURED, LIVE, CLOSING, GUIDE, TICK, PLUMB, LEVEL_BAR }` to `enum class LineStyle { MEASURED, LIVE, CLOSING, GUIDE, TICK, PLUMB, LEVEL_BAR, RECT_EDGE, RECT_BRACKET, OBJECT_BRACKET, PERSON, PERSON_STABLE }`;
- change `enum class LabelStyle { VALUE, LIVE_VALUE, SIDE_VALUE, AREA_BADGE, TICK_NUMBER }` to `enum class LabelStyle { VALUE, LIVE_VALUE, SIDE_VALUE, AREA_BADGE, TICK_NUMBER, RECT_DIMS }`;
- add `enum class PolygonStyle { AREA, RECTANGLE }` after `ReticleStyle`;
- add the field `val polygonStyle = arrayOfNulls<PolygonStyle>(MAX_POLYGONS)` next to `polygonSize`;
- replace `fun beginPolygon(): Boolean {` and its first line with:
```kotlin
    fun beginPolygon(style: PolygonStyle = PolygonStyle.AREA): Boolean {
        if (polygonCount >= MAX_POLYGONS) return false
        polygonStyle[polygonCount] = style
```

In `OverlayBuilder.kt`, add to `class OverlayInput`:
```kotlin
    /** Confirmed rectangle offer: 4 world corners (12 floats) and its side lengths in metres. */
    var rectangle: FloatArray? = null
    var rectangleWidth = 0f
    var rectangleHeight = 0f
    /** ML object box in view px: left, top, right, bottom. */
    var objectBox: FloatArray? = null
    /** Person indicator in view px: head x, head y, feet x, feet y. */
    var person: FloatArray? = null
    var personLabel: FormattedValue? = null
    var personStable = false
```
in `build(...)`, after `drawDraft(out, input)`, add:
```kotlin
        if (session.draft.isEmpty()) drawRectangle(out, input)
        drawObjectBox(out, input)
        drawPerson(out, input)
```
and add these private functions to `OverlayBuilder` (before `normalOf`):
```kotlin
    private fun drawRectangle(out: OverlayFrame, input: OverlayInput) {
        val r = input.rectangle ?: return
        if (out.beginPolygon(PolygonStyle.RECTANGLE)) {
            var ok = true
            for (k in 0 until 4) {
                if (projector.project(r[k * 3], r[k * 3 + 1], r[k * 3 + 2], pt)) out.addPolygonPoint(pt[0], pt[1]) else ok = false
            }
            out.endPolygon(keep = ok)
        }
        for (k in 0 until 4) {
            val o = k * 3
            val n = ((k + 1) % 4) * 3
            val p = ((k + 3) % 4) * 3
            if (projector.projectSegment(r[o], r[o + 1], r[o + 2], r[n], r[n + 1], r[n + 2], seg)) {
                out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.RECT_EDGE)
            }
            bracketArm(out, r, o, n)
            bracketArm(out, r, o, p)
        }
        if (projector.project((r[0] + r[6]) / 2f, (r[1] + r[7]) / 2f, (r[2] + r[8]) / 2f, pt)) {
            val w = MeasureFormatter.distance(input.rectangleWidth, input.units)
            val h = MeasureFormatter.distance(input.rectangleHeight, input.units)
            if (w.unit == h.unit) {
                out.addLabel("${w.value} × ${h.value}", w.unit, pt[0], pt[1], LabelStyle.RECT_DIMS)
            } else {
                out.addLabel("${w.text} × ${h.text}", "", pt[0], pt[1], LabelStyle.RECT_DIMS)
            }
        }
    }

    /** A 2.4 cm corner arm from corner [o] toward corner [toward]. */
    private fun bracketArm(out: OverlayFrame, r: FloatArray, o: Int, toward: Int) {
        val dx = r[toward] - r[o]
        val dy = r[toward + 1] - r[o + 1]
        val dz = r[toward + 2] - r[o + 2]
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-4f) return
        val s = min(BRACKET_ARM_METERS, len / 3f) / len
        if (projector.projectSegment(r[o], r[o + 1], r[o + 2], r[o] + dx * s, r[o + 1] + dy * s, r[o + 2] + dz * s, seg)) {
            out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.RECT_BRACKET)
        }
    }

    private fun drawObjectBox(out: OverlayFrame, input: OverlayInput) {
        val b = input.objectBox ?: return
        val l = b[0]; val t = b[1]; val r = b[2]; val btm = b[3]
        val arm = min(OBJECT_ARM_DP * input.density, min((r - l) / 4f, (btm - t) / 4f))
        if (arm <= 0f) return
        out.addLine(l, t, l + arm, t, LineStyle.OBJECT_BRACKET); out.addLine(l, t, l, t + arm, LineStyle.OBJECT_BRACKET)
        out.addLine(r, t, r - arm, t, LineStyle.OBJECT_BRACKET); out.addLine(r, t, r, t + arm, LineStyle.OBJECT_BRACKET)
        out.addLine(l, btm, l + arm, btm, LineStyle.OBJECT_BRACKET); out.addLine(l, btm, l, btm - arm, LineStyle.OBJECT_BRACKET)
        out.addLine(r, btm, r - arm, btm, LineStyle.OBJECT_BRACKET); out.addLine(r, btm, r, btm - arm, LineStyle.OBJECT_BRACKET)
    }

    private fun drawPerson(out: OverlayFrame, input: OverlayInput) {
        val p = input.person ?: return
        val style = if (input.personStable) LineStyle.PERSON_STABLE else LineStyle.PERSON
        val cap = PERSON_CAP_DP * input.density
        out.addLine(p[0], p[1], p[2], p[3], style)
        out.addLine(p[0] - cap, p[1], p[0] + cap, p[1], style)
        out.addLine(p[2] - cap, p[3], p[2] + cap, p[3], style)
        input.personLabel?.let { out.addLabel(it.value, it.unit, p[0], p[1] - PERSON_LABEL_OFFSET_DP * input.density, LabelStyle.VALUE) }
    }
```
and add to its `companion object`:
```kotlin
        const val BRACKET_ARM_METERS = 0.024f
        const val OBJECT_ARM_DP = 18f
        const val PERSON_CAP_DP = 10f
        const val PERSON_LABEL_OFFSET_DP = 20f
```

In `OverlayRenderer.kt`:
- in `drawPolygons`, replace the `drawPath(polygonPath, ...)` line with:
```kotlin
            val alpha = if (f.polygonStyle[p] == PolygonStyle.RECTANGLE) 0.12f else 0.14f
            drawPath(polygonPath, MeasureColors.Laser.copy(alpha = alpha))
```
- in `drawLineShadow`, change the width `when` to:
```kotlin
        val width = when (style) {
            LineStyle.TICK -> 3f
            LineStyle.RECT_BRACKET -> 6f
            LineStyle.OBJECT_BRACKET -> 5f
            LineStyle.PLUMB, LineStyle.RECT_EDGE, LineStyle.PERSON, LineStyle.PERSON_STABLE -> return
            else -> 4.5f
        } * dp
```
- in `drawLineStroke`, add these branches to the `when`:
```kotlin
            LineStyle.RECT_EDGE -> Triple(MeasureColors.Laser.copy(alpha = 0.75f), 1.5f, null)
            LineStyle.RECT_BRACKET -> Triple(MeasureColors.Laser, 3.5f, null)
            LineStyle.OBJECT_BRACKET -> Triple(MeasureColors.Paper, 2.5f, null)
            LineStyle.PERSON -> Triple(MeasureColors.Paper.copy(alpha = 0.86f), 2f, null)
            LineStyle.PERSON_STABLE -> Triple(MeasureColors.Laser, 2f, null)
```
- in `drawLabel`, make the background `when` also map `LabelStyle.RECT_DIMS -> MeasureColors.LaserGlass`, draw its border with `MeasureColors.Laser.copy(alpha = 0.5f)` instead of `GlassBorder`, and in `layout()` give `RECT_DIMS` the base style `valueStyle.copy(fontSize = 17.sp)`; add the import `com.example.measureapp.engine.overlay.PolygonStyle`.

- [ ] **Step 4: Run tests and compile**

Run: `./gradlew :app:testDebugUnitTest :app:compileDebugKotlin`
Expected: PASS, `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/measureapp/engine/overlay app/src/main/java/com/example/measureapp/ui/measure/OverlayRenderer.kt app/src/test/java/com/example/measureapp/engine/overlay/OverlayExtrasTest.kt
git commit -m "Draw rectangle offers, object brackets and the person-height indicator

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 8: Wire perception, rectangles, ML and thermal handling into the AR screen

**Files:**
- Create: `app/src/main/java/com/example/measureapp/ar/perception/PerceptionWorker.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/perception/CameraImageHub.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/perception/DepthSampler.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/perception/PerceptionPipeline.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/ThermalGovernor.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/QaLog.kt`
- Replace: `app/src/main/java/com/example/measureapp/ar/ml/PersonHeightEstimator.kt`, `ar/ml/ObjectMeasureSuggester.kt`, `ar/ml/MeasurementAutoLabeler.kt`
- Create: `app/src/main/java/com/example/measureapp/ar/ml/MlCoordinator.kt`, `ar/ml/SmartSuggestions.kt`
- Replace: `app/src/main/java/com/example/measureapp/ar/FrameController.kt`, `ui/measure/MeasureViewModel.kt`
- Modify: `ui/measure/MeasureUiState.kt`, `ui/measure/StatusCopy.kt`, `ui/components/Chrome.kt`, `ui/measure/MeasureScreen.kt`, `data/local/dao/MeasurementDaos.kt`, `data/repository/MeasurementRepository.kt`
- Test: `app/src/test/java/com/example/measureapp/ui/measure/StatusCopyTest.kt` (rectangle case)

**Interfaces:**
- Consumes: Tasks 1–7; Plan 1 `FrameController`/`MeasureViewModel` contracts.
- Produces:
  - `PerceptionWorker` (`edgeSnapshot`, `quadSnapshot`, `quadFinder`, `canSubmitEdges/Quad`, `submitEdges/Quad`, `pollEdges(out)`, `pollQuad(): Boolean?`).
  - `CameraImageHub` (`acquire`, `fillEdgeWindow`, `fillQuad`).
  - `DepthSampler` (`fill(frame, snapshot, cpuImageWidth)`, `everAcquired`).
  - `PerceptionPipeline` (`edges`, `rectangles`, `depthWorking`, `consume(nowMs)`, `schedule(...)`, `clear()`).
  - `ThermalGovernor(context)` (`level: StateFlow<PerformanceLevel>`, `start(scope)`, `stop()`).
  - `QaLog`.
  - `MlCoordinator` (one inference in flight; alternates pose/object on `mlEvery`; label requests jump the queue).
  - `SmartSuggestions` (`Suggestion.ObjectWidth/PersonHeight`, `objectBox`, `person`, `objectAnchors()`).
  - `FrameController(session, smart)` gains `rectanglesEnabled`, `objectsEnabled`, `personEnabled`, `performance`, `smartPaused`, `depthWorking`, `rectangleOffer`, `suggestion`, `requestLabel`, `applyObjectSuggestion()`, `close()`.
  - `MeasureUiState.suggestion: SuggestionUi?`, `rectangleOffer`.
  - `SuggestionPill`.
  - `MeasurementRepository.setLabel(id, label)`.
- The ML Kit consumers receive the `Image` itself and close it when inference completes (spec §7.2 review change 3).

- [ ] **Step 1: Write the failing test**

Add to `StatusCopyTest`:
```kotlin
    @Test fun rectangleOffer() {
        val c = copy(MeasureUiState(phase = TrackingPhase.READY, rectangleOffer = true))
        assertEquals(StatusCopy("Rectangle found", "Tap + to add all four sides", null, null), c)
    }
```
Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.measure.StatusCopyTest"`
Expected: FAIL — `No parameter with name 'rectangleOffer' found`.

- [ ] **Step 2: Perception plumbing**

`app/src/main/java/com/example/measureapp/ar/perception/PerceptionWorker.kt`
```kotlin
package com.example.measureapp.ar.perception

import android.os.Handler
import android.os.HandlerThread
import com.example.measureapp.engine.perception.EdgeAnalyzer
import com.example.measureapp.engine.perception.PerceptionResult
import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.example.measureapp.engine.perception.QuadFinder
import com.example.measureapp.engine.perception.QuadSnapshot

/**
 * The single background thread for edge and rectangle analysis (spec §7.2). The GL thread fills
 * a snapshot only while its job is idle, then submits it; results are published with a sequence
 * number and copied out on the GL thread. Jobs are preallocated Runnables: nothing is allocated
 * per analysis.
 */
class PerceptionWorker : AutoCloseable {
    private val thread = HandlerThread("measure-perception").apply { start() }
    private val handler = Handler(thread.looper)

    val edgeSnapshot = PerceptionSnapshot()
    val quadSnapshot = QuadSnapshot()
    val quadFinder = QuadFinder()

    private val analyzer = EdgeAnalyzer()
    private val edgeWork = PerceptionResult()
    private val edgeShared = PerceptionResult()
    private val lock = Any()

    @Volatile private var edgeBusy = false
    @Volatile private var quadBusy = false
    @Volatile private var edgeSeq = 0
    @Volatile private var quadSeq = 0
    @Volatile private var quadFound = false
    private var edgeConsumed = 0
    private var quadConsumed = 0

    private val edgeJob = Runnable {
        try {
            analyzer.analyze(edgeSnapshot, edgeWork)
            synchronized(lock) { edgeShared.copyFrom(edgeWork) }
            edgeSeq += 1
        } finally {
            edgeBusy = false
        }
    }

    private val quadJob = Runnable {
        try {
            quadFound = quadFinder.find(quadSnapshot)
            quadSeq += 1
        } finally {
            quadBusy = false
        }
    }

    val canSubmitEdges: Boolean get() = !edgeBusy

    /** Also waits until the previous rectangle result was read, so [quadFinder] is never overwritten early. */
    val canSubmitQuad: Boolean get() = !quadBusy && quadSeq == quadConsumed

    fun submitEdges() {
        edgeBusy = true
        handler.post(edgeJob)
    }

    fun submitQuad() {
        quadBusy = true
        handler.post(quadJob)
    }

    fun pollEdges(out: PerceptionResult): Boolean {
        val seq = edgeSeq
        if (seq == edgeConsumed) return false
        synchronized(lock) { out.copyFrom(edgeShared) }
        edgeConsumed = seq
        return true
    }

    /** null = nothing new; otherwise whether the finished search found a rectangle (held by [quadFinder]). */
    fun pollQuad(): Boolean? {
        val seq = quadSeq
        if (seq == quadConsumed) return null
        quadConsumed = seq
        return quadFound
    }

    override fun close() {
        thread.quitSafely()
    }
}
```

`app/src/main/java/com/example/measureapp/ar/perception/CameraImageHub.kt`
```kotlin
package com.example.measureapp.ar.perception

import android.media.Image
import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.example.measureapp.engine.perception.QuadSnapshot
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * At most one acquireCameraImage() per frame (spec §7.2). Copies what the perception worker needs
 * out of the YUV_420_888 Y plane into preallocated snapshots; the caller then hands the Image to
 * ML Kit or closes it.
 */
class CameraImageHub {
    private val src = FloatArray(6)
    private val dst = FloatArray(6)
    private val viewPoint = FloatArray(2)
    private val imagePoint = FloatArray(2)

    fun acquire(frame: Frame): Image? = try {
        frame.acquireCameraImage()
    } catch (e: Exception) {
        null // NotYetAvailable / ResourceExhausted: skip this frame
    }

    /** Copies the square Y window centred on view point (viewX, viewY) into [s]. */
    fun fillEdgeWindow(image: Image, frame: Frame, viewX: Float, viewY: Float, s: PerceptionSnapshot): Boolean {
        val size = s.maxWindow
        if (image.width < size || image.height < size) return false
        viewPoint[0] = viewX
        viewPoint[1] = viewY
        frame.transformCoordinates2d(Coordinates2d.VIEW, viewPoint, Coordinates2d.IMAGE_PIXELS, imagePoint)
        val ox = (imagePoint[0].roundToInt() - size / 2).coerceIn(0, image.width - size)
        val oy = (imagePoint[1].roundToInt() - size / 2).coerceIn(0, image.height - size)
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        for (row in 0 until size) {
            buffer.position((oy + row) * rowStride + ox)
            buffer.get(s.gray, row * size, size)
        }
        s.windowWidth = size
        s.windowHeight = size
        s.windowOriginX = ox.toFloat()
        s.windowOriginY = oy.toFloat()
        imageToView(frame, s.imageToView, 1f)
        return true
    }

    /** Subsamples the whole Y plane into [q] (e.g. 1280×720 → 320×180). */
    fun fillQuad(image: Image, frame: Frame, q: QuadSnapshot): Boolean {
        val step = image.width / q.maxWidth
        if (step < 1) return false
        val w = min(q.maxWidth, image.width / step)
        val h = min(q.maxHeight, image.height / step)
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        for (y in 0 until h) {
            val rowBase = y * step * rowStride
            for (x in 0 until w) q.gray[y * w + x] = buffer.get(rowBase + x * step)
        }
        q.width = w
        q.height = h
        imageToView(frame, q.imageToView, step.toFloat())
        return true
    }

    /** CPU-image px (in units of [scale] px) → view px, from three transformed reference points. */
    private fun imageToView(frame: Frame, out: FloatArray, scale: Float) {
        src[0] = 0f; src[1] = 0f
        src[2] = REF; src[3] = 0f
        src[4] = 0f; src[5] = REF
        frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, src, Coordinates2d.VIEW, dst)
        val ox = dst[0]
        val oy = dst[1]
        out[0] = (dst[2] - ox) / REF * scale
        out[1] = (dst[4] - ox) / REF * scale
        out[2] = ox
        out[3] = (dst[3] - oy) / REF * scale
        out[4] = (dst[5] - oy) / REF * scale
        out[5] = oy
    }

    private companion object {
        const val REF = 1000f
    }
}
```

`app/src/main/java/com/example/measureapp/ar/perception/DepthSampler.kt`
```kotlin
package com.example.measureapp.ar.perception

import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.google.ar.core.Frame
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Copies a depth window (16-bit millimetres, sensor-aligned with the CPU image) around the edge
 * window into the snapshot. We read the depth image directly rather than relying on ARCore's
 * DepthPoint hit test, which is unreliable on the S25 Ultra at session start (spec §2).
 */
class DepthSampler {
    var everAcquired = false
        private set

    fun fill(frame: Frame, s: PerceptionSnapshot, cpuImageWidth: Int) {
        s.hasDepth = false
        val image = try {
            frame.acquireDepthImage16Bits()
        } catch (e: Exception) {
            return
        }
        try {
            everAcquired = true
            val size = s.maxDepth
            if (image.width < size || image.height < size || cpuImageWidth <= 0) return
            val scale = image.width.toFloat() / cpuImageWidth
            val cx = ((s.windowOriginX + s.windowWidth / 2f) * scale).roundToInt()
            val cy = ((s.windowOriginY + s.windowHeight / 2f) * scale).roundToInt()
            val ox = (cx - size / 2).coerceIn(0, image.width - size)
            val oy = (cy - size / 2).coerceIn(0, image.height - size)
            val plane = image.planes[0]
            val buffer = plane.buffer.order(ByteOrder.nativeOrder())
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            for (row in 0 until size) {
                val base = (oy + row) * rowStride + ox * pixelStride
                for (col in 0 until size) s.depthMm[row * size + col] = buffer.getShort(base + col * pixelStride)
            }
            s.depthWidth = size
            s.depthHeight = size
            s.depthOriginX = ox
            s.depthOriginY = oy
            s.depthPerImagePixel = scale
            s.hasDepth = true
        } finally {
            image.close()
        }
    }
}
```

`app/src/main/java/com/example/measureapp/ar/perception/PerceptionPipeline.kt`
```kotlin
package com.example.measureapp.ar.perception

import android.media.Image
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.perception.EdgeTracker
import com.example.measureapp.engine.perception.PerceptionResult
import com.example.measureapp.engine.perception.QuadTracker
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import timber.log.Timber

/** GL-thread side of perception: schedules analyses and folds finished results into the trackers. */
class PerceptionPipeline : AutoCloseable {
    private val worker = PerceptionWorker()
    private val hub = CameraImageHub()
    private val depth = DepthSampler()
    private val result = PerceptionResult()

    val edges = EdgeTracker()
    val rectangles = QuadTracker()
    val depthWorking: Boolean get() = depth.everAcquired

    fun consume(nowMs: Long) {
        if (worker.pollEdges(result)) edges.update(result, nowMs)
        val found = worker.pollQuad()
        if (found != null) rectangles.update(worker.quadFinder, found, nowMs)
    }

    /**
     * Acquires at most one camera image and feeds whichever consumers are due. When [ml] is given
     * it receives the Image and becomes responsible for closing it.
     */
    fun schedule(
        frame: Frame,
        projector: ScreenProjector,
        cameraPose: Pose,
        hit: HitCandidate?,
        wantEdges: Boolean,
        wantQuad: Boolean,
        ml: ((Image) -> Unit)?,
        nowMs: Long,
    ) {
        val edgesNow = wantEdges && worker.canSubmitEdges
        val quadNow = wantQuad && worker.canSubmitQuad && hit != null && hit.kind == HitKind.PLANE
        if (!edgesNow && !quadNow && ml == null) return
        val image = hub.acquire(frame) ?: return
        var handedOff = false
        try {
            if (edgesNow) {
                val s = worker.edgeSnapshot
                if (hub.fillEdgeWindow(image, frame, projector.width / 2f, projector.height / 2f, s)) {
                    projector.copyInverseViewProjection(s.invViewProjection)
                    projector.cameraForward(s.cameraForward)
                    s.viewWidth = projector.width
                    s.viewHeight = projector.height
                    s.cameraPosition[0] = cameraPose.tx(); s.cameraPosition[1] = cameraPose.ty(); s.cameraPosition[2] = cameraPose.tz()
                    s.hasPlane = fillPlane(hit, s.planePoint, s.planeNormal)
                    depth.fill(frame, s, image.width)
                    s.timestampMs = nowMs
                    worker.submitEdges()
                }
            }
            if (quadNow) {
                val q = worker.quadSnapshot
                if (hub.fillQuad(image, frame, q)) {
                    projector.copyInverseViewProjection(q.invViewProjection)
                    q.viewWidth = projector.width
                    q.viewHeight = projector.height
                    q.cameraPosition[0] = cameraPose.tx(); q.cameraPosition[1] = cameraPose.ty(); q.cameraPosition[2] = cameraPose.tz()
                    q.hasPlane = fillPlane(hit, q.planePoint, q.planeNormal)
                    q.timestampMs = nowMs
                    worker.submitQuad()
                }
            }
            if (ml != null) {
                handedOff = true
                ml(image)
            }
        } catch (e: Exception) {
            Timber.w(e, "Perception scheduling failed")
        } finally {
            if (!handedOff) image.close()
        }
    }

    fun clear() {
        edges.clear()
        rectangles.clear()
    }

    override fun close() = worker.close()

    private fun fillPlane(hit: HitCandidate?, point: FloatArray, normal: FloatArray): Boolean {
        if (hit == null || hit.kind != HitKind.PLANE) return false
        point[0] = hit.position.x; point[1] = hit.position.y; point[2] = hit.position.z
        normal[0] = hit.normal.x; normal[1] = hit.normal.y; normal[2] = hit.normal.z
        return true
    }
}
```

`app/src/main/java/com/example/measureapp/ar/ThermalGovernor.kt`
```kotlin
package com.example.measureapp.ar

import android.content.Context
import android.os.PowerManager
import com.example.measureapp.engine.perception.PerformanceLevel
import com.example.measureapp.engine.perception.ThermalPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Maps PowerManager thermal status to a [PerformanceLevel] (spec §7.6). Escalates immediately on
 * a status change; re-evaluates every 10 s so recovery steps down one level at a time.
 */
class ThermalGovernor(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val _level = MutableStateFlow(PerformanceLevel.NORMAL)
    val level: StateFlow<PerformanceLevel> = _level.asStateFlow()

    private var status = power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
    private val listener = PowerManager.OnThermalStatusChangedListener {
        status = it
        step()
    }
    private var ticker: Job? = null

    fun start(scope: CoroutineScope) {
        if (ticker != null) return
        power?.addThermalStatusListener(listener)
        step()
        ticker = scope.launch {
            while (isActive) {
                delay(RECOVERY_STEP_MS)
                step()
            }
        }
    }

    fun stop() {
        power?.removeThermalStatusListener(listener)
        ticker?.cancel()
        ticker = null
    }

    private fun step() {
        val next = ThermalPolicy.next(_level.value, status)
        if (next != _level.value) {
            QaLog.thermal(status, next)
            _level.value = next
        }
    }

    private companion object {
        const val RECOVERY_STEP_MS = 10_000L
    }
}
```

`app/src/main/java/com/example/measureapp/ar/QaLog.kt`
```kotlin
package com.example.measureapp.ar

import android.util.Log
import com.example.measureapp.BuildConfig
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.perception.PerformanceLevel
import com.example.measureapp.engine.snap.Lock

/**
 * Debug-only accuracy log, tag MEASURE_QA (spec §11): one line per tap, finished measurement,
 * rectangle and thermal change, so device rounds are graded from `adb logcat -s MEASURE_QA`.
 */
object QaLog {
    private const val TAG = "MEASURE_QA"

    fun tap(mode: String, decision: String, hit: HitCandidate?, lock: Lock?) {
        if (!BuildConfig.DEBUG) return
        val h = hit?.let { "hit=${it.kind} plane=${it.planeId} dist=%.3f".format(it.distance) } ?: "hit=none"
        val l = lock?.let { "lock=${it.kind} at=%.3f,%.3f,%.3f".format(it.position.x, it.position.y, it.position.z) } ?: "lock=none"
        Log.i(TAG, "tap mode=$mode decision=$decision $h $l")
    }

    fun measurement(kind: String, valueMeters: Float) {
        if (BuildConfig.DEBUG) Log.i(TAG, "done kind=$kind value=%.4f".format(valueMeters))
    }

    fun rectangle(widthMeters: Float, heightMeters: Float) {
        if (BuildConfig.DEBUG) Log.i(TAG, "rectangle w=%.4f h=%.4f".format(widthMeters, heightMeters))
    }

    fun thermal(status: Int, level: PerformanceLevel) {
        if (BuildConfig.DEBUG) Log.i(TAG, "thermal status=$status level=$level")
    }
}
```

- [ ] **Step 3: ML Kit consumers on the shared image**

`app/src/main/java/com/example/measureapp/ar/ml/PersonHeightEstimator.kt`
```kotlin
package com.example.measureapp.ar.ml

import android.media.Image
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions

/**
 * ML Kit pose detection on the shared camera image. Keeps the latest nose and feet positions in
 * CPU-image pixels; [SmartSuggestions] turns them into a height with plane and depth hit tests.
 */
class PersonHeightEstimator : AutoCloseable {
    private val detector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .setPreferredHardwareConfigs(PoseDetectorOptions.CPU_GPU)
            .build(),
    )
    private val landmarks = FloatArray(4)
    private var lastPoseMs = 0L

    /** Takes ownership of [image]: it is closed when inference completes. */
    fun process(image: Image, rotation: Int, onDone: () -> Unit) {
        val width = image.width
        val height = image.height
        try {
            detector.process(InputImage.fromMediaImage(image, rotation))
                .addOnSuccessListener { handle(it, width, height, rotation) }
                .addOnCompleteListener {
                    image.close()
                    onDone()
                }
        } catch (e: Exception) {
            image.close()
            onDone()
        }
    }

    /** Nose x/y then feet x/y in CPU-image px, when the last pose is fresh. */
    fun latest(nowMs: Long, out: FloatArray): Boolean {
        if (lastPoseMs == 0L || nowMs - lastPoseMs > POSE_TIMEOUT_MS) return false
        landmarks.copyInto(out)
        return true
    }

    fun reset() {
        lastPoseMs = 0L
    }

    override fun close() = detector.close()

    private fun handle(pose: Pose, width: Int, height: Int, rotation: Int) {
        val nose = pose.getPoseLandmark(PoseLandmark.NOSE)?.takeIf { it.inFrameLikelihood >= MIN_CONFIDENCE } ?: return
        var fx = 0f
        var fy = 0f
        var n = 0
        for (type in FEET) {
            val l = pose.getPoseLandmark(type) ?: continue
            if (l.inFrameLikelihood < MIN_CONFIDENCE) continue
            fx += l.position.x
            fy += l.position.y
            n++
        }
        if (n == 0) return
        uprightToSensor(nose.position.x, nose.position.y, width, height, rotation, landmarks, 0)
        uprightToSensor(fx / n, fy / n, width, height, rotation, landmarks, 2)
        lastPoseMs = SystemClock.uptimeMillis()
    }

    private companion object {
        const val MIN_CONFIDENCE = 0.6f
        const val POSE_TIMEOUT_MS = 1_500L
        val FEET = intArrayOf(PoseLandmark.LEFT_HEEL, PoseLandmark.RIGHT_HEEL, PoseLandmark.LEFT_FOOT_INDEX, PoseLandmark.RIGHT_FOOT_INDEX)
    }
}

/** ML Kit reports upright-image coordinates; convert back to sensor CPU-image px. */
internal fun uprightToSensor(x: Float, y: Float, width: Int, height: Int, rotation: Int, out: FloatArray, o: Int) {
    when (rotation) {
        90 -> { out[o] = y; out[o + 1] = height - x }
        180 -> { out[o] = width - x; out[o + 1] = height - y }
        270 -> { out[o] = width - y; out[o + 1] = x }
        else -> { out[o] = x; out[o + 1] = y }
    }
}
```

`app/src/main/java/com/example/measureapp/ar/ml/ObjectMeasureSuggester.kt`
```kotlin
package com.example.measureapp.ar.ml

import android.media.Image
import android.os.SystemClock
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlin.math.max
import kotlin.math.min

/**
 * ML Kit object detection on the shared camera image: finds the prominent object near the centre
 * and keeps its box in sensor pixels, re-projected through each new frame so the brackets track
 * the camera at full frame rate. AI finds WHAT to measure; plane geometry measures it.
 */
class ObjectMeasureSuggester : AutoCloseable {
    private val detector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableClassification()
            .build(),
    )
    private val cornersSensor = FloatArray(8)
    private val cornersView = FloatArray(8)
    private var lastTrackingId: Int? = null
    private var stableCount = 0
    private var lastResultMs = 0L

    var category: String = "Object"
        private set

    fun process(image: Image, rotation: Int, onDone: () -> Unit) {
        val width = image.width
        val height = image.height
        try {
            detector.process(InputImage.fromMediaImage(image, rotation))
                .addOnSuccessListener { handle(it, width, height, rotation) }
                .addOnCompleteListener {
                    image.close()
                    onDone()
                }
        } catch (e: Exception) {
            image.close()
            onDone()
        }
    }

    /** Stable box mapped into current view px: left, top, right, bottom. */
    fun trackedBox(frame: Frame, nowMs: Long, out: FloatArray): Boolean {
        if (stableCount < STABLE_DETECTIONS || nowMs - lastResultMs > RESULT_TIMEOUT_MS) return false
        try {
            frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, cornersSensor, Coordinates2d.VIEW, cornersView)
        } catch (e: Exception) {
            return false
        }
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            minX = min(minX, cornersView[i * 2]); maxX = max(maxX, cornersView[i * 2])
            minY = min(minY, cornersView[i * 2 + 1]); maxY = max(maxY, cornersView[i * 2 + 1])
        }
        if (maxX <= minX || maxY <= minY) return false
        out[0] = minX; out[1] = minY; out[2] = maxX; out[3] = maxY
        return true
    }

    fun reset() {
        stableCount = 0
        lastResultMs = 0L
    }

    override fun close() = detector.close()

    private fun handle(objects: List<DetectedObject>, width: Int, height: Int, rotation: Int) {
        val uprightW = if (rotation % 180 == 0) width else height
        val uprightH = if (rotation % 180 == 0) height else width
        val candidate = objects
            .filter {
                val cx = it.boundingBox.exactCenterX() / uprightW
                val cy = it.boundingBox.exactCenterY() / uprightH
                cx in (0.5f - CENTER_BAND)..(0.5f + CENTER_BAND) && cy in (0.5f - CENTER_BAND)..(0.5f + CENTER_BAND)
            }
            .maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() }
        if (candidate == null) {
            stableCount = 0
            return
        }
        val id = candidate.trackingId
        stableCount = if (id != null && id == lastTrackingId) stableCount + 1 else 1
        lastTrackingId = id
        category = candidate.labels.filter { it.confidence >= MIN_LABEL_CONFIDENCE }.maxByOrNull { it.confidence }?.text ?: "Object"
        val b = candidate.boundingBox
        uprightToSensor(b.left.toFloat(), b.top.toFloat(), width, height, rotation, cornersSensor, 0)
        uprightToSensor(b.right.toFloat(), b.top.toFloat(), width, height, rotation, cornersSensor, 2)
        uprightToSensor(b.right.toFloat(), b.bottom.toFloat(), width, height, rotation, cornersSensor, 4)
        uprightToSensor(b.left.toFloat(), b.bottom.toFloat(), width, height, rotation, cornersSensor, 6)
        lastResultMs = SystemClock.uptimeMillis()
    }

    private companion object {
        const val STABLE_DETECTIONS = 3
        const val RESULT_TIMEOUT_MS = 1_200L
        const val MIN_LABEL_CONFIDENCE = 0.5f
        const val CENTER_BAND = 0.35f
    }
}
```

`app/src/main/java/com/example/measureapp/ar/ml/MeasurementAutoLabeler.kt`
```kotlin
package com.example.measureapp.ar.ml

import android.media.Image
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions

/**
 * Names a finished measurement ("Table", "Door", …) from the shared camera image. Labels outside
 * the allowlist are dropped: an empty label beats a wrong one.
 */
class MeasurementAutoLabeler : AutoCloseable {
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(MIN_CONFIDENCE).build())

    fun label(image: Image, rotation: Int, onResult: (String?) -> Unit, onDone: () -> Unit) {
        try {
            labeler.process(InputImage.fromMediaImage(image, rotation))
                .addOnSuccessListener { labels -> onResult(labels.firstOrNull { it.text in RELEVANT_LABELS }?.text) }
                .addOnFailureListener { onResult(null) }
                .addOnCompleteListener {
                    image.close()
                    onDone()
                }
        } catch (e: Exception) {
            image.close()
            onResult(null)
            onDone()
        }
    }

    override fun close() = labeler.close()

    private companion object {
        const val MIN_CONFIDENCE = 0.65f
        val RELEVANT_LABELS = setOf(
            "Table", "Desk", "Chair", "Couch", "Sofa", "Bed", "Door", "Window",
            "Television", "Shelf", "Cabinet", "Refrigerator", "Curtain", "Mirror",
            "Lamp", "Rug", "Bench", "Wardrobe", "Stairs", "Picture frame",
            "Bookcase", "Countertop", "Sink", "Bathtub", "Oven", "Box",
            "Whiteboard", "Monitor", "Laptop", "Screen", "Poster", "Vehicle",
            "Car", "Bicycle", "Plant", "Houseplant", "Flooring", "Wall",
        )
    }
}
```

`app/src/main/java/com/example/measureapp/ar/ml/MlCoordinator.kt`
```kotlin
package com.example.measureapp.ar.ml

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.Image
import android.view.Surface
import com.example.measureapp.engine.perception.PerformanceLevel
import com.google.ar.core.Session

/**
 * Schedules the ML Kit consumers on the shared camera image (spec §6.8, §7.2): at most one
 * inference in flight; pose on `frame % mlEvery == 0`, objects on `== mlEvery / 2`; a pending
 * label request jumps the queue. Suspended entirely when the thermal level pauses smart features.
 */
class MlCoordinator(private val context: Context) : AutoCloseable {
    val person = PersonHeightEstimator()
    val objects = ObjectMeasureSuggester()
    private val labeler = MeasurementAutoLabeler()

    var personEnabled = false
    var objectsEnabled = true

    private var busy = false
    private var rotation = -1
    private var pendingLabel: ((String?) -> Unit)? = null
    private val onDone: () -> Unit = { busy = false }
    private val runLabel: (Image) -> Unit = { image -> run(TASK_LABEL, image) }
    private val runPerson: (Image) -> Unit = { image -> run(TASK_PERSON, image) }
    private val runObjects: (Image) -> Unit = { image -> run(TASK_OBJECTS, image) }

    fun requestLabel(onResult: (String?) -> Unit) {
        pendingLabel?.invoke(null)
        pendingLabel = onResult
    }

    /** The consumer for this frame's camera image, or null when no ML is due. */
    fun consumer(frameIndex: Long, level: PerformanceLevel, session: Session): ((Image) -> Unit)? {
        if (busy) return null
        if (level.smartPaused) {
            pendingLabel?.invoke(null)
            pendingLabel = null
            return null
        }
        val every = level.mlEvery
        val consumer = when {
            pendingLabel != null -> runLabel
            personEnabled && frameIndex % every == 0L -> runPerson
            objectsEnabled && frameIndex % every == (every / 2).toLong() -> runObjects
            else -> return null
        }
        if (rotation < 0) rotation = computeCameraImageRotation(context, session)
        return consumer
    }

    fun reset() {
        person.reset()
        objects.reset()
    }

    override fun close() {
        person.close()
        objects.close()
        labeler.close()
    }

    private fun run(task: Int, image: Image) {
        busy = true
        when (task) {
            TASK_LABEL -> {
                val callback = pendingLabel ?: {}
                pendingLabel = null
                labeler.label(image, rotation, callback, onDone)
            }
            TASK_PERSON -> person.process(image, rotation, onDone)
            else -> objects.process(image, rotation, onDone)
        }
    }

    private companion object {
        const val TASK_LABEL = 0
        const val TASK_PERSON = 1
        const val TASK_OBJECTS = 2
    }
}

/** Rotation (degrees) that makes the ARCore CPU image upright for the current display. */
internal fun computeCameraImageRotation(context: Context, session: Session): Int = try {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val sensor = manager.getCameraCharacteristics(session.cameraConfig.cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    val display = when (context.display?.rotation ?: Surface.ROTATION_0) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    (sensor - display + 360) % 360
} catch (e: Exception) {
    90
}
```

`app/src/main/java/com/example/measureapp/ar/ml/SmartSuggestions.kt`
```kotlin
package com.example.measureapp.ar.ml

import android.content.Context
import android.media.Image
import com.example.measureapp.engine.perception.PerformanceLevel
import com.google.ar.core.Anchor
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import kotlin.math.sqrt

/**
 * Turns ML detections into one-tap suggestions using trusted plane geometry (spec §6.9):
 * an object's width from where its box meets the surface, and a person's height from the floor
 * under their feet to their nose (+12 cm to the crown). Person wins when both are present.
 */
class SmartSuggestions(context: Context) : AutoCloseable {

    sealed interface Suggestion {
        data class ObjectWidth(val widthMeters: Float, val category: String) : Suggestion
        data class PersonHeight(val heightMeters: Float, val stable: Boolean) : Suggestion
    }

    private val ml = MlCoordinator(context)

    var personEnabled: Boolean
        get() = ml.personEnabled
        set(value) {
            ml.personEnabled = value
            if (!value) clearPerson()
        }

    var objectsEnabled: Boolean
        get() = ml.objectsEnabled
        set(value) {
            ml.objectsEnabled = value
            if (!value) clearObject()
        }

    var suggestion: Suggestion? = null
        private set

    /** View-px box of the suggested object: left, top, right, bottom. */
    val objectBox = FloatArray(4)
    var hasObjectBox = false
        private set

    /** View-px person indicator: head x/y, feet x/y. */
    val person = FloatArray(4)
    var hasPerson = false
        private set
    var personHeight = 0f
        private set
    var personStable = false
        private set

    private val landmarks = FloatArray(4)
    private val view = FloatArray(4)
    private val heights = ArrayDeque<Float>()
    private val widths = ArrayDeque<Float>()
    private var objectPlane: Plane? = null
    private var objectPose1: Pose? = null
    private var objectPose2: Pose? = null
    private var objectWidth = 0f

    fun consumer(frameIndex: Long, level: PerformanceLevel, session: Session): ((Image) -> Unit)? =
        ml.consumer(frameIndex, level, session)

    fun requestLabel(onResult: (String?) -> Unit) = ml.requestLabel(onResult)

    fun update(frame: Frame, lineIdle: Boolean, nowMs: Long) {
        updatePerson(frame, nowMs)
        updateObject(frame, lineIdle, nowMs)
        suggestion = when {
            hasPerson -> Suggestion.PersonHeight(personHeight, personStable)
            hasObjectBox && objectPose1 != null -> Suggestion.ObjectWidth(objectWidth, ml.objects.category)
            else -> null
        }
    }

    /** Anchors for the suggested footprint line, on the plane the object stands on. */
    fun objectAnchors(): Pair<Anchor, Anchor>? {
        val plane = objectPlane ?: return null
        val p1 = objectPose1 ?: return null
        val p2 = objectPose2 ?: return null
        return runCatching { plane.createAnchor(p1) to plane.createAnchor(p2) }.getOrNull()
    }

    fun clear() {
        clearPerson()
        clearObject()
        ml.reset()
        suggestion = null
    }

    override fun close() = ml.close()

    private fun updatePerson(frame: Frame, nowMs: Long) {
        if (!ml.personEnabled || !ml.person.latest(nowMs, landmarks)) {
            clearPerson()
            return
        }
        try {
            frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, landmarks, Coordinates2d.VIEW, view)
        } catch (e: Exception) {
            clearPerson()
            return
        }
        val floorY = upwardPlaneHit(frame, view[2], view[3])?.hitPose?.ty()
        val noseY = bodyHit(frame, view[0], view[1])?.hitPose?.ty()
        if (floorY == null || noseY == null) {
            clearPerson()
            return
        }
        val raw = noseY - floorY + NOSE_TO_CROWN_METERS
        if (raw < MIN_PERSON_METERS || raw > MAX_PERSON_METERS) {
            clearPerson()
            return
        }
        heights.addLast(raw)
        while (heights.size > PERSON_WINDOW) heights.removeFirst()
        val sorted = heights.sorted()
        personHeight = sorted[sorted.size / 2]
        personStable = heights.size >= PERSON_WINDOW && sorted.last() - sorted.first() < PERSON_STABLE_RANGE
        person[0] = view[0]
        person[1] = view[1] - (view[3] - view[1]) * 0.08f
        person[2] = view[2]
        person[3] = view[3]
        hasPerson = true
    }

    private fun updateObject(frame: Frame, lineIdle: Boolean, nowMs: Long) {
        if (!lineIdle || !ml.objectsEnabled || !ml.objects.trackedBox(frame, nowMs, objectBox)) {
            clearObject()
            return
        }
        hasObjectBox = true
        val left = upwardPlaneHit(frame, objectBox[0], objectBox[3])
        val right = upwardPlaneHit(frame, objectBox[2], objectBox[3])
        if (left == null || right == null || left.trackable != right.trackable) {
            objectPose1 = null
            widths.clear()
            return
        }
        val w = distance(left.hitPose, right.hitPose)
        if (w < MIN_OBJECT_METERS || w > MAX_OBJECT_METERS) {
            objectPose1 = null
            widths.clear()
            return
        }
        widths.addLast(w)
        while (widths.size > OBJECT_WINDOW) widths.removeFirst()
        if (widths.size < OBJECT_MIN_SAMPLES) return
        val sorted = widths.sorted()
        if (sorted.last() - sorted.first() > OBJECT_STABLE_RANGE) return
        objectWidth = sorted[sorted.size / 2]
        objectPlane = left.trackable as Plane
        objectPose1 = left.hitPose
        objectPose2 = right.hitPose
    }

    private fun clearPerson() {
        hasPerson = false
        personStable = false
        heights.clear()
    }

    private fun clearObject() {
        hasObjectBox = false
        objectPlane = null
        objectPose1 = null
        objectPose2 = null
        widths.clear()
    }

    private fun upwardPlaneHit(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = runCatching { frame.hitTest(x, y) }.getOrNull() ?: return null
        return hits.firstOrNull { hit ->
            val t = hit.trackable
            t is Plane && t.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(hit.hitPose)
        }
    }

    private fun bodyHit(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = runCatching { frame.hitTest(x, y) }.getOrNull() ?: return null
        return hits.firstOrNull { it.trackable is DepthPoint } ?: hits.firstOrNull { it.trackable is Point }
    }

    private fun distance(a: Pose, b: Pose): Float {
        val dx = a.tx() - b.tx()
        val dy = a.ty() - b.ty()
        val dz = a.tz() - b.tz()
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val NOSE_TO_CROWN_METERS = 0.12f
        const val MIN_PERSON_METERS = 0.5f
        const val MAX_PERSON_METERS = 2.5f
        const val PERSON_WINDOW = 6
        const val PERSON_STABLE_RANGE = 0.08f
        const val MIN_OBJECT_METERS = 0.03f
        const val MAX_OBJECT_METERS = 3f
        const val OBJECT_WINDOW = 5
        const val OBJECT_MIN_SAMPLES = 4
        const val OBJECT_STABLE_RANGE = 0.03f
    }
}
```

- [ ] **Step 4: Controller, view model and UI**

`app/src/main/java/com/example/measureapp/ar/FrameController.kt`
```kotlin
package com.example.measureapp.ar

import com.example.measureapp.ar.ml.SmartSuggestions
import com.example.measureapp.ar.perception.PerceptionPipeline
import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.format.MeasureFormatter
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
import com.example.measureapp.engine.perception.PerformanceLevel
import com.example.measureapp.engine.session.HeightSolver
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PlacementDecision
import com.example.measureapp.engine.session.PlacementPlanner
import com.example.measureapp.engine.session.PointId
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
 * ARCore hits → [HitResolver] → [SnapResolver] (own geometry + confirmed edges/corners +
 * rectangle) → session live point → [OverlayBuilder]. Perception, rectangles and ML are scheduled
 * through [PerceptionPipeline] at the rates the thermal [performance] level allows, and pause
 * while a full-screen overlay is open ([smartPaused]).
 */
class FrameController(val session: MeasurementSession, private val smart: SmartSuggestions) : AutoCloseable {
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
    private val perception = PerceptionPipeline()
    private val input = OverlayInput()
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val seenPlanes = HashSet<Long>()
    private var latticeUntilMs = 0L
    private var frameIndex = 0L

    private var arSession: Session? = null
    private var currentHit: HitCandidate? = null
    private var heightTop: Vec3? = null
    private var lockedPlaneId = HitCandidate.NO_PLANE
    private var everTracked = false
    private var personLabel: FormattedValue? = null
    private var personLabelHeight = -1f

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
            personLabelHeight = -1f
        }

    var edgesEnabled = true
    var rectanglesEnabled = false

    var objectsEnabled: Boolean
        get() = smart.objectsEnabled
        set(value) {
            smart.objectsEnabled = value
        }

    var personEnabled: Boolean
        get() = smart.personEnabled
        set(value) {
            smart.personEnabled = value
        }

    var performance = PerformanceLevel.NORMAL

    /** True while a full-screen overlay is open: perception and ML pause, stale results are dropped. */
    var smartPaused = false
        set(value) {
            if (value && !field) {
                perception.clear()
                smart.clear()
            }
            field = value
        }

    var phase = TrackingPhase.STARTING
        private set
    var limitReason: LimitReason? = null
        private set
    var lock: Lock? = null
        private set

    val canPlace: Boolean get() = phase == TrackingPhase.READY
    val depthWorking: Boolean get() = perception.depthWorking

    val rectangleOffer: Boolean
        get() = rectanglesEnabled && !smartPaused && phase == TrackingPhase.READY &&
            session.mode == MeasureMode.LINE && session.draft.isEmpty() && perception.rectangles.confirmed

    val suggestion: SmartSuggestions.Suggestion?
        get() = if (smartPaused || session.draft.isNotEmpty()) null else smart.suggestion

    fun requestLabel(onResult: (String?) -> Unit) = smart.requestLabel(onResult)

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
        frameIndex++
        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projectionMatrix, 0, NEAR, FAR)
        projector.update(viewMatrix, projectionMatrix, width.toFloat(), height.toFloat())
        val camPose = camera.pose
        input.cameraPosition = Vec3(camPose.tx(), camPose.ty(), camPose.tz())

        perception.consume(nowMs)
        if (session.mode == MeasureMode.HEIGHT && session.draft.size == 1) {
            updateHeight(camera)
        } else {
            updateSurface(frame, camPose, width, height, nowMs)
        }
        if (!smartPaused) smart.update(frame, session.mode == MeasureMode.LINE && session.draft.isEmpty(), nowMs)
        fillSmartOverlay()
        schedule(frame, camPose, nowMs)

        builder.build(frames.back, input)
        frames.swap()
        return !sameTarget(previousLock, lock)
    }

    fun place(): List<SessionEvent> {
        if (rectangleOffer) return placeRectangle()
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
        QaLog.tap(session.mode.name, decision.javaClass.simpleName, currentHit, lock)
        val events = when (decision) {
            PlacementDecision.Reject -> listOf(SessionEvent.Rejected)
            is PlacementDecision.UseExisting -> session.placeExisting(decision.id)
            is PlacementDecision.CreateAt -> {
                val anchor = createAnchor(decision.position, decision.hit) ?: return listOf(SessionEvent.Rejected)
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

    /** One tap on the object suggestion: places both footprint anchors and finishes the line. */
    fun applyObjectSuggestion(): List<SessionEvent> {
        if (session.mode != MeasureMode.LINE || session.draft.isNotEmpty()) return listOf(SessionEvent.Rejected)
        val (a1, a2) = smart.objectAnchors() ?: return listOf(SessionEvent.Rejected)
        val id1 = anchors.newId()
        anchors.put(id1, a1)
        val id2 = anchors.newId()
        anchors.put(id2, a2)
        val events = session.placeNew(id1, a1.pose.toVec3(), Vec3.UP) + session.placeNew(id2, a2.pose.toVec3(), Vec3.UP)
        smart.clear()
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
        perception.clear()
        smart.clear()
        lock = null
        currentHit = null
        heightTop = null
        lockedPlaneId = HitCandidate.NO_PLANE
        everTracked = false
        frameIndex = 0L
        phase = TrackingPhase.STARTING
    }

    override fun close() {
        perception.close()
        smart.close()
    }

    private fun placeRectangle(): List<SessionEvent> {
        val hit = currentHit ?: return listOf(SessionEvent.Rejected)
        val c = perception.rectangles.corners
        val created = ArrayList<Pair<PointId, Vec3>>(4)
        for (k in 0 until 4) {
            val p = Vec3(c[k * 3], c[k * 3 + 1], c[k * 3 + 2])
            val anchor = createAnchor(p, hit)
            if (anchor == null) {
                for ((id, _) in created) anchors.remove(id)
                return listOf(SessionEvent.Rejected)
            }
            val id = anchors.newId()
            anchors.put(id, anchor)
            created += id to p
        }
        QaLog.rectangle(perception.rectangles.widthMeters, perception.rectangles.heightMeters)
        val events = session.addRectangle(created, hit.normal)
        perception.rectangles.clear()
        return handled(events)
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
        if (edgesEnabled && !smartPaused) perception.edges.addTargets(snapTargets)
        if (rectangleOffer) perception.rectangles.addTargets(snapTargets)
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

    private fun schedule(frame: Frame, camPose: Pose, nowMs: Long) {
        if (smartPaused) return
        val level = performance
        val wantEdges = edgesEnabled && frameIndex % level.edgeEvery == 0L
        val wantQuad = rectanglesEnabled && level.rectEvery > 0 && frameIndex % level.rectEvery == 0L &&
            session.mode == MeasureMode.LINE && session.draft.isEmpty()
        val ml = arSession?.let { smart.consumer(frameIndex, level, it) }
        perception.schedule(frame, projector, camPose, currentHit, wantEdges, wantQuad, ml, nowMs)
    }

    private fun fillSmartOverlay() {
        val rectangles = perception.rectangles
        input.rectangle = if (rectangleOffer) rectangles.corners else null
        input.rectangleWidth = rectangles.widthMeters
        input.rectangleHeight = rectangles.heightMeters
        val idle = !smartPaused && session.draft.isEmpty()
        input.objectBox = if (idle && smart.hasObjectBox && !smart.hasPerson) smart.objectBox else null
        if (!smartPaused && smart.hasPerson) {
            input.person = smart.person
            if (kotlin.math.abs(smart.personHeight - personLabelHeight) > 0.0005f) {
                personLabelHeight = smart.personHeight
                personLabel = MeasureFormatter.distance(smart.personHeight, input.units)
            }
            input.personLabel = personLabel
            input.personStable = smart.personStable
        } else {
            input.person = null
            input.personLabel = null
        }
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

    private fun createAnchor(position: Vec3, hit: HitCandidate?): Anchor? {
        val pose = Pose.makeTranslation(position.x, position.y, position.z)
        val arHit = hit?.handle as? HitResult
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
        input.rectangle = null
        input.objectBox = null
        input.person = null
    }

    private fun sameTarget(a: Lock?, b: Lock?): Boolean = if (a == null || b == null) a == b else a.sameTargetAs(b)

    private fun mapReason(reason: TrackingFailureReason): LimitReason? = when (reason) {
        TrackingFailureReason.NONE -> null
        TrackingFailureReason.EXCESSIVE_MOTION -> LimitReason.MOTION
        TrackingFailureReason.INSUFFICIENT_LIGHT -> LimitReason.LIGHT
        TrackingFailureReason.INSUFFICIENT_FEATURES -> LimitReason.FEATURES
        else -> LimitReason.OTHER
    }

    private fun Pose.toVec3() = Vec3(tx(), ty(), tz())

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

In `MeasureUiState.kt`, add `data class SuggestionUi(val text: String, val tappable: Boolean)` and two fields to `MeasureUiState` (after `toast`):
```kotlin
    val suggestion: SuggestionUi? = null,
    val rectangleOffer: Boolean = false,
```

In `StatusCopy.kt`, at the top of `ready(state)` (before `val readout = state.readout`), add:
```kotlin
        if (state.rectangleOffer && state.draftSize == 0) {
            return StatusCopy("Rectangle found", "Tap + to add all four sides", null, null)
        }
```

In `Chrome.kt`, add (with imports `androidx.compose.material.icons.rounded.Straighten`):
```kotlin
/** One-tap smart suggestion under the status capsule (object width, person height). */
@Composable
fun SuggestionPill(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .clip(shape)
            .background(MeasureColors.LaserGlass)
            .border(1.dp, MeasureColors.Laser.copy(alpha = 0.5f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(MeasureColors.Laser), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Straighten, contentDescription = null, tint = MeasureColors.LaserInk, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MeasureType.Callout, color = MeasureColors.Paper)
    }
}
```

In `MeasureScreen.kt`: add a parameter `onSuggestion: () -> Unit` to `MeasureChrome` (passed as `onSuggestion = viewModel::onSuggestionTapped`), and in the status `Column` right after `StatusCapsule(...)` add:
```kotlin
            ui.suggestion?.let { SuggestionPill(it.text, it.tappable, onSuggestion) }
```
(import `com.example.measureapp.ui.components.SuggestionPill`).

In `MeasurementDaos.kt` (`MeasurementDao`), add:
```kotlin
    @Query("UPDATE measurements SET label = :label WHERE id = :id")
    suspend fun updateLabel(id: Long, label: String)
```
and in `MeasurementRepository.kt`:
```kotlin
    suspend fun setLabel(id: Long, label: String) {
        measurementDao.updateLabel(id, label)
    }
```

`app/src/main/java/com/example/measureapp/ui/measure/MeasureViewModel.kt`
```kotlin
package com.example.measureapp.ui.measure

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.ar.FrameController
import com.example.measureapp.ar.QaLog
import com.example.measureapp.ar.ThermalGovernor
import com.example.measureapp.ar.ml.SmartSuggestions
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
import dagger.hilt.android.qualifiers.ApplicationContext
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
    @ApplicationContext context: Context,
) : ViewModel() {

    private val session = MeasurementSession()
    val controller = FrameController(session, SmartSuggestions(context))
    private val thermal = ThermalGovernor(context)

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
    private var hotNoticeShown = false

    init {
        viewModelScope.launch { preferences.unitType.collect { units = it.toEngineUnits(); controller.units = units; publish() } }
        viewModelScope.launch { preferences.edgeSnappingEnabled.collect { controller.edgesEnabled = it } }
        viewModelScope.launch { preferences.rectangleDetectionEnabled.collect { controller.rectanglesEnabled = it } }
        viewModelScope.launch { preferences.smartMeasureEnabled.collect { controller.objectsEnabled = it } }
        viewModelScope.launch { preferences.personDetectionEnabled.collect { controller.personEnabled = it } }
        viewModelScope.launch { preferences.autoSaveEnabled.collect { autoSave = it } }
        viewModelScope.launch { preferences.hapticFeedbackEnabled.collect { hapticsEnabled = it } }
        viewModelScope.launch { preferences.soundEnabled.collect { soundEnabled = it } }
        thermal.start(viewModelScope)
        viewModelScope.launch {
            thermal.level.collect { level ->
                controller.performance = level
                if (level.smartPaused && !hotNoticeShown) {
                    hotNoticeShown = true
                    showToast("Phone is hot, so smart detection is paused", "Measuring still works")
                } else if (!level.smartPaused) {
                    hotNoticeShown = false
                }
            }
        }
    }

    fun setDensity(density: Float) {
        controller.density = density
    }

    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int) {
        val lockChanged = controller.onFrame(arSession, frame, width, height, SystemClock.uptimeMillis())
        if (lockChanged && controller.lock != null && _ui.value.overlay == Overlay.NONE) emit(Feedback.LOCK)
        if (controller.depthWorking && deviceStatus.depth.value != DepthStatus.AVAILABLE) deviceStatus.depth.value = DepthStatus.AVAILABLE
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

    fun onSuggestionTapped() {
        when (val s = controller.suggestion) {
            is SmartSuggestions.Suggestion.PersonHeight -> if (s.stable) savePersonHeight(s.heightMeters)
            is SmartSuggestions.Suggestion.ObjectWidth -> handle(controller.applyObjectSuggestion())
            null -> Unit
        }
    }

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
        controller.smartPaused = true
        _ui.update { it.copy(overlay = overlay) }
    }

    fun closeOverlay() {
        controller.smartPaused = false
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
        deviceStatus.depth.value = if (depthEnabled) DepthStatus.UNKNOWN else DepthStatus.UNAVAILABLE
    }

    fun onSessionFailed(error: Exception) {
        Timber.e(error, "AR session failed")
        showToast("AR stopped working", "Close and reopen the app")
    }

    override fun onCleared() {
        thermal.stop()
        controller.close()
    }

    private fun handle(events: List<SessionEvent>) {
        for (e in events) {
            when (e) {
                is SessionEvent.PointAdded -> emit(Feedback.PLACE)
                is SessionEvent.Completed -> {
                    emit(Feedback.COMPLETE)
                    QaLog.measurement(e.measurement.javaClass.simpleName, session.valueOf(e.measurement))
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
                controller.requestLabel { name ->
                    if (name != null) viewModelScope.launch { repository.setLabel(entityId, name) }
                }
                showToast("Saved to History", "$label · ${formatted.text}")
            } catch (e: Exception) {
                Timber.e(e, "Saving measurement failed")
            }
        }
    }

    private fun savePersonHeight(heightMeters: Float) {
        val formatted = MeasureFormatter.distance(heightMeters, units)
        viewModelScope.launch {
            try {
                repository.saveMeasurement(
                    MeasurementEntity(type = MeasurementType.PERSON_HEIGHT, value = heightMeters, unit = units.toUnitType(), label = "Person"),
                    emptyList(),
                )
                emit(Feedback.COMPLETE)
                showToast("Saved to History", "Person · ${formatted.text}")
            } catch (e: Exception) {
                Timber.e(e, "Saving person height failed")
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
        val suggestion = when (val s = controller.suggestion) {
            is SmartSuggestions.Suggestion.ObjectWidth -> SuggestionUi("Measure its width · ${MeasureFormatter.distance(s.widthMeters, units).text}", true)
            is SmartSuggestions.Suggestion.PersonHeight -> {
                val h = MeasureFormatter.distance(s.heightMeters, units).text
                SuggestionUi(if (s.stable) "Person · $h · tap to save" else "Person · $h", s.stable)
            }
            null -> null
        }
        val lock = controller.lock
        val rectangleOffer = controller.rectangleOffer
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
                shutterLocked = lock != null || rectangleOffer,
                showDone = session.mode == MeasureMode.AREA && session.draft.size >= 3,
                suggestion = suggestion,
                rectangleOffer = rectangleOffer,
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

- [ ] **Step 5: Run tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: all unit tests PASS (StatusCopyTest now 7), `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit**

```bash
git add -A app/src/main app/src/test
git commit -m "Wire perception, rectangles, ML suggestions and thermal governor into the AR screen

Edge/corner locks from confirmed 3D edges, rectangle offers, object-width and
person-height suggestions on the shared camera image (one inference in flight),
auto-labels, depth status, thermal scaling and MEASURE_QA logging. Perception and
ML pause while an overlay is open.

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
