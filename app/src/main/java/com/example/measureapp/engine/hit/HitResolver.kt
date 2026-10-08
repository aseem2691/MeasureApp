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
        // The nearer of ARCore's DepthPoint and our depth-image sample: at a silhouette ARCore's
        // point can sit on the smear between object and background, the sample on the object.
        val nearestDepth = when {
            depthPoint == null -> depthSample
            depthSample == null -> depthPoint
            depthSample.distance < depthPoint.distance -> depthSample
            else -> depthPoint
        }
        val depth = nearestDepth ?: feature
        return when {
            surface == null -> depth
            depth == null -> surface
            depth.distance < surface.distance - foregroundMargin -> depth
            else -> surface
        }
    }
}
