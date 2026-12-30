package dev.brahmkshatriya.echo.ui.settings

import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.provider.Settings
import androidx.preference.PreferenceCategory
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.PreferenceFragmentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import dev.brahmkshatriya.echo.utils.ui.prefs.NeptuneUpdateCheckPreference
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.common.FragmentUtils
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toResourceImageHolder
import dev.brahmkshatriya.echo.ui.extensions.ExtensionsViewModel
import dev.brahmkshatriya.echo.utils.ContextUtils.SETTINGS_NAME
import dev.brahmkshatriya.echo.utils.PermsUtils.registerActivityResultLauncher
import dev.brahmkshatriya.echo.utils.exportSettings
import dev.brahmkshatriya.echo.utils.importSettings
import dev.brahmkshatriya.echo.utils.ui.prefs.NeptuneSwitchPreference
import dev.brahmkshatriya.echo.utils.NeptuneUpdatePreferences
import dev.brahmkshatriya.echo.ui.settings.update.NeptuneAppUpdateViewModel
import dev.brahmkshatriya.echo.utils.ui.prefs.TransitionPreference
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class SettingsOtherFragment : BaseSettingsFragment() {
    override val title get() = getString(R.string.other_settings)
    override val icon get() = R.drawable.ic_more_horiz.toResourceImageHolder()
    override val creator = { OtherPreference() }

    class OtherPreference : PreferenceFragmentCompat() {

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            configure()
            val appUpdates = NeptuneAppUpdateViewModel.from(requireActivity())
            val extensions by activityViewModel<ExtensionsViewModel>()
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        appUpdates.manualChecking.collect { checking ->
                            findPreference<NeptuneUpdateCheckPreference>("neptune_check_app_update")
                                ?.setChecking(checking)
                        }
                    }
                    launch {
                        extensions.manualExtensionChecking.collect { checking ->
                            findPreference<NeptuneUpdateCheckPreference>("neptune_check_extension_update")
                                ?.setChecking(checking)
                        }
                    }
                }
            }
        }

        override fun onResume() {
            super.onResume()
            FragmentUtils.LinkProvider.entries.forEach(::updateLinkSummary)
        }

        private fun updateLinkSummary(provider: FragmentUtils.LinkProvider) {
            val pref = findPreference<TransitionPreference>(provider.preferenceKey) ?: return
            if (android.os.Build.VERSION.SDK_INT < 31) {
                pref.summary = getString(R.string.neptune_links_legacy)
                return
            }
            val context = requireContext()
            val state = runCatching {
                context.getSystemService(DomainVerificationManager::class.java)
                    ?.getDomainVerificationUserState(context.packageName)
            }.getOrNull()
            if (state == null) {
                pref.summary = getString(R.string.neptune_links_unknown, provider.label)
                return
            }
            val enabled = state.hostToStateMap.filter { (_, value) ->
                state.isLinkHandlingAllowed &&
                    (value == DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                        value == DomainVerificationUserState.DOMAIN_STATE_VERIFIED)
            }.keys.intersect(provider.hosts)
            pref.summary = getString(
                if (provider.primaryHost in enabled) R.string.neptune_links_active
                else R.string.neptune_links_inactive,
                enabled.size, provider.hosts.size, provider.label, provider.primaryHost
            )
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val context = preferenceManager.context
            preferenceManager.sharedPreferencesName = SETTINGS_NAME
            preferenceManager.sharedPreferencesMode = Context.MODE_PRIVATE
            val screen = preferenceManager.createPreferenceScreen(context)
            preferenceScreen = screen

            fun category(id: String, label: Int) = PreferenceCategory(context).apply {
                key = id
                title = getString(label)
                isIconSpaceReserved = false
                layoutResource = R.layout.preference_category
                screen.addPreference(this)
            }
            val links = category("neptune_link_settings", R.string.neptune_links_category)
            FragmentUtils.LinkProvider.entries.forEach { provider ->
                TransitionPreference(context).apply {
                    key = provider.preferenceKey
                    title = getString(provider.titleRes)
                    summary = getString(R.string.neptune_links_unknown, provider.label)
                    layoutResource = R.layout.preference
                    isIconSpaceReserved = false
                    links.addPreference(this)
                    setOnPreferenceClickListener {
                        val uri = Uri.parse("package:" + context.packageName)
                        val action = if (android.os.Build.VERSION.SDK_INT >= 31)
                            Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS
                        else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                        runCatching { startActivity(Intent(action, uri)) }
                            .recoverCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) }
                            .onFailure {
                                android.widget.Toast.makeText(context,
                                    context.getString(R.string.neptune_links_unknown, provider.label),
                                    android.widget.Toast.LENGTH_LONG).show()
                            }
                        true
                    }
                }
            }

            val appUpdates = category("neptune_updates", R.string.neptune_app_updates)
            val extensionUpdates = category("neptune_extension_updates", R.string.neptune_extension_updates)
            installDiagnostics(category("neptune_developer", R.string.nd_developer))
            val transfer = category("neptune_transfer", R.string.neptune_transfer)

            NeptuneSwitchPreference(context).apply {
                key = NeptuneUpdatePreferences.AUTO_APP
                title = getString(R.string.neptune_app_auto_update)
                summary = getString(R.string.neptune_app_auto_update_summary)
                layoutResource = R.layout.preference_switch
                isIconSpaceReserved = false
                setDefaultValue(NeptuneUpdatePreferences.appEnabled(context))
                appUpdates.addPreference(this)
            }
            NeptuneUpdateCheckPreference(context).apply {
                key = "neptune_check_app_update"
                title = getString(R.string.neptune_check_app_update)
                summary = getString(R.string.neptune_check_app_update_summary)
                isIconSpaceReserved = false
                appUpdates.addPreference(this)
                setOnPreferenceClickListener {
                    NeptuneAppUpdateViewModel.from(requireActivity()).check(
                        true, view?.findViewById<View>("neptune_check_app_update".hashCode())
                    )
                    true
                }
            }
            NeptuneSwitchPreference(context).apply {
                key = NeptuneUpdatePreferences.AUTO_EXTENSIONS
                title = getString(R.string.neptune_extension_auto_update)
                summary = getString(R.string.neptune_extension_auto_update_summary)
                layoutResource = R.layout.preference_switch
                isIconSpaceReserved = false
                setDefaultValue(NeptuneUpdatePreferences.extensionsEnabled(context))
                extensionUpdates.addPreference(this)
            }
            NeptuneUpdateCheckPreference(context).apply {
                key = "neptune_check_extension_update"
                title = getString(R.string.neptune_check_extension_update)
                summary = getString(R.string.neptune_check_extension_update_summary)
                isIconSpaceReserved = false
                extensionUpdates.addPreference(this)
                setOnPreferenceClickListener {
                    val viewModel by activityViewModel<ExtensionsViewModel>()
                    viewModel.updateExtensions(true)
                    true
                }
            }

            TransitionPreference(context).apply {
                key = "export"
                title = getString(R.string.export_settings)
                summary = getString(R.string.export_settings_summary)
                layoutResource = R.layout.preference
                isIconSpaceReserved = false
                transfer.addPreference(this)
                setOnPreferenceClickListener {
                    val contract = ActivityResultContracts.CreateDocument("application/json")
                    requireActivity().registerActivityResultLauncher(contract) { uri ->
                        uri?.let { context.exportSettings(it) }
                    }.launch("echo-settings.json")
                    true
                }
            }

            TransitionPreference(context).apply {
                key = "import"
                title = getString(R.string.import_settings)
                summary = getString(R.string.import_settings_summary)
                layoutResource = R.layout.preference
                isIconSpaceReserved = false
                transfer.addPreference(this)
                setOnPreferenceClickListener {
                    val contract = ActivityResultContracts.OpenDocument()
                    requireActivity().registerActivityResultLauncher(contract) {
                        it?.let {
                            context.importSettings(it)
                            requireActivity().recreate()
                        }
                    }.launch(arrayOf("application/json"))
                    true
                }
            }
        }
    }
}
