package com.pvul.montage.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import com.pvul.montage.R
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Canvas
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import com.pvul.montage.EditorState
import com.pvul.montage.EditorViewModel
import com.pvul.montage.editor.Cut
import com.pvul.montage.editor.EditMode
import com.pvul.montage.editor.SubtitleLanguage

@Composable
fun AppRoot(vm: EditorViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.importVideo(uri)
    }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.setMusicTrack(uri)
        }
    }
    val subtitleSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.exportSubtitles(uri)
    }
    val pickVideo = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (state.videoUri == null) {
            HomeScreen(onImport = pickVideo)
        } else {
            EditorScreen(state = state, vm = vm, onChangeVideo = pickVideo, onExportSubtitles = { subtitleSaver.launch("PVUL-subtitles-${state.subtitleLanguage.code}.srt") }, onPickMusic = { musicPicker.launch(arrayOf("audio/*")) })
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
        Image(painter = painterResource(R.drawable.pvul_logo), contentDescription = "PVUL filmstrip logo", modifier = Modifier.width(112.dp).height(112.dp))
        Spacer(Modifier.height(12.dp))
        Text("PVUL", fontSize = 56.sp, fontWeight = FontWeight.Black, color = PvulViolet)
        Text("AI MONTAGE", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PvulBlue)
        Spacer(Modifier.height(12.dp))
        Text(
            "Мобильная AI-монтажная студия. Анализ речи, Smart Cut и ручной монтаж.",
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
        Text("v0.24.0 · vibe-coded by PVUL", color = PvulMuted, fontSize = 12.sp)
    }
}

