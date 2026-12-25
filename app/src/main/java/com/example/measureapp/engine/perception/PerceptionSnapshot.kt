package com.example.measureapp.engine.perception

/**
 * Everything one edge analysis needs, copied on the GL thread into preallocated storage so the
 * worker never touches ARCore objects (spec §7.2). Coordinates:
 * - window px → CPU-image px: add [windowOriginX]/[windowOriginY];
 * - CPU-image px → view px: the [imageToView] affine `(a b c; d e f)`;
 * - CPU-image px → depth px: multiply by [depthPerImagePixel], subtract the depth origin.
 */
class PerceptionSnapshot(val maxWindow: Int = 160, val maxDepth: Int = 48, val maxPlanes: Int = 8) {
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

    /** Image lines seen but not kept (no trustworthy depth, or no surface to put them on). */
    var droppedCount = 0
    var timestampMs = 0L

    fun reset() {
        lineCount = 0
        cornerCount = 0
        droppedCount = 0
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
        droppedCount = o.droppedCount
    }
}
