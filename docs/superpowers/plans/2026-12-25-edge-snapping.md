# Edge Snapping Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Snap to real edges, including silhouettes, and keep the lock while sliding along them.
**Architecture:** All decisions live in the pure `engine/` package; `ar/` only passes planes in and anchors locks out.
**Tech Stack:** Kotlin, ARCore, Compose, JUnit 4.
**Spec:** `docs/superpowers/specs/2026-12-25-edge-snapping-design.md`

## Global Constraints
- `HitResolver` is not modified. No `android.*` or ARCore imports in `engine/`. Perception allocates nothing per analysis.
- One commit per task; the full JVM suite passes before each commit.

## Review Focus
1. Background too rough to settle (floor at a grazing angle): the near side still lifts the edge.
2. A raised lid 1.5 cm above the desk: must not be pulled onto the desk plane.
3. Text rows on a screen: must not become a stream of short locks without a plane.
4. No surface hit at all (sky, dark room) with an edge in view: placing works; without an edge it is still rejected.
5. Tap held for a long time: the live aim is used, not a stale one.

### Task 1: Side-by-side debug build and edge diagnostics
- [ ] `applicationIdSuffix = ".debug"`, debug label "Measure DEBUG", `PerceptionResult.raisedCount/surfaceCount/droppedCount`, `DiagLog.edges`.

### Task 2: `EdgeAnalyzer` shape
- Produces: `PerceptionSnapshot.planeCount/planePoints/planeNormals` (max 8), `PerceptionResult.cornerRaised`, `maxDepth = 48`.
- [ ] Tests: `slantedRaisedEdgeKeepsItsSlant` (15, 30, 45, 60°, ±3°), `wideSmearStillFindsTheForeground` (300 → 2500 mm over 8 px, within 1 cm), `roughBackgroundStillLiftsTheNearSide`, `raisedEdgeUsesTheTrackedPlane`, `lidJustAboveTheDeskIsNotPulledOntoIt`, `longSurfaceEdgeLiftsFromDepthWithoutAPlane`, `shortSurfaceEdgeWithoutAPlaneIsIgnored`, `lineCoversTheWholeRun`.

### Task 3: `EdgeTracker` extension
- Produces: `SnapTargets.addEdge/addCorner(..., raised: Boolean = false)`, `SnapTargets.raisedAt(i)`.
- [ ] Tests: `slidingExtendsTheTrack` (20 cm/s, lock error ≤ 1 mm, never unlocked), `noisyShortRunBarelyTurnsALongTrack`, `separateCollinearEdgesStayApart`, `raisedEdgeToleratesDepthJitter`.

### Task 4: Ray-based snapping and placement
- Produces: `SnapResolver.resolve(hit: Vec3?, targets, projector, previous, edgesEnabled)`, `Lock.free: Boolean`.
- [ ] Tests: `raisedEdgeLocksInFrontOfAFarBackground`, `raisedEdgeBehindTheHitDoesNotLock`, `raisedEdgeLocksWithoutAnyHit`, `ownPointInFrontOfTheBackgroundLocks`, planner `freeLockGetsAFreeAnchor`, `lockWithoutAHitPlaces`.

### Task 5: Press-time aim and double-tap guard
- Produces: `FrameController.holdAim()`, `engine/session/TapGuard`.
- [ ] Tests: `TapGuardTest` (within 350 ms and 2 cm is rejected; either alone is accepted).

### Task 6: Parallel and perpendicular alignment
- Produces: `engine/snap/AlignSnapper`, `LockKind.ALIGN`.
- [ ] Tests: `AlignSnapperTest` (2° aligns, 5° does not, perpendicular aligns, out-of-plane reference ignored, below 3 cm ignored).

### Task 7: Gates, CLAUDE.md, device round
- [ ] Unit tests, `lintDebug`, then `assembleRelease` (not together with lint); update CLAUDE.md; device round against the spec's acceptance list.
