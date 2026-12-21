package com.pvul.montage.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitlesTest {
    @Test
    fun writesStandardSrtTimestampsAndCueNumbers() {
        val result = SrtWriter.write(
            listOf(
                SubtitleCue(9, 1250, 3400, "Привет"),
                SubtitleCue(10, 5000, 6200, "Hello")
            )
        )
        assertEquals(
            "1\n00:00:01,250 --> 00:00:03,400\nПривет\n\n" +
                "2\n00:00:05,000 --> 00:00:06,200\nHello\n",
            result
        )
    }

    @Test
    fun ignoresBlankOrInvalidCues() {
        assertEquals("", SrtWriter.write(listOf(
            SubtitleCue(1, 2000, 1000, "bad"),
            SubtitleCue(2, 0, 1000, "   ")
        )))
    }

    @Test
    fun formatsLongVideosWithHours() {
        assertEquals("01:02:03,004", SrtWriter.write(listOf(
            SubtitleCue(1, 3_723_004, 3_724_004, "Long")
        )).substringAfter("\n").substringBefore(" -->"))
    }
}