@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun EditorScreen(state: EditorState, vm: EditorViewModel, onChangeVideo: () -> Unit, onExportSubtitles: () -> Unit, onPickMusic: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    var playbackPositionMs by remember { mutableStateOf(0L) }
    var sourceAspectRatio by remember { mutableStateOf(16f / 9f) }
    var projectName by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    LaunchedEffect(state.videoUri) {
        state.videoUri?.let {
            player.setMediaItem(MediaItem.fromUri(it))
            player.prepare()
        }
    }
    LaunchedEffect(player, state.videoUri) {
        while (true) {
            playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            val size = player.videoSize
            if (size.width > 0 && size.height > 0) {
                sourceAspectRatio = if (size.unappliedRotationDegrees == 90 || size.unappliedRotationDegrees == 270) {
                    size.height.toFloat() / size.width.toFloat()
                } else size.width.toFloat() / size.height.toFloat()
            }
            delay(100)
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

        ProjectPanel(
            projectName = projectName,
            onProjectNameChange = { projectName = it.take(40) },
            state = state,
            vm = vm
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            val previewRatio = when (state.outputAspectRatio) {
                "9:16" -> 9f / 16f
                "16:9" -> 16f / 9f
                "1:1" -> 1f
                else -> sourceAspectRatio
            }.coerceIn(0.25f, 4f)
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val frameWidth = if (maxWidth / maxHeight > previewRatio) maxHeight * previewRatio else maxWidth
                val frameHeight = frameWidth / previewRatio
                Box(
                    modifier = Modifier
                        .width(frameWidth)
                        .height(frameHeight)
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                this.player = player
                                useController = true
                                setResizeMode(
                                    if (state.cropToFill && state.outputAspectRatio != "ORIGINAL")
                                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    else AspectRatioFrameLayout.RESIZE_MODE_FIT
                                )
                            }
                        },
                        update = { playerView ->
                            playerView.setResizeMode(
                                if (state.cropToFill && state.outputAspectRatio != "ORIGINAL")
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                else AspectRatioFrameLayout.RESIZE_MODE_FIT
                            )
                            playerView.post {
                                val viewWidth = playerView.width.toFloat()
                                val viewHeight = playerView.height.toFloat()
                                if (viewWidth > 0f && viewHeight > 0f) {
                                    val overflowX = if (sourceAspectRatio > previewRatio)
                                        ((viewHeight * sourceAspectRatio) - viewWidth).coerceAtLeast(0f) / 2f else 0f
                                    val overflowY = if (sourceAspectRatio < previewRatio)
                                        ((viewWidth / sourceAspectRatio) - viewHeight).coerceAtLeast(0f) / 2f else 0f
                                    playerView.videoSurfaceView?.apply {
                                        translationX = if (state.cropToFill) -state.cropPositionX * overflowX else 0f
                                        translationY = if (state.cropToFill) -state.cropPositionY * overflowY else 0f
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            Color.White.copy(alpha = 0.7f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                        )
                    }
                    state.subtitleCues.firstOrNull {
                        playbackPositionMs >= it.startMs && playbackPositionMs <= it.endMs && it.text.isNotBlank()
                    }?.let { cue ->
                        Text(
                            text = cue.text,
                            color = Color.White,
                            fontSize = if (state.subtitleStyle == "CINEMA") 20.sp else 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(18.dp)
                                .background(Color.Black.copy(alpha = if (state.subtitleStyle == "MINIMAL") 0f else 0.78f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        Timeline(state = state, onSeek = { ms -> player.seekTo(ms) })
        WaveformPanel(
            state = state,
            playbackPositionMs = playbackPositionMs,
            onSeek = { ms -> player.seekTo(ms) },
            onBuild = vm::buildAudioWaveform,
            onCancel = vm::cancelWaveformBuild,
            onSetStart = vm::setManualStart,
            onSetEnd = vm::setManualEnd
        )
        SceneDetectionPanel(state = state, vm = vm, onSeek = { ms -> player.seekTo(ms) })
        SpeechDetectionPanel(state = state, vm = vm, onSeek = { ms -> player.seekTo(ms) })
        Text("Длительность: ${fmt(state.durationMs)}", color = PvulMuted, fontSize = 13.sp)

        ModeRow(selected = state.mode, onSelect = vm::setMode)

        if (state.mode == EditMode.MANUAL) {
            ManualCutPanel(state = state, vm = vm)
        } else {
            Button(
                onClick = vm::analyze,
                enabled = !state.analyzing && !state.exporting && !state.transcribing,
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) { Text(if (state.mode == EditMode.AUTO_EDIT) "AI Director · Smart Cut" else "Analyze Video") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = vm::undo, enabled = state.canUndo, modifier = Modifier.weight(1f)) { Text("↶ Undo") }
            OutlinedButton(onClick = vm::redo, enabled = state.canRedo, modifier = Modifier.weight(1f)) { Text("Redo ↷") }
        }

        if (state.analyzing) {
            LinearProgressIndicator(progress = { state.analysisProgress }, modifier = Modifier.fillMaxWidth())
        }

        MusicPanel(state = state, vm = vm, onPickMusic = onPickMusic)

        OutputFormatPanel(state = state, vm = vm)
        ColorCorrectionPanel(state = state, vm = vm)

        SubtitlePanel(state = state, vm = vm, onExport = onExportSubtitles)

        CutList(cuts = state.cuts, onToggle = vm::toggleCut, onAdjust = vm::adjustCutBoundary)

        if (state.exporting) {
            LinearProgressIndicator(progress = { state.exportProgress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("Экспорт: ${state.exportProgress}%", color = PvulMuted)
            OutlinedButton(onClick = vm::cancelExport) { Text("Отменить экспорт") }
        } else {
            Button(
                onClick = vm::export,
                enabled = (state.cuts.isNotEmpty() || state.musicUri != null || (state.burnSubtitlesInVideo && state.subtitleCues.isNotEmpty()) || state.outputAspectRatio != "ORIGINAL" || state.brightness != 0f || state.contrast != 0f || state.saturation != 0f) && !state.analyzing && !state.transcribing,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Apply Edit & Export MP4") }
        }

        state.error?.let { Text(it, color = PvulRed) }
        if (state.status.isNotEmpty()) Text(state.status, color = PvulMuted, fontSize = 14.sp)

        Spacer(Modifier.height(8.dp))
        Text(
            "Вывод в исходном формате, 9:16, 16:9 или 1:1 с сохранением кадра либо обрезкой.",
            color = PvulMuted,
            fontSize = 12.sp
        )
    }
}



@Composable
fun ProjectPanel(
    projectName: String,
    onProjectNameChange: (String) -> Unit,
    state: EditorState,
    vm: EditorViewModel
) {
    val projects = vm.listNamedProjects()
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("PROJECT MANAGER", fontWeight = FontWeight.Bold, color = PvulViolet)
        OutlinedTextField(
            value = projectName,
            onValueChange = onProjectNameChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Название проекта") },
            placeholder = { Text("Например: YouTube Intro") }
        )
        Button(
            onClick = { vm.saveNamedProject(projectName) },
            enabled = state.videoUri != null && projectName.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Сохранить проект отдельно") }
        if (projects.isNotEmpty()) {
            Text("Сохранённые проекты · ${projects.size}/20", fontWeight = FontWeight.SemiBold)
            projects.forEach { name ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(name, modifier = Modifier.weight(1f), maxLines = 2)
                    TextButton(onClick = { vm.loadNamedProject(name) }) { Text("Открыть") }
                    TextButton(onClick = { vm.deleteNamedProject(name) }) { Text("Удалить") }
                }
            }
        } else {
            Text("Пока нет отдельных сохранённых проектов. Автосохранение последней сессии работает независимо.",
                color = PvulMuted, fontSize = 12.sp)
        }
    }
}

@Composable
fun OutputFormatPanel(state: EditorState, vm: EditorViewModel) {
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("OUTPUT FORMAT", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text("Соотношение сторон итогового видео. Рамка в плеере показывает выбранную область кадра.", color = PvulMuted, fontSize = 12.sp)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ORIGINAL" to "Исходное", "9:16" to "9:16 · Reels", "16:9" to "16:9 · YouTube", "1:1" to "1:1 · Square").forEach { (value, label) ->
                FilterChip(selected = state.outputAspectRatio == value, onClick = { vm.setOutputAspectRatio(value) }, label = { Text(label) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Заполнить кадр обрезкой", fontSize = 13.sp)
                Text(if (state.cropToFill) "Кадр заполняется полностью, края могут обрезаться." else "Весь исходный кадр сохраняется; при необходимости добавляются чёрные поля.", color = PvulMuted, fontSize = 11.sp)
            }
            Switch(checked = state.cropToFill, onCheckedChange = vm::setCropToFill, enabled = state.outputAspectRatio != "ORIGINAL")
        }
        if (state.cropToFill && state.outputAspectRatio != "ORIGINAL") {
            Text("Положение кадра по горизонтали: ${(state.cropPositionX * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
            Slider(value = state.cropPositionX, onValueChange = vm::setCropPositionX, valueRange = -1f..1f)
            Text("Положение кадра по вертикали: ${(state.cropPositionY * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
            Slider(value = state.cropPositionY, onValueChange = vm::setCropPositionY, valueRange = -1f..1f)
            OutlinedButton(onClick = vm::resetCropPosition, modifier = Modifier.fillMaxWidth()) { Text("Сбросить положение по центру") }
            Text("Смещение сохраняется в проекте и применяется при экспорте. Предпросмотр рамки служит ориентиром.", color = PvulMuted, fontSize = 11.sp)
        }
    }
}

@Composable
fun ColorCorrectionPanel(state: EditorState, vm: EditorViewModel) {
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("COLOR CORRECTION", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text("Настройки применяются к каждому кадру при экспорте MP4. Текущий предпросмотр плеера пока показывает исходные цвета.", color = PvulMuted, fontSize = 11.sp)
        Text("Яркость: ${(state.brightness * 100).toInt()}", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.brightness, onValueChange = vm::setBrightness, valueRange = -1f..1f)
        Text("Контраст: ${(state.contrast * 100).toInt()}", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.contrast, onValueChange = vm::setContrast, valueRange = -1f..1f)
        Text("Насыщенность: ${state.saturation.toInt()}%", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.saturation, onValueChange = vm::setSaturation, valueRange = -100f..100f)
        OutlinedButton(onClick = vm::resetColorCorrection, modifier = Modifier.fillMaxWidth()) {
            Text("Сбросить цветокоррекцию")
        }
    }
}

@Composable
fun MusicPanel(state: EditorState, vm: EditorViewModel, onPickMusic: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("AUDIO MIXER", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text(state.musicUri?.lastPathSegment?.substringAfterLast('/') ?: "Фоновая музыка не выбрана", color = PvulMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onPickMusic, modifier = Modifier.weight(1f)) { Text("Выбрать музыку") }
            if (state.musicUri != null) OutlinedButton(onClick = { vm.setMusicTrack(null) }) { Text("Убрать") }
        }
        Text("Громкость музыки: ${(state.musicVolume * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.musicVolume, onValueChange = vm::setMusicVolume, valueRange = 0f..1f)
        Text("Оригинальный звук: ${(state.originalVolume * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.originalVolume, onValueChange = vm::setOriginalVolume, valueRange = 0f..1f)
        Text("Fade In: ${state.audioFadeInMs} мс", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.audioFadeInMs.toFloat(), onValueChange = vm::setAudioFadeIn, valueRange = 0f..2000f)
        Text("Fade Out: ${state.audioFadeOutMs} мс", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.audioFadeOutMs.toFloat(), onValueChange = vm::setAudioFadeOut, valueRange = 0f..3000f)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Автоматический Ducking", fontSize = 13.sp)
                Text("При речи музыка приглушается; интервалы берутся из Silero VAD, субтитров или найденных пауз.", color = PvulMuted, fontSize = 11.sp)
            }
            Switch(checked = state.autoDuckingEnabled, onCheckedChange = vm::setAutoDuckingEnabled)
        }
        Text("Уровень музыки во время речи: ${(state.duckingLevel * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
        Slider(value = state.duckingLevel, onValueChange = vm::setDuckingLevel, valueRange = 0.05f..0.8f, enabled = state.autoDuckingEnabled)
        Text("Fade применяется к началу и концу исходных сегментов и фоновой музыки. Ducking использует таймкоды субтитров; если их нет — интервалы речи оцениваются по результатам анализа пауз. Без таких данных музыка не приглушается автоматически.", color = PvulMuted, fontSize = 11.sp)
    }
}

@Composable
fun SubtitlePanel(state: EditorState, vm: EditorViewModel, onExport: () -> Unit) {
    val duration = state.durationMs.toFloat().coerceAtLeast(1f)
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("SUBTITLES · SRT", fontWeight = FontWeight.Bold, color = PvulViolet)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Вшивать субтитры в MP4", modifier = Modifier.weight(1f), fontSize = 13.sp)
            Switch(checked = state.burnSubtitlesInVideo, onCheckedChange = vm::setBurnSubtitlesInVideo)
        }
        Text("Стиль субтитров", color = PvulMuted, fontSize = 13.sp)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("CLASSIC" to "Классика", "MINIMAL" to "Минимализм", "CINEMA" to "Кино").forEach { (style, label) ->
                FilterChip(selected = state.subtitleStyle == style, onClick = { vm.setSubtitleStyle(style) }, label = { Text(label) })
            }
        }
        Text("Язык распознавания и субтитров", color = PvulMuted, fontSize = 13.sp)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SubtitleLanguage.entries.forEach { language ->
                FilterChip(
                    selected = state.subtitleLanguage == language,
                    onClick = { vm.setSubtitleLanguage(language) },
                    label = { Text(language.label) }
                )
            }
        }
        if (state.transcribing) {
            OutlinedButton(onClick = vm::cancelTranscription, modifier = Modifier.fillMaxWidth()) {
                Text("Остановить распознавание")
            }
        } else {
            Button(
                onClick = vm::transcribeVideo,
                enabled = !state.analyzing && !state.exporting,
                modifier = Modifier.fillMaxWidth()
            ) { Text("✨ Автоматически создать субтитры") }
        }
        if (state.transcribing) {
            LinearProgressIndicator(progress = { state.transcriptionProgress }, modifier = Modifier.fillMaxWidth())
        }
        Text("Распознавание выполняется на устройстве. При первом запуске языковая модель скачивается отдельно (около 40–145 МБ).", color = PvulMuted, fontSize = 11.sp)
        Text("Начало: ${fmt(state.subtitleStartMs)}", color = PvulMuted, fontSize = 12.sp)
        Slider(
            value = state.subtitleStartMs.toFloat().coerceIn(0f, duration),
            onValueChange = vm::setSubtitleStart,
            valueRange = 0f..duration
        )
        Text("Конец: ${fmt(state.subtitleEndMs)}", color = PvulMuted, fontSize = 12.sp)
        Slider(
            value = state.subtitleEndMs.toFloat().coerceIn(0f, duration),
            onValueChange = vm::setSubtitleEnd,
            valueRange = 0f..duration
        )
        OutlinedTextField(
            value = state.subtitleText,
            onValueChange = vm::setSubtitleText,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Текст субтитра") },
            placeholder = { Text("Введите фразу для выбранного интервала") },
            minLines = 2,
            maxLines = 4
        )
        Button(
            onClick = vm::addSubtitleCue,
            enabled = state.subtitleText.isNotBlank() && state.subtitleEndMs > state.subtitleStartMs,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Добавить субтитр") }

        if (state.subtitleCues.isNotEmpty()) {
            Text("Добавлено: ${state.subtitleCues.size}", fontWeight = FontWeight.SemiBold)
            state.subtitleCues.forEach { cue ->
                Row(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${fmt(cue.startMs)} – ${fmt(cue.endMs)}", color = PvulMuted, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { vm.adjustSubtitleCueTime(cue.id, true, -100L) }) { Text("Начало −0,1") }
                            OutlinedButton(onClick = { vm.adjustSubtitleCueTime(cue.id, true, 100L) }) { Text("Начало +0,1") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { vm.adjustSubtitleCueTime(cue.id, false, -100L) }) { Text("Конец −0,1") }
                            OutlinedButton(onClick = { vm.adjustSubtitleCueTime(cue.id, false, 100L) }) { Text("Конец +0,1") }
                        }
                        OutlinedTextField(
                            value = cue.text,
                            onValueChange = { vm.updateSubtitleCueText(cue.id, it) },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodySmall,
                            minLines = 1,
                            maxLines = 3,
                            label = { Text("Текст субтитра") }
                        )
                    }
                    TextButton(onClick = { vm.removeSubtitleCue(cue.id) }) { Text("Удалить") }
                }
            }
            OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) {
                Text("Экспортировать SRT")
            }
        }
        Text(
            "Автоматически распознанный текст можно исправить вручную, вшить в MP4 или сохранить отдельным SRT-файлом.",
            color = PvulMuted,
            fontSize = 11.sp
        )
    }
}

@Composable
fun ManualCutPanel(state: EditorState, vm: EditorViewModel) {
    val duration = state.durationMs.toFloat().coerceAtLeast(1f)
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Manual Edit", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text("Начало удаления: ${fmt(state.manualStartMs)}", color = PvulMuted, fontSize = 13.sp)
        Slider(
            value = state.manualStartMs.toFloat().coerceIn(0f, duration),
            onValueChange = vm::setManualStart,
            valueRange = 0f..duration
        )
        Text("Конец удаления: ${fmt(state.manualEndMs)}", color = PvulMuted, fontSize = 13.sp)
        Slider(
            value = state.manualEndMs.toFloat().coerceIn(0f, duration),
            onValueChange = vm::setManualEnd,
            valueRange = 0f..duration
        )
        Text("Выбранный участок будет исключён из итогового видео. Исходник останется без изменений.",
            color = PvulMuted, fontSize = 12.sp)
        Button(
            onClick = vm::addManualCut,
            enabled = state.manualEndMs > state.manualStartMs && !state.exporting,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Add selected range to cuts") }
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
        state.speechRegions.forEach { region ->
            drawRect(
                color = Color(0xFF22C55E).copy(alpha = 0.20f),
                topLeft = Offset(region.startMs / total * size.width, 0f),
                size = Size(((region.endMs - region.startMs) / total) * size.width, size.height)
            )
        }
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
        state.scenes.forEach { scene ->
            val x = (scene.timeMs / total * size.width).coerceIn(0f, size.width)
            drawLine(
                color = Color(0xFFFF6B6B),
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 2.dp.toPx()
            )
        }
    }
}

@Composable
fun WaveformPanel(
    state: EditorState,
    playbackPositionMs: Long,
    onSeek: (Long) -> Unit,
    onBuild: () -> Unit,
    onCancel: () -> Unit,
    onSetStart: (Float) -> Unit,
    onSetEnd: (Float) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("AUDIO WAVEFORM", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text(
            "Амплитуда оригинальной аудиодорожки. Нажмите на волну, чтобы перейти к выбранному времени.",
            color = PvulMuted, fontSize = 12.sp
        )
        if (state.waveformLoading) {
            LinearProgressIndicator(progress = { state.waveformProgress }, modifier = Modifier.fillMaxWidth())
            Text("Анализ аудио: ${(state.waveformProgress * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Остановить анализ") }
        } else if (state.waveformLevels.isEmpty()) {
            Button(
                onClick = onBuild,
                enabled = state.videoUri != null && !state.analyzing && !state.transcribing && !state.exporting,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Построить звуковую волну") }
        } else {
            Canvas(
                modifier = Modifier.fillMaxWidth().height(104.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .pointerInput(state.durationMs, state.waveformLevels) {
                        detectTapGestures { offset ->
                            if (state.durationMs > 0L && size.width > 0) {
                                val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                                onSeek((fraction * state.durationMs).toLong())
                            }
                        }
                    }
                    .pointerInput(state.durationMs, state.waveformLevels, state.mode, state.manualStartMs, state.manualEndMs) {
                        var draggingStart = true
                        detectDragGestures(
                            onDragStart = { offset ->
                                if (state.mode == EditMode.MANUAL && size.width > 0) {
                                    val startX = state.manualStartMs.toFloat() / state.durationMs.coerceAtLeast(1L) * size.width
                                    val endX = state.manualEndMs.toFloat() / state.durationMs.coerceAtLeast(1L) * size.width
                                    draggingStart = kotlin.math.abs(offset.x - startX) <= kotlin.math.abs(offset.x - endX)
                                }
                            },
                            onDrag = { change, _ ->
                                if (state.mode == EditMode.MANUAL && state.durationMs > 0L && size.width > 0) {
                                    change.consume()
                                    val fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                                    val timeMs = fraction * state.durationMs
                                    if (draggingStart) onSetStart(timeMs) else onSetEnd(timeMs)
                                }
                            }
                        )
                    }
            ) {
                val total = state.durationMs.toFloat().coerceAtLeast(1f)
                val startX = (state.manualStartMs / total * size.width).coerceIn(0f, size.width)
                val endX = (state.manualEndMs / total * size.width).coerceIn(startX, size.width)
                if (state.mode == EditMode.MANUAL && endX > startX) {
                    drawRect(Color(0xFF8B5CF6).copy(alpha = 0.16f), Offset(startX, 0f), Size(endX - startX, size.height))
                }
                val centerY = size.height / 2f
                val step = size.width / state.waveformLevels.size.coerceAtLeast(1)
                state.waveformLevels.forEachIndexed { index, level ->
                    val x = (index + 0.5f) * step
                    val halfHeight = (level.coerceIn(0f, 1f) * size.height * 0.44f).coerceAtLeast(1.dp.toPx())
                    drawLine(
                        color = when {
                            state.mode == EditMode.MANUAL && x in startX..endX -> PvulViolet
                            state.speechRegions.any { time -> x / size.width * total in time.startMs.toFloat()..time.endMs.toFloat() } -> Color(0xFF22C55E)
                            else -> PvulBlue
                        },
                        start = Offset(x, centerY - halfHeight),
                        end = Offset(x, centerY + halfHeight),
                        strokeWidth = (step * 0.72f).coerceAtLeast(1.dp.toPx()),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                }
                if (state.mode == EditMode.MANUAL) {
                    listOf(startX, endX).forEach { handleX ->
                        drawLine(Color.White, Offset(handleX, 0f), Offset(handleX, size.height), 3.dp.toPx())
                        drawCircle(Color.White, 7.dp.toPx(), Offset(handleX, size.height / 2f))
                        drawCircle(PvulViolet, 4.dp.toPx(), Offset(handleX, size.height / 2f))
                    }
                }
                val playheadX = (playbackPositionMs / total * size.width).coerceIn(0f, size.width)
                drawLine(Color(0xFFFFD166), Offset(playheadX, 0f), Offset(playheadX, size.height), 2.dp.toPx())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("0:00", color = PvulMuted, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text("${state.waveformLevels.size} точек", color = PvulMuted, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text(fmt(state.durationMs), color = PvulMuted, fontSize = 11.sp)
            }
            OutlinedButton(onClick = onBuild, enabled = !state.analyzing && !state.exporting, modifier = Modifier.fillMaxWidth()) {
                Text("Перестроить волну")
            }
        }
        Text(
            if (state.mode == EditMode.MANUAL) "Перетаскивайте белые маркеры начала и конца прямо на волне. Ближайшая граница следует за пальцем; нажатием можно переместить позицию воспроизведения." else "Волна строится локально по декодированному PCM. Нажмите на неё, чтобы перейти к нужному времени.",
            color = PvulMuted, fontSize = 11.sp
        )
    }
}

@Composable
fun SceneDetectionPanel(state: EditorState, vm: EditorViewModel, onSeek: (Long) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("SCENE DETECTION", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text("Автоматический поиск границ между кадрами. Маркеры появляются на таймлайне; нажмите на сцену ниже, чтобы перейти к ней.",
            color = PvulMuted, fontSize = 12.sp)
        if (state.sceneDetecting) {
            LinearProgressIndicator(progress = { state.sceneProgress }, modifier = Modifier.fillMaxWidth())
            Text("Анализ: ${(state.sceneProgress * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
            OutlinedButton(onClick = vm::cancelSceneDetection, modifier = Modifier.fillMaxWidth()) {
                Text("Остановить поиск сцен")
            }
        } else {
            Button(
                onClick = vm::detectScenes,
                enabled = state.videoUri != null && !state.analyzing && !state.transcribing && !state.exporting,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (state.scenes.isEmpty()) "Найти сцены автоматически" else "Повторить анализ сцен") }
        }
        if (state.scenes.isNotEmpty()) {
            Text("Найдено границ: ${state.scenes.size}", fontWeight = FontWeight.SemiBold)
            state.scenes.take(30).forEachIndexed { index, scene ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onSeek(scene.timeMs) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Сцена ${index + 2}", modifier = Modifier.weight(1f), fontSize = 13.sp)
                    Text(fmt(scene.timeMs), color = PvulMuted, fontSize = 12.sp)
                    Spacer(Modifier.width(10.dp))
                    Text("${(scene.score * 100).toInt()}%", color = PvulViolet, fontSize = 12.sp)
                }
            }
            if (state.scenes.size > 30) {
                Text("Показаны первые 30 границ. Все маркеры остаются на таймлайне.", color = PvulMuted, fontSize = 11.sp)
            }
        }
        Text("Обработка выполняется локально по разнице соседних кадров. Это быстрый детектор резких склеек, не нейросетевое понимание сюжета.",
            color = PvulMuted, fontSize = 11.sp)
    }
}

@Composable
fun SpeechDetectionPanel(state: EditorState, vm: EditorViewModel, onSeek: (Long) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(PvulSurface, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("SILERO VAD · SPEECH DETECTION", fontWeight = FontWeight.Bold, color = PvulViolet)
        Text("Нейросеть анализирует речь локально на устройстве и отмечает реальные речевые интервалы, а не только громкие звуки.", color = PvulMuted, fontSize = 12.sp)
        if (state.vadRunning) {
            if (state.vadModelProgress < 1f) {
                Text("Загрузка модели: ${(state.vadModelProgress * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { state.vadModelProgress }, modifier = Modifier.fillMaxWidth())
            } else {
                Text("Анализ аудио: ${(state.vadProgress * 100).toInt()}%", color = PvulMuted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { state.vadProgress }, modifier = Modifier.fillMaxWidth())
            }
            OutlinedButton(onClick = vm::cancelSpeechDetection, modifier = Modifier.fillMaxWidth()) { Text("Остановить Silero VAD") }
        } else {
            Button(
                onClick = vm::detectSpeech,
                enabled = state.videoUri != null && !state.analyzing && !state.transcribing && !state.exporting,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (state.speechRegions.isEmpty()) "Найти речь · Silero VAD" else "Повторить анализ речи") }
        }
        if (state.speechRegions.isNotEmpty()) {
            Text("Найдено речевых фрагментов: ${state.speechRegions.size}", fontWeight = FontWeight.SemiBold)
            state.speechRegions.take(24).forEachIndexed { index, region ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onSeek(region.startMs) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Речь ${index + 1}", modifier = Modifier.weight(1f), fontSize = 13.sp)
                    Text("${fmt(region.startMs)} – ${fmt(region.endMs)}", color = PvulMuted, fontSize = 11.sp)
                    Spacer(Modifier.width(8.dp))
                    Text("${(region.confidence * 100).toInt()}%", color = PvulViolet, fontSize = 11.sp)
                }
            }
            if (state.speechRegions.size > 24) Text("Показаны первые 24 фрагмента.", color = PvulMuted, fontSize = 11.sp)
            Text("Минимальная пауза для удаления: ${state.vadMinGapMs} мс", color = PvulMuted, fontSize = 12.sp)
            Slider(
                value = state.vadMinGapMs.toFloat(),
                onValueChange = vm::setVadMinGap,
                valueRange = 200f..2000f,
                steps = 17
            )
            Button(onClick = vm::createCutsFromSpeech, modifier = Modifier.fillMaxWidth()) {
                Text("Сформировать удаления по паузам VAD")
            }
        }
        Text("Зелёные участки на таймлайне и звуковой волне — обнаруженная речь. Минимальную длительность паузы для удаления можно настроить ползунком. Модель Silero VAD v6.2.1 (~2,2 МБ) загружается один раз, проверяется по SHA-256 и затем работает офлайн.", color = PvulMuted, fontSize = 11.sp)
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
                label = { Text(mode.label) }
            )
        }
    }
}

@Composable
fun CutList(cuts: List<Cut>, onToggle: (Int) -> Unit, onAdjust: (Int, Boolean, Long) -> Unit) {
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
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = { onAdjust(c.id, true, -100L) }) { Text("Начало −0,1") }
                        OutlinedButton(onClick = { onAdjust(c.id, true, 100L) }) { Text("Начало +0,1") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = { onAdjust(c.id, false, -100L) }) { Text("Конец −0,1") }
                        OutlinedButton(onClick = { onAdjust(c.id, false, 100L) }) { Text("Конец +0,1") }
                    }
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
