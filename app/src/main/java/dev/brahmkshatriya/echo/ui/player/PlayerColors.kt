package dev.brahmkshatriya.echo.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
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
    // Map the blurred background's luminance onto the current system palette.
    // The texture and Ken Burns motion remain; the artwork's hue does not.
    fun materialYouBlurFilter(): ColorMatrixColorFilter {
        val light = ColorUtils.calculateLuminance(background) > .5
        var strength = if (light) .26f else .48f
        var highlight = ColorUtils.blendARGB(background, accent, strength)
        while (ColorUtils.calculateContrast(onBackground, highlight) < 4.5 && strength > .04f) {
            strength *= .8f
            highlight = ColorUtils.blendARGB(background, accent, strength)
        }
        val low = if (light) highlight else background
        val high = if (light) background else highlight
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
                PlayerColors(default.background, dominantColor, default.onBackground)
            }
        }

        fun Context.defaultPlayerColors(): PlayerColors {
            val background = MaterialColors.getColor(
                this, R.attr.navBackground, 0
            )
            val primary = MaterialColors.getColor(
                this, androidx.appcompat.R.attr.colorPrimary, 0
            )
            val onSurface = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurface, 0
            )
            val onPrimary = if (isMaterialYouEnabled()) MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnPrimary, background
            ) else background
            return PlayerColors(background, primary, onSurface, onPrimary)
        }

        // Old artwork colors can survive an Activity recreation in the ViewModel.
        // Consumers must always resolve Monet against their current themed context.
        fun Context.resolvePlayerColors(artwork: PlayerColors?): PlayerColors =
            if (isMaterialYouEnabled()) defaultPlayerColors() else artwork ?: defaultPlayerColors()

        fun getDominantColor(bitmap: Bitmap): Int {
            return Palette.from(bitmap).generate().getDominantColor(0)
        }
    }
}