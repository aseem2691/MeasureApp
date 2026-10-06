package com.example.measureapp.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.data.models.UnitType
import com.example.measureapp.ui.components.SolidIconButton
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MeasureColors.Ink950)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 40.dp),
    ) {
        SolidIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back to camera", onBack)
        Spacer(Modifier.height(12.dp))
        Text("Settings", style = MeasureType.LargeTitle, color = MeasureColors.Paper, modifier = Modifier.padding(start = 4.dp))

        SectionLabel("UNITS")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MeasureColors.Ink900)
                .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(14.dp))
                .padding(4.dp),
        ) {
            UnitSegment("Metric · cm, m", s.units == UnitType.METRIC) { viewModel.setUnits(UnitType.METRIC) }
            UnitSegment("Imperial · in, ft", s.units == UnitType.IMPERIAL) { viewModel.setUnits(UnitType.IMPERIAL) }
        }

        SectionLabel("SMART ASSIST")
        Group {
            ToggleRow("Edge and corner lock", "Uses depth and camera edges", s.edgeSnapping, viewModel::setEdgeSnapping)
            Divider()
            ToggleRow("Rectangle detection", "Doors, frames, paper, screens", s.rectangles, viewModel::setRectangles)
            Divider()
            ToggleRow("Object suggestions", "One tap to measure a detected object", s.objectSuggestions, viewModel::setObjectSuggestions)
            Divider()
            ToggleRow("Person height", "Shows height when someone is in view", s.personHeight, viewModel::setPersonHeight)
        }

        SectionLabel("FEEDBACK AND HISTORY")
        Group {
            ToggleRow("Haptics", null, s.haptics, viewModel::setHaptics)
            Divider()
            ToggleRow("Sounds", null, s.sounds, viewModel::setSounds)
            Divider()
            ToggleRow("Save measurements to History", null, s.autoSave, viewModel::setAutoSave)
            Divider()
            Text(
                "Clear History…",
                style = MeasureType.Title,
                color = MeasureColors.Coral,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { confirmClear = true }
                    .padding(14.dp),
            )
        }

        SectionLabel("THIS PHONE")
        Group {
            InfoRow("Depth sensing") {
                val (label, dot) = when (s.depth) {
                    DepthStatus.AVAILABLE -> "Available" to MeasureColors.Laser
                    DepthStatus.UNAVAILABLE -> "Unavailable" to MeasureColors.Coral
                    DepthStatus.UNKNOWN -> "Checking…" to MeasureColors.Mist
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MeasureType.Body.copy(fontSize = MeasureType.Callout.fontSize), color = MeasureColors.Mist)
            }
            Divider()
            InfoRow("AR engine") {
                Text(s.arcoreVersion?.let { "ARCore $it" } ?: "Not installed", style = MeasureType.Mono, color = MeasureColors.Mist)
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear History?") },
            text = { Text("This deletes every saved measurement and its photo. It can't be undone.") },
            confirmButton = {
                TextButton(onClick = { viewModel.clearHistory(); confirmClear = false }) {
                    Text("Delete all", color = MeasureColors.Coral)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = MeasureColors.Paper) } },
            containerColor = MeasureColors.Ink800,
            titleContentColor = MeasureColors.Paper,
            textContentColor = MeasureColors.Mist,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MeasureType.Tag.copy(fontSize = MeasureType.Caption.fontSize),
        color = MeasureColors.Mist,
        modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp),
    )
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MeasureColors.Ink900)
            .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(18.dp)),
        content = content,
    )
}

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 14.dp).fillMaxWidth().height(1.dp).background(MeasureColors.Hairline))
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.UnitSegment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MeasureColors.Paper else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MeasureType.Title, color = if (selected) MeasureColors.Ink950 else MeasureColors.Paper)
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MeasureType.Title, color = MeasureColors.Paper)
            subtitle?.let { Text(it, style = MeasureType.Caption, color = MeasureColors.Mist) }
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MeasureColors.Laser,
                checkedThumbColor = MeasureColors.LaserInk,
                checkedBorderColor = MeasureColors.Laser,
                uncheckedTrackColor = MeasureColors.Line,
                uncheckedThumbColor = MeasureColors.Mist,
                uncheckedBorderColor = MeasureColors.Line,
            ),
        )
    }
}

@Composable
private fun InfoRow(title: String, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MeasureType.Title, color = MeasureColors.Paper, modifier = Modifier.weight(1f))
        trailing()
    }
}
