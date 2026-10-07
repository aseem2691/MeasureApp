package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.snap.LockKind

enum class LineStyle { MEASURED, LIVE, CLOSING, GUIDE, TICK, PLUMB, LEVEL_BAR, RECT_EDGE, RECT_BRACKET, OBJECT_BRACKET, PERSON, PERSON_STABLE, SUGGEST }
enum class DotStyle { ENDPOINT, LATTICE, RIPPLE, SUGGEST }
enum class LabelStyle { VALUE, LIVE_VALUE, SIDE_VALUE, AREA_BADGE, TICK_NUMBER, RECT_DIMS, SUGGEST_VALUE }
enum class ReticleStyle { HIDDEN, SEARCHING, SURFACE, LOCKED, DOT }
enum class PolygonStyle { AREA, RECTANGLE, BASE_RING, BASE_RING_DONE }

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
    val polygonStyle = arrayOfNulls<PolygonStyle>(MAX_POLYGONS)
    val polygonXY = FloatArray(MAX_POLYGON_POINTS * 2)
    private var polygonPoints = 0

    var labelCount = 0
        private set
    val labelValue = arrayOfNulls<String>(MAX_LABELS)
    val labelUnit = arrayOfNulls<String>(MAX_LABELS)
    val labelXY = FloatArray(MAX_LABELS * 2)
    val labelStyle = arrayOfNulls<LabelStyle>(MAX_LABELS)
    /** Optional second line (rectangle area and name). */
    val labelSub = arrayOfNulls<String>(MAX_LABELS)

    var reticleStyle = ReticleStyle.HIDDEN
    var reticlePointCount = 0
    val reticleXY = FloatArray(RETICLE_SEGMENTS * 2)
    var reticleTickCount = 0
    val reticleTicks = FloatArray(16)
    val reticleCenter = FloatArray(2)
    var reticleRadiusPx = 0f
    var lockKind: LockKind? = null
    /** Lock pulse progress 0..1 on a locked reticle, or -1. */
    var pulseProgress = -1f

    var aimMarkVisible = false
    val aimMark = FloatArray(2)

    /** `VERTICAL` chip beside the live top of a height. */
    var verticalChipVisible = false
    val verticalChip = FloatArray(2)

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
        pulseProgress = -1f
        aimMarkVisible = false
        verticalChipVisible = false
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

    fun beginPolygon(style: PolygonStyle = PolygonStyle.AREA): Boolean {
        if (polygonCount >= MAX_POLYGONS) return false
        polygonStyle[polygonCount] = style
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

    fun addLabel(value: String, unit: String, x: Float, y: Float, style: LabelStyle, sub: String? = null) {
        if (labelCount >= MAX_LABELS) return
        labelValue[labelCount] = value
        labelUnit[labelCount] = unit
        labelSub[labelCount] = sub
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
