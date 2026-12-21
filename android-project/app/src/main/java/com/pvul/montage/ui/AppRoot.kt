package com.pvul.montage.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Canvas
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.pvul.montage.EditorState
import com.pvul.montage.EditorViewModel
import com.pvul.montage.editor.Cut
import com.pvul.montage.editor.EditMode

@Composable
fun AppRoot(vm: EditorViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.importVideo(uri)
    }
    val pickVideo = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (state.videoUri == null) {
            HomeScreen(onImport = pickVideo)
        } else {
            EditorScreen(state = state, vm = vm, onChangeVideo = pickVideo)
        }
    }
}

@Composable
fun HomeScreen(onImport: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("PVUL", fontSize = 56.sp, fontWeight = FontWeight.Black, color = PvulViolet)
        Text("AI MONTAGE", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PvulBlue)
        Spacer(Modifier.height(12.dp))
        Text(
            "Автоматическое удаление пауз в видео. Исходный файл не меняется.",
            color = PvulMuted,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = onImport,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Import Video", fontSize = 17.sp)
        }
        Spacer(Modifier.height(40.dp))
        Text("v0.1 · vibe-coded by PVUL", color = PvulMuted, fontSize = 12.sp)
    }
}

@Composable
fun EditorScreen(state: EditorState, vm: EditorViewModel, onChangeVideo: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    LaunchedEffect(state.videoUri) {
        state.videoUri?.let {
            player.setMediaItem(MediaItem.fromUri(it))
            player.prepare()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("PVUL AI MONTAGE", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = PvulViolet)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onChangeVideo) { Text("Другое видео") }
        }

        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = true
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
        )

        Timeline(state = state, onSeek = { ms -> player.seekTo(ms) })
        Text("Длительность: ${fmt(state.durationMs)}", color = PvulMuted, fontSize = 13.sp)

        ModeRow(selected = state.mode, onSelect = vm::setMode)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = vm::analyze,
                enabled = !state.analyzing && !state.exporting
            ) { Text("AI Analyze") }
        }
        if (state.analyzing) {
            LinearProgressIndicator(progress = { state.analysisProgress }, modifier = Modifier.fillMaxWidth())
        }

        CutList(cuts = state.cuts, onToggle = vm::toggleCut)

        if (state.exporting) {
            LinearProgressIndicator(progress = { state.exportProgress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("Экспорт: ${state.exportProgress}%", color = PvulMuted)
            OutlinedButton(onClick = vm::cancelExport) { Text("Отменить экспорт") }
        } else {
            Button(
                onClick = vm::export,
                enabled = state.cuts.isNotEmpty() && !state.analyzing,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Apply Edit & Export MP4") }
        }

        state.error?.let { Text(it, color = PvulRed) }
        if (state.status.isNotEmpty()) Text(state.status, color = PvulMuted, fontSize = 14.sp)

        Spacer(Modifier.height(8.dp))
        Text(
            "Пока не реализовано в v0.1: Undo/Redo, субтитры, музыка и громкость, AI-режиссёр, " +
                "Auto Edit и Manual Edit. Исходное видео не изменяется.",
            color = PvulMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
fun Timeline(state: EditorState, onSeek: (Long) -> Unit) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PvulSurface)
            .pointerInput(state.durationMs) {
                detectTapGestures { offset ->
                    if (state.durationMs > 0) {
                        onSeek((offset.x / size.width * state.durationMs).toLong())
                    }
                }
            }
    ) {
        val total = state.durationMs.toFloat().coerceAtLeast(1f)
        state.pauses.forEach { p ->
            drawRect(
                color = PvulBlue.copy(alpha = 0.35f),
                topLeft = Offset(p.startMs / total * size.width, 0f),
                size = Size((p.durationMs / total) * size.width, size.height)
            )
        }
        state.cuts.forEach { c ->
            drawRect(
                color = if (c.enabled) PvulViolet else PvulMuted.copy(alpha = 0.3f),
                topLeft = Offset(c.startMs / total * size.width, 0f),
                size = Size(((c.endMs - c.startMs) / total) * size.width, size.height)
            )
        }
    }
}

@Composable
fun ModeRow(selected: EditMode, onSelect: (EditMode) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EditMode.entries.forEach { mode ->
            FilterChip(
                selected = selected == mode,
                enabled = mode.available,
                onClick = { onSelect(mode) },
                label = { Text(if (mode.available) mode.label else "${mode.label} · скоро") }
            )
        }
    }
}

@Composable
fun CutList(cuts: List<Cut>, onToggle: (Int) -> Unit) {
    if (cuts.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Что будет удалено (включите или выключите каждый фрагмент)", fontWeight = FontWeight.SemiBold)
        cuts.forEach { c ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PvulSurface, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${if (c.enabled) "Удалить" else "Оставить"}: ${fmt(c.startMs)} – ${fmt(c.endMs)}",
                        color = if (c.enabled) MaterialTheme.colorScheme.onSurface else PvulMuted
                    )
                    Text("${c.endMs - c.startMs} мс", color = PvulMuted, fontSize = 12.sp)
                }
                Switch(checked = c.enabled, onCheckedChange = { onToggle(c.id) })
            }
        }
    }
}

private fun fmt(ms: Long): String {
    val totalSec = ms / 1000
    val centis = (ms % 1000) / 10
    return "%d:%02d.%02d".format(totalSec / 60, totalSec % 60, centis)
}
