package dev.brahmkshatriya.echo.ui.player

import android.app.Dialog
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.DialogFragment
import dev.brahmkshatriya.echo.R
import java.lang.ref.WeakReference
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Neptune's anchored modal: a single spring expands a rounded surface and
 * reveals native-size content. No snapshot, image matrix, or scaled page.
 * Window and panel transitions must never run simultaneously.
 */
abstract class NeptuneAnchoredDialogFragment : DialogFragment() {
    private var anchor: WeakReference<View>? = null
    private var initialOrigin: Rect? = null
    private var container: FrameLayout? = null
    private var panel: FrameLayout? = null
    private var scrim: ColorDrawable? = null
    private var reveal: Reveal? = null
    private var driver: FluidSpring? = null
    private var closing = false
    private var opened = false
    protected var panelContent: View? = null
        private set

    fun setAnchor(view: View?) {
        anchor = view?.let { WeakReference(it) }
        initialOrigin = view?.let(::bounds)
    }

    private fun bounds(view: View): Rect? {
        if (!view.isAttachedToWindow || !view.isShown || view.width <= 0 || view.height <= 0) return null
        val p = IntArray(2)
        view.getLocationOnScreen(p)
        return Rect(p[0], p[1], p[0] + view.width, p[1] + view.height)
    }

    override fun getTheme() = R.style.NeptuneAnchoredDialog

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        ComponentDialog(requireContext(), theme).apply {
            setCanceledOnTouchOutside(false)
            onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = this@NeptuneAnchoredDialogFragment.dismiss()
            })
        }

    protected abstract fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        closing = false
        opened = false
        val ctx = inflater.context
        val density = ctx.resources.displayMetrics.density
        val margin = (14f * density).roundToInt()
        val background = ColorDrawable(Color.BLACK).apply { alpha = 0 }
        val root = FrameLayout(ctx).apply {
            this.background = background
            setPadding(margin, margin, margin, margin)
            clipChildren = false
            clipToPadding = false
            setOnClickListener { dismiss() }
        }
        val surface = FrameLayout(ctx).apply {
            this.background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(ctx, R.color.neptune_popup_surface))
                cornerRadius = 24 * density
            }
            clipToOutline = true
            clipChildren = true
            isClickable = true
            visibility = View.INVISIBLE
        }
        root.addView(surface, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        val content = createPanelView(inflater, surface)
        surface.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        this.container = root
        panel = surface
        panelContent = content
        scrim = background
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left + margin, bars.top + margin, bars.right + margin, bars.bottom + margin)
            insets
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val width = min(root.width - root.paddingLeft - root.paddingRight, (520 * density).roundToInt())
            if (width > 0 && surface.layoutParams.width != width) {
                surface.layoutParams = surface.layoutParams.apply { this.width = width }
            }
        }
        surface.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            reveal?.render(driver?.value ?: if (opened) 1f else 0f)
        }
        return root
    }

    override fun onStart() {
        super.onStart()
        val window = dialog?.window ?: return
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setWindowAnimations(0)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val root = container ?: return
        val surface = panel ?: return
        val content = panelContent ?: return
        val background = scrim ?: return
        val activityWindow = activity?.window
        if (activityWindow != null) {
            val current = WindowCompat.getInsetsController(activityWindow, activityWindow.decorView)
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = current.isAppearanceLightStatusBars
            controller.isAppearanceLightNavigationBars = current.isAppearanceLightNavigationBars
        }
        ViewCompat.requestApplyInsets(root)
        root.doOnPreDraw {
            if (closing || opened) return@doOnPreDraw
            val origin = anchor?.get()?.let(::bounds) ?: initialOrigin
            initialOrigin = origin
            val geometry = Reveal(root, surface, content, background, origin)
            reveal = geometry
            opened = true
            surface.visibility = View.VISIBLE
            val animate = surface.motionEnabled()
            val spring = FluidSpring(surface, if (animate) 0f else 1f, onFrame = geometry::render)
            driver = spring
            spring.snap(if (animate) 0f else 1f)
            if (animate) spring.animateTo(1f)
        }
    }

    override fun dismiss() = dismissThen()

    fun dismissThen(after: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        val spring = driver
        val surface = panel
        if (spring == null || surface == null || !surface.isAttachedToWindow || !surface.motionEnabled()) {
            finish(after)
            return
        }
        // Do not fly to a recycled list cell or stale coordinates. Retarget
        // only if the original anchor is still at the original bounds.
        val current = anchor?.get()?.let(::bounds)
        if (spring.value >= .995f && (current == null || initialOrigin == null || current != initialOrigin))
            reveal?.origin = null
        spring.animateTo(0f) { finish(after) }
    }

    private fun finish(after: (() -> Unit)?) {
        val canAct = isAdded && !parentFragmentManager.isStateSaved
        super.dismissAllowingStateLoss()
        if (canAct) after?.invoke()
    }

    override fun onDestroyView() {
        driver?.cancel()
        driver = null
        reveal = null
        panelContent = null
        panel = null
        container = null
        scrim = null
        super.onDestroyView()
    }

    private class Reveal(
        private val root: FrameLayout,
        private val panel: View,
        private val content: View,
        private val scrim: ColorDrawable,
        var origin: Rect?
    ) {
        private val density = panel.resources.displayMetrics.density
        private val base = RectF()
        private val local = Rect()
        private val contentClip = Rect()
        private val location = IntArray(2)
        private var radius = 24f * density

        init {
            panel.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    if (local.isEmpty) outline.setEmpty()
                    else outline.setRoundRect(local, radius)
                }
            }
        }

        fun render(value: Float) {
            if (panel.width <= 0 || panel.height <= 0) return
            val p = value.coerceIn(0f, 1f)
            root.getLocationOnScreen(location)
            base.set(
                (location[0] + panel.left).toFloat(), (location[1] + panel.top).toFloat(),
                (location[0] + panel.right).toFloat(), (location[1] + panel.bottom).toFloat()
            )
            val source = origin
            val startWidth = min(base.width(), source?.width()?.toFloat() ?: 86f * density)
            val startHeight = min(base.height(), source?.height()?.toFloat() ?: 44f * density)
            val w = startWidth + (base.width() - startWidth) * p
            val h = startHeight + (base.height() - startHeight) * p
            val left = ((panel.width - w) / 2f).roundToInt().coerceIn(0, panel.width)
            val top = ((panel.height - h) / 2f).roundToInt().coerceIn(0, panel.height)
            local.set(left, top, panel.width - left, panel.height - top)
            radius = minOf(w / 2f, h / 2f,
                minOf(startHeight / 2f, 24f * density) * (1f - p) + 24f * density * p)
            panel.translationX = ((source?.exactCenterX() ?: base.centerX()) - base.centerX()) * (1f - p)
            panel.translationY = ((source?.exactCenterY() ?: base.centerY()) - base.centerY()) * (1f - p)
            panel.invalidateOutline()
            // Reveal content at native size, only after the surface has room.
            // There are never miniature labels or a compressed previous screen.
            if (p >= .999f) {
                content.clipBounds = null
                content.translationY = 0f
            } else {
                val shown = ((p - .23f) / .77f).coerceIn(0f, 1f)
                contentClip.set(0, 0, content.width, (content.height * shown).roundToInt())
                content.clipBounds = contentClip
                content.translationY = (1f - shown) * -10f * density
            }
            scrim.alpha = (p * 120).roundToInt()
        }
    }
}
