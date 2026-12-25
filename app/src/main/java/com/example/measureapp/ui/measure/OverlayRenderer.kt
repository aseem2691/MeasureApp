package com.example.measureapp.ui.measure

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.example.measureapp.engine.overlay.DotStyle
import com.example.measureapp.engine.overlay.LabelStyle
import com.example.measureapp.engine.overlay.LineStyle
import com.example.measureapp.engine.overlay.OverlayFrame
import com.example.measureapp.engine.overlay.PolygonStyle
import com.example.measureapp.engine.overlay.ReticleStyle
import com.example.measureapp.engine.snap.LockKind
import com.example.measureapp.ui.theme.Geist
import com.example.measureapp.ui.theme.GeistMono
import com.example.measureapp.ui.theme.MeasureColors

/** Draws an [OverlayFrame] (spec §4 styling). Reuses paths and caches text layouts. */
class OverlayRenderer(private val textMeasurer: TextMeasurer) {
    private val polygonPath = Path()
    private val reticlePath = Path()
    private val pulsePath = Path()
    private val layouts = object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?) = size > 128
    }
    private var effectsDensity = -1f
    private var dashLine: PathEffect? = null
    private var dashGuide: PathEffect? = null
    private var dashPlumb: PathEffect? = null
    private var dashSearch: PathEffect? = null
    private var dashSuggest: PathEffect? = null

    private val valueStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = MeasureColors.Paper, fontFeatureSettings = "tnum")
    private val sideStyle = valueStyle.copy(fontSize = 13.sp)
    private val badgeStyle = valueStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MeasureColors.LaserInk)
    private val tickStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight.SemiBold, fontSize = 9.sp, color = MeasureColors.Paper, shadow = Shadow(Color(0x99000000), Offset(0f, 1f), 3f))
    private val chipStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 1.2.sp, color = MeasureColors.Laser)
    private val verticalChipStyle = chipStyle.copy(color = MeasureColors.Paper)
    private val rectSubStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight.Medium, fontSize = 11.sp, color = MeasureColors.LaserSoft)

    fun draw(scope: DrawScope, f: OverlayFrame) = with(scope) {
        ensureEffects(density)
        val dp = density
        drawPolygons(f)
        for (i in 0 until f.lineCount) drawLineShadow(f, i, dp)
        for (i in 0 until f.lineCount) drawLineStroke(f, i, dp)
        drawDots(f, dp)
        for (i in 0 until f.labelCount) drawLabel(f, i, dp)
        drawReticle(f, dp)
        if (f.verticalChipVisible) drawVerticalChip(f, dp)
        if (f.aimMarkVisible) {
            val c = Offset(f.aimMark[0], f.aimMark[1])
            val arm = 6f * dp
            drawLine(MeasureColors.Paper.copy(alpha = 0.7f), Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), 1.5f * dp, StrokeCap.Round)
            drawLine(MeasureColors.Paper.copy(alpha = 0.7f), Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), 1.5f * dp, StrokeCap.Round)
        }
    }

    private fun ensureEffects(d: Float) {
        if (d == effectsDensity) return
        effectsDensity = d
        dashLine = PathEffect.dashPathEffect(floatArrayOf(6f * d, 5f * d))
        dashGuide = PathEffect.dashPathEffect(floatArrayOf(7f * d, 5f * d))
        dashPlumb = PathEffect.dashPathEffect(floatArrayOf(3f * d, 5f * d))
        dashSearch = PathEffect.dashPathEffect(floatArrayOf(4f * d, 6f * d))
        dashSuggest = PathEffect.dashPathEffect(floatArrayOf(6f * d, 4f * d))
    }

    private fun DrawScope.drawPolygons(f: OverlayFrame) {
        for (p in 0 until f.polygonCount) {
            polygonPath.reset()
            val start = f.polygonStart[p]
            for (k in 0 until f.polygonSize[p]) {
                val x = f.polygonXY[(start + k) * 2]
                val y = f.polygonXY[(start + k) * 2 + 1]
                if (k == 0) polygonPath.moveTo(x, y) else polygonPath.lineTo(x, y)
            }
            polygonPath.close()
            when (f.polygonStyle[p]) {
                PolygonStyle.AREA -> drawPath(polygonPath, MeasureColors.Laser.copy(alpha = 0.14f))
                PolygonStyle.RECTANGLE -> drawPath(polygonPath, MeasureColors.Laser.copy(alpha = 0.12f))
                PolygonStyle.BASE_RING -> {
                    drawPath(polygonPath, MeasureColors.Paper.copy(alpha = 0.12f))
                    drawPath(polygonPath, MeasureColors.Paper, style = Stroke(2f * density, join = StrokeJoin.Round))
                }
                PolygonStyle.BASE_RING_DONE ->
                    drawPath(polygonPath, MeasureColors.Paper.copy(alpha = 0.8f), style = Stroke(1.5f * density, join = StrokeJoin.Round))
                null -> Unit
            }
        }
    }

    private fun DrawScope.drawLineShadow(f: OverlayFrame, i: Int, dp: Float) {
        val style = f.lineStyle[i] ?: return
        val width = when (style) {
            LineStyle.TICK -> 3f
            LineStyle.RECT_BRACKET -> 6f
            LineStyle.OBJECT_BRACKET -> 5f
            LineStyle.PLUMB, LineStyle.RECT_EDGE, LineStyle.PERSON, LineStyle.PERSON_STABLE -> return
            else -> 4.5f
        } * dp
        val alpha = when (style) {
            LineStyle.CLOSING, LineStyle.TICK -> 0.3f
            LineStyle.SUGGEST -> 0.35f
            else -> 0.38f
        }
        drawLine(Color.Black.copy(alpha = alpha), Offset(f.lineXY[i * 4], f.lineXY[i * 4 + 1]), Offset(f.lineXY[i * 4 + 2], f.lineXY[i * 4 + 3]), width, StrokeCap.Round)
    }

    private fun DrawScope.drawLineStroke(f: OverlayFrame, i: Int, dp: Float) {
        val style = f.lineStyle[i] ?: return
        val (color, width, effect) = when (style) {
            LineStyle.MEASURED, LineStyle.LEVEL_BAR -> Triple(MeasureColors.Paper, 2f, null)
            LineStyle.LIVE -> Triple(MeasureColors.Paper.copy(alpha = 0.92f), 2f, null)
            LineStyle.CLOSING -> Triple(MeasureColors.Paper.copy(alpha = 0.85f), 2f, dashLine)
            LineStyle.GUIDE -> Triple(MeasureColors.Laser, 2f, dashGuide)
            LineStyle.TICK -> Triple(MeasureColors.Paper, 1.4f, null)
            LineStyle.PLUMB -> Triple(MeasureColors.Paper.copy(alpha = 0.55f), 1.5f, dashPlumb)
            LineStyle.RECT_EDGE -> Triple(MeasureColors.Laser.copy(alpha = 0.75f), 1.5f, null)
            LineStyle.RECT_BRACKET -> Triple(MeasureColors.Laser, 3.5f, null)
            LineStyle.OBJECT_BRACKET -> Triple(MeasureColors.Paper, 2.5f, null)
            LineStyle.PERSON -> Triple(MeasureColors.Paper.copy(alpha = 0.86f), 2f, null)
            LineStyle.PERSON_STABLE -> Triple(MeasureColors.Laser, 2f, null)
            LineStyle.SUGGEST -> Triple(MeasureColors.Laser, 2f, dashSuggest)
        }
        drawLine(color, Offset(f.lineXY[i * 4], f.lineXY[i * 4 + 1]), Offset(f.lineXY[i * 4 + 2], f.lineXY[i * 4 + 3]), width * dp, StrokeCap.Round, effect)
    }

    private fun DrawScope.drawDots(f: OverlayFrame, dp: Float) {
        for (i in 0 until f.dotCount) {
            val c = Offset(f.dotXY[i * 2], f.dotXY[i * 2 + 1])
            when (f.dotStyle[i]) {
                DotStyle.ENDPOINT -> {
                    drawCircle(MeasureColors.Paper, f.dotRadius[i], c)
                    drawCircle(Color.Black.copy(alpha = 0.45f), f.dotRadius[i], c, style = Stroke(1.5f * dp))
                }
                DotStyle.LATTICE -> drawCircle(MeasureColors.Paper.copy(alpha = f.dotAlpha[i].coerceIn(0f, 1f)), f.dotRadius[i], c)
                DotStyle.SUGGEST -> {
                    drawCircle(MeasureColors.Laser, f.dotRadius[i], c)
                    drawCircle(MeasureColors.LaserInk, f.dotRadius[i], c, style = Stroke(1f * dp))
                }
                DotStyle.RIPPLE -> drawCircle(MeasureColors.Paper.copy(alpha = f.dotAlpha[i].coerceIn(0f, 1f)), f.dotRadius[i], c, style = Stroke(1.5f * dp))
                null -> Unit
            }
        }
    }

    private fun DrawScope.drawLabel(f: OverlayFrame, i: Int, dp: Float) {
        val style = f.labelStyle[i] ?: return
        val value = f.labelValue[i] ?: return
        val unit = f.labelUnit[i].orEmpty()
        val layout = layout(style, value, unit)
        val x = f.labelXY[i * 2]
        val y = f.labelXY[i * 2 + 1]
        if (style == LabelStyle.TICK_NUMBER) {
            drawText(layout, topLeft = Offset(x - layout.size.width / 2f, y - layout.size.height / 2f))
            return
        }
        val sub = f.labelSub[i]
        if (style == LabelStyle.RECT_DIMS && sub != null) {
            drawTwoLineLabel(layout, sub, x, y, dp)
            return
        }
        val padH = (if (style == LabelStyle.AREA_BADGE) 13f else if (style == LabelStyle.SIDE_VALUE) 9f else 11f) * dp
        val padV = (if (style == LabelStyle.SIDE_VALUE) 4f else 5f) * dp
        val w = layout.size.width + padH * 2
        val h = layout.size.height + padV * 2
        val topLeft = Offset(x - w / 2f, y - h / 2f)
        val bg = when (style) {
            LabelStyle.AREA_BADGE -> MeasureColors.Laser
            LabelStyle.LIVE_VALUE -> MeasureColors.LabelGlass.copy(alpha = 0.66f)
            LabelStyle.RECT_DIMS, LabelStyle.SUGGEST_VALUE -> MeasureColors.LaserGlass
            else -> MeasureColors.LabelGlass
        }
        if (style == LabelStyle.AREA_BADGE) {
            // Soft drop shadow under the Laser badge (canvas: 0 2px 12px black 35 %).
            drawRoundRect(Color.Black.copy(alpha = 0.28f), Offset(topLeft.x - 2f * dp, topLeft.y), Size(w + 4f * dp, h + 4f * dp), CornerRadius(h / 2f + 2f * dp))
        }
        drawRoundRect(bg, topLeft, Size(w, h), CornerRadius(h / 2f))
        if (style != LabelStyle.AREA_BADGE) {
            val border = if (style == LabelStyle.RECT_DIMS || style == LabelStyle.SUGGEST_VALUE) MeasureColors.Laser.copy(alpha = 0.5f) else MeasureColors.GlassBorder
            drawRoundRect(border, topLeft, Size(w, h), CornerRadius(h / 2f), style = Stroke(1f * dp))
        }
        drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
    }

    /** Rectangle size over its area and name (canvas board 8). */
    private fun DrawScope.drawTwoLineLabel(main: TextLayoutResult, sub: String, x: Float, y: Float, dp: Float) {
        val second = layouts.getOrPut("sub|$sub") { textMeasurer.measure(sub, rectSubStyle) }
        val padH = 14f * dp
        val padV = 8f * dp
        val gap = 2f * dp
        val w = maxOf(main.size.width, second.size.width) + padH * 2
        val h = main.size.height + second.size.height + gap + padV * 2
        val topLeft = Offset(x - w / 2f, y - h / 2f)
        drawRoundRect(MeasureColors.LaserGlass, topLeft, Size(w, h), CornerRadius(16f * dp))
        drawRoundRect(MeasureColors.Laser.copy(alpha = 0.5f), topLeft, Size(w, h), CornerRadius(16f * dp), style = Stroke(1f * dp))
        drawText(main, topLeft = Offset(x - main.size.width / 2f, topLeft.y + padV))
        drawText(second, topLeft = Offset(x - second.size.width / 2f, topLeft.y + padV + main.size.height + gap))
    }

    private fun layout(style: LabelStyle, value: String, unit: String): TextLayoutResult {
        val key = "${style.ordinal}|$value|$unit"
        layouts[key]?.let { return it }
        val base = when (style) {
            LabelStyle.SIDE_VALUE -> sideStyle
            LabelStyle.AREA_BADGE -> badgeStyle
            LabelStyle.TICK_NUMBER -> tickStyle
            LabelStyle.RECT_DIMS -> valueStyle.copy(fontSize = 17.sp)
            else -> valueStyle
        }
        val text: AnnotatedString = buildAnnotatedString {
            append(value)
            if (unit.isNotEmpty()) {
                withStyle(
                    SpanStyle(
                        fontSize = if (style == LabelStyle.SIDE_VALUE) 11.sp else 12.sp,
                        fontWeight = if (style == LabelStyle.AREA_BADGE) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (style == LabelStyle.AREA_BADGE) MeasureColors.LaserInk else MeasureColors.Paper.copy(alpha = 0.68f),
                    ),
                ) { append(" $unit") }
            }
        }
        return textMeasurer.measure(text, base).also { layouts[key] = it }
    }

    private fun DrawScope.drawReticle(f: OverlayFrame, dp: Float) {
        val center = Offset(f.reticleCenter[0], f.reticleCenter[1])
        when (f.reticleStyle) {
            ReticleStyle.HIDDEN -> return
            ReticleStyle.DOT -> {
                drawCentreDot(center, dp)
                return
            }
            ReticleStyle.SEARCHING -> {
                drawCircle(Color.Black.copy(alpha = 0.25f), f.reticleRadiusPx, center, style = Stroke(4f * dp))
                drawCircle(MeasureColors.Paper.copy(alpha = 0.7f), f.reticleRadiusPx, center, style = Stroke(2f * dp, pathEffect = dashSearch))
                return
            }
            ReticleStyle.SURFACE, ReticleStyle.LOCKED -> Unit
        }
        if (f.reticlePointCount < 3) return
        reticlePath.reset()
        for (k in 0 until f.reticlePointCount) {
            val x = f.reticleXY[k * 2]
            val y = f.reticleXY[k * 2 + 1]
            if (k == 0) reticlePath.moveTo(x, y) else reticlePath.lineTo(x, y)
        }
        reticlePath.close()
        if (f.reticleStyle == ReticleStyle.SURFACE) {
            drawPath(reticlePath, Color.Black.copy(alpha = 0.32f), style = Stroke(4.5f * dp, join = StrokeJoin.Round))
            drawPath(reticlePath, MeasureColors.Paper, style = Stroke(2f * dp, join = StrokeJoin.Round))
            for (t in 0 until f.reticleTickCount) {
                val a = Offset(f.reticleTicks[t * 4], f.reticleTicks[t * 4 + 1])
                val b = Offset(f.reticleTicks[t * 4 + 2], f.reticleTicks[t * 4 + 3])
                drawLine(Color.Black.copy(alpha = 0.32f), a, b, 4f * dp, StrokeCap.Round)
                drawLine(MeasureColors.Paper, a, b, 2f * dp, StrokeCap.Round)
            }
            drawCentreDot(center, dp)
        } else {
            if (f.pulseProgress >= 0f) drawPulse(f, center, dp)
            drawPath(reticlePath, MeasureColors.Laser.copy(alpha = 0.22f))
            drawPath(reticlePath, MeasureColors.Laser, style = Stroke(2.5f * dp, join = StrokeJoin.Round))
            drawCircle(MeasureColors.Laser, 3.4f * dp, center)
            drawCircle(MeasureColors.LaserInk, 3.4f * dp, center, style = Stroke(1f * dp))
            f.lockKind?.let { drawChip(it, center, dp) }
        }
    }

    private fun DrawScope.drawCentreDot(center: Offset, dp: Float) {
        drawCircle(MeasureColors.Paper, 2.8f * dp, center)
        drawCircle(Color.Black.copy(alpha = 0.35f), 2.8f * dp, center, style = Stroke(1f * dp))
    }

    /** One expanding, fading copy of the locked marker (it keeps the marker's foreshortening). */
    private fun DrawScope.drawPulse(f: OverlayFrame, center: Offset, dp: Float) {
        val p = f.pulseProgress
        val s = 1f + 1.5f * p
        pulsePath.reset()
        for (k in 0 until f.reticlePointCount) {
            val x = center.x + (f.reticleXY[k * 2] - center.x) * s
            val y = center.y + (f.reticleXY[k * 2 + 1] - center.y) * s
            if (k == 0) pulsePath.moveTo(x, y) else pulsePath.lineTo(x, y)
        }
        pulsePath.close()
        drawPath(pulsePath, MeasureColors.Laser.copy(alpha = 0.6f * (1f - p)), style = Stroke(2f * dp, join = StrokeJoin.Round))
    }

    private fun DrawScope.drawChip(kind: LockKind, center: Offset, dp: Float) {
        val label = when (kind) {
            LockKind.CORNER -> "CORNER"
            LockKind.EDGE -> "EDGE"
            LockKind.POINT -> "POINT"
            LockKind.CLOSE -> "CLOSE"
            LockKind.ALIGN -> "ALIGNED"
        }
        val layout = layouts.getOrPut("chip|$label") { textMeasurer.measure(label, chipStyle) }
        val padH = 8f * dp
        val padV = 4f * dp
        val w = layout.size.width + padH * 2
        val h = layout.size.height + padV * 2
        // CLOSE sits above the marker so it stays clear of the shape being closed (canvas board 6).
        val top = if (kind == LockKind.CLOSE) center.y - 15f * dp - h else center.y + 22f * dp
        val topLeft = Offset(center.x - w / 2f, top)
        drawRoundRect(MeasureColors.LaserGlass, topLeft, Size(w, h), CornerRadius(6f * dp))
        drawRoundRect(MeasureColors.Laser.copy(alpha = 0.45f), topLeft, Size(w, h), CornerRadius(6f * dp), style = Stroke(1f * dp))
        drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
    }

    private fun DrawScope.drawVerticalChip(f: OverlayFrame, dp: Float) {
        val layout = layouts.getOrPut("chip|VERTICAL") { textMeasurer.measure("VERTICAL", verticalChipStyle) }
        val padH = 8f * dp
        val padV = 4f * dp
        val w = layout.size.width + padH * 2
        val h = layout.size.height + padV * 2
        val topLeft = Offset(f.verticalChip[0] - w / 2f, f.verticalChip[1] - h / 2f)
        drawRoundRect(Color(0xB30E0F12), topLeft, Size(w, h), CornerRadius(6f * dp))
        drawRoundRect(Color.White.copy(alpha = 0.18f), topLeft, Size(w, h), CornerRadius(6f * dp), style = Stroke(1f * dp))
        drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
    }
}
