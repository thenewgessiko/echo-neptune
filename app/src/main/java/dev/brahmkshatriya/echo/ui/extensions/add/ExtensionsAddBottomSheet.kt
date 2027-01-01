package dev.brahmkshatriya.echo.ui.extensions.add

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.fragment.app.FragmentManager
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.databinding.DialogExtensionAddBinding
import dev.brahmkshatriya.echo.extensions.InstallationUtils.openFileSelector
import dev.brahmkshatriya.echo.ui.common.SnackBarHandler.Companion.createSnack
import dev.brahmkshatriya.echo.ui.extensions.ExtensionsViewModel
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.androidx.viewmodel.ext.android.viewModel

class ExtensionsAddBottomSheet : NeptuneAnchoredDialogFragment() {
    companion object {
        const val TAG = "neptune_extension_add"
        private const val FILE_MODE = "file_mode"

        fun open(manager: FragmentManager, anchor: View? = null) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            // Register immediately, so rapid taps cannot stack two windows.
            ExtensionsAddBottomSheet().apply { setAnchor(anchor) }.showNow(manager, TAG)
        }
    }

    override val avoidKeyboard = true
    private var binding by autoCleared<DialogExtensionAddBinding>()
    private var fileMode = false
    private var leaving = false
    private var submitting = false

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        binding = DialogExtensionAddBinding.inflate(inflater, parent, false)
        return binding.root
    }

    val viewModel by viewModel<AddViewModel>()
    private val extensionViewModel by activityViewModel<ExtensionsViewModel>()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(FILE_MODE, fileMode)
        super.onSaveInstanceState(outState)
    }

    override fun dismiss() {
        if (leaving) return
        leaving = true
        super.dismiss()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity()
        val context = requireContext()
        leaving = false
        submitting = viewModel.addingFlow.value != AddViewModel.AddState.Init
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val neutral = MaterialColors.getColor(context, R.attr.neptunePopupButton,
            ContextCompat.getColor(context, if (night && context.isAmoled())
                R.color.neptune_popup_button_amoled else R.color.neptune_popup_button))
        val neutralText = MaterialColors.getColor(context, R.attr.neptunePopupText,
            ContextCompat.getColor(context, R.color.neptune_popup_text))
        val active = MaterialColors.getColor(binding.root,
            com.google.android.material.R.attr.colorSecondaryContainer, neutral)
        val onActive = MaterialColors.getColor(binding.root,
            com.google.android.material.R.attr.colorOnSecondaryContainer, neutralText)
        binding.topAppBar.setTitleTextColor(neutralText)
        binding.topAppBar.setNavigationIconTint(neutralText)
        binding.topAppBar.setNavigationOnClickListener { dismiss() }

        binding.root.isFocusableInTouchMode = true
        if (savedInstanceState == null) binding.root.requestFocus()
        fun renderMode(file: Boolean) {
            fileMode = file
            listOf(binding.linkAdd, binding.fileAdd).forEach { button ->
                val selected = (button == binding.fileAdd) == file
                button.isCheckable = true
                button.isChecked = selected
                button.isSelected = selected
                button.backgroundTintList = ColorStateList.valueOf(if (selected) active else neutral)
                button.setTextColor(if (selected) onActive else neutralText)
            }
            // The input slot keeps its dimensions, so switching tabs does not
            // resize or jump the entire dialog during a gesture or animation.
            binding.textInputLayout.visibility = if (file) View.INVISIBLE else View.VISIBLE
            binding.fileHint.visibility = if (file) View.VISIBLE else View.INVISIBLE
            if (file) {
                binding.editText.clearFocus()
                ViewCompat.getWindowInsetsController(binding.root)?.hide(WindowInsetsCompat.Type.ime())
            }
        }
        listOf(binding.linkAdd, binding.fileAdd, binding.installButton).forEach {
            it.stateListAnimator = null
            it.pressMotion()
        }
        binding.linkAdd.setOnClickListener { if (!leaving && !submitting) renderMode(false) }
        binding.fileAdd.setOnClickListener { if (!leaving && !submitting) renderMode(true) }
        renderMode(savedInstanceState?.getBoolean(FILE_MODE) ?: false)

        binding.editText.setOnEditorActionListener { _, _, _ ->
            binding.installButton.performClick()
            true
        }

        binding.installButton.setOnClickListener {
            if (leaving || submitting) return@setOnClickListener
            if (fileMode) {
                leaving = true
                val extensions = extensionViewModel
                dismissThen {
                    // The Fragment is destroyed after the spring closes;
                    // retain only the Activity scope for the system picker.
                    activity.lifecycleScope.launch {
                        val file = runCatching { activity.openFileSelector(forExtensionImport = true) }.getOrNull()
                        if (file != null) extensions.installWithPrompt(listOf(file))
                    }
                }
            } else {
                val link = binding.editText.text.toString().trim()
                if (link.isEmpty()) return@setOnClickListener
                submitting = true
                binding.installButton.isEnabled = false
                binding.editText.clearFocus()
                ViewCompat.getWindowInsetsController(binding.root)?.hide(WindowInsetsCompat.Type.ime())
                viewModel.addFromLinkOrCode(link)
            }
        }

        observe(viewModel.addingFlow) {
            if (leaving) return@observe
            val loading = it != AddViewModel.AddState.Init
            submitting = loading
            binding.installButton.isEnabled = !loading
            binding.loading.root.visibility = if (loading) View.VISIBLE else View.INVISIBLE
            // Keep the form measured while replacing it with a loading overlay.
            // Header/X remain available even while the network request runs.
            binding.nestedScrollView.visibility = if (loading) View.INVISIBLE else View.VISIBLE
            when (it) {
                AddViewModel.AddState.Init -> Unit
                AddViewModel.AddState.Loading -> {
                    binding.loading.textView.text = context.getString(R.string.loading)
                }

                is AddViewModel.AddState.AddList -> if (it.list != null) {
                    if (it.list.isEmpty()) {
                        createSnack(R.string.list_is_empty)
                        dismiss()
                    } else if (!childFragmentManager.isStateSaved &&
                        childFragmentManager.findFragmentByTag(ExtensionsAddListBottomSheet.TAG) == null &&
                        !viewModel.opened) {
                        viewModel.opened = true
                        ExtensionsAddListBottomSheet().show(childFragmentManager, ExtensionsAddListBottomSheet.TAG)
                    }
                } else dismiss()

                is AddViewModel.AddState.Downloading -> {
                    binding.loading.textView.text = context.getString(R.string.downloading_x, it.item.name)
                }

                is AddViewModel.AddState.Final -> {
                    leaving = true
                    viewModel.opened = false
                    val files = it.files
                    val extensions = extensionViewModel
                    dismissThen {
                        // Only request the installation confirmation once this
                        // panel (including its scrim) has fully disappeared.
                        if (files.isNotEmpty()) extensions.installWithPrompt(files)
                    }
                }
            }
        }
    }
}
