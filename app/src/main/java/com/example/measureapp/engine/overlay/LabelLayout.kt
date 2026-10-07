package com.example.measureapp.engine.overlay

import kotlin.math.abs
import kotlin.math.max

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
            val sub = frame.labelSub[i]
            val chars = max(frame.labelValue[i]!!.length + frame.labelUnit[i]!!.length, sub?.length ?: 0)
            val w = (chars * 8.5f + 26f) * density
            val h = (if (sub != null) 48f else 28f) * density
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
