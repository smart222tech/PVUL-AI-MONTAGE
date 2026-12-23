package com.pvul.montage.export

/** Normalized export parameters for Media3 color effects. */
data class ColorCorrectionValues(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f
) {
    val isDefault: Boolean
        get() = brightness == 0f && contrast == 0f && saturation == 0f

    companion object {
        fun normalized(brightness: Float, contrast: Float, saturation: Float) =
            ColorCorrectionValues(
                brightness = brightness.coerceIn(-1f, 1f),
                contrast = contrast.coerceIn(-1f, 1f),
                saturation = saturation.coerceIn(-100f, 100f)
            )
    }
}
