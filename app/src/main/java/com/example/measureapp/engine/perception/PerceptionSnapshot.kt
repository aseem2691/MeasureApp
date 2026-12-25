package com.example.measureapp.engine.perception

/**
 * Everything one edge analysis needs, copied on the GL thread into preallocated storage so the
 * worker never touches ARCore objects (spec §7.2). Coordinates:
 * - window px → CPU-image px: add [windowOriginX]/[windowOriginY];
 * - CPU-image px → view px: the [imageToView] affine `(a b c; d e f)`;
 * - CPU-image px → depth px: multiply by [depthPerImagePixel], subtract the depth origin.
 */
class PerceptionSnapshot(val maxWindow: Int = 160, val maxDepth: Int = 64, val maxPlanes: Int = 8) {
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

    /** Tracked planes (a point and a unit normal each), used to place edges more exactly than depth can. */
    var planeCount = 0
    val planePoints = FloatArray(maxPlanes * 3)
    val planeNormals = FloatArray(maxPlanes * 3)

    /**
     * The upright plane through the point the line was started from, facing the camera. Used for an
     * object's edge when ARCore's depth there is smeared beyond use (as Height mode does).
     */
    var hasUpright = false
    val uprightPoint = FloatArray(3)
    val uprightNormal = FloatArray(3)

    /** ARCore's unsmoothed depth, same window as [depthMm]: sharp at edges, but noisy with holes (0). */
    var hasRawDepth = false
    val rawDepthMm = ShortArray(maxDepth * maxDepth)

    /** Its confidence. Recorded for debug snapshots only: it is near 0 on objects that read correctly. */
    val rawConfidence = ByteArray(maxDepth * maxDepth)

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
    val cornerRaised = BooleanArray(maxCorners)

    /** Where the analysed image was taken from. */
    val cameraPosition = FloatArray(3)

    /** Every image line seen, kept or not, for diagnostics: its [SEEN_DROPPED]… outcome, distance
     *  from the aim (px) and the median settled depth on each side of it (mm, 0 = never settled). */
    var seenCount = 0
    val seenOutcome = IntArray(maxLines)
    val seenRho = FloatArray(maxLines)
    val seenDepthA = FloatArray(maxLines)
    val seenDepthB = FloatArray(maxLines)
    val seenLiftedMm = FloatArray(maxLines)
    val droppedCount: Int get() = seenCount - lineCount
    var timestampMs = 0L

    fun reset() {
        lineCount = 0
        cornerCount = 0
        seenCount = 0
    }

    fun copyFrom(o: PerceptionResult) {
        lineCount = o.lineCount
        cornerCount = o.cornerCount
        timestampMs = o.timestampMs
        o.lineA.copyInto(lineA)
        o.lineB.copyInto(lineB)
        o.lineRaised.copyInto(lineRaised)
        o.corner.copyInto(corner)
        o.cornerRaised.copyInto(cornerRaised)
        o.cameraPosition.copyInto(cameraPosition)
        seenCount = o.seenCount
        o.seenOutcome.copyInto(seenOutcome)
        o.seenRho.copyInto(seenRho)
        o.seenDepthA.copyInto(seenDepthA)
        o.seenDepthB.copyInto(seenDepthB)
        o.seenLiftedMm.copyInto(seenLiftedMm)
    }

    companion object {
        const val SEEN_DROPPED = 0
        const val SEEN_SURFACE = 1
        const val SEEN_RAISED = 2
    }
}
