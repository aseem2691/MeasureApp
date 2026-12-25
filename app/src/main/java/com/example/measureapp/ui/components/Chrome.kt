package com.example.measureapp.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.measureapp.ui.measure.StatusCopy
import com.example.measureapp.ui.measure.ToolMode
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType

fun Modifier.glass(shape: Shape = CircleShape, strong: Boolean = false): Modifier =
    this.clip(shape)
        .background(if (strong) MeasureColors.GlassStrong else MeasureColors.Glass, shape)
        .border(1.dp, MeasureColors.GlassBorder, shape)

@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    Box(
        modifier
            .size(size)
            .glass()
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(size * 0.46f))
    }
}

/** Opaque round button for full-screen pages (History, Settings, Level). */
@Composable
fun SolidIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MeasureColors.Ink800)
            .border(1.dp, MeasureColors.Line, CircleShape)
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun GlassTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(44.dp)
            .glass(RoundedCornerShape(22.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MeasureType.Title, color = MeasureColors.Paper)
    }
}

@Composable
fun StatusCapsule(copy: StatusCopy, onReadoutClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(24.dp)
    if (copy.isReadout) {
        Column(
            modifier
                .glass(shape)
                .clickable(role = Role.Button, onClickLabel = "Copy measurement", onClick = onReadoutClick)
                .padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(copy.readoutValue.orEmpty(), style = MeasureType.Readout, color = MeasureColors.Paper)
                if (!copy.readoutUnit.isNullOrEmpty()) {
                    Spacer(Modifier.width(5.dp))
                    Text(copy.readoutUnit, style = MeasureType.ReadoutUnit, color = MeasureColors.Paper.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 5.dp))
                }
            }
            copy.caption?.let { Text(it, style = MeasureType.Caption, color = MeasureColors.Mist) }
        }
    } else {
        Column(
            modifier
                .widthIn(max = 300.dp)
                .glass(RoundedCornerShape(22.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(copy.title, style = MeasureType.Title, color = MeasureColors.Paper, textAlign = TextAlign.Center)
            copy.caption?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, style = MeasureType.Caption, color = MeasureColors.Mist, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun ModeSwitcher(selected: ToolMode, onSelect: (ToolMode) -> Unit, modifier: Modifier = Modifier, solid: Boolean = false) {
    val shape = RoundedCornerShape(22.dp)
    val container = if (solid) {
        modifier.clip(shape).background(MeasureColors.Ink900).border(1.dp, MeasureColors.Hairline, shape)
    } else {
        modifier.glass(shape)
    }
    Row(container.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (mode in ToolMode.entries) {
            val isSelected = mode == selected
            Box(
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isSelected) MeasureColors.Paper else MeasureColors.Glass.copy(alpha = 0f))
                    .clickable(role = Role.Tab) { onSelect(mode) }
                    .semantics { this.selected = isSelected }
                    .padding(horizontal = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    mode.label,
                    style = MeasureType.Callout,
                    color = if (isSelected) MeasureColors.Ink950 else MeasureColors.Paper,
                )
            }
        }
    }
}

private val ToolMode.label: String
    get() = when (this) {
        ToolMode.LINE -> "Line"
        ToolMode.HEIGHT -> "Height"
        ToolMode.AREA -> "Area"
        ToolMode.LEVEL -> "Level"
    }

/** 80 dp camera-style shutter; the disc turns Laser when the tap will land on a lock. */
@Composable
fun Shutter(enabled: Boolean, locked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onPress: () -> Unit = {}) {
    val interaction = remember { MutableInteractionSource() }
    val currentOnPress by rememberUpdatedState(onPress)
    LaunchedEffect(interaction) {
        interaction.interactions.collect { if (it is PressInteraction.Press) currentOnPress() }
    }
    val pressed by interaction.collectIsPressedAsState()
    val disc by animateColorAsState(if (locked) MeasureColors.Laser else MeasureColors.Paper, label = "shutterDisc")
    val ink by animateColorAsState(if (locked) MeasureColors.LaserInk else MeasureColors.Ink950, label = "shutterInk")
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, label = "shutterScale")
    Box(
        modifier
            .size(80.dp)
            .scale(scale)
            .clip(CircleShape)
            .border(3.dp, MeasureColors.Paper.copy(alpha = if (enabled) 1f else 0.4f), CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = "Add point", onClick = onClick)
            .semantics { contentDescription = if (enabled) "Add point" else "Add point, unavailable until a surface is found" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(disc.copy(alpha = if (enabled) 1f else 0.4f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = ink, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
fun LaserCircleButton(contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Check) {
    Box(
        modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(MeasureColors.Laser)
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MeasureColors.LaserInk, modifier = Modifier.size(26.dp))
    }
}

@Composable
fun ToastPill(title: String, subtitle: String?, modifier: Modifier = Modifier, hint: Boolean = false) {
    Row(
        modifier
            .glass(RoundedCornerShape(20.dp), strong = true)
            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(if (hint) MeasureColors.Paper.copy(alpha = 0.1f) else MeasureColors.Laser),
            contentAlignment = Alignment.Center,
        ) {
            if (hint) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(16.dp))
            } else {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = MeasureColors.LaserInk, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MeasureType.Callout, color = MeasureColors.Paper)
            subtitle?.let { Text(it, style = MeasureType.Caption, color = MeasureColors.Mist) }
        }
    }
}

@Composable
fun CoachCard(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(
        modifier
            .width(260.dp)
            .glass(RoundedCornerShape(18.dp), strong = true)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MeasureColors.Paper.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MeasureType.Caption.copy(lineHeight = MeasureType.Body.lineHeight), color = MeasureColors.Paper)
    }
}

/** One-tap smart suggestion under the status capsule (object width, person height). */
@Composable
fun SuggestionPill(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .clip(shape)
            .background(MeasureColors.LaserGlass)
            .border(1.dp, MeasureColors.Laser.copy(alpha = 0.5f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(MeasureColors.Laser), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Straighten, contentDescription = null, tint = MeasureColors.LaserInk, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MeasureType.Callout, color = MeasureColors.Paper)
    }
}
