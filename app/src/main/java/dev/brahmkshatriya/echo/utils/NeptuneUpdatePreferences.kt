package dev.brahmkshatriya.echo.utils

import android.content.Context
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings

object NeptuneUpdatePreferences {
    const val AUTO_APP = "neptune_auto_app_updates"
    const val AUTO_EXTENSIONS = "neptune_auto_extension_updates"
    private const val LEGACY = "check_for_updates"

    fun appEnabled(context: Context) = context.getSettings().run {
        getBoolean(AUTO_APP, getBoolean(LEGACY, true))
    }

    fun extensionsEnabled(context: Context) = context.getSettings().run {
        getBoolean(AUTO_EXTENSIONS, getBoolean(LEGACY, true))
    }
}
