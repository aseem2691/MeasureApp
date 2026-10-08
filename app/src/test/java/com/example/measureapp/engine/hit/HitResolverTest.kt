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

    /** Device round 3: no DepthPoint on a laptop screen left the desk plane behind it as the only hit. */
    @Test fun depthImageSampleOnAScreenBeatsTheDeskBehindIt() {
        val deskBehind = hit(HitKind.PLANE, 0.55f, planeId = 1)
        val screen = hit(HitKind.DEPTH_SAMPLE, 0.28f)
        assertSame(screen, resolver.resolve(listOf(listOf(deskBehind, screen)), HitCandidate.NO_PLANE))
    }

    /** Device round 4: ARCore's DepthPoint read a smeared 0.45 m at a screen corner; the foreground sample read 0.27 m. */
    @Test fun nearerDepthCandidateWinsWithinASample() {
        val smeared = hit(HitKind.DEPTH_POINT, 0.45f)
        val foreground = hit(HitKind.DEPTH_SAMPLE, 0.27f)
        assertSame(foreground, resolver.resolve(listOf(listOf(smeared, foreground)), HitCandidate.NO_PLANE))
        val nearPoint = hit(HitKind.DEPTH_POINT, 0.26f)
        assertSame(nearPoint, resolver.resolve(listOf(listOf(nearPoint, foreground)), HitCandidate.NO_PLANE))
    }

    @Test fun depthImageSampleBehindAPlaneLoses() {
        val desk = hit(HitKind.PLANE, 0.38f, planeId = 1)
        val wrongDepth = hit(HitKind.DEPTH_SAMPLE, 0.55f)
        assertSame(desk, resolver.resolve(listOf(listOf(desk, wrongDepth)), HitCandidate.NO_PLANE))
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

    /** The nearer depth candidate wins (round 4: ARCore's point sat on a silhouette smear); features are a last resort. */
    @Test fun nearerDepthCandidateBeatsFeaturesAndFarDepth() {
        val feature = hit(HitKind.FEATURE, 0.5f)
        val sample = hit(HitKind.DEPTH_SAMPLE, 0.6f)
        val point = hit(HitKind.DEPTH_POINT, 0.7f)
        assertSame(sample, resolver.resolve(listOf(listOf(feature, sample, point)), HitCandidate.NO_PLANE))
        assertSame(sample, resolver.resolve(listOf(listOf(feature, sample)), HitCandidate.NO_PLANE))
        assertSame(feature, resolver.resolve(listOf(listOf(feature)), HitCandidate.NO_PLANE))
    }
}
