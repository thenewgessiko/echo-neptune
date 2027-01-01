package dev.brahmkshatriya.echo.ui.extensions.list

import android.content.res.ColorStateList
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.Extension
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.databinding.DialogExtensionsListBinding
import dev.brahmkshatriya.echo.databinding.ItemExtensionButtonBinding
import dev.brahmkshatriya.echo.ui.common.FragmentUtils.openFragment
import dev.brahmkshatriya.echo.ui.extensions.ExtensionInfoFragment
import dev.brahmkshatriya.echo.ui.extensions.ExtensionInfoPreference.Companion.getType
import dev.brahmkshatriya.echo.ui.extensions.ExtensionsViewModel
import dev.brahmkshatriya.echo.ui.extensions.add.ExtensionsAddBottomSheet
import dev.brahmkshatriya.echo.ui.extensions.manage.ManageExtensionsFragment
import dev.brahmkshatriya.echo.ui.player.more.lyrics.LyricsViewModel
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadAsCircle
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class ExtensionsListBottomSheet : NeptuneAnchoredDialogFragment() {

    companion object {
        const val TAG = "neptune_extension_selector"

        fun newInstance(type: ExtensionType, anchor: View? = null) = ExtensionsListBottomSheet().apply {
            setAnchor(anchor)
            arguments = Bundle().apply {
                putString("type", type.name)
            }
        }
    }

    private var binding by autoCleared<DialogExtensionsListBinding>()
    private val args by lazy { requireArguments() }
    private val type by lazy { ExtensionType.valueOf(args.getString("type")!!) }

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        binding = DialogExtensionsListBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.topAppBar.setNavigationOnClickListener { dismiss() }
        binding.topAppBar.title = getString(R.string.x_extensions, getString(getType(type)))

        binding.addExtension.pressMotion()
        binding.manageExtension.pressMotion()
        binding.addExtension.setOnClickListener {
            val manager = parentFragmentManager
            dismissThen { ExtensionsAddBottomSheet.open(manager) }
        }

        binding.manageExtension.setOnClickListener {
            val origin = NeptunePageMotion.captureActivation(it)
            dismissThen { requireActivity().openFragment<ManageExtensionsFragment>(activation = origin) }
        }

        val viewModel = when (type) {
            ExtensionType.MUSIC -> activityViewModel<ExtensionsViewModel>().value
            ExtensionType.LYRICS -> activityViewModel<LyricsViewModel>().value
            else -> throw IllegalStateException("Not supported")
        }

        binding.topAppBar.setOnMenuItemClickListener {
            val extension =
                viewModel.currentSelectionFlow.value ?: return@setOnMenuItemClickListener false
            val origin = NeptunePageMotion.captureActivation(
                binding.topAppBar.findViewById<View>(it.itemId) ?: binding.topAppBar)
            dismissThen {
                requireActivity().openFragment<ExtensionInfoFragment>(
                    bundle = ExtensionInfoFragment.getBundle(extension), activation = origin
                )
            }
            true
        }

        val ctx = requireContext()
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val neutral = MaterialColors.getColor(ctx, R.attr.neptunePopupButton,
            ContextCompat.getColor(ctx, if (night && ctx.isAmoled())
                R.color.neptune_popup_button_amoled else R.color.neptune_popup_button))
        val neutralText = MaterialColors.getColor(ctx, R.attr.neptunePopupText,
            ContextCompat.getColor(ctx, R.color.neptune_popup_text))
        val selectedBackground = MaterialColors.getColor(binding.root,
            com.google.android.material.R.attr.colorPrimaryContainer, neutral)
        val selectedText = MaterialColors.getColor(binding.root,
            com.google.android.material.R.attr.colorOnPrimaryContainer, neutralText)
        binding.topAppBar.setTitleTextColor(neutralText)
        binding.topAppBar.setNavigationIconTint(neutralText)
        binding.manageExtension.backgroundTintList = ColorStateList.valueOf(neutral)
        binding.manageExtension.setTextColor(neutralText)
        binding.manageExtension.iconTint = ColorStateList.valueOf(neutralText)

        val extensionFlow = viewModel.extensionsFlow
        var renderedList: List<Extension<*>>? = null
        var renderedSelection: Extension<*>? = null
        fun renderProviders(list: List<Extension<*>>) {
            val selected = viewModel.currentSelectionFlow.value
            if (list == renderedList && selected == renderedSelection) return
            renderedList = list
            renderedSelection = selected
            binding.buttonToggleGroup.removeAllViews()
            list.forEach { extension ->
                if (!extension.isEnabled) return@forEach
                val button = ItemExtensionButtonBinding.inflate(
                    layoutInflater,
                    binding.buttonToggleGroup,
                    false
                ).root
                val active = extension == selected
                val foreground = if (active) selectedText else neutralText
                button.id = View.generateViewId()
                button.text = extension.name
                button.isSelected = active
                button.backgroundTintList = ColorStateList.valueOf(
                    if (active) selectedBackground else neutral
                )
                button.setTextColor(foreground)
                button.iconTint = ColorStateList.valueOf(foreground)
                button.pressMotion()
                binding.buttonToggleGroup.addView(button)
                extension.metadata.icon.loadAsCircle(button) {
                    if (it != null) {
                        button.icon = it
                        button.iconTint = null
                    } else button.setIconResource(R.drawable.ic_extension_32dp)
                }
                button.setOnClickListener {
                    // Switching provider can rebuild the feed/header. Wait until
                    // the anchored panel and scrim have completely closed.
                    if (active) dismiss()
                    else dismissThen {
                        // Resolve the stable provider ID again in case an update
                        // reordered the list while the exit spring was running.
                        val index = extensionFlow.value.indexOfFirst {
                            it.id == extension.id && it.isEnabled
                        }
                        if (index >= 0) viewModel.selectExtension(index)
                    }
                }
            }
        }
        // Measure the real content before the first reveal frame. StateFlow's
        // initial replay must not rebuild the list in the middle of the spring.
        renderProviders(extensionFlow.value)
        observe(extensionFlow) { renderProviders(it) }
        observe(viewModel.currentSelectionFlow) { renderProviders(extensionFlow.value) }
    }
}
