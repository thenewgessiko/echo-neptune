package dev.brahmkshatriya.echo.ui.extensions.add

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.ConcatAdapter
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.databinding.DialogExtensionsAddListBinding
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import org.koin.androidx.viewmodel.ext.android.viewModel

class ExtensionsAddListBottomSheet : NeptuneAnchoredDialogFragment() {
    companion object { const val TAG = "neptune_extension_add_results" }
    var binding by autoCleared<DialogExtensionsAddListBinding>()
    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        binding = DialogExtensionsAddListBinding.inflate(inflater, parent, false)
        return binding.root
    }

    private var finishing = false
    private val viewModel by lazy {
        requireParentFragment().viewModel<AddViewModel>().value
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        finishing = false
        val extensionListAdapter = ExtensionsAddListAdapter { item, isChecked ->
            viewModel.toggleItem(item, isChecked)
        }

        val headerAdapter = ExtensionsAddListAdapter.Header(
            object : ExtensionsAddListAdapter.Header.Listener {
                override fun onClose() = dismiss()
                override fun onSelectAllChanged(select: Boolean) {
                    viewModel.selectAll(select)
                }
            }
        )

        val footerAdapter = ExtensionsAddListAdapter.Footer { finishSelection(true) }
        // The first list is populated before first measurement/reveal.
        extensionListAdapter.submitList(viewModel.getList())
        binding.root.adapter = ConcatAdapter(headerAdapter, extensionListAdapter, footerAdapter)
        observe(viewModel.addingFlow) {
            val list = viewModel.getList()
            extensionListAdapter.submitList(list)
        }
    }

    override fun dismiss() = finishSelection(false)

    private fun finishSelection(download: Boolean) {
        if (finishing) return
        finishing = true
        val model = viewModel
        dismissThen { model.download(download) }
    }
}
