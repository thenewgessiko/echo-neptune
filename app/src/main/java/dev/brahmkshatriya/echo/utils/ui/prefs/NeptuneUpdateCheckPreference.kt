package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.Context
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.loadingindicator.LoadingIndicator
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import java.lang.ref.WeakReference

/** The right-hand slot is always measured: the text never moves or resizes
 * when checking starts/stops. Animate only the indicator, not the row.
 */
class NeptuneUpdateCheckPreference(context: Context) : Preference(context) {
    private var checking = false
    private var boundRow: WeakReference<View>? = null

    init {
        layoutResource = R.layout.neptune_preference_update_check
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.id = key.hashCode()
        holder.itemView.transitionName = key
        boundRow = WeakReference(holder.itemView)
        render(animate = false)
    }

    fun setChecking(value: Boolean) {
        if (value == checking) return
        checking = value
        render(animate = true)
    }

    private fun render(animate: Boolean) {
        val row = boundRow?.get()?.takeIf { it.id == key.hashCode() } ?: return
        val indicator = row.findViewById<LoadingIndicator>(R.id.neptune_update_check_indicator) ?: return
        indicator.animate().cancel()
        if (!animate || !indicator.motionEnabled() || !row.isAttachedToWindow) {
            indicator.visibility = if (checking) View.VISIBLE else View.INVISIBLE
            indicator.alpha = if (checking) 1f else 0f
            indicator.scaleX = 1f
            indicator.scaleY = 1f
            return
        }
        if (checking) {
            if (indicator.visibility != View.VISIBLE) {
                indicator.alpha = 0f
                indicator.scaleX = .76f
                indicator.scaleY = .76f
                indicator.visibility = View.VISIBLE
            }
            indicator.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(context.motionMs(180L)).start()
        } else if (indicator.visibility == View.VISIBLE) {
            indicator.animate().alpha(0f).scaleX(.76f).scaleY(.76f)
                .setDuration(context.motionMs(140L))
                .withEndAction {
                    if (!checking && row.id == key.hashCode()) {
                        indicator.visibility = View.INVISIBLE
                        indicator.scaleX = 1f
                        indicator.scaleY = 1f
                    }
                }.start()
        }
    }
}
