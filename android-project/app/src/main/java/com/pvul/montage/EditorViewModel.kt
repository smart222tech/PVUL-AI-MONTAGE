package com.pvul.montage

import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pvul.montage.editor.AudioAnalyzer
import com.pvul.montage.editor.Cut
import com.pvul.montage.editor.CutBuilder
import com.pvul.montage.editor.EditMode
import com.pvul.montage.editor.EditPlan
import com.pvul.montage.editor.Pause
import com.pvul.montage.editor.SubtitleCue
import com.pvul.montage.editor.SubtitleLanguage
import com.pvul.montage.editor.SrtWriter
import com.pvul.montage.editor.SpeechTranscriber
import com.pvul.montage.editor.SceneDetector
import com.pvul.montage.editor.SceneMarker
import com.pvul.montage.editor.AudioWaveformReader
import com.pvul.montage.editor.SileroVadDetector
import com.pvul.montage.editor.SpeechRegion
import com.pvul.montage.export.Exporter
import com.pvul.montage.export.MediaSaver
import com.pvul.montage.export.AudioEnvelope
import com.pvul.montage.export.AudioTimeRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

data class EditorState(
    val videoUri: Uri? = null,
    val durationMs: Long = 0L,
    val mode: EditMode = EditMode.REMOVE_SILENCE,
    val analyzing: Boolean = false,
    val transcribing: Boolean = false,
    val transcriptionProgress: Float = 0f,
    val analysisProgress: Float = 0f,
    val pauses: List<Pause> = emptyList(),
    val scenes: List<SceneMarker> = emptyList(),
    val sceneDetecting: Boolean = false,
    val sceneProgress: Float = 0f,
    val waveformLevels: List<Float> = emptyList(),
    val waveformLoading: Boolean = false,
    val waveformProgress: Float = 0f,
    val speechRegions: List<SpeechRegion> = emptyList(),
    val vadRunning: Boolean = false,
    val vadProgress: Float = 0f,
    val vadModelProgress: Float = 0f,
    val vadMinGapMs: Long = 400L,
    val cuts: List<Cut> = emptyList(),
    val thresholdDb: Float? = null,
    val manualStartMs: Long = 0L,
    val manualEndMs: Long = 0L,
    val subtitleStartMs: Long = 0L,
    val subtitleEndMs: Long = 3000L,
    val subtitleText: String = "",
    val subtitleLanguage: SubtitleLanguage = SubtitleLanguage.RU,
    val subtitleCues: List<SubtitleCue> = emptyList(),
    val burnSubtitlesInVideo: Boolean = true,
    val subtitleStyle: String = "CLASSIC",
    val musicUri: Uri? = null,
    val musicVolume: Float = 0.20f,
    val originalVolume: Float = 1.0f,
    val audioFadeInMs: Long = 250L,
    val audioFadeOutMs: Long = 350L,
    val autoDuckingEnabled: Boolean = true,
    val duckingLevel: Float = 0.25f,
    val outputAspectRatio: String = "ORIGINAL",
    val cropToFill: Boolean = false,
    val cropPositionX: Float = 0f,
    val cropPositionY: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val exporting: Boolean = false,
    val exportProgress: Int = 0,
    val savedUri: Uri? = null,
    val status: String = "",
    val error: String? = null
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()
    private var exporter: Exporter? = null
    private var transcriptionJob: Job? = null
    private var sceneDetectionJob: Job? = null
    private var waveformJob: Job? = null
    private var vadJob: Job? = null
    private val undoStack = mutableListOf<List<Cut>>()
    private val redoStack = mutableListOf<List<Cut>>()

    init {
        restoreLastProject()
        viewModelScope.launch {
            state.collect { current ->
                if (current.videoUri != null) ProjectStore.save(getApplication(), current)
                else ProjectStore.clear(getApplication())
            }
        }
    }

    private fun restoreLastProject() {
        val restored = ProjectStore.load(getApplication()) ?: return
        val duration = readDuration(restored.videoUri!!)
        if (duration <= 0L) {
            ProjectStore.clear(getApplication())
            _state.value = EditorState(status = "Предыдущий исходный файл больше недоступен. Импортируйте видео заново.")
            return
        }
        _state.value = restored.copy(
            durationMs = duration,
            manualStartMs = restored.manualStartMs.coerceIn(0L, (duration - 1L).coerceAtLeast(0L)),
            manualEndMs = restored.manualEndMs.coerceIn(1L, duration),
            subtitleStartMs = restored.subtitleStartMs.coerceIn(0L, duration),
            subtitleEndMs = restored.subtitleEndMs.coerceIn(0L, duration)
        )
    }

    fun listNamedProjects(): List<String> = ProjectStore.listNamed(getApplication())

    fun saveNamedProject(name: String) {
        val saved = ProjectStore.saveNamed(getApplication(), name, _state.value)
        _state.update { it.copy(
            status = if (saved) "Проект «${name.trim()}» сохранён." else "Введите название проекта и убедитесь, что видео загружено.",
            error = null
        ) }
    }

    fun loadNamedProject(name: String) {
        val restored = ProjectStore.loadNamed(getApplication(), name)
        if (restored == null) {
            _state.update { it.copy(error = "Не удалось открыть проект «$name».") }
            return
        }
        val uri = restored.videoUri ?: run {
            _state.update { it.copy(error = "В проекте отсутствует исходное видео.") }
            return
        }
        val duration = readDuration(uri)
        if (duration <= 0L) {
            _state.update { it.copy(error = "Исходное видео проекта «$name» недоступно. Проверьте файл и разрешения Android.") }
            return
        }
        undoStack.clear()
        redoStack.clear()
        _state.value = restored.copy(
            durationMs = duration,
            manualStartMs = restored.manualStartMs.coerceIn(0L, (duration - 1L).coerceAtLeast(0L)),
            manualEndMs = restored.manualEndMs.coerceIn(1L, duration),
            subtitleStartMs = restored.subtitleStartMs.coerceIn(0L, duration),
            subtitleEndMs = restored.subtitleEndMs.coerceIn(0L, duration),
            status = "Проект «$name» открыт.",
            canUndo = false,
            canRedo = false
        )
    }

    fun deleteNamedProject(name: String) {
        ProjectStore.deleteNamed(getApplication(), name)
        _state.update { it.copy(status = "Проект «$name» удалён из списка сохранённых.", error = null) }
    }

    private fun rememberCurrentCuts() {
        undoStack.add(_state.value.cuts.toList())
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }

    private fun updateHistoryFlags() {
        _state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    fun importVideo(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val duration = readDuration(uri)
        undoStack.clear()
        redoStack.clear()
        _state.value = EditorState(
            videoUri = uri,
            durationMs = duration,
            waveformLevels = emptyList(),
            waveformLoading = false,
            manualEndMs = duration,
            subtitleEndMs = minOf(3000L, duration),
            status = if (duration > 0) "Видео загружено. Выберите режим монтажа." else "Не удалось прочитать длительность видео"
        )
    }

    fun setMode(mode: EditMode) {
        _state.update {
            it.copy(mode = mode, pauses = emptyList(), cuts = emptyList(), savedUri = null,
                canUndo = false, canRedo = false,
                status = if (mode == EditMode.MANUAL) "Ручной режим: задайте интервал и добавьте его в список удалений."
                else "Режим «${mode.label}». Запустите анализ.")
        }
        undoStack.clear()
        redoStack.clear()
    }

    fun setManualStart(value: Float) {
        _state.update { s ->
            val latestStart = (s.manualEndMs - 1L).coerceAtLeast(0L)
            s.copy(manualStartMs = value.toLong().coerceIn(0L, latestStart))
        }
    }

    fun setManualEnd(value: Float) {
        _state.update { s ->
            val earliestEnd = (s.manualStartMs + 1L).coerceAtMost(s.durationMs)
            s.copy(manualEndMs = value.toLong().coerceIn(earliestEnd, s.durationMs.coerceAtLeast(earliestEnd)))
        }
    }


    fun setSubtitleStart(value: Float) {
        _state.update { s -> s.copy(subtitleStartMs = value.toLong().coerceIn(0L, s.durationMs)) }
    }

    fun setSubtitleEnd(value: Float) {
        _state.update { s -> s.copy(subtitleEndMs = value.toLong().coerceIn(0L, s.durationMs)) }
    }

    fun setSubtitleText(value: String) {
        _state.update { it.copy(subtitleText = value.take(500)) }
    }

    fun setSubtitleLanguage(language: SubtitleLanguage) {
        _state.update { it.copy(subtitleLanguage = language) }
    }

    fun addSubtitleCue() {
        val s = _state.value
        if (s.subtitleText.isBlank()) {
            _state.update { it.copy(error = "Введите текст субтитра.") }
            return
        }
        if (s.subtitleEndMs <= s.subtitleStartMs) {
            _state.update { it.copy(error = "Конец субтитра должен быть позже начала.") }
            return
        }
        val id = (s.subtitleCues.maxOfOrNull { it.id } ?: 0) + 1
        val cue = SubtitleCue(id, s.subtitleStartMs, s.subtitleEndMs, s.subtitleText.trim())
        _state.update { it.copy(subtitleCues = (it.subtitleCues + cue).sortedBy { item -> item.startMs },
            subtitleText = "", error = null, status = "Субтитр добавлен.") }
    }

    fun transcribeVideo() {
        val current = _state.value
        val uri = current.videoUri ?: return
        if (current.transcribing || current.exporting || current.analyzing) return
        _state.update { it.copy(transcribing = true, transcriptionProgress = 0f, error = null, status = "Подготовка распознавания речи…") }
        transcriptionJob = viewModelScope.launch {
            try {
                val generated = withContext(Dispatchers.IO) {
                    SpeechTranscriber.transcribe(getApplication(), uri, current.subtitleLanguage.code) { progress, message ->
                        _state.update { it.copy(transcriptionProgress = progress, status = message) }
                    }
                }
                _state.update { state ->
                    val nextId = (state.subtitleCues.maxOfOrNull { it.id } ?: 0) + 1
                    val appended = generated.mapIndexed { index, cue -> cue.copy(id = nextId + index) }
                    state.copy(
                        transcribing = false,
                        transcriptionProgress = 1f,
                        subtitleCues = (state.subtitleCues.filterNot { it.isAutoGenerated } + appended).sortedBy { it.startMs },
                        status = if (appended.isEmpty()) "Речь не распознана. Проверьте аудио и выбранный язык."
                            else "Автоматически создано субтитров: " + appended.size + ". Проверьте текст и таймкоды.",
                        error = null
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(transcribing = false, status = "Распознавание остановлено.", error = null) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(transcribing = false, error = "Транскрибация не удалась: " + (e.message ?: "неизвестная ошибка")) }
            } finally {
                transcriptionJob = null
            }
        }
    }

    fun cancelTranscription() {
        transcriptionJob?.cancel()
    }

    fun setOutputAspectRatio(value: String) {
        if (value in setOf("ORIGINAL", "9:16", "16:9", "1:1")) {
            _state.update { it.copy(outputAspectRatio = value) }
        }
    }

    fun setCropToFill(enabled: Boolean) {
        _state.update { it.copy(cropToFill = enabled, cropPositionX = if (enabled) it.cropPositionX else 0f, cropPositionY = if (enabled) it.cropPositionY else 0f) }
    }

    fun setCropPositionX(value: Float) {
        _state.update { it.copy(cropPositionX = value.coerceIn(-1f, 1f)) }
    }

    fun setCropPositionY(value: Float) {
        _state.update { it.copy(cropPositionY = value.coerceIn(-1f, 1f)) }
    }

    fun resetCropPosition() {
        _state.update { it.copy(cropPositionX = 0f, cropPositionY = 0f, status = "Кадрирование возвращено в центр.") }
    }

    fun setBrightness(value: Float) { _state.update { it.copy(brightness = value.coerceIn(-1f, 1f)) } }
    fun setContrast(value: Float) { _state.update { it.copy(contrast = value.coerceIn(-1f, 1f)) } }
    fun setSaturation(value: Float) { _state.update { it.copy(saturation = value.coerceIn(-100f, 100f)) } }
    fun resetColorCorrection() { _state.update { it.copy(brightness = 0f, contrast = 0f, saturation = 0f, status = "Цветокоррекция сброшена.") } }

    fun setSubtitleStyle(style: String) {
        if (style in listOf("CLASSIC", "MINIMAL", "CINEMA")) _state.update { it.copy(subtitleStyle = style) }
    }

    fun setBurnSubtitlesInVideo(enabled: Boolean) {
        _state.update { it.copy(burnSubtitlesInVideo = enabled) }
    }

    fun updateSubtitleCueText(id: Int, text: String) {
        _state.update { state ->
            state.copy(
                subtitleCues = state.subtitleCues.map { cue ->
                    if (cue.id == id) cue.copy(text = text.take(500)) else cue
                },
                error = null
            )
        }
    }

    fun adjustSubtitleCueTime(id: Int, adjustStart: Boolean, deltaMs: Long) {
        _state.update { state ->
            state.copy(
                subtitleCues = state.subtitleCues.map { cue ->
                    if (cue.id != id) cue else {
                        if (adjustStart) {
                            val nextStart = (cue.startMs + deltaMs).coerceIn(0L, cue.endMs - 100L)
                            cue.copy(startMs = nextStart)
                        } else {
                            val nextEnd = (cue.endMs + deltaMs).coerceIn(cue.startMs + 100L, state.durationMs.coerceAtLeast(cue.startMs + 100L))
                            cue.copy(endMs = nextEnd)
                        }
                    }
                }.sortedBy { it.startMs },
                error = null,
                status = "Таймкод субтитра обновлён."
            )
        }
    }

    fun removeSubtitleCue(id: Int) {
        _state.update { it.copy(subtitleCues = it.subtitleCues.filterNot { cue -> cue.id == id }) }
    }

    fun exportSubtitles(destination: Uri) {
        val s = _state.value
        if (s.subtitleCues.isEmpty()) {
            _state.update { it.copy(error = "Сначала добавьте хотя бы один субтитр.") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val content = SrtWriter.write(s.subtitleCues)
                getApplication<Application>().contentResolver.openOutputStream(destination)?.use {
                    it.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("Не удалось открыть файл для записи")
                _state.update { it.copy(status = "Субтитры экспортированы в формате SRT.", error = null) }
            } catch (e: Exception) {
                _state.update { it.copy(error = "Ошибка экспорта субтитров: ${e.message}") }
            }
        }
    }


    fun setMusicTrack(uri: Uri?) {
        _state.update { it.copy(musicUri = uri, status = if (uri == null) "Музыкальная дорожка удалена." else "Музыкальная дорожка добавлена. Она будет зациклена на длину итогового видео.", error = null) }
    }

    fun setMusicVolume(value: Float) {
        _state.update { it.copy(musicVolume = value.coerceIn(0f, 1f)) }
    }

    fun setOriginalVolume(value: Float) {
        _state.update { it.copy(originalVolume = value.coerceIn(0f, 1f)) }
    }

    fun setAudioFadeIn(value: Float) { _state.update { it.copy(audioFadeInMs = value.toLong().coerceIn(0L, 2000L)) } }
    fun setAudioFadeOut(value: Float) { _state.update { it.copy(audioFadeOutMs = value.toLong().coerceIn(0L, 3000L)) } }
    fun setAutoDuckingEnabled(enabled: Boolean) { _state.update { it.copy(autoDuckingEnabled = enabled) } }
    fun setDuckingLevel(value: Float) { _state.update { it.copy(duckingLevel = value.coerceIn(0.05f, 0.8f)) } }

    fun addManualCut() {
        val s = _state.value
        if (s.manualEndMs <= s.manualStartMs) {
            _state.update { it.copy(error = "Конец фрагмента должен быть позже начала.") }
            return
        }
        rememberCurrentCuts()
        val id = (s.cuts.maxOfOrNull { it.id } ?: -1) + 1
        val updated = (s.cuts + Cut(id, s.manualStartMs, s.manualEndMs)).sortedBy { it.startMs }
        _state.update { it.copy(cuts = updated, error = null, savedUri = null,
            status = "Добавлен ручной фрагмент на удаление: ${s.manualStartMs}–${s.manualEndMs} мс.") }
        updateHistoryFlags()
    }

    fun buildAudioWaveform() {
        val current = _state.value
        val uri = current.videoUri ?: return
        if (current.waveformLoading || current.analyzing || current.transcribing || current.exporting) return
        _state.update { it.copy(waveformLoading = true, waveformProgress = 0f, waveformLevels = emptyList(),
            error = null, status = "Построение звуковой волны…") }
        waveformJob = viewModelScope.launch {
            try {
                val levels = withContext(Dispatchers.IO) {
                    AudioWaveformReader.read(getApplication(), uri, current.durationMs) { progress ->
                        _state.update { it.copy(waveformProgress = progress) }
                    }
                }
                _state.update { it.copy(
                    waveformLoading = false,
                    waveformProgress = 1f,
                    waveformLevels = levels,
                    status = if (levels.isEmpty()) "В звуковой дорожке нет данных для отображения."
                        else "Звуковая волна готова: ${levels.size} точек. Нажимайте на неё для перехода по видео.",
                    error = null
                ) }
            } catch (e: CancellationException) {
                _state.update { it.copy(waveformLoading = false, status = "Построение звуковой волны остановлено.", error = null) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(waveformLoading = false, error = "Не удалось построить звуковую волну: ${e.message}") }
            } finally {
                waveformJob = null
            }
        }
    }

    fun cancelWaveformBuild() {
        waveformJob?.cancel()
    }

    fun detectSpeech() {
        val current = _state.value
        val uri = current.videoUri ?: return
        if (current.vadRunning || current.analyzing || current.transcribing || current.exporting) return
        _state.update { it.copy(vadRunning = true, vadProgress = 0f, vadModelProgress = 0f,
            speechRegions = emptyList(), error = null, status = "Подготовка Silero VAD…") }
        vadJob = viewModelScope.launch {
            try {
                val regions = withContext(Dispatchers.IO) {
                    SileroVadDetector.detect(
                        getApplication(), uri, current.durationMs,
                        onModelProgress = { progress -> _state.update { it.copy(vadModelProgress = progress) } },
                        onProgress = { progress -> _state.update { it.copy(vadProgress = progress) } }
                    )
                }
                _state.update { it.copy(vadRunning = false, vadProgress = 1f, speechRegions = regions,
                    status = if (regions.isEmpty()) "Silero VAD завершил анализ: речь не обнаружена."
                    else "Silero VAD обнаружил речевых фрагментов: ${regions.size}. Результаты сохранены в проекте.",
                    error = null) }
            } catch (e: CancellationException) {
                _state.update { it.copy(vadRunning = false, status = "Анализ Silero VAD остановлен.", error = null) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(vadRunning = false, error = "Silero VAD не смог обработать аудио: ${e.message}") }
            } finally {
                vadJob = null
            }
        }
    }

    fun cancelSpeechDetection() { vadJob?.cancel() }

    fun setVadMinGap(value: Float) {
        _state.update { it.copy(vadMinGapMs = value.toLong().coerceIn(200L, 2000L)) }
    }

    fun createCutsFromSpeech() {
        val current = _state.value
        if (current.speechRegions.isEmpty()) {
            _state.update { it.copy(error = "Сначала выполните анализ Silero VAD.") }
            return
        }
        val gaps = com.pvul.montage.editor.SpeechTimestampBuilder.silenceGaps(
            current.durationMs, current.speechRegions, minGapMs = current.vadMinGapMs
        )
        if (gaps.isEmpty()) {
            _state.update { it.copy(status = "Silero VAD не нашёл пауз длиннее ${current.vadMinGapMs / 1000f} секунды для удаления.", error = null) }
            return
        }
        rememberCurrentCuts()
        val firstId = (current.cuts.maxOfOrNull { it.id } ?: -1) + 1
        val cuts = gaps.mapIndexed { index, gap -> Cut(firstId + index, gap.first, gap.second) }
        val pauses = gaps.map { Pause(it.first, it.second) }
        _state.update { it.copy(
            mode = EditMode.REMOVE_SILENCE,
            cuts = cuts,
            pauses = pauses,
            savedUri = null,
            error = null,
            status = "Сформировано удалений по Silero VAD: ${cuts.size}. Паузы короче ${current.vadMinGapMs} мс сохранены. Проверьте каждый фрагмент.",
            canUndo = undoStack.isNotEmpty(),
            canRedo = false
        ) }
    }

    fun detectScenes() {
        val current = _state.value
        val uri = current.videoUri ?: return
        if (current.sceneDetecting || current.analyzing || current.transcribing || current.exporting) return
        _state.update { it.copy(sceneDetecting = true, sceneProgress = 0f, scenes = emptyList(), error = null,
            status = "Поиск смен сцен: анализ видеокадров…") }
        sceneDetectionJob = viewModelScope.launch {
            try {
                val markers = withContext(Dispatchers.IO) {
                    SceneDetector.detect(getApplication(), uri, current.durationMs) { progress ->
                        _state.update { it.copy(sceneProgress = progress) }
                    }
                }
                _state.update { it.copy(
                    sceneDetecting = false,
                    sceneProgress = 1f,
                    scenes = markers,
                    status = if (markers.isEmpty()) "Анализ завершён: резкие смены сцен не обнаружены."
                        else "Найдено границ сцен: ${markers.size}. Нажмите на маркер, чтобы перейти к этому моменту.",
                    error = null
                ) }
            } catch (e: CancellationException) {
                _state.update { it.copy(sceneDetecting = false, status = "Поиск сцен остановлен.", error = null) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(sceneDetecting = false, error = "Не удалось проанализировать сцены: ${e.message}") }
            } finally {
                sceneDetectionJob = null
            }
        }
    }

    fun cancelSceneDetection() {
        sceneDetectionJob?.cancel()
    }

    fun analyze() {
        val s = _state.value
        val uri = s.videoUri ?: return
        if (s.analyzing || s.exporting || s.mode == EditMode.MANUAL) return
        val preset = s.mode.preset
        _state.update { it.copy(analyzing = true, analysisProgress = 0f, error = null,
            status = if (s.mode == EditMode.AUTO_EDIT) "AI Director: локальный анализ и подбор Smart Cut…" else "Анализ аудио…") }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    AudioAnalyzer.analyze(getApplication(), uri, preset.minPauseMs) { p ->
                        _state.update { it.copy(analysisProgress = p) }
                    }
                }
                val cuts = CutBuilder.fromPauses(result.pauses, preset.keepMs)
                if (cuts != _state.value.cuts) rememberCurrentCuts()
                _state.update {
                    it.copy(analyzing = false, analysisProgress = 1f, pauses = result.pauses,
                        cuts = cuts, thresholdDb = result.thresholdDb, canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        status = when {
                            cuts.isEmpty() -> "Анализ завершён: подходящих пауз не найдено."
                            s.mode == EditMode.AUTO_EDIT -> "Smart Cut готов: найдено пауз ${result.pauses.size}, предложено удалений ${cuts.size}. Проверьте каждую склейку."
                            else -> "Пауз найдено: ${result.pauses.size}. Предложено к удалению: ${cuts.size}. Проверьте фрагменты."
                        })
                }
            } catch (e: Exception) {
                _state.update { it.copy(analyzing = false, error = "Анализ не удался: ${e.message}") }
            }
        }
    }

    fun adjustCutBoundary(id: Int, adjustStart: Boolean, deltaMs: Long) {
        val current = _state.value
        val target = current.cuts.firstOrNull { it.id == id } ?: return
        val adjusted = if (adjustStart) {
            target.copy(startMs = (target.startMs + deltaMs).coerceIn(0L, target.endMs - 100L))
        } else {
            target.copy(endMs = (target.endMs + deltaMs).coerceIn(target.startMs + 100L, current.durationMs))
        }
        if (adjusted == target) return

        // Boundary edits are user edits too: keep them in the same undo/redo history
        // as adding and toggling cuts.
        rememberCurrentCuts()
        _state.update { state ->
            state.copy(
                cuts = state.cuts.map { cut -> if (cut.id == id) adjusted else cut }
                    .sortedBy { it.startMs },
                savedUri = null,
                error = null,
                status = "Границы фрагмента обновлены.",
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun toggleCut(id: Int) {
        rememberCurrentCuts()
        _state.update { s -> s.copy(cuts = s.cuts.map { if (it.id == id) it.copy(enabled = !it.enabled) else it },
            savedUri = null, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(_state.value.cuts.toList())
        val previous = undoStack.removeAt(undoStack.lastIndex)
        _state.update { it.copy(cuts = previous, savedUri = null, status = "Изменение отменено.",
            canUndo = undoStack.isNotEmpty(), canRedo = true) }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(_state.value.cuts.toList())
        val next = redoStack.removeAt(redoStack.lastIndex)
        _state.update { it.copy(cuts = next, savedUri = null, status = "Изменение восстановлено.",
            canUndo = true, canRedo = redoStack.isNotEmpty()) }
    }

    fun export() {
        val s = _state.value
        val uri = s.videoUri ?: return
        if (s.exporting) return
        val segments = EditPlan(s.durationMs, s.cuts).keepSegments()
        if (segments.isEmpty()) {
            _state.update { it.copy(error = "Нечего экспортировать: все фрагменты удалены") }
            return
        }
        val sourceSpeechRanges = when {
            !s.autoDuckingEnabled -> emptyList()
            s.speechRegions.isNotEmpty() -> s.speechRegions.map { AudioTimeRange(it.startMs, it.endMs) }
            s.subtitleCues.isNotEmpty() -> s.subtitleCues.map { AudioTimeRange(it.startMs, it.endMs) }
            s.pauses.isNotEmpty() -> AudioEnvelope.speechRangesFromPauses(s.durationMs, s.pauses.map { AudioTimeRange(it.startMs, it.endMs) })
            else -> emptyList()
        }
        val speechRanges = AudioEnvelope.mapRangesToOutput(sourceSpeechRanges, segments.map { AudioTimeRange(it.startMs, it.endMs) })
        _state.update { it.copy(exporting = true, exportProgress = 0, error = null, savedUri = null, status = "Экспорт MP4…") }
        val ex = Exporter(getApplication())
        exporter = ex
        ex.start(
            source = uri, segments = segments,
            onProgress = { p -> _state.update { it.copy(exportProgress = p) } },
            onSuccess = { file ->
                viewModelScope.launch {
                    try {
                        val saved = withContext(Dispatchers.IO) { MediaSaver.saveToGallery(getApplication(), file) }
                        _state.update { it.copy(exporting = false, exportProgress = 100, savedUri = saved,
                            status = "Готово. Файл сохранён: Movies/PVUL AI MONTAGE") }
                    } catch (e: Exception) {
                        _state.update { it.copy(exporting = false, error = "Не удалось сохранить в галерею: ${e.message}") }
                    }
                }
            },
            onError = { msg -> _state.update { it.copy(exporting = false, error = msg) } },
            musicUri = s.musicUri,
            musicVolume = s.musicVolume,
            originalVolume = s.originalVolume,
            fadeInMs = s.audioFadeInMs,
            fadeOutMs = s.audioFadeOutMs,
            speechRanges = speechRanges,
            duckingLevel = s.duckingLevel,
            subtitleStyle = s.subtitleStyle,
            subtitleCues = if (s.burnSubtitlesInVideo) s.subtitleCues else emptyList(),
            outputAspectRatio = when (s.outputAspectRatio) {
                "9:16" -> 9f / 16f
                "16:9" -> 16f / 9f
                "1:1" -> 1f
                else -> null
            },
            cropToFill = s.cropToFill,
            sourceAspectRatio = readVideoAspectRatio(uri),
            cropPositionX = s.cropPositionX,
            cropPositionY = s.cropPositionY,
            brightness = s.brightness,
            contrast = s.contrast,
            saturation = s.saturation
        )
    }

    fun cancelExport() {
        exporter?.cancel()
        exporter = null
        _state.update { it.copy(exporting = false, status = "Экспорт отменён") }
    }

    private fun readVideoAspectRatio(uri: Uri): Float? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(getApplication(), uri)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: return null
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: return null
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (width <= 0f || height <= 0f) null
            else if (rotation == 90 || rotation == 270) height / width else width / height
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun readDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(getApplication(), uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            retriever.release()
        }
    }
}
