package dev.brahmkshatriya.echo.ui.settings.update

import dev.brahmkshatriya.echo.AppDiagnostics
import dev.brahmkshatriya.echo.AppDiagnostics.Event as DevEvent
import android.app.Application
import android.os.SystemClock
import android.content.Context
import android.widget.Toast
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.BuildConfig
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.extensions.InstallationUtils.installApp
import dev.brahmkshatriya.echo.utils.NeptuneGithubReleaseLookup
import dev.brahmkshatriya.echo.utils.NeptuneStableUpdater
import dev.brahmkshatriya.echo.utils.NeptuneUpdatePreferences
import java.io.File
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class NeptuneAppUpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val preferences = context.getSharedPreferences("neptune_update_state", Context.MODE_PRIVATE)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class Current(val latest: String?) : State
        data object Unsupported : State
        data class Failed(val detail: String) : State
        data class Available(
            val release: NeptuneStableUpdater.Release,
            val downloading: Boolean = false,
            val file: File? = null,
            val error: String? = null
        ) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state = mutableState.asStateFlow()
    private val mutableVisible = MutableStateFlow(false)
    private val visible = mutableVisible.asStateFlow()
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var manualRequested = false
    private var manualStartedAt = 0L
    private val mutableManualChecking = MutableStateFlow(false)
    val manualChecking = mutableManualChecking.asStateFlow()
    private var updateAnchor: WeakReference<View>? = null
    private val banners = Channel<String>(Channel.BUFFERED)

    private fun banner(message: String) {
        banners.trySend(message)
    }

    fun hide() { mutableVisible.value = false }

    fun check(manual: Boolean, anchor: View? = null) {
        if (!manual && !NeptuneUpdatePreferences.appEnabled(context)) return
        if (!NeptuneStableUpdater.supported(context)) {
            if (manual) banner(context.getString(R.string.neptune_update_unsupported))
            return
        }
        if (manual) updateAnchor = anchor?.let { WeakReference(it) }
        if (downloadJob?.isActive == true) {
            if (manual && state.value is State.Available) mutableVisible.value = true
            return
        }
        if (manual) {
            if (!manualRequested) manualStartedAt = SystemClock.elapsedRealtime()
            manualRequested = true
            mutableManualChecking.value = true
        }
        if (checkJob?.isActive == true) return
        val lastCheck = preferences.getLong("last_app_update_check", 0L)
        if (!manual && System.currentTimeMillis() - lastCheck in 0 until CHECK_INTERVAL) return
        if (!manual) updateAnchor = null
        mutableVisible.value = false
        mutableState.value = State.Checking
        val diagnosticStart = SystemClock.elapsedRealtime()
        checkJob = viewModelScope.launch {
            try {
                val repo = context.getString(R.string.app_github_repo)
                val startedManually = manualRequested
                var latest = NeptuneStableUpdater.fetchLatest(
                    repo, context = context, forceNetwork = startedManually
                )
                // If a manual tap joined a background lookup, obtain fresh
                // metadata rather than reporting a potentially cached result.
                if (!startedManually && manualRequested) {
                    latest = NeptuneStableUpdater.fetchLatest(
                        repo, context = context, forceNetwork = true
                    )
                }
                // A short visual minimum prevents a successful fast request
                // from flashing the inline indicator for a single frame.
                if (manualRequested) {
                    val remaining = 350L - (SystemClock.elapsedRealtime() - manualStartedAt)
                    if (remaining > 0) delay(remaining)
                }
                if (latest == null || !NeptuneStableUpdater.isNewer(latest.tag, BuildConfig.VERSION_NAME)) {
                    mutableState.value = State.Current(latest?.tag)
                    AppDiagnostics.record(DevEvent.APP_CURRENT, SystemClock.elapsedRealtime() - diagnosticStart)
                    if (manualRequested) banner(context.getString(R.string.neptune_app_no_updates_short))
                } else {
                    val file = NeptuneStableUpdater.cached(context, latest)
                    mutableState.value = State.Available(latest, file = file)
                    AppDiagnostics.record(DevEvent.APP_AVAILABLE, SystemClock.elapsedRealtime() - diagnosticStart)
                    // Only a newer published stable release may open the modal.
                    mutableVisible.value = true
                    if (file == null && NeptuneUpdatePreferences.appEnabled(context)) download()
                }
                preferences.edit().putLong("last_app_update_check", System.currentTimeMillis()).apply()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                mutableState.value = State.Failed(error.message.orEmpty())
                AppDiagnostics.record(DevEvent.APP_UPDATE_FAILED, SystemClock.elapsedRealtime() - diagnosticStart)
                if (manualRequested) {
                    val limited = NeptuneGithubReleaseLookup.rateLimitIn(error)
                    banner(if (limited != null) context.getString(
                        R.string.neptune_github_rate_limited, limited.remainingMinutes().coerceAtLeast(1L)
                    ) else context.getString(R.string.neptune_update_failed_summary))
                }
                // Automatic failures remain silent and can be retried on next startup.
                preferences.edit().remove("last_app_update_check").apply()
            } finally {
                manualRequested = false
                mutableManualChecking.value = false
            }
        }
    }

    fun download() {
        val available = state.value as? State.Available ?: return
        if (downloadJob?.isActive == true || available.file != null) return
        mutableState.value = available.copy(downloading = true, error = null)
        downloadJob = viewModelScope.launch {
            try {
                val file = NeptuneStableUpdater.download(context, available.release)
                mutableState.value = available.copy(file = file)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                mutableState.value = available.copy(error = error.message.orEmpty())
                preferences.edit().remove("last_app_update_check").apply()
            }
        }
    }

    fun install(activity: FragmentActivity) {
        val available = state.value as? State.Available ?: return
        val file = available.file ?: return
        if (!file.isFile) {
            mutableState.value = available.copy(file = null, error = context.getString(R.string.neptune_update_missing))
            mutableVisible.value = true
            return
        }
        activity.lifecycleScope.launch {
            try {
                installApp(activity, file)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A user cancellation is not a request to uninstall or redownload.
                Toast.makeText(activity, R.string.neptune_update_install_incomplete, Toast.LENGTH_LONG).show()
            } finally {
                preferences.edit().remove("last_app_update_check").apply()
            }
        }
    }

    companion object {
        private const val CHECK_INTERVAL = 2L * 60L * 60L * 1000L
        internal const val DIALOG_TAG = "neptune_stable_update_dialog"

        fun from(activity: FragmentActivity): NeptuneAppUpdateViewModel =
            ViewModelProvider(activity)[NeptuneAppUpdateViewModel::class.java]

        fun configure(
            activity: FragmentActivity,
            checkOnStart: Boolean,
            importPrompt: StateFlow<*>,
            onBanner: suspend (String) -> Unit
        ) {
            val model = from(activity)
            activity.lifecycleScope.launch {
                activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    model.banners.receiveAsFlow().collect { onBanner(it) }
                }
            }
            activity.lifecycleScope.launch {
                activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    combine(model.visible, importPrompt) { show, pending -> show && pending == null }
                        .collect { show ->
                            val manager = activity.supportFragmentManager
                            if (show && model.state.value is State.Available &&
                                !manager.isStateSaved && manager.findFragmentByTag(DIALOG_TAG) == null) {
                                NeptuneAppUpdateDialog().apply { setAnchor(model.updateAnchor?.get()) }
                                    .show(manager, DIALOG_TAG)
                            }
                        }
                }
            }
            if (checkOnStart) model.check(false)
        }
    }
}
