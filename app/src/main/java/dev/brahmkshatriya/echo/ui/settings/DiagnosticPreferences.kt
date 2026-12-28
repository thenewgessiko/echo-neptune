package dev.brahmkshatriya.echo.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import dev.brahmkshatriya.echo.AppDiagnostics
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.extensions.ExtensionLoader
import dev.brahmkshatriya.echo.utils.PermsUtils.registerActivityResultLauncher
import dev.brahmkshatriya.echo.utils.ui.prefs.NeptuneSwitchPreference
import dev.brahmkshatriya.echo.utils.ui.prefs.TransitionPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

private enum class Action { VIEW, COPY, EXPORT }

internal fun PreferenceFragmentCompat.installDiagnostics(group: PreferenceCategory) {
    val ctx = group.context
    val loader by inject<ExtensionLoader>()
    val toggle = NeptuneSwitchPreference(ctx).apply {
        key = "neptune_diag_mode"
        isPersistent = false
        isIconSpaceReserved = false
        layoutResource = R.layout.preference_switch
        setTitle(R.string.nd_mode)
        setSummary(R.string.nd_summary)
        isChecked = AppDiagnostics.enabled
        group.addPreference(this)
    }
    fun row(id: String, label: Int, runAction: () -> Unit) = TransitionPreference(ctx).apply {
        key = "neptune_diag_$id"
        isPersistent = false
        layoutResource = R.layout.preference
        isIconSpaceReserved = false
        setTitle(label)
        isEnabled = AppDiagnostics.enabled
        setOnPreferenceClickListener {
            if (AppDiagnostics.enabled) runAction()
            true
        }
        group.addPreference(this)
    }
    fun notifyUser(label: Int) = Toast.makeText(ctx, label, Toast.LENGTH_SHORT).show()
    val reportTag = "neptune_diag_view"
    var opening = false
    fun request(action: Action, token: Long, destination: Uri? = null) {
        fun valid() = AppDiagnostics.enabled && AppDiagnostics.generation == token
        if (!valid() || view == null) return
        if (action == Action.VIEW) {
            if (opening || childFragmentManager.findFragmentByTag(reportTag) != null) return
            opening = true
        }
        val app = ctx.applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val audio = AppDiagnostics.playback(app)
                val report = withContext(Dispatchers.IO) { AppDiagnostics.report(app, loader, audio) }
                if (!valid()) return@launch
                when (action) {
                    Action.VIEW -> {
                        val manager = childFragmentManager
                        if (!isResumed || manager.isStateSaved ||
                            manager.findFragmentByTag(reportTag) != null) return@launch
                        val source = view?.findViewById<android.view.View>(reportTag.hashCode())
                        DiagnosticReportDialog().apply { prepare(report, source) }
                            .showNow(manager, reportTag)
                    }
                    Action.COPY -> {
                        val clipboard = checkNotNull(app.getSystemService(ClipboardManager::class.java))
                        clipboard.setPrimaryClip(ClipData.newPlainText("Echo Neptune diagnostics", report))
                        notifyUser(R.string.nd_copied)
                    }
                    Action.EXPORT -> {
                        withContext(Dispatchers.IO) {
                            saveReport(app, report, destination, ::valid)
                        }
                        if (valid()) notifyUser(if (destination == null) R.string.nd_saved else R.string.nd_done)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (valid()) notifyUser(R.string.nd_failed)
            } finally {
                if (action == Action.VIEW) opening = false
            }
        }
    }
    val commands = listOf(
        row("view", R.string.nd_report) { request(Action.VIEW, AppDiagnostics.generation) },
        row("copy", R.string.nd_copy) { request(Action.COPY, AppDiagnostics.generation) },
        row("export", R.string.nd_export) {
            val token = AppDiagnostics.generation
            if (Build.VERSION.SDK_INT >= 29) request(Action.EXPORT, token)
            else {
                val contract = ActivityResultContracts.CreateDocument("text/plain")
                requireActivity().registerActivityResultLauncher(contract) { uri ->
                    if (uri != null && isAdded) request(Action.EXPORT, token, uri)
                }.launch("Echo-Neptune-Diagnostics.txt")
            }
        },
        row("reset", R.string.nd_reset) {
            AppDiagnostics.configure(ctx, true)
            notifyUser(R.string.nd_reset_done)
        }
    )
    toggle.setOnPreferenceChangeListener { _, newValue ->
        val active = newValue == true
        AppDiagnostics.configure(ctx, active)
        commands.forEach { it.isEnabled = active }
        true
    }
}

private fun saveReport(c: Context, report: String, destination: Uri?, valid: () -> Boolean) {
    val resolver = c.contentResolver
    fun write(uri: Uri) {
        check(valid())
        checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { it.write(report) }
    }
    if (!valid()) return
    if (destination != null) return write(destination)
    check(Build.VERSION.SDK_INT >= 29)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "Echo-Neptune-${System.currentTimeMillis()}.txt")
        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Neptune-Diagnostics")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var published = false
    try {
        write(uri)
        check(valid())
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) == 1)
        published = true
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}
