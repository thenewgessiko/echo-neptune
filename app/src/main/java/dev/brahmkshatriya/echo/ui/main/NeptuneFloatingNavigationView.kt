package dev.brahmkshatriya.echo.ui.main

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.graphics.ColorUtils
import androidx.core.view.updateLayoutParams
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.FluidCurve
import dev.brahmkshatriya.echo.ui.player.FluidSpring
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import dev.brahmkshatriya.echo.ui.player.pressMotion
import kotlin.math.roundToInt

/** A single, persistent four-slot dock. Selection retargets the current
 * geometry instead of replacing views or running competing animations. */
internal class NeptuneFloatingNavigationView(
    context: Context,
    titles: List<CharSequence>,
    ids: List<Int>,
    initialSelection: Int,
    private val onActivate: (Int, View) -> Unit
) : FrameLayout(context) {

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
    private val onPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary)
    private val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    private val surface = MaterialColors.getColor(this, R.attr.navBackground)
    private val icons = intArrayOf(R.drawable.anim_home, R.drawable.anim_search,
        R.drawable.anim_neptune_library, R.drawable.anim_neptune_extensions)
    private val navHeight = resources.getDimensionPixelSize(R.dimen.nav_height)
    private var selected = initialSelection.coerceIn(0, 3)
    private val progress = FloatArray(4) { if (it == selected) 1f else 0f }
    private var selectionAnimator: ValueAnimator? = null
    private var previewing = false
    private var pageTarget = 1f
    private var pageProgress = 1f
    private var sheetOffset = 0f
    private val shape = GradientDrawable().apply {
        cornerRadius = dp(30).toFloat()
        setColor(surface)
        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(onSurface, 25))
    }
    private val strip = Strip()
    private val pageSpring = FluidSpring(this, 1f, damping = .90f) {
        pageProgress = it.coerceIn(0f, 1f)
        applyVisibility()
    }

    init {
        clipChildren = false
        clipToPadding = false
        strip.background = shape
        strip.elevation = dp(3).toFloat()
        strip.setPadding(dp(4), dp(3), dp(4), dp(3))
        strip.clipChildren = false
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        titles.forEachIndexed { index, title ->
            strip.addView(Item(index, title).apply {
                // A distinct view ID is not needed: the original menu remains
                // the source of destination IDs and localized labels.
                setTag(ids[index])
                setOnClickListener { onActivate(index, this) }
                pressMotion()
            })
        }
        applyInsets(0, 0, 0, false)
        render()
        applyChecked(false)
    }

    fun applyInsets(start: Int, end: Int, bottom: Int, gradient: Boolean) {
        val desiredHeight = navHeight + bottom
        if (layoutParams != null && layoutParams.height != desiredHeight)
            updateLayoutParams<ViewGroup.LayoutParams> { height = desiredHeight }
        setPaddingRelative(start + dp(10), dp(4), end + dp(10), bottom + dp(4))
        val tint = ColorUtils.blendARGB(surface, primary, .055f)
        shape.colors = if (gradient) intArrayOf(ColorUtils.setAlphaComponent(tint, 235), tint)
            else intArrayOf(tint, tint)
        shape.orientation = GradientDrawable.Orientation.TOP_BOTTOM
    }

    fun select(index: Int) {
        val next = index.coerceIn(0, 3)
        if (selected == next) return
        selected = next
        val animate = isAttachedToWindow && isShown && motionEnabled()
        applyChecked(animate)
        selectionAnimator?.cancel()
        selectionAnimator = null
        if (!animate) {
            snapSelection()
            return
        }
        val from = progress.copyOf()
        selectionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = context.motionMs(420L)
            interpolator = FluidCurve(.90f)
            addUpdateListener { animation ->
                val t = (animation.animatedValue as Float).coerceIn(0f, 1f)
                progress.indices.forEach { i ->
                    val target = if (i == selected) 1f else 0f
                    progress[i] = from[i] + (target - from[i]) * t
                }
                render()
            }
            start()
        }
    }

    fun preview(from: Int, to: Int, fraction: Float) {
        selectionAnimator?.cancel()
        selectionAnimator = null
        previewing = true
        val p = fraction.coerceIn(0f, 1f)
        progress.indices.forEach { index ->
            progress[index] = if (index == from) 1f - p else if (index == to) p else 0f
        }
        render()
    }

    fun finishPreview(index: Int) {
        if (!previewing) {
            select(index)
            return
        }
        previewing = false
        selected = index.coerceIn(0, 3)
        applyChecked(false)
        snapSelection()
    }

    private fun snapSelection() {
        progress.indices.forEach { progress[it] = if (it == selected) 1f else 0f }
        render()
    }

    private fun applyChecked(animate: Boolean) {
        for (i in 0 until strip.childCount) {
            (strip.getChildAt(i) as Item).checked(i == selected, animate)
        }
    }

    private fun render() {
        for (i in 0 until strip.childCount) {
            (strip.getChildAt(i) as Item).render(progress[i])
        }
        strip.updateSelectionGeometry()
    }

    fun setPageVisible(visible: Boolean, animate: Boolean) {
        pageTarget = if (visible) 1f else 0f
        if (animate) pageSpring.animateTo(pageTarget) else pageSpring.snap(pageTarget)
    }

    fun setSheetOffset(offset: Float) {
        sheetOffset = offset.coerceIn(0f, 1f)
        applyVisibility()
    }

    private fun applyVisibility() {
        val shown = pageProgress * (1f - sheetOffset)
        translationY = height * (1f - shown)
        val hidden = shown <= .001f
        visibility = if (hidden) INVISIBLE else VISIBLE
        importantForAccessibility = if (hidden) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyVisibility()
    }

    override fun onDetachedFromWindow() {
        selectionAnimator?.cancel()
        selectionAnimator = null
        pageSpring.cancel()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        snapSelection()
        applyChecked(false)
        pageSpring.snap(pageTarget)
    }

    /** Round cumulative boundaries so all slots fit exactly, even on a
     * narrow display or when a new tab is tapped during the morph. */
    private inner class Strip : ViewGroup(this@NeptuneFloatingNavigationView.context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(w, h)
            measureItems(w, h)
        }

        // Recompute only the four dock items. Do not trigger a measure/layout
        // of the activity and the moving RecyclerViews for each swipe frame.
        fun updateSelectionGeometry() {
            if (!isLaidOut || width <= 0 || height <= 0 || isLayoutRequested) {
                requestLayout()
                return
            }
            measureItems(width, height)
            layoutItems(width)
            invalidate()
        }

        private fun measureItems(w: Int, h: Int) {
            val gap = dp(4)
            val available = (w - paddingLeft - paddingRight - gap * (childCount - 1)).coerceAtLeast(0)
            val total = progress.sum() * 1.65f + childCount
            val childHeight = (h - paddingTop - paddingBottom).coerceAtLeast(0)
            var weight = 0f
            var previous = 0
            for (i in 0 until childCount) {
                weight += 1f + 1.65f * progress[i]
                val edge = if (i == childCount - 1) available
                    else (available * weight / total).roundToInt().coerceIn(previous, available)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(edge - previous, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY))
                previous = edge
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            layoutItems(r - l)
        }

        private fun layoutItems(w: Int) {
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            var x = if (rtl) w - paddingRight else paddingLeft
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val w = child.measuredWidth
                val left = if (rtl) x - w else x
                child.layout(left, paddingTop, left + w, paddingTop + child.measuredHeight)
                x += if (rtl) -w - dp(4) else w + dp(4)
            }
        }
    }

    private inner class Item(private val index: Int, title: CharSequence) : FrameLayout(this@NeptuneFloatingNavigationView.context) {
        private var amount = 0f
        private val pill = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(Color.TRANSPARENT)
        }
        private val icon = AppCompatImageView(context).apply {
            setImageResource(icons[index])
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val label = TextView(context).apply {
            text = title
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private var labelGap = 0

        init {
            background = pill
            foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(onSurface, 38)),
                null, GradientDrawable().apply {
                    cornerRadius = dp(28).toFloat()
                    setColor(Color.WHITE)
                })
            contentDescription = title
            isClickable = true
            isFocusable = true
            addView(icon)
            addView(label)
        }

        fun checked(value: Boolean, animate: Boolean) {
            isSelected = value
            icon.setImageState(if (value) intArrayOf(android.R.attr.state_checked) else intArrayOf(), false)
            if (!animate) icon.jumpDrawablesToCurrentState()
        }

        fun render(value: Float) {
            amount = value.coerceIn(0f, 1f)
            pill.setColor(ColorUtils.setAlphaComponent(primary, (Color.alpha(primary) * amount).roundToInt()))
            val color = ColorUtils.blendARGB(onSurface, onPrimary, amount)
            icon.imageTintList = ColorStateList.valueOf(color)
            label.setTextColor(color)
            label.alpha = if (previewing) ((amount - .55f) / .45f).coerceIn(0f, 1f) else amount
            forceLayout()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(w, h)
            val iconSize = minOf(dp(24), w, h)
            icon.measure(MeasureSpec.makeMeasureSpec(iconSize, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(iconSize, MeasureSpec.EXACTLY))
            labelGap = (dp(7) * amount).roundToInt()
            val natural = kotlin.math.ceil(label.paint.measureText(label.text.toString())).toInt()
            val maxLabel = (w - iconSize - labelGap - dp(10)).coerceAtLeast(0)
            val labelWidth = if (previewing && amount > .55f) natural.coerceIn(0, maxLabel)
                else (natural * amount).roundToInt().coerceIn(0, maxLabel)
            if (labelWidth == 0) labelGap = 0
            label.measure(MeasureSpec.makeMeasureSpec(labelWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val iconWidth = icon.measuredWidth
            val labelWidth = label.measuredWidth
            val left = (width - iconWidth - labelGap - labelWidth) / 2
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val iconLeft = if (rtl) left + labelWidth + labelGap else left
            val labelLeft = if (rtl) left else left + iconWidth + labelGap
            val top = (height - icon.measuredHeight) / 2
            icon.layout(iconLeft, top, iconLeft + iconWidth, top + icon.measuredHeight)
            label.layout(labelLeft, 0, labelLeft + labelWidth, height)
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = "android.widget.Button"
            info.isSelected = isSelected
        }
    }
}
