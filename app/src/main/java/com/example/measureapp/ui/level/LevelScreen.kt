package com.example.measureapp.ui.level

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.ui.components.ModeSwitcher
import com.example.measureapp.ui.components.SolidIconButton
import com.example.measureapp.ui.measure.ToolMode
import com.example.measureapp.ui.theme.Geist
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun LevelScreen(
    onToolSelected: (ToolMode) -> Unit,
    onSettings: () -> Unit,
    viewModel: LevelViewModel = hiltViewModel(),
) {
    val reading by viewModel.reading.collectAsStateWithLifecycle()
    val zeroed by viewModel.isZeroed.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(reading.isLevel) {
        if (reading.isLevel) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val accent by animateColorAsState(if (reading.isLevel) MeasureColors.Laser else MeasureColors.Paper, label = "levelAccent")
    val bubbleX by animateFloatAsState(reading.bubbleX, label = "bubbleX")
    val bubbleY by animateFloatAsState(reading.bubbleY, label = "bubbleY")
    val edgeAngle by animateFloatAsState(reading.angleDegrees, label = "edgeAngle")

    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                SolidIconButton(Icons.Rounded.Tune, "Settings", onSettings)
            }
            Text(
                if (reading.orientation == LevelOrientation.FLAT) "Lay the phone flat on the surface" else "Hold an edge against the surface",
                style = MeasureType.Title,
                color = MeasureColors.Paper,
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(MeasureColors.Ink900)
                    .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(22.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
            Spacer(Modifier.weight(1f))
            Canvas(
                Modifier
                    .size(300.dp)
                    .semantics { contentDescription = "Tilt ${abs(reading.angleDegrees).roundToInt()} degrees" },
            ) {
                val c = center
                val unit = size.minDimension / 2f
                if (reading.orientation == LevelOrientation.FLAT) {
                    drawCircle(MeasureColors.Hairline, radius = unit, center = c, style = Stroke(1.5.dp.toPx()))
                    drawCircle(MeasureColors.Hairline, radius = unit * 0.66f, center = c, style = Stroke(1.5.dp.toPx()))
                    drawLine(MeasureColors.Hairline, Offset(c.x - unit, c.y), Offset(c.x + unit, c.y), 1.5.dp.toPx())
                    drawLine(MeasureColors.Hairline, Offset(c.x, c.y - unit), Offset(c.x, c.y + unit), 1.5.dp.toPx())
                    // Cardinal ticks on the outer ring (canvas Level board).
                    val tickIn = unit * (140f / 150f)
                    val tickWidth = 2.dp.toPx()
                    drawLine(MeasureColors.Mist, Offset(c.x, c.y - unit), Offset(c.x, c.y - tickIn), tickWidth, StrokeCap.Round)
                    drawLine(MeasureColors.Mist, Offset(c.x, c.y + unit), Offset(c.x, c.y + tickIn), tickWidth, StrokeCap.Round)
                    drawLine(MeasureColors.Mist, Offset(c.x - unit, c.y), Offset(c.x - tickIn, c.y), tickWidth, StrokeCap.Round)
                    drawLine(MeasureColors.Mist, Offset(c.x + unit, c.y), Offset(c.x + tickIn, c.y), tickWidth, StrokeCap.Round)
                    val discRadius = unit * 0.39f
                    drawCircle(
                        MeasureColors.Laser, radius = discRadius, center = c,
                        style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx()))),
                    )
                    val offset = Offset(c.x + bubbleX * unit * 0.5f, c.y + bubbleY * unit * 0.5f)
                    drawCircle(accent.copy(alpha = 0.94f), radius = discRadius, center = offset)
                    val arm = 10.dp.toPx()
                    drawLine(MeasureColors.Ink950, Offset(offset.x - arm, offset.y), Offset(offset.x + arm, offset.y), 2.dp.toPx())
                    drawLine(MeasureColors.Ink950, Offset(offset.x, offset.y - arm), Offset(offset.x, offset.y + arm), 2.dp.toPx())
                } else {
                    drawLine(MeasureColors.Hairline, Offset(0f, c.y), Offset(size.width, c.y), 1.5.dp.toPx())
                    rotate(-edgeAngle, c) {
                        drawLine(accent, Offset(c.x - unit, c.y), Offset(c.x + unit, c.y), 3.dp.toPx())
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "${abs(reading.angleDegrees).roundToInt()}°",
                style = TextStyle(fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 88.sp, letterSpacing = (-3.5).sp, fontFeatureSettings = "tnum"),
                color = accent,
            )
            Text(
                if (reading.orientation == LevelOrientation.FLAT) {
                    "X %.1f°  ·  Y %.1f°".format(reading.rollDegrees, reading.pitchDegrees)
                } else {
                    "EDGE"
                },
                style = MeasureType.Mono.copy(fontSize = 12.sp, letterSpacing = 1.sp),
                color = MeasureColors.Mist,
            )
            Spacer(Modifier.weight(1f))
            ModeSwitcher(selected = ToolMode.LEVEL, onSelect = onToolSelected, solid = true)
            Spacer(Modifier.height(20.dp))
            Text(
                if (zeroed) "Reset zero" else "Set current angle as zero",
                style = MeasureType.Title,
                color = MeasureColors.Paper,
                modifier = Modifier
                    .clip(RoundedCornerShape(26.dp))
                    .background(MeasureColors.Ink800)
                    .border(1.dp, MeasureColors.Line, RoundedCornerShape(26.dp))
                    .clickable(role = Role.Button) { viewModel.toggleZero() }
                    .padding(horizontal = 22.dp, vertical = 15.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
    }
}
