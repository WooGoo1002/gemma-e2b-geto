package com.example.util

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.ColorUtils
import java.io.File

data class AmbientCallPalette(
    val accent: Color,
    val ringGlow: Color,
    val topBackdrop: Color,
    val midBackdrop: Color,
    val bottomBackdrop: Color
)

/**
 * Lightweight zero-dependency ambient color extractor for Call Mode.
 * Downsamples the character avatar to ~32x32, selects the richest saturated hue cluster,
 * and builds a harmonious dark ambient gradient. Returns null if no portrait is available
 * so Call Mode falls back cleanly to the darkest Material UI theme surface.
 */
object AmbientColorExtractor {

    fun extractFromAvatarPath(avatarPath: String?): AmbientCallPalette? {
        if (avatarPath.isNullOrBlank()) return null
        val file = File(avatarPath)
        if (!file.exists() || file.length() <= 0L) return null

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(avatarPath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxDim <= 0) return null

            var sampleSize = 1
            while (maxDim / (sampleSize * 2) >= 32) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(avatarPath, opts) ?: return null
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            bmp.recycle()

            val seedArgb = pickDominantVibrantArgb(pixels) ?: return null
            buildPaletteFromArgb(seedArgb)
        }.getOrNull()
    }

    private fun pickDominantVibrantArgb(pixels: IntArray): Int? {
        val hsl = FloatArray(3)
        // 12 hue buckets (30 degrees each) weighted by saturation & mid-luminance
        val bucketWeight = FloatArray(12)
        val bucketR = FloatArray(12)
        val bucketG = FloatArray(12)
        val bucketB = FloatArray(12)
        var fallbackR = 0.0
        var fallbackG = 0.0
        var fallbackB = 0.0
        var fallbackCount = 0

        for (argb in pixels) {
            val a = (argb ushr 24) and 0xFF
            if (a < 180) continue
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            fallbackR += r
            fallbackG += g
            fallbackB += b
            fallbackCount++

            ColorUtils.RGBToHSL(r, g, b, hsl)
            val sat = hsl[1]
            val lum = hsl[2]
            if (lum in 0.14f..0.86f && sat >= 0.18f) {
                val bucket = ((hsl[0] / 30f).toInt()).coerceIn(0, 11)
                val lumBalance = 1f - kotlin.math.abs(lum - 0.50f) * 1.4f
                val weight = sat * sat * lumBalance.coerceAtLeast(0.15f)
                bucketWeight[bucket] += weight
                bucketR[bucket] += r * weight
                bucketG[bucket] += g * weight
                bucketB[bucket] += b * weight
            }
        }

        if (fallbackCount == 0) return null
        val bestBucket = bucketWeight.indices.maxByOrNull { bucketWeight[it] } ?: 0
        val bestW = bucketWeight[bestBucket]
        return if (bestW > 0.25f) {
            val r = (bucketR[bestBucket] / bestW).toInt().coerceIn(0, 255)
            val g = (bucketG[bestBucket] / bestW).toInt().coerceIn(0, 255)
            val b = (bucketB[bestBucket] / bestW).toInt().coerceIn(0, 255)
            android.graphics.Color.rgb(r, g, b)
        } else {
            val r = (fallbackR / fallbackCount).toInt().coerceIn(0, 255)
            val g = (fallbackG / fallbackCount).toInt().coerceIn(0, 255)
            val b = (fallbackB / fallbackCount).toInt().coerceIn(0, 255)
            android.graphics.Color.rgb(r, g, b)
        }
    }

    private fun buildPaletteFromArgb(seedArgb: Int): AmbientCallPalette {
        val hsl = FloatArray(3)
        ColorUtils.RGBToHSL(
            android.graphics.Color.red(seedArgb),
            android.graphics.Color.green(seedArgb),
            android.graphics.Color.blue(seedArgb),
            hsl
        )
        // Bright readable accent for active rings & highlights
        val accentHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.35f, 0.85f), 0.68f)
        val glowHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.30f, 0.80f), 0.50f)
        // Deep moody gradient stops inspired by Character.AI ambient call backdrops
        val topHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.28f, 0.62f), 0.19f)
        val midHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.24f, 0.55f), 0.10f)
        val botHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.18f, 0.45f), 0.045f)

        return AmbientCallPalette(
            accent = Color(ColorUtils.HSLToColor(accentHsl)),
            ringGlow = Color(ColorUtils.HSLToColor(glowHsl)),
            topBackdrop = Color(ColorUtils.HSLToColor(topHsl)),
            midBackdrop = Color(ColorUtils.HSLToColor(midHsl)),
            bottomBackdrop = Color(ColorUtils.HSLToColor(botHsl))
        )
    }
}
