package com.example.measureapp.ui.history

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SquareFoot
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.ui.components.SolidIconButton
import com.example.measureapp.ui.components.ToastPill
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun HistoryScreen(onBack: () -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    val count by viewModel.count.collectAsStateWithLifecycle()
    val filter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1_800)
            copied = null
        }
    }

    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
        ) {
            item(key = "header") { Header(onBack, count) }
            item(key = "filters") { FilterRow(filter, viewModel::setFilter) }
            if (sections.isEmpty()) {
                item(key = "empty") { EmptyState() }
            }
            for (section in sections) {
                item(key = "h-${section.header}") {
                    Text(
                        section.header,
                        style = MeasureType.Tag.copy(fontSize = MeasureType.Caption.fontSize),
                        color = MeasureColors.Mist,
                        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
                    )
                }
                item(key = "g-${section.header}") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MeasureColors.Ink900)
                            .border(1.dp, MeasureColors.Hairline, RoundedCornerShape(18.dp)),
                    ) {
                        section.items.forEachIndexed { index, item ->
                            if (index > 0) {
                                Box(Modifier.padding(start = 74.dp).fillMaxWidth().height(1.dp).background(MeasureColors.Hairline))
                            }
                            SwipeRow(
                                item = item,
                                onDelete = { viewModel.delete(item.id) },
                                onClick = {
                                    clipboard.setText(AnnotatedString(item.value.text))
                                    copied = item.value.text
                                },
                            )
                        }
                    }
                }
            }
            if (sections.isNotEmpty()) {
                item(key = "hint") {
                    Text(
                        "Tap to copy · swipe left to delete",
                        style = MeasureType.Caption,
                        color = MeasureColors.Mist,
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = copied != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
        ) {
            ToastPill("Copied", copied)
        }
    }
}

@Composable
private fun Header(onBack: () -> Unit, count: Int) {
    Column(Modifier.statusBarsPadding().padding(top = 8.dp)) {
        SolidIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back to camera", onBack)
        Spacer(Modifier.height(12.dp))
        Text("History", style = MeasureType.LargeTitle, color = MeasureColors.Paper, modifier = Modifier.padding(start = 4.dp))
        Text(
            if (count == 1) "1 measurement · saved on this phone" else "$count measurements · saved on this phone",
            style = MeasureType.Body.copy(fontSize = MeasureType.Callout.fontSize),
            color = MeasureColors.Mist,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        )
    }
}

@Composable
private fun FilterRow(selected: HistoryFilter, onSelect: (HistoryFilter) -> Unit) {
    Row(
        Modifier.padding(top = 16.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (f in HistoryFilter.entries) {
            val isSelected = f == selected
            val shape = RoundedCornerShape(17.dp)
            Box(
                Modifier
                    .height(34.dp)
                    .clip(shape)
                    .background(if (isSelected) MeasureColors.Paper else MeasureColors.Ink900)
                    .border(1.dp, if (isSelected) MeasureColors.Paper else MeasureColors.Line, shape)
                    .clickable(role = Role.Tab) { onSelect(f) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(f.label, style = MeasureType.Callout, color = if (isSelected) MeasureColors.Ink950 else MeasureColors.Paper)
            }
        }
    }
}

@Composable
private fun SwipeRow(item: HistoryItem, onDelete: () -> Unit, onClick: () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.EndToStart) onDelete()
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MeasureColors.Coral).padding(end = 22.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MeasureColors.Ink950)
            }
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MeasureColors.Ink900)
                .clickable(onClickLabel = "Copy ${item.value.text}", onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnail(item)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MeasureType.Headline.copy(fontSize = MeasureType.Body.fontSize.times(16f / 15f)), color = MeasureColors.Paper)
                Text(item.subtitle, style = MeasureType.Caption.copy(fontSize = MeasureType.Callout.fontSize.times(13f / 14f)), color = MeasureColors.Mist)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(item.value.value, style = MeasureType.LabelValue.copy(fontSize = MeasureType.Headline.fontSize.times(18f / 17f)), color = MeasureColors.Paper)
                if (item.value.unit.isNotEmpty()) {
                    Spacer(Modifier.width(3.dp))
                    Text(item.value.unit, style = MeasureType.Caption.copy(fontSize = MeasureType.Callout.fontSize.times(13f / 14f)), color = MeasureColors.Mist, modifier = Modifier.padding(bottom = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(item: HistoryItem) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, item.thumbnailPath) {
        value = item.thumbnailPath?.let { path ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
        }
    }
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(MeasureColors.Ink800),
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        if (b != null) {
            Image(b, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(item.kind.icon, contentDescription = null, tint = MeasureColors.Mist, modifier = Modifier.size(22.dp))
        }
    }
}

private val HistoryKind.icon: ImageVector
    get() = when (this) {
        HistoryKind.LINE -> Icons.Rounded.Straighten
        HistoryKind.AREA -> Icons.Rounded.SquareFoot
        HistoryKind.HEIGHT -> Icons.Rounded.Height
        HistoryKind.PERSON -> Icons.Rounded.Person
    }

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MeasureColors.Ink900), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.History, contentDescription = null, tint = MeasureColors.Mist, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Measurements you finish show up here", style = MeasureType.Title, color = MeasureColors.Paper)
        Text("They stay on this phone", style = MeasureType.Caption, color = MeasureColors.Mist)
    }
}
