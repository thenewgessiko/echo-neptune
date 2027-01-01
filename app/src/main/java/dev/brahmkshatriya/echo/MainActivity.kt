package dev.brahmkshatriya.echo

import android.content.Context
import dev.brahmkshatriya.echo.ui.NeptuneSplash
import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.fragment.app.add
import androidx.fragment.app.commit
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.google.android.material.navigation.NavigationBarView
import dev.brahmkshatriya.echo.databinding.ActivityMainBinding
import dev.brahmkshatriya.echo.extensions.ExtensionLoader
import dev.brahmkshatriya.echo.extensions.NeptuneDefaultExtensionsWorker
import dev.brahmkshatriya.echo.ui.common.ExceptionUtils.setupExceptionHandler
import dev.brahmkshatriya.echo.ui.common.FragmentUtils.setupIntents
import dev.brahmkshatriya.echo.ui.common.SnackBarHandler.Companion.setupSnackBar
import dev.brahmkshatriya.echo.ui.common.UiViewModel
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.setupNavBarAndInsets
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.setupPlayerBehavior
import dev.brahmkshatriya.echo.ui.extensions.ExtensionsViewModel.Companion.configureExtensionsUpdater
import dev.brahmkshatriya.echo.ui.main.MainFragment
import dev.brahmkshatriya.echo.ui.player.PlayerFragment
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.predictiveMotionEnabled
import dev.brahmkshatriya.echo.ui.player.PlayerFragment.Companion.PLAYER_COLOR
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import dev.brahmkshatriya.echo.utils.PermsUtils.checkAppPermissions
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isNightMode
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

open class MainActivity : AppCompatActivity() {

    val volumePanel by lazy { dev.brahmkshatriya.echo.ui.NeptuneVolume(this) }
    private var capturedKey = 0

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val key = event.keyCode
        if (key == android.view.KeyEvent.KEYCODE_VOLUME_UP || key == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.action == android.view.KeyEvent.ACTION_UP && capturedKey == key) {
                capturedKey = 0
                return true
            }
            if (event.action == android.view.KeyEvent.ACTION_DOWN && hasWindowFocus() &&
                getSettings().getBoolean("neptune_panel", true) &&
                volumePanel.adjust(key == android.view.KeyEvent.KEYCODE_VOLUME_UP)
            ) {
                capturedKey = key
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        capturedKey = 0
        volumePanel.dismiss()
        super.onPause()
    }

    private var splash: NeptuneSplash? = null

    fun onHomeReady() {
        splash?.markHomeReady()
        splash = null
    }

    class Back : MainActivity()

    val binding by lazy { ActivityMainBinding.inflate(layoutInflater) }
    private val uiViewModel by viewModel<UiViewModel>()
    private val extensionLoader by inject<ExtensionLoader>()

    @OptIn(androidx.fragment.app.PredictiveBackControl::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        androidx.fragment.app.FragmentManager.enablePredictiveBack(predictiveMotionEnabled())
        super.onCreate(savedInstanceState)
        setTheme(getAppTheme())
        DynamicColors.applyToActivityIfAvailable(
            this, applyUiChanges(this, uiViewModel)
        )
        if (isMaterialYouEnabled()) {
            theme.applyStyle(
                if (isAmoled() && isNightMode()) R.style.NeptuneMonetSurfacesAmoled
                else R.style.NeptuneMonetSurfaces, true
            )
        }

        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment,
                    v: android.view.View, savedInstanceState: Bundle?
                ) {
                    dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion.configure(f, v)
                    dev.brahmkshatriya.echo.utils.ui.NeptunePullRefresh.installIn(v)
                    if (f !is com.google.android.material.bottomsheet.BottomSheetDialogFragment) return
                    // Native sheet behavior owns motion and dismissal. A
                    // simultaneous window translation leaves a stale surface.
                    (f.dialog as? com.google.android.material.bottomsheet.BottomSheetDialog)?.apply {
                        window?.setWindowAnimations(0)
                        dismissWithAnimation = v.motionEnabled()
                    }
                }
            }, true
        )
        setContentView(binding.root)
        dev.brahmkshatriya.echo.utils.ui.NeptunePullRefresh.installIn(binding.root)
        if (savedInstanceState == null && getSettings().getBoolean(dev.brahmkshatriya.echo.utils.ui.AnimationUtils.ANIMATIONS_KEY, true) &&
            intent.action == android.content.Intent.ACTION_MAIN &&
            (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled())
        ) {
            splash = NeptuneSplash(this).also { it.show() }
        }

        enableEdgeToEdge(
            SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
            if (isNightMode()) SystemBarStyle.dark(TRANSPARENT)
            else SystemBarStyle.light(TRANSPARENT, TRANSPARENT)
        )

        setupNavBarAndInsets(uiViewModel, binding.root, binding.navView as NavigationBarView)
        setupPlayerBehavior(uiViewModel, binding.playerFragmentContainer)
        setupExceptionHandler(setupSnackBar(uiViewModel, binding.root))
        checkAppPermissions { extensionLoader.setPermGranted() }
        // An external extension file must reach its confirmation before
        // a normal startup update can replace the same installed extension.
        val pendingExtensionFile = intent?.data?.scheme == "file" &&
            intent.data?.path?.let { java.io.File(it).isFile } == true
        configureExtensionsUpdater(checkOnStart = !pendingExtensionFile)
        NeptuneDefaultExtensionsWorker.enqueueIfNeeded(applicationContext)
        supportFragmentManager.commit {
            if (savedInstanceState != null) return@commit
            add<MainFragment>(R.id.navHostFragment, "main")
            add<PlayerFragment>(R.id.playerFragmentContainer, "player")
        }
        setupIntents(uiViewModel)
    }

    companion object {
        const val THEME_KEY = "theme"
        const val AMOLED_KEY = "amoled"
        const val BIG_COVER = "big_cover"
        const val MONET_KEY = "neptune_monet"
        const val COLOR_KEY = "color"

        fun Context.getAppTheme(): Int {
            val settings = getSettings()
            val bigCover = settings.getBoolean(BIG_COVER, false)
            val amoled = settings.getBoolean(AMOLED_KEY, false)
            return when {
                amoled && bigCover -> R.style.AmoledBigCover
                amoled -> R.style.Amoled
                bigCover -> R.style.BigCover
                else -> R.style.Default
            }
        }

        fun Context.defaultColor() =
            ContextCompat.getColor(this, R.color.app_color)

        fun Context.isAmoled() = getSettings().getBoolean(AMOLED_KEY, false)

        fun Context.isMaterialYouEnabled() =
            getSettings().getBoolean(MONET_KEY, false) && DynamicColors.isDynamicColorAvailable()

        fun applyUiChanges(context: Context, uiViewModel: UiViewModel): DynamicColorsOptions {
            val settings = context.getSettings()
            val mode = when (settings.getString(THEME_KEY, "system")) {
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(mode)

            val custom = !context.isMaterialYouEnabled()
            val color = if (custom) settings.getInt(COLOR_KEY, context.defaultColor()) else null
            val playerColor = settings.getBoolean(PLAYER_COLOR, false)
            val customColor = uiViewModel.playerColors.value?.accent?.takeIf { playerColor && custom }

            val builder = DynamicColorsOptions.Builder()
            (customColor ?: color)?.let { builder.setContentBasedSource(it) }
            return builder.build()
        }

        const val BACK_ANIM = "back_anim"
        fun Context.getMainActivity() = if (getSettings().getBoolean(BACK_ANIM, false))
            Back::class.java else MainActivity::class.java
    }
}
