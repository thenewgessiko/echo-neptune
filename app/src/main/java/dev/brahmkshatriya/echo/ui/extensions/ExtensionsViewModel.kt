package dev.brahmkshatriya.echo.ui.extensions

import dev.brahmkshatriya.echo.AppDiagnostics
import dev.brahmkshatriya.echo.AppDiagnostics.Event as DevEvent
import android.os.SystemClock
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.Extension
import dev.brahmkshatriya.echo.common.MusicExtension
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.ImportType
import dev.brahmkshatriya.echo.common.models.Message
import dev.brahmkshatriya.echo.di.App
import dev.brahmkshatriya.echo.extensions.ExtensionLoader
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.getExtensionOrThrow
import dev.brahmkshatriya.echo.extensions.InstallationUtils.installApp
import dev.brahmkshatriya.echo.extensions.InstallationUtils.installFile
import dev.brahmkshatriya.echo.extensions.InstallationUtils.stageExtensionImport
import dev.brahmkshatriya.echo.extensions.InstallationUtils.uninstallApp
import dev.brahmkshatriya.echo.extensions.InstallationUtils.uninstallFile
import dev.brahmkshatriya.echo.extensions.db.models.ExtensionEntity
import dev.brahmkshatriya.echo.extensions.exceptions.AppException.Companion.toAppException
import dev.brahmkshatriya.echo.ui.extensions.ExtensionInstallerBottomSheet.Companion.createLinksDialog
import dev.brahmkshatriya.echo.ui.extensions.list.ExtensionListViewModel
import dev.brahmkshatriya.echo.utils.AppUpdater.downloadUpdate
import dev.brahmkshatriya.echo.utils.AppUpdater.getUpdateFileUrl
import dev.brahmkshatriya.echo.utils.CacheUtils.getFromCache
import dev.brahmkshatriya.echo.utils.CacheUtils.saveToCache
import dev.brahmkshatriya.echo.utils.ContextUtils.collect
import dev.brahmkshatriya.echo.utils.NeptuneGithubReleaseLookup
import dev.brahmkshatriya.echo.utils.NeptuneUpdatePreferences
import dev.brahmkshatriya.echo.ui.settings.update.NeptuneAppUpdateViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class ExtensionsViewModel(
    val extensionLoader: ExtensionLoader,
    val app: App
) : ExtensionListViewModel<MusicExtension>() {
    override val extensionsFlow = extensionLoader.music
    override val currentSelectionFlow = extensionLoader.current
    override fun onExtensionSelected(extension: MusicExtension) {
        extensionLoader.setupMusicExtension(extension, true)
    }

    private val extensionDao = extensionLoader.db.extensionDao()
    fun setExtensionEnabled(extensionType: ExtensionType, id: String, checked: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            extensionDao.setExtension(ExtensionEntity(id, extensionType, checked))
        }
    }

    fun changeExtension(id: String) {
        viewModelScope.launch {
            runCatching {
                val ext = extensionLoader.music.getExtensionOrThrow(id)
                extensionLoader.setupMusicExtension(ext, true)
            }.getOrElse {
                app.throwFlow.emit(it)
            }
        }
    }

    val lastSelectedManageExt = MutableStateFlow(0)
    val manageExtListFlow = extensionLoader.all.combine(lastSelectedManageExt) { _, last ->
        extensionLoader.getFlow(ExtensionType.entries[last]).value
    }

    fun moveExtensionItem(toPos: Int, fromPos: Int) {
        val type = ExtensionType.entries[lastSelectedManageExt.value]
        val flow = extensionLoader.priorityMap[type]!!
        val list = extensionLoader.getFlow(type).value.map { it.id }.toMutableList()
        list.add(toPos, list.removeAt(fromPos))
        flow.value = list
    }

    private val updateTime = 2L * 60L * 60L * 1000L
    private val extensionUpdateMutex = Mutex()
    private val mutableManualExtensionChecking = MutableStateFlow(false)
    val manualExtensionChecking = mutableManualExtensionChecking.asStateFlow()
    private fun shouldCheckForExtensionUpdates(): Boolean {
        if (!NeptuneUpdatePreferences.extensionsEnabled(app.context)) return false
        val last = app.context.getFromCache<Long>("last_extension_update_check") ?: 0L
        return System.currentTimeMillis() - last !in 0 until updateTime
    }

    private suspend fun message(msg: String) {
        app.messageFlow.emit(Message(msg))
    }

    private suspend fun rateLimitBanner(limited: NeptuneGithubReleaseLookup.RateLimited) {
        message(app.context.getString(
            R.string.neptune_github_rate_limited, limited.remainingMinutes().coerceAtLeast(1L)
        ))
    }

    // Compatibility for any existing app-level manual shortcut.
    fun update(activity: FragmentActivity, force: Boolean) {
        NeptuneAppUpdateViewModel.from(activity).check(force)
    }

    fun updateExtensions(force: Boolean) = viewModelScope.launch {
        if (installPromptFlow.value != null || manualImportMutex.isLocked) return@launch
        if (!force && !shouldCheckForExtensionUpdates()) return@launch
        if (force && mutableManualExtensionChecking.value) return@launch
        val manualStartedAt = SystemClock.elapsedRealtime()
        if (force) mutableManualExtensionChecking.value = true
        var locked = false
        try {
            // A manual request waits for an existing background/detail check
            // rather than being dropped. Repeated taps share the same request.
            if (force) {
                extensionUpdateMutex.lock()
                locked = true
            } else {
                locked = extensionUpdateMutex.tryLock()
                if (!locked) return@launch
            }
            // Bulk checks retain the native extension installer. In-app file
            // extensions are downloaded and replaced without an update modal.
            val extensions = withTimeoutOrNull(12_000L) {
                extensionLoader.all.first { list ->
                    list.any { it.metadata.importType != ImportType.BuiltIn }
                }
            } ?: extensionLoader.all.value
            if (extensions.none { it.metadata.importType != ImportType.BuiltIn }) {
                if (force) message(app.context.getString(R.string.neptune_extensions_no_updates_short))
                return@launch
            }
            var completed = true
            var updated = false
            var failed = false
            for (extension in extensions) {
                if (manualImportMutex.isLocked || installPromptFlow.value != null ||
                    (!force && !NeptuneUpdatePreferences.extensionsEnabled(app.context))) {
                    completed = false
                    break
                }
                when (updateExt(extension, forceNetwork = force)) {
                    ExtensionUpdateResult.CURRENT -> Unit
                    ExtensionUpdateResult.UPDATED -> updated = true
                    ExtensionUpdateResult.FAILED -> failed = true
                }
            }
            if (failed) AppDiagnostics.record(DevEvent.EXT_UPDATE_FAILED, SystemClock.elapsedRealtime() - manualStartedAt)
            if (completed && !failed && !manualImportMutex.isLocked && installPromptFlow.value == null) {
                AppDiagnostics.record(if (updated) DevEvent.EXT_UPDATED else DevEvent.EXT_CHECKED, SystemClock.elapsedRealtime() - manualStartedAt)
                app.context.saveToCache("last_extension_update_check", System.currentTimeMillis())
                if (force) {
                    // Show the actual request's indicator long enough to avoid
                    // a one-frame flash on very fast successful checks.
                    val remaining = 350L - (SystemClock.elapsedRealtime() - manualStartedAt)
                    if (remaining > 0) delay(remaining)
                    message(app.context.getString(
                        if (updated) R.string.neptune_extension_checked else R.string.neptune_extensions_no_updates_short
                    ))
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (limited: NeptuneGithubReleaseLookup.RateLimited) {
            // Stop the complete batch as soon as the shared quota is exhausted.
            AppDiagnostics.record(DevEvent.RATE_LIMIT, SystemClock.elapsedRealtime() - manualStartedAt)
            // Startup checks stay silent; manual checks get a single banner.
            if (force) rateLimitBanner(limited)
        } catch (error: Exception) {
            AppDiagnostics.record(DevEvent.EXT_UPDATE_FAILED, SystemClock.elapsedRealtime() - manualStartedAt)
            app.throwFlow.emit(error)
        } finally {
            if (locked) extensionUpdateMutex.unlock()
            if (force) mutableManualExtensionChecking.value = false
        }
    }

    data class PromptResult(
        val file: File,
        val accepted: Boolean,
        val type: ImportType,
        val id: String,
        val supportedLinks: List<String>
    )

    data class InstallPrompt(val requestId: String, val file: File)

    // One outstanding confirmation at a time. State is retained until an
    // explicit answer, even when the activity has not reached RESUMED yet.
    private val manualImportMutex = Mutex()
    private val pendingPrompt = MutableStateFlow<InstallPrompt?>(null)
    val installPromptFlow = pendingPrompt.asStateFlow()
    private var promptReply: CompletableDeferred<PromptResult>? = null
    val installFileFlow = MutableSharedFlow<File>()
    val installedFlow = MutableSharedFlow<Pair<File, Result<Unit>>>()
    val linksDialogFlow = MutableSharedFlow<Pair<File, List<String>>>()

    private suspend fun install(id: String, type: ImportType, file: File): Result<Unit> {
        return if (type == ImportType.App) awaitInstallation(file)
        else runCatching { installFile(app.context, extensionLoader.fileIgnoreFlow, id, file) }
    }

    private suspend fun awaitInstallation(file: File): Result<Unit> = coroutineScope {
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            installedFlow.first { it.first == file }.second
        }
        installFileFlow.emit(file)
        result.await()
    }

    fun promptDismissed(
        requestId: String, file: File, accepted: Boolean, type: ImportType,
        id: String, supportedLinks: List<String>
    ) {
        val pending = pendingPrompt.value ?: return
        if (pending.requestId != requestId || pending.file != file) return
        // Only a valid, explicit Install action may approve this request.
        promptReply?.complete(PromptResult(file, accepted && id.isNotBlank(), type, id, supportedLinks))
    }

    private enum class ExtensionUpdateResult { CURRENT, UPDATED, FAILED }

    private suspend fun updateExt(
        ext: Extension<*>, show: Boolean = false, forceNetwork: Boolean = false
    ): ExtensionUpdateResult {
        return try {
            val file = getExtensionUpdate(ext, show, forceNetwork) ?: return ExtensionUpdateResult.CURRENT
            // Serialize the short install phase with explicit .eapk imports, not
            // the HTTP request. A pending manual import always takes precedence.
            val locked = manualImportMutex.tryLock()
            try {
                if (!locked || installPromptFlow.value != null) return ExtensionUpdateResult.FAILED
                install(ext.id, ext.metadata.importType, file).getOrThrow()
                if (show) message(app.context.getString(R.string.extension_updated_successfully, ext.name))
                ExtensionUpdateResult.UPDATED
            } finally {
                if (locked) manualImportMutex.unlock()
                file.delete()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            NeptuneGithubReleaseLookup.rateLimitIn(error)?.let { throw it }
            app.throwFlow.emit(error)
            ExtensionUpdateResult.FAILED
        }
    }

    // Preserve the per-extension manual control on its details screen.
    fun update(extension: Extension<*>) = viewModelScope.launch {
        if (manualImportMutex.isLocked || installPromptFlow.value != null) return@launch
        try {
            extensionUpdateMutex.withLock { updateExt(extension, show = true, forceNetwork = true) }
        } catch (limited: NeptuneGithubReleaseLookup.RateLimited) {
            rateLimitBanner(limited)
        }
    }

    fun installWithPrompt(files: List<File>) = viewModelScope.launch {
        // Stage explicitly chosen files separately from download caches.
        val protectedFiles = mutableListOf<File>()
        for (file in files.distinct()) {
            try {
                protectedFiles.add(withContext(Dispatchers.IO) { app.context.stageExtensionImport(file) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                app.throwFlow.emit(failure)
            }
        }

        manualImportMutex.withLock {
            for (file in protectedFiles) {
                val request = InstallPrompt(UUID.randomUUID().toString(), file)
                val response = CompletableDeferred<PromptResult>()
                promptReply = response
                pendingPrompt.value = request
                val result = try {
                    response.await()
                } finally {
                    pendingPrompt.value = null
                    promptReply = null
                }

                if (!result.accepted) {
                    withContext(Dispatchers.IO) { file.delete() }
                    continue
                }
                // Neither a dismissal, invalid manifest, nor a missing dialog
                // can reach this path. The installer answers after its exit.
                val installed = install(result.id, result.type, result.file)
                if (installed.isFailure) {
                    app.throwFlow.emit(installed.exceptionOrNull()!!)
                    withContext(Dispatchers.IO) { file.delete() }
                    continue
                }
                message(app.context.getString(R.string.extension_installed_successfully))
                if (result.type == ImportType.App)
                    linksDialogFlow.emit(file to result.supportedLinks)
            }
        }
    }

    fun uninstall(activity: FragmentActivity, extension: Extension<*>) = viewModelScope.launch {
        val fileResult = runCatching {
            uninstallFile(extensionLoader.fileIgnoreFlow, extension.metadata.path)
        }.exceptionOrNull()
        val appResult = runCatching {
            uninstallApp(activity, extension.metadata.path)
        }.exceptionOrNull()
        val result = if (extension.metadata.importType == ImportType.App) appResult else fileResult
        if (result == null) message(app.context.getString(R.string.extension_uninstalled_successfully))
        else app.throwFlow.emit(result)
    }

    companion object {
        fun FragmentActivity.configureExtensionsUpdater(checkOnStart: Boolean = true) {
            val viewModel by viewModel<ExtensionsViewModel>()
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    viewModel.installPromptFlow.collect { prompt ->
                        if (prompt != null && !supportFragmentManager.isStateSaved) {
                            val tag = ExtensionInstallerBottomSheet.tag(prompt.requestId)
                            if (supportFragmentManager.findFragmentByTag(tag) == null)
                                ExtensionInstallerBottomSheet.newInstance(prompt)
                                    .show(supportFragmentManager, tag)
                        }
                    }
                }
            }
            collect(viewModel.linksDialogFlow) {
                createLinksDialog(it.first, it.second)
            }

            val startup = checkOnStart && viewModel.installPromptFlow.value == null
            NeptuneAppUpdateViewModel.configure(this, startup, viewModel.installPromptFlow) { msg ->
                viewModel.message(msg)
            }
            var currentFile: File? = null
            collect(viewModel.installFileFlow) {
                currentFile = it
                viewModel.installedFlow.emit(it to runCatching { installApp(this, it) })
            }
            if (startup) viewModel.updateExtensions(false)
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    val file = currentFile ?: return
                    viewModel.run {
                        viewModelScope.launch {
                            installedFlow.emit(
                                file to Result.failure(CancellationException())
                            )
                        }
                    }
                }
            })
        }
    }

    private val client = OkHttpClient()
    private suspend fun getExtensionUpdate(
        extension: Extension<*>,
        show: Boolean = false,
        forceNetwork: Boolean = false
    ): File? {
        val currentVersion = extension.version
        val updateUrl = extension.metadata.updateUrl ?: return null
        val url = runCatching {
            getUpdateFileUrl(currentVersion, updateUrl, client, app.context, forceNetwork).getOrThrow()
        }.getOrElse {
            if (it is CancellationException) throw it
            NeptuneGithubReleaseLookup.rateLimitIn(it)?.let { limited -> throw limited }
            throw it.toAppException(extension)
        }
        if (url == null) {
            if (show) message(
                app.context.getString(R.string.no_update_available_for_x, extension.name)
            )
            return null
        }
        if (show) message(app.context.getString(R.string.downloading_update_for_x, extension.name))
        val file = runCatching {
            downloadUpdate(app.context, url, client).getOrThrow()
        }.getOrElse {
            if (it is CancellationException) throw it
            throw it.toAppException(extension)
        }
        return file
    }

}