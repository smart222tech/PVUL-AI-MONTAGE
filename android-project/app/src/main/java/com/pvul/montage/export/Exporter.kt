package com.pvul.montage.export

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Effects
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Crop
import androidx.media3.effect.Presentation
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import com.pvul.montage.editor.SubtitleCue
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.pvul.montage.editor.Segment
import java.io.File

/**
 * Экспорт через Media3 Transformer: склеивает оставленные фрагменты в один MP4 (H.264 + AAC).
 * Исходное видео не меняется. Работает на аппаратных кодеках устройства, где они доступны.
 */
@UnstableApi
class Exporter(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private val holder = ProgressHolder()
    private var transformer: Transformer? = null
    private var pollRunnable: Runnable? = null
    private var cancelled = false

    /** Вызывать с главного потока. */
    fun start(
        source: Uri,
        segments: List<Segment>,
        onProgress: (Int) -> Unit,
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit,
        musicUri: Uri? = null,
        musicVolume: Float = 0.20f,
        originalVolume: Float = 1.0f,
        fadeInMs: Long = 250L,
        fadeOutMs: Long = 350L,
        speechRanges: List<AudioTimeRange> = emptyList(),
        duckingLevel: Float = 0.25f,
        subtitleCues: List<SubtitleCue> = emptyList(),
        subtitleStyle: String = "CLASSIC",
        outputAspectRatio: Float? = null,
        cropToFill: Boolean = false,
        sourceAspectRatio: Float? = null,
        cropPositionX: Float = 0f,
        cropPositionY: Float = 0f,
        brightness: Float = 0f,
        contrast: Float = 0f,
        saturation: Float = 0f
    ) {
        cancelled = false
        val color = ColorCorrectionValues.normalized(brightness, contrast, saturation)
        val items = segments.map { seg ->
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(seg.startMs)
                .setEndPositionMs(seg.endMs)
                .build()
            val mediaItem = MediaItem.Builder().setUri(source).setClippingConfiguration(clip).build()
            val audioProcessors = listOf(
                ToInt16PcmAudioProcessor(),
                PcmEnvelopeProcessor(originalVolume, seg.endMs - seg.startMs, fadeInMs, fadeOutMs)
            )
            val segmentCues = subtitleCues.mapNotNull { cue ->
                val clippedStart = maxOf(cue.startMs, seg.startMs)
                val clippedEnd = minOf(cue.endMs, seg.endMs)
                if (clippedEnd <= clippedStart) null
                else cue.copy(startMs = clippedStart - seg.startMs, endMs = clippedEnd - seg.startMs)
            }
            val videoEffects = buildList {
                if (color.brightness != 0f) add(Brightness(color.brightness))
                if (color.contrast != 0f) add(Contrast(color.contrast))
                if (saturation.coerceIn(-100f, 100f) != 0f) {
                    add(HslAdjustment.Builder().adjustSaturation(saturation.coerceIn(-100f, 100f)).build())
                }
                if (outputAspectRatio != null && cropToFill && sourceAspectRatio != null && sourceAspectRatio > 0f) {
                    val visibleWidth = minOf(1f, outputAspectRatio / sourceAspectRatio)
                    val visibleHeight = minOf(1f, sourceAspectRatio / outputAspectRatio)
                    val halfWidth = visibleWidth.coerceIn(0.01f, 1f)
                    val halfHeight = visibleHeight.coerceIn(0.01f, 1f)
                    val centerX = cropPositionX.coerceIn(-1f, 1f) * (1f - halfWidth)
                    val centerY = cropPositionY.coerceIn(-1f, 1f) * (1f - halfHeight)
                    add(Crop(
                        -halfWidth + centerX,
                        halfWidth + centerX,
                        -halfHeight + centerY,
                        halfHeight + centerY
                    ))
                }
                if (outputAspectRatio != null) {
                    add(Presentation.createForAspectRatio(
                        outputAspectRatio,
                        if (cropToFill && sourceAspectRatio == null) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                        else Presentation.LAYOUT_SCALE_TO_FIT
                    ))
                }
                if (segmentCues.isNotEmpty()) {
                    add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(SubtitleCanvasOverlay(segmentCues, subtitleStyle))))
                }
            }
            EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()
        }
        val videoSequence = EditedMediaItemSequence(items)
        val sequences = mutableListOf(videoSequence)
        if (musicUri != null && musicVolume > 0f) {
            val outputDurationMs = segments.sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) }
            val musicProcessor = PcmEnvelopeProcessor(
                gain = musicVolume,
                durationMs = outputDurationMs,
                fadeInMs = fadeInMs,
                fadeOutMs = fadeOutMs,
                duckRanges = speechRanges,
                duckGain = duckingLevel
            )
            val musicItem = EditedMediaItem.Builder(MediaItem.fromUri(musicUri))
                .setEffects(Effects(listOf(ToInt16PcmAudioProcessor(), musicProcessor), emptyList()))
                .build()
            val musicSequence = EditedMediaItemSequence(listOf(musicItem), /* isLooping= */ true)
            sequences += musicSequence
        }
        val composition = Composition.Builder(sequences).build()

        val outFile = File(context.cacheDir, "pvul_export_${System.currentTimeMillis()}.mp4")

        val t = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    stopPolling()
                    if (!cancelled) onSuccess(outFile)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    stopPolling()
                    if (!cancelled) onError("Ошибка экспорта: ${exportException.message}")
                }
            })
            .build()

        transformer = t
        t.start(composition, outFile.absolutePath)
        startPolling(onProgress)
    }

    fun cancel() {
        cancelled = true
        transformer?.cancel()
        stopPolling()
    }

    private fun startPolling(onProgress: (Int) -> Unit) {
        val runnable = object : Runnable {
            override fun run() {
                val t = transformer ?: return
                t.getProgress(holder)
                onProgress(holder.progress)
                handler.postDelayed(this, 300)
            }
        }
        pollRunnable = runnable
        handler.post(runnable)
    }

    private fun stopPolling() {
        pollRunnable?.let { handler.removeCallbacks(it) }
        pollRunnable = null
    }
}
