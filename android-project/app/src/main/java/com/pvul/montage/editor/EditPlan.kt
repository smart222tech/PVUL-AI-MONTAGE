package com.pvul.montage.editor

/** Пауза, найденная анализом звука (в миллисекундах). */
data class Pause(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/** Фрагмент, который предлагается удалить. Можно отключить вручную. */
data class Cut(val id: Int, val startMs: Long, val endMs: Long, val enabled: Boolean = true)

/** Фрагмент, который остаётся в результате. */
data class Segment(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Неразрушающий монтажный план. Содержит интервалы удаления, исходный файл не меняется.
 * План может формироваться локальными правилами или внешним AIProvider.
 */
data class EditPlan(val durationMs: Long, val cuts: List<Cut>) {
    fun keepSegments(): List<Segment> {
        val active = cuts.filter { it.enabled }
            .map { it.copy(startMs = it.startMs.coerceIn(0, durationMs), endMs = it.endMs.coerceIn(0, durationMs)) }
            .filter { it.endMs > it.startMs }
            .sortedBy { it.startMs }
        val result = mutableListOf<Segment>()
        var cursor = 0L
        for (cut in active) {
            if (cut.startMs > cursor) result += Segment(cursor, cut.startMs)
            cursor = maxOf(cursor, cut.endMs)
        }
        if (cursor < durationMs) result += Segment(cursor, durationMs)
        return result.filter { it.durationMs >= 100L }
    }
}

/**
 * Auto Edit / AI Director v0.2 — локальные эвристические пресеты анализа пауз.
 * Это не нейросетевая семантическая модель: настоящий AIProvider подключается отдельно.
 */
enum class EditMode(val label: String, val preset: Preset, val available: Boolean) {
    REMOVE_SILENCE("Remove Silence", Preset(500, 150), true),
    TALKING_HEAD("Talking Head", Preset(700, 250), true),
    REELS("Reels / Shorts", Preset(350, 100), true),
    AUTO_EDIT("AI Director · Smart Cut", Preset(420, 110), true),
    MANUAL("Manual Edit", Preset(0, 0), true)
}

data class Preset(val minPauseMs: Long, val keepMs: Long)

object CutBuilder {
    fun fromPauses(pauses: List<Pause>, keepMs: Long, minCutMs: Long = 80L): List<Cut> =
        pauses.mapIndexedNotNull { index, pause ->
            val start = pause.startMs + keepMs
            val end = pause.endMs - keepMs
            if (end - start >= minCutMs) Cut(index, start, end) else null
        }
}
