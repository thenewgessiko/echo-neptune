package dev.brahmkshatriya.echo.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.os.Build
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.MainActivity.Companion.isMaterialYouEnabled
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isNightMode

data class PlayerColors(
    val background: Int,
    val accent: Int,
    val onBackground: Int,
    val onAccent: Int = background,
) {
    /** A single in-flight palette drives all visible player chrome. */
    internal fun blendTo(target: PlayerColors, fraction: Float): PlayerColors {
        val p = fraction.coerceIn(0f, 1f)
        if (p == 0f) return this
        if (p == 1f) return target
        val mixedBackground = ColorUtils.blendARGB(background, target.background, p)
        val mixedAccent = ColorUtils.blendARGB(accent, target.accent, p)
        val mixedForeground = ColorUtils.blendARGB(onBackground, target.onBackground, p)
        val mixedOnAccent = ColorUtils.blendARGB(onAccent, target.onAccent, p)
        fun readable(foreground: Int, surface: Int, minimum: Double): Int {
            val bg = ColorUtils.setAlphaComponent(surface, 255)
            val fg = ColorUtils.setAlphaComponent(foreground, 255)
            if (ColorUtils.calculateContrast(fg, bg) >= minimum) return fg
            return if (ColorUtils.calculateContrast(Color.BLACK, bg) >=
                ColorUtils.calculateContrast(Color.WHITE, bg)) Color.BLACK else Color.WHITE
        }
        return PlayerColors(mixedBackground, mixedAccent, readable(mixedForeground, mixedBackground, 4.5),
            readable(mixedOnAccent, mixedAccent, 3.0))
    }

    // Map the blurred background's luminance onto the current system palette.
    // The texture and Ken Burns motion remain; the artwork's hue does not.
    fun materialYouBlurFilter(): ColorMatrixColorFilter {
        // ColorUtils.calculateContrast requires an opaque background. Never
        // pass an unresolved/transparent theme attribute to it during recreation.
        val base = ColorUtils.setAlphaComponent(background, 255)
        val primary = ColorUtils.setAlphaComponent(accent, 255)
        val foreground = ColorUtils.setAlphaComponent(onBackground, 255)
        val light = ColorUtils.calculateLuminance(base) > .5
        var strength = if (light) .26f else .48f
        var highlight = ColorUtils.blendARGB(base, primary, strength)
        while (ColorUtils.calculateContrast(foreground, highlight) < 4.5 && strength > .04f) {
            strength *= .8f
            highlight = ColorUtils.blendARGB(base, primary, strength)
        }
        val low = if (light) highlight else base
        val high = if (light) base else highlight
        val red = (Color.red(high) - Color.red(low)) / 255f
        val green = (Color.green(high) - Color.green(low)) / 255f
        val blue = (Color.blue(high) - Color.blue(low)) / 255f
        return ColorMatrixColorFilter(floatArrayOf(
            .213f * red, .715f * red, .072f * red, 0f, Color.red(low).toFloat(),
            .213f * green, .715f * green, .072f * green, 0f, Color.green(low).toFloat(),
            .213f * blue, .715f * blue, .072f * blue, 0f, Color.blue(low).toFloat(),
            0f, 0f, 0f, 1f, 0f
        ))
    }
    companion object {
        fun Context.getColorsFrom(bitmap: Bitmap?): PlayerColors? {
            if (isMaterialYouEnabled()) return defaultPlayerColors()
            bitmap ?: return null
            val palette = Palette.from(bitmap).generate()
            return if (!isAmoled()) {
                val lightMode = !isNightMode()
                val lightSwatch = palette.run {
                    lightVibrantSwatch ?: vibrantSwatch ?: lightMutedSwatch
                }
                val darkSwatch = palette.run {
                    darkVibrantSwatch ?: darkMutedSwatch ?: mutedSwatch
                }
                val bgSwatch = if (lightMode) lightSwatch else darkSwatch
                val accentSwatch = if (lightMode) darkSwatch else lightSwatch
                bgSwatch?.run {
                    val base = if (lightMode) 0xfffcf8ff.toInt() else 0xff0d0610.toInt()
                    val bg = androidx.core.graphics.ColorUtils.blendARGB(base, rgb, if (lightMode) .35f else .31f)
                    val fg = if (lightMode) 0xff191422.toInt() else 0xfffaf7ff.toInt()
                    val accent = accentSwatch?.rgb?.takeIf {
                        androidx.core.graphics.ColorUtils.calculateContrast(it, bg) >= 3.0
                    } ?: if (lightMode) 0xff6330a4.toInt() else 0xffd0bcff.toInt()
                    PlayerColors(bg, accent, fg)
                }
            } else defaultPlayerColors().let { default ->
                val dominantColor = palette.run {
                    vibrantSwatch?.rgb ?: getDominantColor(0).takeIf { it != 0 }
                } ?: return null
                default.copy(accent = dominantColor).forAmoled()
            }
        }

        fun Context.defaultPlayerColors(): PlayerColors {
            if (isMaterialYouEnabled()) return materialYouColors()
            val background = MaterialColors.getColor(this, R.attr.navBackground, 0)
            val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0)
            val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0)
            return PlayerColors(background, primary, onSurface)
        }

        private fun Context.materialYouColors(): PlayerColors {
            val dark = isNightMode()
            val neutral = if (dark) 0xff202124.toInt() else 0xfff3f4f7.toInt()
            val foreground = if (dark) 0xffe6e8ed.toInt() else 0xff202124.toInt()
            val defaultAccent = if (dark) 0xffa8c7fa.toInt() else 0xff0b57d0.toInt()
            // If a themed attribute has not resolved yet, use Android's actual
            // wallpaper accent when available, otherwise a readable fallback.
            val systemAccent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
                }.getOrDefault(defaultAccent)
            } else defaultAccent

            fun opaqueThemeColor(attr: Int, fallback: Int): Int {
                val safeFallback = ColorUtils.setAlphaComponent(fallback, 255)
                val color = runCatching { MaterialColors.getColor(this, attr, safeFallback) }
                    .getOrDefault(safeFallback)
                return ColorUtils.compositeColors(color, safeFallback)
            }

            val surface = opaqueThemeColor(com.google.android.material.R.attr.colorSurface, neutral)
            val background = opaqueThemeColor(R.attr.navBackground, surface)
            val primary = opaqueThemeColor(androidx.appcompat.R.attr.colorPrimary, systemAccent)
            val onSurface = opaqueThemeColor(com.google.android.material.R.attr.colorOnSurface, foreground)
            val accentForeground = if (ColorUtils.calculateLuminance(primary) > .45) Color.BLACK else Color.WHITE
            val onPrimary = opaqueThemeColor(com.google.android.material.R.attr.colorOnPrimary, accentForeground)
            return PlayerColors(background, primary, onSurface, onPrimary)
        }

        // Old artwork colors can survive an Activity recreation in the ViewModel.
        // Consumers must always resolve Monet against their current themed context.
        fun Context.resolvePlayerColors(artwork: PlayerColors?): PlayerColors {
            val colors = if (isMaterialYouEnabled()) defaultPlayerColors() else artwork ?: defaultPlayerColors()
            return if (isAmoled()) colors.forAmoled() else colors
        }

        private fun PlayerColors.forAmoled(): PlayerColors {
            // Lighten dark artwork only as far as needed on the black surface.
            fun readable(color: Int): Int {
                val opaque = ColorUtils.setAlphaComponent(color, 255)
                if (ColorUtils.calculateContrast(opaque, Color.BLACK) >= 4.5) return opaque
                var low = 0f
                var high = 1f
                repeat(10) {
                    val fraction = (low + high) / 2f
                    val candidate = ColorUtils.blendARGB(opaque, Color.WHITE, fraction)
                    if (ColorUtils.calculateContrast(candidate, Color.BLACK) >= 4.5) high = fraction
                    else low = fraction
                }
                return ColorUtils.blendARGB(opaque, Color.WHITE, high)
            }
            return PlayerColors(Color.BLACK, readable(accent), readable(onBackground), Color.BLACK)
        }

        fun getDominantColor(bitmap: Bitmap): Int {
            return Palette.from(bitmap).generate().getDominantColor(0)
        }
    }
}