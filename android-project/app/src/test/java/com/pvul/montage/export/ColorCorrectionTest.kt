package com.pvul.montage.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorCorrectionTest {
    @Test
    fun defaultsAreNeutral() {
        val settings = ColorCorrectionValues.normalized(0f, 0f, 0f)
        assertTrue(settings.isDefault)
        assertEquals(0f, settings.brightness, 0f)
        assertEquals(0f, settings.contrast, 0f)
        assertEquals(0f, settings.saturation, 0f)
    }

    @Test
    fun valuesAreClampedToMedia3Ranges() {
        val settings = ColorCorrectionValues.normalized(2f, -2f, 150f)
        assertEquals(1f, settings.brightness, 0f)
        assertEquals(-1f, settings.contrast, 0f)
        assertEquals(100f, settings.saturation, 0f)
        assertFalse(settings.isDefault)
    }

    @Test
    fun negativeSaturationIsPreserved() {
        val settings = ColorCorrectionValues.normalized(0.25f, 0.4f, -65f)
        assertEquals(0.25f, settings.brightness, 0f)
        assertEquals(0.4f, settings.contrast, 0f)
        assertEquals(-65f, settings.saturation, 0f)
    }
}
