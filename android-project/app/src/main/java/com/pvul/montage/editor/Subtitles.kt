package com.pvul.montage.editor

/** Ручная субтитровая реплика с таймкодами исходного видео. */
data class SubtitleCue(
    val id: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String
)

enum class SubtitleLanguage(val label: String, val code: String) {
    RU("Русский", "ru"),
    DE("Deutsch", "de"),
    EN("English", "en"),
    UK("Українська", "uk")
}

/** Формирует стандартный SubRip (.srt), совместимый с видеоплеерами и редакторами. */
object SrtWriter {
    fun write(cues: List<SubtitleCue>): String = cues
        .filter { it.endMs > it.startMs && it.text.isNotBlank() }
        .sortedBy { it.startMs }
        .mapIndexed { index, cue ->
            "${index + 1}\n${timestamp(cue.startMs)} --> ${timestamp(cue.endMs)}\n${cue.text.trim()}\n"
        }
        .joinToString("\n")

    private fun timestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000
        val minutes = (safe % 3_600_000) / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return "%02d:%02d:%02d,%03d".format(hours, minutes, seconds, millis)
    }
}
