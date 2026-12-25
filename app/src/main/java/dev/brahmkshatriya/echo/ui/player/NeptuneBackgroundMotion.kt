package dev.brahmkshatriya.echo.ui.player

import android.view.View

/**
 * One reversible spring for foreground/background mode. The player remains
 * measured at its normal size; no nested scale animations or GONE layout jumps.
 */
internal class NeptuneBackgroundMotion(
    private val foreground: View,
    more: View,
    private val onSettled: (Boolean) -> Unit
) {
    // In landscape the more sheet is already a child of the foreground.
    // Moving both would double its travel.
    private val externalMore = more.takeUnless {
        var parent = more.parent
        while (parent != null && parent !== foreground) parent = parent.parent
        parent === foreground
    }
    private var targetHidden = false
    private var running = false
    private var initialized = false
    private val spring = FluidSpring(foreground, 0f, onFrame = ::render)
    val hidden get() = targetHidden
    val transitioning get() = running

    private fun each(action: (View) -> Unit) {
        action(foreground)
        externalMore?.let(action)
    }

    private fun render(value: Float) {
        val distance = foreground.height.coerceAtLeast(1).toFloat()
        val p = value.coerceIn(0f, 1f)
        each { it.translationY = distance * p }
    }

    private fun settle(hidden: Boolean, notify: Boolean = true) {
        running = false
        each {
            it.clearAnimation()
            it.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            it.translationY = 0f
            it.translationX = 0f
            it.scaleX = 1f
            it.scaleY = 1f
            it.alpha = 1f
        }
        if (notify) onSettled(hidden)
    }

    fun setHidden(hidden: Boolean, animate: Boolean = true) {
        if (initialized && hidden == targetHidden && animate) return
        val wasInitialized = initialized
        initialized = true
        targetHidden = hidden
        val to = if (hidden) 1f else 0f
        if (!animate || !wasInitialized || !foreground.isLaidOut ||
            !foreground.isAttachedToWindow || !foreground.motionEnabled()) {
            spring.snap(to)
            settle(hidden)
            return
        }
        each {
            it.clearAnimation()
            it.animate().cancel()
            it.scaleX = 1f
            it.scaleY = 1f
            it.alpha = 1f
            it.visibility = View.VISIBLE
        }
        running = true
        render(spring.value)
        spring.animateTo(to) { settle(targetHidden) }
    }

    fun dispose() {
        spring.cancel()
        settle(false, notify = false)
    }
}
