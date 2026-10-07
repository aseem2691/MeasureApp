# MeasureApp Redesign — Plan 3: Design Parity, Motion, Error States, Release

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close every gap between the app and the approved Claude Design canvas, then finish spec §12 phase 6: motion (reticle spring, point pop, lock pulse), "Restart AR", the no-surface hint, the release gates, docs and memory notes.

**Architecture:** Motion lives in a pure-Kotlin `engine/overlay/ReticleAnimator`, driven by `nowMs` from `FrameController`. It is **display only**: `PlacementPlanner` keeps reading the true hit, lock and stable position. Design-parity items are new screen-space primitives in `OverlayFrame`, written by `OverlayBuilder` and drawn by `OverlayRenderer`, plus copy rules in `StatusCopyBuilder`. Restart AR remounts the `ARSceneView` under a Compose `key`. SceneView 2.3.0's `onDetachedFromWindow()` calls `destroy()`, so the old session releases the camera.

**Tech Stack:** Kotlin 2.2.20, Compose, ARCore via SceneView 2.3.0, ML Kit, JUnit4.

**Spec:** `docs/superpowers/specs/2026-10-04-measureapp-redesign-design.md` (§4, §5, §10, §12 phase 6). Visual source of truth: the canvas https://claude.ai/artifact/Vm9NiW48wngDLC9MFPgd9m (boards AR-1…AR-9, History, Level, Settings, Design language).

## Canvas audit (2026-10-07): what this plan closes

| Board | Gap |
|---|---|
| 5 Finished, 7 Height, Design language "Height axis" | Base ring lying in the surface under a height's base (live: Paper stroke 2 + 12 % fill; finished: Paper 80 % stroke 1.5, no fill) |
| 7 Height | `VERTICAL` chip (Paper text on glass) beside the live top |
| 6 Area | With a `CLOSE` lock the last→first side is the dashed closing edge; the `CLOSE` chip sits above the marker |
| 8 Rectangle | Reticle collapses to its centre dot; dims label has a second line `311 cm² · Notebook` (LaserSoft 11/500) |
| 9 Object | Dashed Laser footprint line with two Laser dots and a Laser-glass width label; status "Object detected" without a caption |
| 5 Finished | Status "Aim at the next point" (no caption) once something is measured in Line mode; toast names the object (`Notebook · 21.0 cm`) |
| 2 Aiming, 6 Area | Surface centre dot has a 1 dp black 35 % ring; area badge has a soft drop shadow |
| History | "Select" (Laser text, top right) → multi-select with Delete. No selection board exists, so this follows the iOS pattern: selection circles + a Delete bar |

Motion has no board; values are chosen here (Task 1) and stated in the code.

## Global Constraints

- `engine/` stays free of `android.*`/`com.google.ar.*` and is unit-tested on the JVM.
- Per-frame engine path: no per-frame collections; reuse arrays (spec §7.2). `ReticleAnimator` allocates nothing per frame.
- **Motion is display only.** Placement, readouts and saved values use the true positions.
- Frames advance at the AR rate (~30 Hz): every animation lasts ≥ 180 ms.
- Copy is sentence case, no trailing full stops, matching the canvas strings exactly where the canvas has them.
- ML Kit versions stay pinned; SceneView stays 2.3.0; kapt only.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. No push/PR without asking.

## Review Focus

1. **A tap during a glide** must land on the true lock, not where the reticle is drawn. → `OverlayBuilderTest.liveEndFollowsDisplayedAimButLabelStaysTrue` (Task 2); `FrameController.place()` is untouched.
2. **A frame gap** (app paused, thermal hitch) must not produce a slow glide from a stale spot. → `ReticleAnimatorTest.largeGapSnaps` (Task 1).
3. **A lock switching to a target far away** (different surface) must not slide through the air. → `ReticleAnimatorTest.farRetargetSnaps` (Task 1).
4. **The rectangle's label request must not steal a just-finished measurement's auto-label.** → request only when no label is pending (`SmartSuggestions.labelPending`, Task 3).
5. **Deleting a selection after changing the History filter** must delete only rows still on screen. → `HistorySelectionTest.hiddenRowsAreNotDeleted` (Task 6).

---

### Task 1: `ReticleAnimator` — glide, scale spring, lock pulse, point pop

**Files:**
- Create: `app/src/main/java/com/example/measureapp/engine/overlay/ReticleAnimator.kt`
- Test: `app/src/test/java/com/example/measureapp/engine/overlay/ReticleAnimatorTest.kt`

**Interfaces — Produces:** `ReticleAnimator` with `x/y/z/scale/visible`, `update(nowMs, tx, ty, tz, locked, retarget)`, `hide()`, `reset()`, `pulse(nowMs)`, `pulseProgress(nowMs): Float`, `pop(id: Long, nowMs)`, `popProgress(id: Long, nowMs): Float`; `ReticleAnimator.LOCKED_SCALE`, `ReticleAnimator.popScale(p): Float`.

