package com.pvul.montage.export

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import com.pvul.montage.editor.SubtitleCue

/** Draws time-ranged subtitles directly into exported video frames. Times are relative to one kept segment. */
@UnstableApi
class SubtitleCanvasOverlay(
    private val cues: List<SubtitleCue>,
    private val style: String = "CLASSIC"
) : CanvasOverlay(true) {
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 5f
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB8000000.toInt()
    }

    override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
        val timeMs = presentationTimeUs / 1000L
        val cue = cues.firstOrNull { timeMs >= it.startMs && timeMs < it.endMs } ?: return
        val width = canvas.width.coerceAtLeast(1)
        val maxTextWidth = (width * 0.84f).toInt().coerceAtLeast(1)
        val textSize = (width * (if (style == "CINEMA") 0.052f else 0.043f)).coerceIn(24f, 80f)
        textPaint.textSize = textSize
        strokePaint.textSize = textSize

        val layout = StaticLayout.Builder.obtain(cue.text, 0, cue.text.length, textPaint, maxTextWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setMaxLines(3)
            .build()
        val left = (width - maxTextWidth) / 2f
        val bottom = canvas.height * 0.91f
        val top = bottom - layout.height - textSize * 0.55f
        val rect = RectF(left - textSize * 0.28f, top, left + maxTextWidth + textSize * 0.28f, bottom + textSize * 0.12f)
        if (style != "MINIMAL") {
            backgroundPaint.color = if (style == "CINEMA") 0xE6000000.toInt() else 0xB8000000.toInt()
            canvas.drawRoundRect(rect, textSize * 0.22f, textSize * 0.22f, backgroundPaint)
        }
        canvas.save()
        canvas.translate(left, top + textSize * 0.22f)
        layout.draw(canvas)
        canvas.translate(0f, 0f)
        canvas.restore()
    }
}
