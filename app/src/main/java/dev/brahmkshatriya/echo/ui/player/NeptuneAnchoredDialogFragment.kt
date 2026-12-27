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
import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.DialogFragment
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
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
    private var backStart: Float? = null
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
                override fun handleOnBackStarted(backEvent: BackEventCompat) {
                    if (closing || !opened || keyboardVisible() || panel?.motionEnabled() != true ||
                        !requireContext().predictiveMotionEnabled()) return
                    val spring = driver ?: return
                    refreshReturnOrigin()
                    spring.cancel()
                    backStart = spring.value.coerceIn(0f, 1f)
                }
                override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                    val start = backStart ?: return
                    driver?.snap(start * (1f - backEvent.progress.coerceIn(0f, 1f)))
                }
                override fun handleOnBackCancelled() {
                    if (backStart == null || closing) return
                    backStart = null
                    driver?.animateTo(1f)
                }
                override fun handleOnBackPressed() {
                    backStart = null
                    if (keyboardVisible()) hideKeyboard()
                    else this@NeptuneAnchoredDialogFragment.dismiss()
                }
            })
        }

    // Text-entry modals alone opt into keyboard avoidance. Existing player,
    // settings and provider panels retain the original geometry.
    protected open val avoidKeyboard = false
    protected open val fadePanel = false
    private fun keyboardVisible(): Boolean = avoidKeyboard && container?.let {
        ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime())
    } == true

    private fun hideKeyboard() {
        if (!avoidKeyboard) return
        val window = dialog?.window ?: return
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
    }

    protected abstract fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        closing = false
        opened = false
        backStart = null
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
                val night = (ctx.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                setColor(if (fadePanel && !(night && ctx.isAmoled()))
                    com.google.android.material.color.MaterialColors.getColor(root,
                        com.google.android.material.R.attr.colorSurfaceContainerHigh)
                    else ContextCompat.getColor(ctx, if (night && ctx.isAmoled())
                        R.color.neptune_popup_surface_amoled else R.color.neptune_popup_surface))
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
        var imeAnimating = false
        fun applyPanelInsets(v: View, insets: WindowInsetsCompat) {
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = if (avoidKeyboard) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
            v.setPadding(bars.left + margin, bars.top + margin,
                bars.right + margin, maxOf(bars.bottom, ime) + margin)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            if (!imeAnimating) applyPanelInsets(v, insets)
            insets
        }
        if (avoidKeyboard) ViewCompat.setWindowInsetsAnimationCallback(root,
            object : WindowInsetsAnimationCompat.Callback(WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) imeAnimating = true
                }

                override fun onProgress(insets: WindowInsetsCompat,
                    runningAnimations: MutableList<WindowInsetsAnimationCompat>): WindowInsetsCompat {
                    applyPanelInsets(root, insets)
                    return insets
                }

                override fun onEnd(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        imeAnimating = false
                        ViewCompat.getRootWindowInsets(root)?.let { applyPanelInsets(root, it) }
                    }
                }
            })
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val width = min(root.width - root.paddingLeft - root.paddingRight, (520 * density).roundToInt())
            if (width > 0 && surface.layoutParams.width != width) {
                surface.layoutParams = surface.layoutParams.apply { this.width = width }
            }
            if (avoidKeyboard || fadePanel) reveal?.render(driver?.value ?: if (opened) 1f else 0f)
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
        if (avoidKeyboard) window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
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
            val geometry = Reveal(root, surface, content, background, origin, fadePanel)
            reveal = geometry
            opened = true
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
        hideKeyboard()
        val spring = driver
        val surface = panel
        if (spring == null || surface == null || !surface.isAttachedToWindow || !surface.motionEnabled()) {
            finish(after)
            return
        }
        refreshReturnOrigin()
        backStart = null
        spring.animateTo(0f) { finish(after) }
    }

    private fun refreshReturnOrigin() {
        // A scrolled/recycled anchor cannot be a valid return destination.
        val current = anchor?.get()?.let(::bounds)
        if ((driver?.value ?: 0f) >= .995f && current != initialOrigin)
            reveal?.origin = null
    }

    private fun finish(after: (() -> Unit)?) {
        // Force the exact terminal frame before removing the transparent window.
        // Never leave a non-zero opaque pill on the screen.
        driver?.snap(0f)
        reveal?.render(0f)
        panel?.visibility = View.INVISIBLE
        scrim?.alpha = 0
        val canAct = isAdded && !parentFragmentManager.isStateSaved
        super.dismissAllowingStateLoss()
        if (canAct) after?.invoke()
    }

    override fun onDestroyView() {
        driver?.cancel()
        backStart = null
        reveal?.render(0f)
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
        var origin: Rect?,
        private val fadePanel: Boolean
    ) {
        private val density = panel.resources.displayMetrics.density
        private val base = RectF()
        private val local = Rect()
        private val location = IntArray(2)
        private var radius = 24f * density

        init {
            panel.outlineProvider = if (fadePanel) ViewOutlineProvider.BACKGROUND
            else object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    if (local.isEmpty) outline.setEmpty()
                    else outline.setRoundRect(local, radius)
                }
            }
        }

        fun render(value: Float) {
            if (panel.width <= 0 || panel.height <= 0) return
            val p = value.coerceIn(0f, 1f)
            if (fadePanel) {
                local.set(0, 0, panel.width, panel.height)
                radius = 24 * density
                panel.alpha = p
                panel.translationY = (1f - p) * 12 * density
                panel.visibility = if (p <= .002f) View.INVISIBLE else View.VISIBLE
                panel.invalidateOutline()
                scrim.alpha = (p * 120).roundToInt()
                return
            }
            root.getLocationOnScreen(location)
            base.set(
                (location[0] + panel.left).toFloat(), (location[1] + panel.top).toFloat(),
                (location[0] + panel.right).toFloat(), (location[1] + panel.bottom).toFloat()
            )
            val source = origin
            // The complete panel, including its labels, follows a single
            // expanding mask. Shrink to zero area, not to an opaque capsule.
            val w = base.width() * p
            val h = base.height() * p
            val left = ((panel.width - w) / 2f).roundToInt().coerceIn(0, panel.width)
            val top = ((panel.height - h) / 2f).roundToInt().coerceIn(0, panel.height)
            local.set(left, top, panel.width - left, panel.height - top)
            radius = minOf(w / 2f, h / 2f, (24f + 36f * (1f - p)) * density)
            panel.translationX = ((source?.exactCenterX() ?: base.centerX()) - base.centerX()) * (1f - p)
            panel.translationY = ((source?.exactCenterY() ?: base.centerY()) - base.centerY()) * (1f - p)
            content.clipBounds = null
            content.translationY = 0f
            panel.visibility = if (p <= .002f || local.isEmpty) View.INVISIBLE else View.VISIBLE
            panel.invalidateOutline()
            scrim.alpha = (p * 120).roundToInt()
        }
    }
}