Chosen motion values: glide time constant 60 ms (95 % in 180 ms), glides only ≤ 10 cm, frame gaps > 250 ms snap; scale spring ω = 24 rad/s, ζ = 0.62 (≈ 8 % overshoot, settles in ≈ 270 ms); pulse 360 ms; pop 300 ms (0.4 → 1.35 at 40 % → 1.0).

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.perception.allocatedBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReticleAnimatorTest {
    private val a = ReticleAnimator()

    @Test fun firstFrameAppearsInPlace() {
        a.update(0, 1f, 2f, 3f, locked = false, retarget = true)
        assertEquals(1f, a.x, 0f); assertEquals(3f, a.z, 0f); assertEquals(1f, a.scale, 0f)
        assertTrue(a.visible)
    }

    @Test fun steadyTrackingHasNoLag() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(33, 0.02f, 0f, -1f, false, false)
        assertEquals(0.02f, a.x, 0f)
    }

    @Test fun retargetGlidesThenSettles() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(33, 0.05f, 0f, -1f, true, true)
        assertTrue(a.x > 0f && a.x < 0.04f)
        var t = 33L
        while (t < 400) { t += 33; a.update(t, 0.05f, 0f, -1f, true, false) }
        assertEquals(0.05f, a.x, 1e-4f)
    }

    @Test fun farRetargetSnaps() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(33, 0.3f, 0f, -1f, true, true)
        assertEquals(0.3f, a.x, 0f)
    }

    @Test fun largeGapSnaps() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(600, 0.05f, 0f, -1f, true, true)
        assertEquals(0.05f, a.x, 0f)
        assertEquals(ReticleAnimator.LOCKED_SCALE, a.scale, 0f)
    }

    @Test fun hiddenReticleReappearsInPlace() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.hide()
        a.update(33, 0.05f, 0f, -1f, false, true)
        assertEquals(0.05f, a.x, 0f)
    }

    @Test fun scaleSpringsToLockedWithSmallOvershoot() {
        a.update(0, 0f, 0f, -1f, false, false)
        var min = 1f
        var t = 0L
        while (t < 600) { t += 16; a.update(t, 0f, 0f, -1f, true, t == 16L); min = minOf(min, a.scale) }
        assertTrue("overshoots below the locked size", min < ReticleAnimator.LOCKED_SCALE)
        assertTrue("but only a little", min > 0.38f)
        assertEquals(ReticleAnimator.LOCKED_SCALE, a.scale, 0.005f)
    }

    @Test fun motionIsFrameRateIndependent() {
        val b = ReticleAnimator()
        a.update(0, 0f, 0f, -1f, false, false); b.update(0, 0f, 0f, -1f, false, false)
        a.update(17, 0.05f, 0f, -1f, true, true); b.update(17, 0.05f, 0f, -1f, true, true)
        val at30 = longArrayOf(50, 83, 117, 150, 183, 217)
        for (t in at30) a.update(t, 0.05f, 0f, -1f, true, false)
        var t = 17L
        while (t < 217) { t += 8; if (t > 217) t = 217; b.update(t, 0.05f, 0f, -1f, true, false) }
        assertEquals(b.x, a.x, 1e-4f)
        assertEquals(b.scale, a.scale, 1e-3f)
    }

    @Test fun pulseRunsOnceForItsDuration() {
        assertEquals(-1f, a.pulseProgress(0), 0f)
        a.pulse(100)
        assertEquals(0f, a.pulseProgress(100), 0f)
        assertEquals(0.5f, a.pulseProgress(280), 1e-3f)
        assertEquals(-1f, a.pulseProgress(460), 0f)
    }

    @Test fun popRemembersTheLastEightPoints() {
        for (id in 1L..9L) a.pop(id, 0)
        assertEquals(-1f, a.popProgress(1, 10), 0f)
        assertTrue(a.popProgress(9, 10) > 0f)
        assertEquals(-1f, a.popProgress(9, ReticleAnimator.POP_MS), 0f)
        assertEquals(-1f, a.popProgress(42, 10), 0f)
    }

    @Test fun popScaleGrowsPastFullSizeAndSettles() {
        assertEquals(0.4f, ReticleAnimator.popScale(0f), 1e-4f)
        assertEquals(1.35f, ReticleAnimator.popScale(0.4f), 1e-4f)
        assertEquals(1f, ReticleAnimator.popScale(1f), 0f)
        assertEquals(1f, ReticleAnimator.popScale(-1f), 0f)
    }

    @Test fun updateDoesNotAllocate() {
        var t = 0L
        repeat(200) { t += 33; a.update(t, 0f, 0f, -1f, it % 20 == 0, it % 20 == 0) } // warm up
        val bytes = allocatedBytes {
            repeat(1000) { t += 33; a.update(t, 0.001f * it, 0f, -1f, it % 20 < 10, it % 10 == 0); a.popProgress(3, t) }
        }
        assertTrue("allocated $bytes bytes", bytes < 1024)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.ReticleAnimatorTest"`
Expected: FAIL — `Unresolved reference: ReticleAnimator`.

- [ ] **Step 3: Write the implementation**

```kotlin
package com.example.measureapp.engine.overlay

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Display-only motion (spec §12 phase 6): the reticle glides onto a new lock target instead of
 * jumping, its size springs between the surface ring and the locked marker, a new lock pulses
 * once, and placed points pop. Placement never reads any of this — taps use the true hit and
 * lock positions. Driven by `nowMs`, so 30 fps and 60 fps look the same; nothing allocates.
 */
class ReticleAnimator {
    /** Displayed aim in world metres; meaningful while [visible]. */
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set

    /** Ring size relative to the surface reticle: 1 on a surface, [LOCKED_SCALE] when locked. */
    var scale = 1f
        private set
    var visible = false
        private set

    private var ox = 0f
    private var oy = 0f
    private var oz = 0f
    private var scaleVelocity = 0f
    private var lastMs = 0L
    private var pulseStartMs = NEVER
    private val popIds = LongArray(POP_SLOTS)
    private val popStartMs = LongArray(POP_SLOTS) { NEVER }
    private var popNext = 0

    /**
     * Advances to [nowMs] toward the live target. [retarget] is true on the frame a lock is
     * acquired, released or switched: the reticle then glides from where it was drawn.
     */
    fun update(nowMs: Long, tx: Float, ty: Float, tz: Float, locked: Boolean, retarget: Boolean) {
        val goal = if (locked) LOCKED_SCALE else 1f
        val dt = nowMs - lastMs
        if (!visible || dt < 0 || dt > MAX_GAP_MS) {
            snap(nowMs, tx, ty, tz, goal)
            return
        }
        if (retarget) {
            ox = x - tx; oy = y - ty; oz = z - tz
            if (ox * ox + oy * oy + oz * oz > MAX_GLIDE_METERS * MAX_GLIDE_METERS) {
                ox = 0f; oy = 0f; oz = 0f
            }
        }
        val seconds = dt / 1000f
        val decay = exp(-seconds / GLIDE_TAU_S)
        ox *= decay; oy *= decay; oz *= decay
        springScale(goal, seconds)
        x = tx + ox; y = ty + oy; z = tz + oz
        lastMs = nowMs
    }

    /** No reticle this frame (searching, height mode, rectangle offer): the next one appears in place. */
    fun hide() {
        visible = false
    }

    /** Forgets everything, e.g. after tracking loss or a new AR session. */
    fun reset() {
        visible = false
        pulseStartMs = NEVER
        for (i in 0 until POP_SLOTS) popStartMs[i] = NEVER
    }

    fun pulse(nowMs: Long) {
        pulseStartMs = nowMs
    }

    /** 0..1 through the lock pulse, or -1 when none is running. */
    fun pulseProgress(nowMs: Long): Float = progress(pulseStartMs, nowMs, PULSE_MS)

    fun pop(id: Long, nowMs: Long) {
        popIds[popNext] = id
        popStartMs[popNext] = nowMs
        popNext = (popNext + 1) % POP_SLOTS
    }

    /** 0..1 through point [id]'s pop, or -1 when it is not popping. */
    fun popProgress(id: Long, nowMs: Long): Float {
        for (i in 0 until POP_SLOTS) {
            if (popIds[i] != id) continue
            val p = progress(popStartMs[i], nowMs, POP_MS)
            if (p >= 0f) return p
        }
        return -1f
    }

    private fun snap(nowMs: Long, tx: Float, ty: Float, tz: Float, goal: Float) {
        x = tx; y = ty; z = tz
        ox = 0f; oy = 0f; oz = 0f
        scale = goal
        scaleVelocity = 0f
        visible = true
        lastMs = nowMs
    }

    /** Exact damped-spring step (closed form), so the result does not depend on the frame rate. */
    private fun springScale(goal: Float, seconds: Float) {
        val x0 = scale - goal
        val v0 = scaleVelocity
        if (abs(x0) < 1e-4f && abs(v0) < 1e-3f) {
            scale = goal
            scaleVelocity = 0f
            return
        }
        val b = (v0 + ZETA_OMEGA * x0) / OMEGA_D
        val e = exp(-ZETA_OMEGA * seconds)
        val c = cos(OMEGA_D * seconds)
        val s = sin(OMEGA_D * seconds)
        scale = goal + e * (x0 * c + b * s)
        scaleVelocity = e * (c * (b * OMEGA_D - ZETA_OMEGA * x0) - s * (x0 * OMEGA_D + ZETA_OMEGA * b))
    }

    private fun progress(startMs: Long, nowMs: Long, durationMs: Long): Float {
        if (startMs == NEVER) return -1f
        val elapsed = nowMs - startMs
        return if (elapsed < 0 || elapsed >= durationMs) -1f else elapsed.toFloat() / durationMs
    }

    companion object {
        const val LOCKED_SCALE = 0.45f
        const val PULSE_MS = 360L
        const val POP_MS = 300L
        const val POP_SLOTS = 8
        private const val NEVER = Long.MIN_VALUE / 4
        private const val MAX_GAP_MS = 250L
        private const val MAX_GLIDE_METERS = 0.10f
        private const val GLIDE_TAU_S = 0.06f
        private const val OMEGA = 24f
        private const val ZETA = 0.62f
        private const val ZETA_OMEGA = ZETA * OMEGA
        private val OMEGA_D = OMEGA * sqrt(1f - ZETA * ZETA)
        private const val POP_PEAK = 0.4f
        private const val POP_OVERSHOOT = 1.35f
        private const val POP_START = 0.4f

        /** Endpoint radius multiplier through a pop: 0.4 → 1.35 at 40 % → 1.0. */
        fun popScale(p: Float): Float {
            if (p < 0f || p >= 1f) return 1f
            if (p < POP_PEAK) {
                val t = p / POP_PEAK
                return POP_START + (POP_OVERSHOOT - POP_START) * (1f - (1f - t) * (1f - t))
            }
            val t = (p - POP_PEAK) / (1f - POP_PEAK)
            val eased = if (t < 0.5f) 2f * t * t else 1f - 2f * (1f - t) * (1f - t)
            return POP_OVERSHOOT + (1f - POP_OVERSHOOT) * eased
        }
    }
}
```

- [ ] **Step 4: Run test to verify it passes** — same command, expected PASS (12 tests).
- [ ] **Step 5: Commit** — `git add` both files; message `Add ReticleAnimator: display-only glide, scale spring, lock pulse and point pop`.

---

### Task 2: Wire motion into the overlay

**Files:**
- Modify: `engine/overlay/OverlayFrame.kt` (`DotStyle.RIPPLE`, `pulseProgress`)
- Modify: `engine/overlay/OverlayBuilder.kt` (`OverlayInput.motion/nowMs/reticleScale/pulseProgress`; scaled reticle; live end follows the displayed aim; endpoint pop + ripple)
- Modify: `ar/FrameController.kt` (drive the animator)
- Modify: `ui/measure/OverlayRenderer.kt` (pulse ring, ripple)
- Test: `engine/overlay/OverlayBuilderTest.kt`

**Interfaces — Consumes:** Task 1's `ReticleAnimator`. **Produces:** `OverlayInput.motion: ReticleAnimator?`, `OverlayInput.nowMs: Long`, `OverlayInput.reticleScale: Float` (≤ 0 → style default), `OverlayInput.pulseProgress: Float` (−1 none), `OverlayFrame.pulseProgress`, `DotStyle.RIPPLE`.

- [ ] **Step 1: Write the failing tests** (append to `OverlayBuilderTest`)

```kotlin
    @Test fun reticleScaleFollowsTheAnimator() {
        input.reticle = ReticleStyle.SURFACE
        input.aim = Vec3(0f, -0.2f, -1f)
        input.aimNormal = Vec3.UP
        builder.build(frame, input)
        val full = spreadX()
        input.reticleScale = 0.5f
        builder.build(frame, input)
        assertEquals(full * 0.5f, spreadX(), full * 0.02f)
    }

    @Test fun liveEndFollowsDisplayedAimButLabelStaysTrue() {
        place(Vec3(0f, 0f, -1f))
        session.updateLive(Vec3(0.1f, 0f, -1f))
        input.reticle = ReticleStyle.LOCKED
        input.aim = Vec3(0.08f, 0f, -1f) // still gliding toward the lock at 0.1
        input.aimNormal = Vec3(0f, 0f, 1f)
        builder.build(frame, input)
        val i = (0 until frame.lineCount).first { frame.lineStyle[it] == LineStyle.LIVE }
        val expected = FloatArray(2).also { projector.project(0.08f, 0f, -1f, it) }
        assertEquals(expected[0], frame.lineXY[i * 4 + 2], 0.5f)
        assertEquals(listOf("10.0|cm"), labels(LabelStyle.LIVE_VALUE))
    }

    @Test fun newPointPopsWithARipple() {
        val motion = ReticleAnimator()
        input.motion = motion
        place(Vec3(0f, 0f, -1f))
        motion.pop(nextId - 1, 0)
        input.nowMs = 15 // just started: still smaller than a settled endpoint
        builder.build(frame, input)
        val dot = (0 until frame.dotCount).first { frame.dotStyle[it] == DotStyle.ENDPOINT }
        assertTrue(frame.dotRadius[dot] < 4.5f)
        assertEquals(1, frame.countDots(DotStyle.RIPPLE))
        input.nowMs = 1_000
        builder.build(frame, input)
        assertEquals(0, frame.countDots(DotStyle.RIPPLE))
    }

    @Test fun pulseOnlyShowsOnALockedReticle() {
        input.aim = Vec3(0f, -0.2f, -1f)
        input.aimNormal = Vec3.UP
        input.pulseProgress = 0.3f
        input.reticle = ReticleStyle.SURFACE
        builder.build(frame, input)
        assertEquals(-1f, frame.pulseProgress, 0f)
        input.reticle = ReticleStyle.LOCKED
        input.lock = Lock(LockKind.CORNER, TargetKind.CORNER, 1, Vec3(0f, -0.2f, -1f), null)
        builder.build(frame, input)
        assertEquals(0.3f, frame.pulseProgress, 0f)
    }
```

- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.engine.overlay.OverlayBuilderTest"` — FAIL (unresolved `reticleScale`, `motion`, `nowMs`, `pulseProgress`, `RIPPLE`).

- [ ] **Step 3: Implement**

`OverlayFrame.kt`: `enum class DotStyle { ENDPOINT, LATTICE, RIPPLE }`; add `var pulseProgress = -1f` and reset it to −1 in `reset()`.

`OverlayInput` additions:

```kotlin
    /** Display-only motion (pop progress per point); null in tests that don't need it. */
    var motion: ReticleAnimator? = null
    var nowMs = 0L
    /** Reticle size relative to the surface ring; ≤ 0 means "the style's own size". */
    var reticleScale = -1f
    /** Lock pulse progress 0..1, or -1. Drawn only on a locked reticle. */
    var pulseProgress = -1f
```

`OverlayBuilder`:
- Endpoints carry their id: `private fun endpoint(out: OverlayFrame, id: PointId?, p: Vec3, input: OverlayInput)`. Radius = `ENDPOINT_RADIUS_DP * input.density * ReticleAnimator.popScale(p)` where `p = id?.let { input.motion?.popProgress(it.value, input.nowMs) } ?: -1f`; when `p >= 0` also `out.addDot(x, y, ENDPOINT_RADIUS_DP * input.density * (1f + 2.2f * p), DotStyle.RIPPLE, 0.6f * (1f - p))`. `drawSegment` takes `idA: PointId?, idB: PointId?` and every caller passes the ids (`m.start/m.end`, `m.base/m.top`, `draft[0]`, `null` for the live end); area corners pass their ids.
- Live end: at the top of `drawDraft`, `val live = session.liveEnd?.let { if (input.reticle == ReticleStyle.SURFACE || input.reticle == ReticleStyle.LOCKED) input.aim ?: it else it }`. Labels keep using `session.livePreview()` (true value).
- Reticle size: `val scale = if (input.reticleScale > 0f) input.reticleScale else if (locked) LOCKED_SCALE else 1f`; use it for `r` and `out.reticleRadiusPx`. Delete the builder's own `LOCKED_SCALE` and use `ReticleAnimator.LOCKED_SCALE` for the default. Ticks still draw only when `!locked`.
- After `out.lockKind = …`: `if (locked) out.pulseProgress = input.pulseProgress`.

`FrameController`:
- Fields: `private val motion = ReticleAnimator()`, `private var lastFrameMs = 0L`; in `init`-style setup `input.motion = motion`.
- `onFrame`: set `lastFrameMs = nowMs; input.nowMs = nowMs` at the top. Compute `val changed = !sameTarget(previousLock, lock)` **before** `builder.build`, then call `animate(changed, nowMs)` and return `changed`.

```kotlin
    private fun animate(lockChanged: Boolean, nowMs: Long) {
        val aim = input.aim
        if (aim == null || (input.reticle != ReticleStyle.SURFACE && input.reticle != ReticleStyle.LOCKED)) {
            motion.hide()
            input.reticleScale = -1f
            input.pulseProgress = -1f
            return
        }
        val locked = input.reticle == ReticleStyle.LOCKED
        if (lockChanged && locked) motion.pulse(nowMs)
        motion.update(nowMs, aim.x, aim.y, aim.z, locked, lockChanged)
        input.aim = Vec3(motion.x, motion.y, motion.z)
        input.reticleScale = motion.scale
        input.pulseProgress = motion.pulseProgress(nowMs)
    }
```

- `handled(events)`: `is SessionEvent.PointAdded -> motion.pop(e.id.value, lastFrameMs)`.
- `clearAim()`, `resetForNewSession()`: `motion.reset()`. `smartPaused` setter: on `true → false` (overlay closed) also `motion.reset()`.
- The tracking-lost branch returns `previousLock != null` as before (no build).

`OverlayRenderer`:
- `DotStyle.RIPPLE -> drawCircle(MeasureColors.Paper.copy(alpha = f.dotAlpha[i].coerceIn(0f, 1f)), f.dotRadius[i], c, style = Stroke(1.5f * dp))`.
- In `drawReticle`'s locked branch, before the marker: if `f.pulseProgress >= 0f`, rebuild `pulsePath` from `reticleXY` scaled about the centre by `s = 1f + 1.5f * p` and stroke it `Laser.copy(alpha = 0.6f * (1f - p))`, `Stroke(2f * dp)`.

- [ ] **Step 4: Run** the overlay tests, then `./gradlew :app:testDebugUnitTest :app:assembleDebug` — PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** — `Animate the reticle onto locks, pulse new locks and pop placed points (display only)`.

---

### Task 3: Overlay design parity (height base ring, VERTICAL, close edge, rectangle, object footprint)

**Files:**
- Modify: `engine/overlay/OverlayFrame.kt`, `engine/overlay/OverlayBuilder.kt`, `engine/overlay/LabelLayout.kt`
- Modify: `ui/measure/OverlayRenderer.kt`
- Modify: `ar/FrameController.kt`, `ar/ml/SmartSuggestions.kt`, `ar/ml/MlCoordinator.kt`
- Test: `engine/overlay/OverlayBuilderTest.kt`, `engine/overlay/OverlayExtrasTest.kt`

**Interfaces — Produces:** `PolygonStyle.BASE_RING/BASE_RING_DONE`, `ReticleStyle.DOT`, `LineStyle.SUGGEST`, `DotStyle.SUGGEST`, `LabelStyle.SUGGEST_VALUE`, `OverlayFrame.labelSub`, `OverlayFrame.verticalChipVisible/verticalChip`, `OverlayInput.rectangleName: String?`, `OverlayInput.objectFootprint: FloatArray?` (6 world floats), `OverlayInput.objectWidthLabel: FormattedValue?`, `SmartSuggestions.objectFootprint/hasFootprint/labelPending`.

- [ ] **Step 1: Write the failing tests**

`OverlayBuilderTest`:

```kotlin
    @Test fun heightDraftDrawsBaseRingAndVerticalChip() {
        session.setMode(MeasureMode.HEIGHT)
        session.placeNew(PointId(nextId++), Vec3(0f, -0.2f, -1f), Vec3.UP)
        session.updateLive(Vec3(0f, -0.08f, -1f))
        builder.build(frame, input)
        val ring = (0 until frame.polygonCount).single { frame.polygonStyle[it] == PolygonStyle.BASE_RING }
        assertEquals(24, frame.polygonSize[ring])
        assertTrue(frame.verticalChipVisible)
    }

    @Test fun finishedHeightKeepsAnOutlineRing() {
        session.setMode(MeasureMode.HEIGHT)
        session.placeNew(PointId(nextId++), Vec3(0f, -0.2f, -1f), Vec3.UP)
        session.updateLive(Vec3(0f, -0.08f, -1f))
        session.placeNew(PointId(nextId++), Vec3(0f, -0.08f, -1f), Vec3.UP)
        builder.build(frame, input)
        assertEquals(1, (0 until frame.polygonCount).count { frame.polygonStyle[it] == PolygonStyle.BASE_RING_DONE })
        assertTrue(!frame.verticalChipVisible)
    }

    @Test fun closeLockTurnsTheLastSideIntoTheDashedClosingEdge() {
        session.setMode(MeasureMode.AREA)
        place(Vec3(-0.1f, -0.1f, -1f)); place(Vec3(0.1f, -0.1f, -1f)); place(Vec3(0.1f, 0.1f, -1f))
        session.updateLive(Vec3(-0.1f, -0.1f, -1f))
        input.lock = Lock(LockKind.CLOSE, TargetKind.CLOSE, 1, Vec3(-0.1f, -0.1f, -1f), PointId(1))
        builder.build(frame, input)
        assertEquals(0, frame.countLines(LineStyle.LIVE))
        assertEquals(1, frame.countLines(LineStyle.CLOSING))
        assertEquals(3, frame.polygonSize[0])
    }

    @Test fun dotReticleIsJustTheCentre() {
        input.reticle = ReticleStyle.DOT
        input.aim = Vec3(0f, -0.2f, -1f)
        builder.build(frame, input)
        assertEquals(ReticleStyle.DOT, frame.reticleStyle)
        assertEquals(0, frame.reticlePointCount)
        assertTrue(!frame.aimMarkVisible)
    }
```

`OverlayExtrasTest`:

```kotlin
    @Test fun rectangleDimsCarryAreaAndName() {
        input.rectangle = rect
        input.rectangleWidth = 0.148f
        input.rectangleHeight = 0.21f
        input.rectangleName = "Notebook"
        builder.build(frame, input)
        val i = (0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }
        assertEquals("311 cm² · Notebook", frame.labelSub[i])
        input.rectangleName = null
        builder.build(frame, input)
        assertEquals("311 cm²", frame.labelSub[(0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }])
    }

    @Test fun objectFootprintDrawsDashedLineDotsAndWidth() {
        input.objectBox = floatArrayOf(300f, 800f, 700f, 1200f)
        input.objectFootprint = floatArrayOf(-0.05f, -0.1f, -1f, 0.05f, -0.1f, -1f)
        input.objectWidthLabel = FormattedValue("10.0", "cm")
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.SUGGEST))
        assertEquals(2, frame.countDots(DotStyle.SUGGEST))
        assertEquals(1, frame.countLabels(LabelStyle.SUGGEST_VALUE))
    }
```

- [ ] **Step 2: Run** both test classes — FAIL (unresolved new styles/fields).

- [ ] **Step 3: Implement the engine side**

`OverlayFrame.kt`:
- `enum class LineStyle { …, SUGGEST }`, `enum class DotStyle { ENDPOINT, LATTICE, RIPPLE, SUGGEST }`, `enum class LabelStyle { …, SUGGEST_VALUE }`, `enum class ReticleStyle { HIDDEN, SEARCHING, SURFACE, LOCKED, DOT }`, `enum class PolygonStyle { AREA, RECTANGLE, BASE_RING, BASE_RING_DONE }`.
- `val labelSub = arrayOfNulls<String>(MAX_LABELS)`; `addLabel(value, unit, x, y, style, sub: String? = null)` stores `labelSub[labelCount] = sub`.
- `var verticalChipVisible = false`, `val verticalChip = FloatArray(2)`; reset to false in `reset()`.

`OverlayBuilder`:
- `OverlayInput`: `var rectangleName: String? = null`, `var objectFootprint: FloatArray? = null`, `var objectWidthLabel: FormattedValue? = null`.
- `build()`: call `drawObjectFootprint(out, input)` right after `drawObjectBox`.
- Base ring (constant on-screen size, lying in the point's surface):

```kotlin
    private fun baseRing(out: OverlayFrame, id: PointId, input: OverlayInput, done: Boolean) {
        val p = pos(id)
        val ppm = projector.pixelsPerMeter(projector.depthOf(p))
        if (ppm <= 0f || !out.beginPolygon(if (done) PolygonStyle.BASE_RING_DONE else PolygonStyle.BASE_RING)) return
        val n = (session.point(id)?.normal ?: Vec3.UP).normalized()
        val u = Geometry.anyPerpendicular(n)
        val v = n cross u
        val r = BASE_RING_DP * input.density / ppm
        var ok = true
        for (k in 0 until BASE_RING_SEGMENTS) {
            val theta = (2.0 * Math.PI * k / BASE_RING_SEGMENTS).toFloat()
            val cu = cos(theta) * r
            val sv = sin(theta) * r
            if (projector.project(p.x + u.x * cu + v.x * sv, p.y + u.y * cu + v.y * sv, p.z + u.z * cu + v.z * sv, pt)) {
                out.addPolygonPoint(pt[0], pt[1])
            } else {
                ok = false
            }
        }
        out.endPolygon(keep = ok)
    }
```

  Constants `BASE_RING_DP = 12.5f`, `BASE_RING_SEGMENTS = 24`. Call it in `drawMeasurement` for `HeightMeasurement` (`done = true`, before the segment) and in `drawDraft` HEIGHT (`done = false`, before the segment). In the HEIGHT draft with `live != null`: `if (projector.project(live, pt)) { out.verticalChipVisible = true; out.verticalChip[0] = pt[0] + VERTICAL_CHIP_DX_DP * input.density; out.verticalChip[1] = pt[1] - VERTICAL_CHIP_DY_DP * input.density }` with `VERTICAL_CHIP_DX_DP = 42f`, `VERTICAL_CHIP_DY_DP = 16f`.
- AREA draft with a live point:

```kotlin
                if (live != null) {
                    val last = pos(draft.last())
                    val closing = input.lock?.kind == LockKind.CLOSE && draft.size >= 3
                    if (closing) {
                        if (projector.projectSegment(last, pos(draft[0]), seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.CLOSING)
                        fillPolygon(out, draft, null)
                    } else {
                        if (projector.projectSegment(last, live, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.LIVE)
                        if (draft.size >= 2) {
                            if (projector.projectSegment(live, pos(draft[0]), seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.CLOSING)
                            fillPolygon(out, draft, live)
                        }
                    }
                }
```

- `drawReticle`: new branch `ReticleStyle.DOT -> { out.reticleStyle = ReticleStyle.DOT; val aim = input.aim; if (aim == null || !projector.project(aim, out.reticleCenter)) { out.reticleCenter[0] = projector.width / 2f; out.reticleCenter[1] = projector.height / 2f }; return }`.
- Rectangle label: `val area = MeasureFormatter.area(input.rectangleWidth * input.rectangleHeight, input.units).text`; `val sub = input.rectangleName?.let { "$area · $it" } ?: area`; pass `sub` to both `addLabel(…, LabelStyle.RECT_DIMS, sub)` calls.
- Footprint:

```kotlin
    private fun drawObjectFootprint(out: OverlayFrame, input: OverlayInput) {
        val f = input.objectFootprint ?: return
        if (projector.projectSegment(f[0], f[1], f[2], f[3], f[4], f[5], seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.SUGGEST)
        val r = SUGGEST_DOT_DP * input.density
        if (projector.project(f[0], f[1], f[2], pt)) out.addDot(pt[0], pt[1], r, DotStyle.SUGGEST)
        if (projector.project(f[3], f[4], f[5], pt)) out.addDot(pt[0], pt[1], r, DotStyle.SUGGEST)
        val label = input.objectWidthLabel ?: return
        if (projector.project((f[0] + f[3]) / 2f, (f[1] + f[4]) / 2f, (f[2] + f[5]) / 2f, pt)) {
            out.addLabel(label.value, label.unit, pt[0], pt[1] + SUGGEST_LABEL_DY_DP * input.density, LabelStyle.SUGGEST_VALUE)
        }
    }
```

  Constants `SUGGEST_DOT_DP = 4f`, `SUGGEST_LABEL_DY_DP = 22f`.

`LabelLayout.resolve`: `val h = (if (frame.labelSub[i] != null) 48f else 28f) * density`; widen `w` by the longer of value+unit and sub: `val chars = max(frame.labelValue[i]!!.length + frame.labelUnit[i]!!.length, frame.labelSub[i]?.length ?: 0)`.

- [ ] **Step 4: Run** the overlay tests — PASS.

- [ ] **Step 5: Renderer and controller**

`OverlayRenderer`:
- Polygons: `AREA` and `RECTANGLE` fill as now; `BASE_RING` → fill `Paper` 12 % + stroke `Paper` 2 dp; `BASE_RING_DONE` → stroke `Paper` 80 % 1.5 dp.
- Lines: `SUGGEST` → shadow 4.5 dp at 35 %, stroke `Laser` 2 dp with a `6/4` dp dash (new `dashSuggest`).
- Dots: `SUGGEST` → `Laser` fill + 1 dp `LaserInk` ring.
- Labels: `SUGGEST_VALUE` → `LaserGlass` background, `Laser` 50 % border, the `valueStyle` text. `RECT_DIMS` with `labelSub` → two lines: the main layout, then the sub (`Geist` 11 sp Medium, `LaserSoft`), `w = max(main, sub) + 2·padH`, `h = main + sub + 2·padV + 2 dp`; padH 14 dp, padV 8 dp, corner radius 16 dp.
- `AREA_BADGE`: draw `Color.Black.copy(alpha = 0.28f)` rounded rect offset 2 dp down and 2 dp larger before the badge.
- Reticle `DOT`: `Paper` 2.8 dp dot + `Black` 35 % 1 dp ring. Surface centre dot gets the same ring.
- Chips: `CLOSE` sits above the marker (`top = center.y − 15 dp − h`); other lock chips stay 22 dp below. When `f.verticalChipVisible`, draw a `VERTICAL` chip centred at `f.verticalChip` with `Paper` text, `Color(0xB30E0F12)` background and a `Color.White.copy(alpha = 0.18f)` border.

`MlCoordinator`: `val labelPending: Boolean get() = pendingLabel != null`. `SmartSuggestions`: `val labelPending get() = ml.labelPending`; `val objectFootprint = FloatArray(6)`; `val hasFootprint get() = objectPose1 != null`; when `objectPose1/2` are set in `updateObject`, copy their translations into `objectFootprint`.

`FrameController`:
- `updateSurface`: `input.reticle = when { rectangleOffer -> ReticleStyle.DOT; newLock != null -> ReticleStyle.LOCKED; else -> ReticleStyle.SURFACE }`.
- Rectangle name (rising edge of the offer, never stealing a pending auto-label):

```kotlin
    private var rectangleName: String? = null
    private var rectangleAsked = false
    private var rectangleGeneration = 0

    private fun updateRectangleName() {
        if (!rectangleOffer) {
            if (rectangleAsked) rectangleGeneration++
            rectangleAsked = false
            rectangleName = null
            return
        }
        if (rectangleAsked || smart.labelPending) return
        rectangleAsked = true
        val generation = rectangleGeneration
        smart.requestLabel { name -> if (generation == rectangleGeneration) rectangleName = name }
    }
```

  Call it in `fillSmartOverlay()` and set `input.rectangleName = rectangleName`.
- Footprint: in `fillSmartOverlay`, `val width = (smart.suggestion as? SmartSuggestions.Suggestion.ObjectWidth)?.widthMeters`; `input.objectFootprint = if (input.objectBox != null && smart.hasFootprint && width != null) smart.objectFootprint else null`; cache `objectWidthLabel` like `personLabel` (re-format only when the width changes by > 0.5 mm or the units change).

- [ ] **Step 6: Run** `./gradlew :app:testDebugUnitTest :app:assembleDebug` — PASS.
- [ ] **Step 7: Commit** — `Match the canvas: height base ring and VERTICAL chip, closing edge, rectangle dot reticle and area line, object footprint`.

---

### Task 4: Copy and feedback parity (next point, object detected, tap hint, labelled toast)

**Files:**
- Modify: `ui/measure/MeasureUiState.kt`, `ui/measure/StatusCopy.kt`, `ui/measure/MeasureViewModel.kt`, `ui/measure/MeasureScreen.kt`, `ui/components/Chrome.kt` (`ToastPill`)
- Test: `ui/measure/StatusCopyTest.kt`

**Interfaces — Produces:** `MeasureUiState.detectedObject: String?`, `ToastMessage.hint: Boolean`, `StatusCopyBuilder.tapHint(state): Pair<String, String>`, `detectedName(category: String): String`.

- [ ] **Step 1: Write the failing tests** (append to `StatusCopyTest`)

```kotlin
    @Test fun nextPointAfterAMeasurement() {
        val ready = MeasureUiState(phase = TrackingPhase.READY, hasContent = true)
        assertEquals(StatusCopy("Aim at the next point", null, null, null), copy(ready))
        assertEquals("Aim at the first corner", copy(ready.copy(mode = MeasureMode.AREA)).title)
    }

    @Test fun detectedObjectWhenIdle() {
        val idle = MeasureUiState(phase = TrackingPhase.SEARCHING, detectedObject = "Object")
        assertEquals(StatusCopy("Object detected", null, null, null), copy(idle))
        assertEquals("Edge locked", copy(idle.copy(phase = TrackingPhase.READY, lock = LockKind.EDGE)).title)
        assertEquals("Finding surfaces", copy(idle.copy(phase = TrackingPhase.STARTING)).title)
    }

    @Test fun detectedNameKeepsOnlyPlainWords() {
        assertEquals("Plant", detectedName("Plant"))
        assertEquals("Object", detectedName("Home good"))
    }

    @Test fun tapHintExplainsWhyNothingWasPlaced() {
        assertEquals("Still finding surfaces" to "Sweep slowly across a table or the floor", StatusCopyBuilder.tapHint(MeasureUiState()))
        assertEquals("No surface here" to "Aim at a table, the floor or a wall", StatusCopyBuilder.tapHint(MeasureUiState(phase = TrackingPhase.SEARCHING)))
        assertEquals("Can't find the top" to "Tilt the phone toward the top",
            StatusCopyBuilder.tapHint(MeasureUiState(phase = TrackingPhase.SEARCHING, mode = MeasureMode.HEIGHT, draftSize = 1)))
        assertEquals("Move more slowly", StatusCopyBuilder.tapHint(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.MOTION)).first)
    }
```

- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.measure.StatusCopyTest"` — FAIL.

- [ ] **Step 3: Implement**

`MeasureUiState`: add `val detectedObject: String? = null`; `ToastMessage(val id: Long, val title: String, val subtitle: String?, val hint: Boolean = false)`.

`StatusCopy.kt`:

```kotlin
/** ML Kit's coarse object classes are not names a person would say, except these two. */
fun detectedName(category: String): String = if (category == "Food" || category == "Plant") category else "Object"
```

In `StatusCopyBuilder.build`, before the `when (state.phase)`:

```kotlin
        val idle = state.draftSize == 0 && state.lock == null && !state.rectangleOffer
        if (idle && state.detectedObject != null && (state.phase == TrackingPhase.READY || state.phase == TrackingPhase.SEARCHING)) {
            return StatusCopy("${state.detectedObject} detected", null, null, null)
        }
```

In `ready()`, the LINE default becomes `if (state.hasContent) StatusCopy("Aim at the next point", null, null, null) else StatusCopy("Aim at a starting point", "Tap + to place", null, null)`.

```kotlin
    /** Why a tap on the shutter placed nothing (spec §10: error haptic plus a hint). */
    fun tapHint(state: MeasureUiState): Pair<String, String> = when (state.phase) {
        TrackingPhase.STARTING -> "Still finding surfaces" to "Sweep slowly across a table or the floor"
        TrackingPhase.LIMITED -> build(state).let { it.title to (it.caption ?: "") }
        TrackingPhase.SEARCHING, TrackingPhase.READY ->
            if (state.mode == MeasureMode.HEIGHT && state.draftSize == 1) "Can't find the top" to "Tilt the phone toward the top"
            else "No surface here" to "Aim at a table, the floor or a wall"
    }
```

`MeasureViewModel`:
- `publish()`: `detectedObject = (controller.suggestion as? SmartSuggestions.Suggestion.ObjectWidth)?.let { detectedName(it.category) }`.
- `onShutter()`: `if (!controller.canPlace && !controller.rectangleOffer) { emit(Feedback.ERROR); val (t, s) = StatusCopyBuilder.tapHint(_ui.value); showToast(t, s, hint = true); return }`.
- `showToast(title, subtitle, hint = false): Long` returns the toast id; add `private fun updateToast(id: Long, subtitle: String) = _ui.update { if (it.toast?.id == id) it.copy(toast = it.toast.copy(subtitle = subtitle)) else it }`.
- `persist()`: show the toast first (`val toastId = showToast("Saved to History", "$label · ${formatted.text}")`), then `controller.requestLabel { name -> if (name != null) { viewModelScope.launch { repository.setLabel(entityId, name) }; updateToast(toastId, "$name · ${formatted.text}") } }`.

`ToastPill(title, subtitle, hint: Boolean = false, …)`: for `hint`, the 26 dp disc is `Paper` 10 % with an `Icons.Rounded.Info` `Paper` icon instead of the Laser check. `MeasureScreen` passes `it.hint`.

- [ ] **Step 4: Run** `./gradlew :app:testDebugUnitTest :app:assembleDebug` — PASS.
- [ ] **Step 5: Commit** — `Status and toast copy from the canvas: next point, object detected, tap hint, labelled save toast`.

---

### Task 5: "Restart AR" after a session failure (spec §10)

**Files:**
- Modify: `ui/measure/MeasureUiState.kt`, `ui/measure/MeasureViewModel.kt`, `ui/measure/MeasureScreen.kt`

- [ ] **Step 1: State.** `MeasureUiState`: `val sessionFailed: Boolean = false`, `val arGeneration: Int = 0`. View model:

```kotlin
    fun onSessionFailed(error: Exception) {
        Timber.e(error, "AR session failed")
        emit(Feedback.ERROR)
        _ui.update { it.copy(sessionFailed = true) }
    }

    /** Remounts the AR view: the old ARSceneView destroys itself on detach and frees the camera. */
    fun restartAr() {
        _ui.update { it.copy(sessionFailed = false, arGeneration = it.arGeneration + 1) }
    }
```

- [ ] **Step 2: Screen.** Wrap the viewport: `key(ui.arGeneration) { ArViewport(viewModel) { sceneView = it } }` and give the `AndroidView` `onRelease = { it.destroy() }` (idempotent — `SceneView.destroy()` checks `isDestroyed`). In `MeasureChrome`, when `ui.sessionFailed`, show a `RestartCard` at `Alignment.Center` instead of the coach card:

```kotlin
@Composable
private fun RestartCard(onRestart: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(280.dp).glass(RoundedCornerShape(20.dp), strong = true).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("AR stopped working", style = MeasureType.Headline, color = MeasureColors.Paper)
        Spacer(Modifier.height(4.dp))
        Text("The camera or AR session ran into a problem", style = MeasureType.Caption, color = MeasureColors.Mist, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Text(
            "Restart AR",
            style = MeasureType.Title,
            color = MeasureColors.LaserInk,
            modifier = Modifier.clip(RoundedCornerShape(24.dp)).background(MeasureColors.Laser)
                .clickable(role = Role.Button, onClick = onRestart).padding(horizontal = 22.dp, vertical = 12.dp),
        )
    }
}
```

  `MeasureChrome` gains `onRestart: () -> Unit` wired to `viewModel::restartAr`.
- [ ] **Step 3: Run** `./gradlew :app:assembleDebug` — BUILD SUCCESSFUL. Device check deferred to Task 8.
- [ ] **Step 4: Commit** — `Offer Restart AR after a session failure (spec 10)`.

---

### Task 6: History "Select" — multi-select delete

**Files:**
- Create: `ui/history/HistorySelection.kt`
- Modify: `ui/history/HistoryViewModel.kt`, `ui/history/HistoryScreen.kt`
- Test: `app/src/test/java/com/example/measureapp/ui/history/HistorySelectionTest.kt`

**Interfaces — Produces:** `HistorySelection(active, ids)` with `start()`, `cancel()`, `toggle(id)`, `visible(sections): Set<Long>`.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.measureapp.ui.history

import com.example.measureapp.engine.format.FormattedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySelectionTest {
    private fun item(id: Long) = HistoryItem(id, "Line", "Line · 2:41 PM", FormattedValue("21.0", "cm"), HistoryKind.LINE, null)
    private val sections = listOf(HistorySection("TODAY", listOf(item(1), item(2))))

    @Test fun toggleAddsAndRemoves() {
        val s = HistorySelection().start().toggle(1).toggle(2).toggle(1)
        assertTrue(s.active)
        assertEquals(setOf(2L), s.ids)
    }

    @Test fun cancelClearsEverything() {
        assertEquals(HistorySelection(), HistorySelection().start().toggle(1).cancel())
    }

    @Test fun hiddenRowsAreNotDeleted() {
        val s = HistorySelection().start().toggle(1).toggle(7)
        assertEquals(setOf(1L), s.visible(sections))
    }
}
```

  (`HistoryItem(id, title, subtitle, value, kind, thumbnailPath)` and `HistoryKind` live in `HistoryGrouping.kt`.)

- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests "com.example.measureapp.ui.history.HistorySelectionTest"` — FAIL.

- [ ] **Step 3: Implement**

```kotlin
package com.example.measureapp.ui.history

/** Multi-select state behind History's "Select" (canvas). Pure, so it is unit-tested. */
data class HistorySelection(val active: Boolean = false, val ids: Set<Long> = emptySet()) {
    fun start() = HistorySelection(active = true)
    fun cancel() = HistorySelection()
    fun toggle(id: Long) = copy(ids = if (id in ids) ids - id else ids + id)

    /** Only rows still on screen count: a filter change hides the rest from Delete. */
    fun visible(sections: List<HistorySection>): Set<Long> {
        val shown = HashSet<Long>()
        for (s in sections) for (item in s.items) shown += item.id
        return ids.filterTo(LinkedHashSet()) { it in shown }
    }
}
```

`HistoryViewModel`: `private val _selection = MutableStateFlow(HistorySelection())`, `val selection = _selection.asStateFlow()`, `startSelecting()`, `cancelSelecting()`, `toggleSelected(id)`, and

```kotlin
    fun deleteSelected() {
        val ids = _selection.value.visible(sections.value)
        _selection.value = HistorySelection()
        viewModelScope.launch { for (id in ids) repository.deleteById(id) }
    }
```

`HistoryScreen`:
- Header row: back button left; right, when `count > 0` or selecting, a Laser 16/600 text button `Select` / `Cancel` (`Role.Button`, 44 dp tall).
- Subtitle while selecting: `"${n} selected"` (`"Select measurements"` when n = 0).
- Rows while selecting: no swipe; a leading 24 dp circle (`Laser` disc with a `LaserInk` check when selected, 1.5 dp `Line` ring otherwise); tapping toggles; `semantics { selected = … }`.
- Hint line hidden while selecting. Bottom bar while selecting: full-width `Ink900` bar with a top hairline and a centred Coral `Delete (n)` text button, disabled at n = 0.
- `BackHandler(enabled = selection.active) { viewModel.cancelSelecting() }` inside `HistoryScreen` (it is composed after the screen-level handler, so it takes precedence).

- [ ] **Step 4: Run** `./gradlew :app:testDebugUnitTest :app:assembleDebug` — PASS.
- [ ] **Step 5: Commit** — `Add History Select: multi-select delete (canvas History board)`.

---

### Task 7: Lint cleanups, release gates, docs, memory

**Files:** `ui/components/Chrome.kt`, `res/values/colors.xml`, `CLAUDE.md`, `README.md`

- [ ] **Step 1:** `LaserCircleButton(contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Check)` (lint `ModifierParameter`); remove the unused `laser` colour from `colors.xml`.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleRelease` and `python3 -I check_16kb_alignment.py app/build/outputs/apk/release/app-release-unsigned.apk`. Expected: all green, 0 lint errors, all libs 16 KB aligned.
- [ ] **Step 3:** CLAUDE.md: add `ReticleAnimator` to the `overlay` list and a "Motion is display only" sentence under the rendering model; add the gotcha "Restart AR remounts `ArViewport` under `key(arGeneration)`; SceneView 2.3.0 destroys itself in `onDetachedFromWindow`, which releases the camera — never keep a second `ARSceneView` alive". README: mention History Select.
- [ ] **Step 4:** Commit — `Lint cleanups and docs for design parity and motion`.
- [ ] **Step 5:** MemPalace: diary entry for the session (what shipped, gates, what waits on the phone) and a `wing_measureapp` decisions drawer with the canvas-audit table and the motion values.

---

### Task 8: 📱 On-device rounds (needs the S25 Ultra on adb)

Install with `./gradlew :app:installDebug`; grade from `adb logcat -s MEASURE_QA`.

- [ ] Smoke (phase 2, never done on device): launch, permission, every chrome state; open/close History, Settings and Level mid-measurement — tracking stays `TRACKING`, points stay put, no stale edge lock after closing (Plan 2 review item 5).
- [ ] Motion: glide onto corner/edge/close locks, one pulse per new lock, pop on placement, no lag while panning on a plain surface.
- [ ] Parity: height base ring + VERTICAL chip; area close edge; rectangle dot + area/name line; object footprint; "Aim at the next point"; labelled save toast; History Select.
- [ ] Restart AR: force a failure (open the camera in another app first, then return) → card → Restart AR → tracking resumes.
- [ ] Accuracy (spec §11.2) and stability (§11.3).
- [ ] Rectangle false-positive check (§11.4) → set the `rectangle_detection` default; if OFF, label it "Experimental" in Settings.
- [ ] Release APK: sign with a debug keystore (`apksigner`) and smoke it, since R8 issues only show on device.
