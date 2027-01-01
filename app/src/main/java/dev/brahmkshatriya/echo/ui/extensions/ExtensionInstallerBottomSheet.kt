package dev.brahmkshatriya.echo.ui.extensions

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.view.isVisible
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.ImportType
import dev.brahmkshatriya.echo.databinding.DialogExtensionInstallerBinding
import dev.brahmkshatriya.echo.extensions.repo.ExtensionParser.Companion.PACKAGE_FLAGS
import dev.brahmkshatriya.echo.ui.extensions.ExtensionInfoPreference.Companion.getType
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadAsCircle
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import java.io.File

class ExtensionInstallerBottomSheet : NeptuneAnchoredDialogFragment() {

    companion object {
        private const val REQUEST_ID = "request_id"
        private const val FILE = "file"
        private const val INSTALL_AS_APK = "install_as_apk"

        fun tag(requestId: String) = "neptune_extension_install_$requestId"

        fun newInstance(prompt: ExtensionsViewModel.InstallPrompt) = ExtensionInstallerBottomSheet().apply {
            arguments = Bundle().apply {
                putString(REQUEST_ID, prompt.requestId)
                putString(FILE, prompt.file.absolutePath)
            }
        }

        fun Context.createLinksDialog(
            file: File, links: List<String>
        ): AlertDialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.allow_opening_links))
            .setMessage(
                links.joinToString("\n") + "\n" + getString(R.string.open_links_instruction)
            )
            .setPositiveButton(getString(R.string.okay)) { dialog, _ ->
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                val packageName = packageManager
                    .getPackageArchiveInfo(file.absolutePath, PACKAGE_FLAGS)?.packageName
                intent.setData("package:$packageName".toUri())
                startActivity(intent)
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.cancel)) { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private var binding by autoCleared<DialogExtensionInstallerBinding>()
    private val viewModel by activityViewModel<ExtensionsViewModel>()

    private val args by lazy { requireArguments() }
    private val requestId by lazy { args.getString(REQUEST_ID).orEmpty() }
    private val file by lazy { File(args.getString(FILE)!!) }
    private fun isCurrentRequest() = viewModel.installPromptFlow.value?.let {
        it.requestId == requestId && it.file == file
    } == true
    private val supportedLinks by lazy {
        runCatching { ApkLinkParser.getSupportedLinks(file) }.getOrNull().orEmpty()
    }
    private val metadata by lazy {
        runCatching { viewModel.extensionLoader.parser.parseManifest(file, ImportType.File) }
    }

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        binding = DialogExtensionInstallerBinding.inflate(inflater, parent, false)
        return binding.root
    }

    private var finishing = false
    private var installAsApk = false

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(INSTALL_AS_APK, installAsApk)
        super.onSaveInstanceState(outState)
    }

    @SuppressLint("SetTextI18n")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        finishing = false
        val neutralText = MaterialColors.getColor(requireContext(), R.attr.neptunePopupText,
            ContextCompat.getColor(requireContext(), R.color.neptune_popup_text))
        binding.topAppBar.setTitleTextColor(neutralText)
        binding.topAppBar.setNavigationIconTint(neutralText)
        binding.topAppBar.setNavigationOnClickListener { dismiss() }
        binding.installButton.pressMotion()

        val details = metadata.getOrNull()
        val validRequest = isCurrentRequest()
        if (details == null || !validRequest) {
            // Keep a visible, actionable error instead of silently vanishing.
            // A restored dialog without a matching pending request cannot install.
            binding.extensionTitle.setText(R.string.extension_installer)
            binding.extensionDetails.isVisible = false
            binding.extensionDescription.setText(if (validRequest)
                R.string.neptune_import_details_error else R.string.neptune_import_reopen)
            binding.installationTypeTitle.isVisible = false
            binding.installationTypeSummary.isVisible = false
            binding.installationTypeGroup.isVisible = false
            binding.installationTypeLinks.isVisible = false
            binding.installationTypeWarning.isVisible = false
            binding.installButton.isEnabled = false
            return
        }

        binding.extensionTitle.text = details.name
        val iconView = binding.extensionIcon
        details.icon.loadAsCircle(iconView, R.drawable.ic_extension_32dp) {
            iconView.setImageDrawable(it)
        }
        binding.extensionDetails.text = "${details.version} · ${details.id}"
        val byAuthor = getString(R.string.by_x, details.author)
        val type = getType(details.type)
        val typeString = getString(R.string.x_extension, getString(type))
        binding.extensionDescription.text = "$typeString\n\n${details.description}\n\n$byAuthor"

        val isSupported = supportedLinks.isNotEmpty()
        binding.installationTypeTitle.isVisible = isSupported
        binding.installationTypeGroup.isVisible = isSupported
        binding.installationTypeSummary.isVisible = isSupported
        binding.installationTypeLinks.isVisible = isSupported
        installAsApk = isSupported && (savedInstanceState?.getBoolean(INSTALL_AS_APK) ?: true)
        binding.installationTypeWarning.isVisible = isSupported && !installAsApk
        if (isSupported) {
            binding.installationTypeLinks.text = supportedLinks.joinToString("\n")
            binding.installationTypeGroup.check(if (installAsApk) R.id.appInstall else R.id.fileInstall)
            binding.installationTypeGroup.addOnButtonCheckedListener { group, _, checked ->
                if (checked && !finishing) {
                    installAsApk = group.checkedButtonId == R.id.appInstall
                    binding.installationTypeWarning.isVisible = !installAsApk
                }
            }
        }

        binding.installButton.setOnClickListener { finishChoice(true) }
    }

    override fun dismiss() = finishChoice(false)

    private fun finishChoice(accept: Boolean) {
        if (finishing) return
        finishing = true
        val model = viewModel
        val id = metadata.getOrNull()?.id.orEmpty()
        val allowed = accept && id.isNotBlank() && isCurrentRequest()
        val type = if (installAsApk) ImportType.App else ImportType.File
        val request = requestId
        val source = file
        val links = supportedLinks
        // This is the only callback that can approve installation. It runs
        // after the exact final frame, not from lifecycle-driven onDismiss.
        dismissThen {
            model.promptDismissed(request, source, allowed, type, id, links)
        }
    }
}
