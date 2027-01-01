package dev.brahmkshatriya.echo.ui.settings

import android.os.Build.BRAND
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion
import android.os.Build.DEVICE
import android.os.Build.VERSION.CODENAME
import android.os.Build.VERSION.RELEASE
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.view.View
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.brahmkshatriya.echo.MainApplication.Companion.getCurrentLanguage
import dev.brahmkshatriya.echo.MainApplication.Companion.languages
import dev.brahmkshatriya.echo.MainApplication.Companion.setCurrentLanguage
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.databinding.DialogSettingsBinding
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toEntity
import dev.brahmkshatriya.echo.ui.common.FragmentUtils.openFragment
import dev.brahmkshatriya.echo.ui.download.DownloadFragment
import dev.brahmkshatriya.echo.ui.download.DownloadViewModel
import dev.brahmkshatriya.echo.ui.extensions.ExtensionInfoFragment
import dev.brahmkshatriya.echo.ui.extensions.ExtensionInfoFragment.Companion.openLink
import dev.brahmkshatriya.echo.ui.settings.update.NeptuneAppUpdateViewModel
import dev.brahmkshatriya.echo.ui.extensions.add.ExtensionsAddBottomSheet
import dev.brahmkshatriya.echo.ui.extensions.list.ExtensionsListBottomSheet
import dev.brahmkshatriya.echo.ui.extensions.login.LoginUserListBottomSheet
import dev.brahmkshatriya.echo.ui.extensions.login.LoginUserListViewModel
import dev.brahmkshatriya.echo.ui.extensions.manage.ManageExtensionsFragment
import dev.brahmkshatriya.echo.ui.main.HeaderAdapter.Companion.loadBigIcon
import dev.brahmkshatriya.echo.ui.main.HeaderAdapter.Companion.setLoopedLongClick
import dev.brahmkshatriya.echo.utils.ContextUtils.appVersion
import dev.brahmkshatriya.echo.utils.ContextUtils.copyToClipboard
import dev.brahmkshatriya.echo.utils.ContextUtils.getArch
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class SettingsBottomSheet : NeptuneAnchoredDialogFragment() {
    private val viewModel by activityViewModel<LoginUserListViewModel>()
    private val downloadVM by activityViewModel<DownloadViewModel>()

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View =
        DialogSettingsBinding.inflate(inflater, parent, false).root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = DialogSettingsBinding.bind(requireNotNull(panelContent))

        binding.closeButton.pressMotion()
        binding.closeButton.setOnClickListener { dismiss() }
        binding.logoImage.apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.BLACK)
            }
            clipToOutline = true
            pressMotion()
            setOnClickListener { }
        }

        binding.player.setOnClickListener {
            val origin = NeptunePageMotion.captureActivation(it)
            dismissThen { requireActivity().openFragment<SettingsPlayerFragment>(activation = origin) }
        }

        binding.lookAndFeel.setOnClickListener {
            val origin = NeptunePageMotion.captureActivation(it)
            dismissThen { requireActivity().openFragment<SettingsLookFragment>(activation = origin) }
        }

        binding.other.setOnClickListener {
            val origin = NeptunePageMotion.captureActivation(it)
            dismissThen { requireActivity().openFragment<SettingsOtherFragment>(activation = origin) }
        }

        binding.downloads.setOnClickListener {
            val origin = NeptunePageMotion.captureActivation(it)
            dismissThen { requireActivity().openFragment<DownloadFragment>(activation = origin) }
        }

        observe(downloadVM.downloadExtensions) { extensions ->
            val extension = extensions?.firstOrNull()
            binding.downloadSettings.isEnabled = extension != null
            binding.downloadSettings.setOnClickListener {
                extension ?: return@setOnClickListener
                val origin = NeptunePageMotion.captureActivation(it)
                dismissThen {
                    requireActivity().openFragment<ExtensionInfoFragment>(
                        bundle = ExtensionInfoFragment.getBundle(extension), activation = origin
                    )
                }
            }
        }

        binding.manageExtension.setOnClickListener {
            val origin = NeptunePageMotion.captureActivation(it)
            dismissThen { requireActivity().openFragment<ManageExtensionsFragment>(activation = origin) }
        }

        binding.addExtension.setOnClickListener {
            val manager = parentFragmentManager
            dismissThen { ExtensionsAddBottomSheet.open(manager) }
        }

        val settings = requireContext().getSettings()
        val language = getCurrentLanguage(settings)
        val languages = mapOf("system" to getString(R.string.system)) + languages
        val langList = languages.entries.toList()
        binding.language.run {
            text = getString(R.string.language_x, languages[language])
            setOnClickListener {
                dismissThen {
                    MaterialAlertDialogBuilder(context)
                        .setSingleChoiceItems(
                            langList.map { it.value }.toTypedArray(),
                            langList.indexOfFirst { it.key == language }
                        ) { dialog, which ->
                            setCurrentLanguage(settings, langList[which].key)
                            dialog.dismiss()
                        }
                        .setNegativeButton(R.string.cancel) { dialog, _ -> dialog.dismiss() }
                        .setTitle(getString(R.string.select_language))
                        .create()
                        .show()
                }
            }
        }

        binding.wiki.setOnClickListener {
            dismissThen { requireActivity().openLink("https://wotaku.wiki/guides/music/echo") }
        }

        val repo = getString(R.string.app_github_repo)
        binding.contributors.setOnClickListener {
            dismissThen { requireActivity().openLink("https://github.com/$repo/graphs/contributors") }
        }

        val followProject = View.OnClickListener {
            dismissThen { requireActivity().openLink(getString(R.string.neptune_telegram_url)) }
        }

        binding.discord.setOnClickListener {
            dismissThen { requireActivity().openLink("https://discord.gg/J3WvbBUU8Z") }
        }

        binding.github.setOnClickListener {
            dismissThen { requireActivity().openLink("https://github.com/$repo") }
        }

        binding.followNeptune.setOnClickListener(followProject)
        binding.telegram.setOnClickListener(followProject)

        binding.version.run {
            val version = appVersion()
            text = version
            setOnClickListener {
                val info = buildString {
                    appendLine("Echo Version: $version")
                    appendLine("Device: $BRAND $DEVICE")
                    appendLine("Architecture: ${getArch()}")
                    appendLine("OS Version: $CODENAME $RELEASE ($SDK_INT)")
                }
                context.copyToClipboard(getString(R.string.version), info)
            }
            setOnLongClickListener {
                val activity = requireActivity()
                dismissThen { NeptuneAppUpdateViewModel.from(activity).check(true) }
                true
            }
        }

        binding.shivam.setOnClickListener {
            dismissThen { requireActivity().openLink("https://github.com/brahmkshatriya") }
        }

        binding.extensionsCont.setOnClickListener {
            dismissThen {
                ExtensionsListBottomSheet.newInstance(ExtensionType.MUSIC)
                    .show(parentFragmentManager, null)
            }
        }

        observe(viewModel.extensionLoader.current) { ext ->
            viewModel.currentExtension.value = ext
            binding.currentExtensionSettings.setOnClickListener {
                ext ?: return@setOnClickListener
                val origin = NeptunePageMotion.captureActivation(it)
                dismissThen {
                    requireActivity().openFragment<ExtensionInfoFragment>(
                        bundle = ExtensionInfoFragment.getBundle(ext), activation = origin
                    )
                }
            }
            binding.extensions.loadBigIcon(ext?.metadata?.icon, R.drawable.ic_extension_32dp)
            binding.extensionsCont.setLoopedLongClick(
                viewModel.extensionLoader.music.value.filter { it.isEnabled },
                { viewModel.extensionLoader.current.value }
            ) {
                viewModel.extensionLoader.setupMusicExtension(it, true)
            }
        }

        fun openAccountSelector(anchor: View) {
            val manager = parentFragmentManager
            val selector = LoginUserListBottomSheet.newInstance(anchor)
            dismissThen { selector.show(manager, null) }
        }
        binding.currentAccountName.setOnClickListener { openAccountSelector(it) }
        binding.accountsCont.setOnClickListener { openAccountSelector(it) }
        observe(viewModel.allUsersWithClient) { (ext, isLoginClient, all) ->
            binding.currentExtensionName.run {
                isVisible = !isLoginClient
                text = ext?.metadata?.name ?: getString(R.string.extensions)
                setOnClickListener { binding.extensionsCont.performClick() }
            }
            binding.currentAccountName.run {
                isVisible = isLoginClient
                text = viewModel.currentUser.value?.name ?: getString(R.string.no_account)
                setLoopedLongClick(all, { all.find { it.second } }) {
                    ext ?: return@setLoopedLongClick
                    viewModel.setLoginUser(it.first.toEntity(ext.type, ext.id))
                }
            }
            binding.accounts.loadBigIcon(
                viewModel.currentUser.value?.cover, R.drawable.ic_account_circle_32dp
            )
            binding.accountsCont.run {
                isVisible = isLoginClient
                setLoopedLongClick(all, { all.find { it.second } }) {
                    ext ?: return@setLoopedLongClick
                    viewModel.setLoginUser(it.first.toEntity(ext.type, ext.id))
                }
            }
        }
    }
}
