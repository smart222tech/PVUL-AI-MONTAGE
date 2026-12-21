package com.pvul.montage

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pvul.montage.editor.AudioAnalyzer
import com.pvul.montage.editor.Cut
import com.pvul.montage.editor.CutBuilder
import com.pvul.montage.editor.EditMode
import com.pvul.montage.editor.EditPlan
import com.pvul.montage.export.Exporter
import com.pvul.montage.export.MediaSaver
import com.pvul.montage.editor.Pause
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorState(
    val videoUri: Uri? = null,
    val durationMs: Long = 0L,
    val mode: EditMode = EditMode.REMOVE_SILENCE,
    val analyzing: Boolean = false,
    val analysisProgress: Float = 0f,
    val pauses: List<Pause> = emptyList(),
    val cuts: List<Cut> = emptyList(),
    val thresholdDb: Float? = null,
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

    fun importVideo(uri: Uri) {
        val duration = readDuration(uri)
        _state.value = EditorState(
            videoUri = uri,
            durationMs = duration,
            status = if (duration > 0) "Видео загружено. Нажмите «AI Analyze»." else "Не удалось прочитать длительность видео"
        )
    }

    fun setMode(mode: EditMode) {
        if (!mode.available) return
        _state.update {
            it.copy(
                mode = mode,
                pauses = emptyList(),
                cuts = emptyList(),
                savedUri = null,
                status = "Режим «${mode.label}». Запустите анализ заново."
            )
        }
    }

    fun analyze() {
        val s = _state.value
        val uri = s.videoUri ?: return
        if (s.analyzing || s.exporting) return
        val preset = s.mode.preset

        _state.update { it.copy(analyzing = true, analysisProgress = 0f, error = null, status = "Анализ аудио…") }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    AudioAnalyzer.analyze(getApplication(), uri, preset.minPauseMs) { p ->
                        _state.update { it.copy(analysisProgress = p) }
                    }
                }
                val cuts = CutBuilder.fromPauses(result.pauses, preset.keepMs)
                _state.update {
                    it.copy(
                        analyzing = false,
                        analysisProgress = 1f,
                        pauses = result.pauses,
                        cuts = cuts,
                        thresholdDb = result.thresholdDb,
                        status = when {
                            cuts.isEmpty() -> "Длинных пауз не найдено"
                            else -> "Пауз найдено: ${result.pauses.size}. Предложено к удалению: ${cuts.size}. Выключите ненужные."
                        }
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(analyzing = false, error = "Анализ не удался: ${e.message}") }
            }
        }
    }

    fun toggleCut(id: Int) {
        _state.update { s ->
            s.copy(cuts = s.cuts.map { if (it.id == id) it.copy(enabled = !it.enabled) else it })
        }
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

        _state.update { it.copy(exporting = true, exportProgress = 0, error = null, savedUri = null, status = "Экспорт…") }
        val ex = Exporter(getApplication())
        exporter = ex
        ex.start(
            source = uri,
            segments = segments,
            onProgress = { p -> _state.update { it.copy(exportProgress = p) } },
            onSuccess = { file ->
                viewModelScope.launch {
                    try {
                        val saved = withContext(Dispatchers.IO) { MediaSaver.saveToGallery(getApplication(), file) }
                        _state.update {
                            it.copy(exporting = false, exportProgress = 100, savedUri = saved,
                                status = "Готово. Файл в галерее: Movies/PVUL AI MONTAGE")
                        }
                    } catch (e: Exception) {
                        _state.update { it.copy(exporting = false, error = "Не удалось сохранить в галерею: ${e.message}") }
                    }
                }
            },
            onError = { msg -> _state.update { it.copy(exporting = false, error = msg) } }
        )
    }

    fun cancelExport() {
        exporter?.cancel()
        exporter = null
        _state.update { it.copy(exporting = false, status = "Экспорт отменён") }
    }

    private fun readDuration(uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(getApplication(), uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            r.release()
        }
    }
}
