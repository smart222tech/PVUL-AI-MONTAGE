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
 * Монтажный план. Не меняет исходное видео: описывает, какие части оставить.
 * Этот же план может позже создаваться внешней AI-моделью, движок выполняет его одинаково.
 */
data class EditPlan(val durationMs: Long, val cuts: List<Cut>) {

    fun keepSegments(): List<Segment> {
        val active = cuts
            .filter { it.enabled }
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
        // Слишком короткие обрывки (меньше 100 мс) отбрасываем, чтобы не получить щелчки.
        return result.filter { it.durationMs >= 100 }
    }
}

/** Режимы монтажа. Auto Edit и Manual Edit пока не реализованы и помечены в интерфейсе. */
enum class EditMode(val label: String, val preset: Preset, val available: Boolean) {
    REMOVE_SILENCE("Remove Silence", Preset(minPauseMs = 500, keepMs = 150), true),
    TALKING_HEAD("Talking Head", Preset(minPauseMs = 700, keepMs = 250), true),
    REELS("Reels / Shorts", Preset(minPauseMs = 350, keepMs = 100), true),
    AUTO_EDIT("Auto Edit", Preset(minPauseMs = 500, keepMs = 150), false),
    MANUAL("Manual Edit", Preset(minPauseMs = 0, keepMs = 0), false)
}

data class Preset(
    /** Минимальная длительность тишины, которую считаем паузой. */
    val minPauseMs: Long,
    /** Сколько тишины оставить с каждой стороны паузы, чтобы не обрезать слова. */
    val keepMs: Long
)

object CutBuilder {
    /** Из пауз делает предложения по удалению, оставляя keepMs тишины с обеих сторон. */
    fun fromPauses(pauses: List<Pause>, keepMs: Long, minCutMs: Long = 80L): List<Cut> =
        pauses.mapIndexedNotNull { index, pause ->
            val start = pause.startMs + keepMs
            val end = pause.endMs - keepMs
            if (end - start >= minCutMs) Cut(index, start, end) else null
        }
}
