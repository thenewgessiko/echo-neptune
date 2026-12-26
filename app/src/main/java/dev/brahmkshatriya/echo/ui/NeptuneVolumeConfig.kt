package dev.brahmkshatriya.echo.ui

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings

data class NeptuneVolumeConfig(
    val left: Boolean,
    val position: Int,
    val height: Int,
    val upOrigin: Int,
    val downOrigin: Int
) {
    companion object {
        fun landscape(context: Context) =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        private fun prefix(landscape: Boolean) = if (landscape) "neptune_vol_land_" else "neptune_vol_port_"
        fun read(context: Context, landscape: Boolean = NeptuneVolumeConfig.landscape(context)): NeptuneVolumeConfig {
            val prefs = context.getSettings()
            val p = prefix(landscape)
            return NeptuneVolumeConfig(
                prefs.getBoolean(p + "left", prefs.getBoolean("neptune_left", false)),
                prefs.getInt(p + "position", 36).coerceIn(0, 100),
                prefs.getInt(p + "height", 294).coerceIn(180, 400),
                prefs.getInt(p + "up", 25).coerceIn(0, 100),
                prefs.getInt(p + "down", 40).coerceIn(0, 100)
            )
        }

        fun write(context: Context, landscape: Boolean, config: NeptuneVolumeConfig) {
            val p = prefix(landscape)
            context.getSettings().edit {
                putBoolean(p + "left", config.left)
                putInt(p + "position", config.position)
                putInt(p + "height", config.height)
                putInt(p + "up", config.upOrigin)
                putInt(p + "down", config.downOrigin)
            }
        }

        fun reset(context: Context, landscape: Boolean) {
            write(context, landscape, NeptuneVolumeConfig(false, 36, 294, 25, 40))
        }
    }
}
