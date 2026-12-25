package dev.brahmkshatriya.echo.playback.cast

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.mediarouter.app.MediaRouteChooserDialogFragment
import androidx.mediarouter.app.MediaRouteControllerDialogFragment
import androidx.mediarouter.media.MediaRouteSelector
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext
import dev.brahmkshatriya.echo.R
import kotlin.math.roundToInt

/** Native discovery and route controls, invoked only after Neptune's modal has closed. */
object NeptuneCastUi {
    internal const val RECEIVER_ID = CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
    private const val ROUTE_TAG = "neptune_cast_route"

    private var attempted = false
    private var castContext: CastContext? = null

    @Suppress("DEPRECATION")
    internal fun contextOrNull(context: Context): CastContext? {
        // Called on the main thread. Do not retry a failing Play Services
        // initialization every time the local volume label is refreshed.
        if (!attempted) {
            attempted = true
            castContext = runCatching { CastContext.getSharedInstance(context.applicationContext) }.getOrNull()
        }
        return castContext
    }

    private fun session(context: Context) =
        contextOrNull(context)?.sessionManager?.currentCastSession?.takeIf { it.isConnected }

    fun outputName(context: Context): String {
        session(context)?.castDevice?.friendlyName?.let { return it }
        if (Build.VERSION.SDK_INT >= 30) {
            val name = runCatching {
                MediaRouter2.getInstance(context).systemController.selectedRoutes.firstOrNull()?.name
            }.getOrNull()
            if (!name.isNullOrBlank()) return name.toString()
        }
        return context.getString(R.string.neptune_output_local)
    }

    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

    fun volumePercent(context: Context): Int {
        session(context)?.let {
            return runCatching { (it.volume * 100).roundToInt().coerceIn(0, 100) }
                .getOrDefault(0)
        }
        val manager = audio(context) ?: return 0
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (manager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max)
            .roundToInt().coerceIn(0, 100)
    }

    fun setVolumePercent(context: Context, percent: Int) {
        val value = percent.coerceIn(0, 100)
        val remote = session(context)
        if (remote != null) {
            runCatching { remote.setVolume(value / 100.0) }
            return
        }
        val manager = audio(context) ?: return
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, (max * value / 100f).roundToInt(), 0) }
    }

    fun showOutputSwitcher(activity: FragmentActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (session(activity) != null) {
            showCastPicker(activity)
            return
        }
        val opened = if (Build.VERSION.SDK_INT >= 34) runCatching {
            MediaRouter2.getInstance(activity).showSystemOutputSwitcher()
        }.getOrDefault(false) else false
        if (!opened) runCatching { activity.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) }
    }

    fun showCastPicker(activity: FragmentActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val manager = activity.supportFragmentManager
        if (manager.isStateSaved || manager.findFragmentByTag(ROUTE_TAG) != null) return
        if (contextOrNull(activity) == null) {
            Toast.makeText(activity, R.string.neptune_cast_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val selector = MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(RECEIVER_ID))
            .build()
        if (session(activity) != null) {
            MediaRouteControllerDialogFragment().show(manager, ROUTE_TAG)
        } else {
            MediaRouteChooserDialogFragment().apply {
                routeSelector = selector
            }.show(manager, ROUTE_TAG)
        }
    }
}
