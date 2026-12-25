# Edge snapping: design

**Date:** 2026-12-25 · **Branch:** `feature/edge-snapping` · **Status:** approach approved in conversation; amends §7.3, §7.4 and §6 of `2026-10-04-measureapp-redesign-design.md`.

## Intent
Lines should snap to real edges and stay on them the way iOS Measure does, including edges seen against a far background (laptop screen top).

## Baseline (S25 Ultra, ARCore 1.58, HEAD 604947a, 2026-12-25)
- Laptop base (30.4 × 21.5 cm): 31.7 / 31.2 and 21.6 / 21.0 cm.
- Screen height (about 21 cm): 243.6 and 274.3 cm. Both top taps were `DEPTH_POINT`, 2.7 and 3.1 m away, `lock=none`.
- In the 2 s before the first bad tap no line survived analysis; nearly all were dropped because the depth never flattened within 3 px.
- 383 of 672 surface lines were discarded because no plane was under the aim.
- 0.98 lock changes/s, median hold 0.17 s, 26 edge ids. Hits: 70 % DEPTH_POINT, 29 % PLANE.

## Causes
1. `EdgeAnalyzer` searches only 3 depth px for the foreground, lifts both line ends at one depth, uses a fixed ±30 px stub, and needs a plane for surface edges.
2. `EdgeTracker` averages endpoints, so tracks trail the aim.
3. `SnapResolver` caps distance from the surface hit, so an edge in front of the background is rejected.

## Design
1. **Edge shape.** Use the detector's full run. Sample depth at several places along it, walk up to 16 depth px each side until the slope is plausible (≤ 63°), extrapolate back to the edge, and fit inverse depth along the run. Prefer a tracked plane when the foreground lies on it and the background does not. Without a plane, lift long surface lines (≥ 100 px) from depth. Corners must lie near both runs.
2. **Tracking.** Smooth only sideways offset and direction; extend along the line. Raised edges may differ by 4 cm along the line of sight and 15°, but only 1 cm sideways.
3. **Snapping.** Raised edges and the user's own geometry may lock when they are in front of the hit, within 28 dp and the world cap measured sideways from the aim ray. Targets behind the hit keep the world cap. Such a lock is anchored in the session, not on the background trackable, and does not set the plane lock. It works even with no surface hit.
4. **Smaller fixes.** A quick tap uses the aim at press-down; an accidental double tap does not create a tiny line; the live line aligns parallel or perpendicular to existing lines within 3°, at the lowest priority.

Debug builds install as `com.example.measureapp.debug` ("Measure DEBUG") beside the release app, so History survives device rounds.

## Constraints
- `HitResolver` and hit selection stay unchanged: both reverted October fixes changed them, and the owner preferred the earlier behaviour.
- Perception stays allocation-free in steady state.

## Approaches considered
- **Edge-aware snapping (chosen).** Leaves plain-surface aiming as it is.
- **Better depth at the aim.** Tried twice in October and reverted.
- **Always use Height mode for silhouettes.** Works today, but does not snap.

## Acceptance (device)
Screen height within ±2 cm; lock holds while sliding along an edge; base within ±1 cm; lock changes ≤ 1.4/s overall and ≤ 0.43/s while still; no wrong-depth taps on a locked edge.

## Amendment after the live rounds (2026-12-25)
Depth near a silhouette can be wrong across the whole 64 px window and still look flat, so step 1 alone was not enough: live tries read 147 and 82 cm. Once a line is started, such an edge is placed on the upright plane through its start point when that plane is nearer than the depth reading. Replaying 32 saved snapshots of a screen top (about 21 cm): 7 fell in 19–23 cm before, 29 after the first version of the rule. Own lines no longer lock from in front of the background. Debug snapshots also record ARCore's raw depth and confidence, to judge whether raw depth can place first points.

**Raw depth (run 4).** With the screen top against a background 1.5 m away, the upright plane read the 30.4 cm top edge as 26.6–27.1 cm, because it ignores the lid's lean. ARCore's raw depth is sharp there (it steps from 1650 to 366 mm within a pixel or two) and replays at 29.0–29.8 cm, so it now goes first and the upright plane is the fallback. Turning the upright plane to match the measured hinge line was tried and dropped: it changed results by about 3 mm.

**Base edges.** A laptop deck stands about 15 mm above the desk, exactly the old raised-edge threshold, so the edge kept changing type; the threshold is now 25 mm. Corners may be rounded (gap up to 1.5 cm). Failed Hough peaks no longer use up the four lines, which had let wood grain hide the laptop's front edge.

**Parallel lines (run 6).** Raw depth put a lid's far corner at a steady 0.43 m where 0.32 m was right, so the top edge read 35.6 cm. With a started line and other lines already measured, a raised edge or corner now moves along the line of sight to where the live line becomes parallel to one of them. On recorded corners: 35.3 → 30.1 cm (true 30.41) and 24.6 → 20.4 cm (about 21). It cannot repair a line whose start point is itself misplaced (26.8 → 27.1 cm).

Reference object: MacBook Air 13-inch M2, 30.41 × 21.5 × 1.13 cm (Apple).

## Outcome (runs 7 and 8, released as 1.1)
| | Baseline | Final | True |
|---|---|---|---|
| Laptop base | 21.0–21.6 × 31.2–31.7 cm | 20.9 / 21.3 × 30.8 / 30.6 cm | 21.5 × 30.41 |
| Base area | – | 649 cm² | 654 |
| Screen height | 243.6 / 274.3 cm | 20.1 / 19.9 cm | about 21 |
| Screen top edge | – | 29.6 cm | 30.41 |

The base was within about 1 cm in three runs, the full screen outline in one. The owner accepted this as good enough. Small raised objects still read long (remote 19.4 cm for 17.4). Not tested live: a line started on a screen corner, and the slow edge slide.
