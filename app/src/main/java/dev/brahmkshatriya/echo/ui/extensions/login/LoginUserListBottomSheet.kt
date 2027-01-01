package dev.brahmkshatriya.echo.ui.extensions.login

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButtonToggleGroup.OnButtonCheckedListener
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.Extension
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.databinding.DialogLoginUserListBinding
import dev.brahmkshatriya.echo.databinding.ItemExtensionButtonBinding
import dev.brahmkshatriya.echo.extensions.db.models.CurrentUser
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toEntity
import dev.brahmkshatriya.echo.ui.common.FragmentUtils.openFragment
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadAsCircle
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class LoginUserListBottomSheet : NeptuneAnchoredDialogFragment() {

    companion object {
        fun newInstance(anchor: View? = null) = LoginUserListBottomSheet().apply {
            setAnchor(anchor)
        }
    }

    var binding by autoCleared<DialogLoginUserListBinding>()
    val viewModel by activityViewModel<LoginUserListViewModel>()

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        binding = DialogLoginUserListBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.title.setNavigationOnClickListener { dismiss() }

        binding.addAccount.pressMotion()
        binding.logout.pressMotion()
        var listener: OnButtonCheckedListener? = null
        var rendered: Pair<Extension<*>?, List<Pair<User, Boolean>>>? = null
        var leaving = false
        fun closeAfter(action: () -> Unit) {
            if (leaving) return
            leaving = true
            dismissThen(action)
        }
        fun render(data: Pair<Extension<*>?, List<Pair<User, Boolean>>>) {
            if (leaving || rendered == data) return
            rendered = data
            val (ext, list) = data
            binding.accountListLoading.root.isVisible = ext == null
            binding.accountListToggleGroup.isVisible = ext != null
            binding.title.title = getString(R.string.select_x_account, ext?.name ?: "")
            listener?.let { binding.accountListToggleGroup.removeOnButtonCheckedListener(it) }
            listener = null
            binding.accountListToggleGroup.removeAllViews()
            binding.addAccount.isEnabled = ext != null
            binding.logout.isEnabled = false
            binding.title.setOnMenuItemClickListener { false }

            ext ?: return

            binding.title.setOnMenuItemClickListener {
                closeAfter { viewModel.setLoginUser(CurrentUser(ext.type, ext.id, null)) }
                true
            }

            binding.addAccount.setOnClickListener {
                val origin = NeptunePageMotion.captureActivation(it)
                val host = requireActivity()
                closeAfter {
                    host.openFragment<LoginFragment>(
                        bundle = LoginFragment.getBundle(ext.id, ext.name, ext.type),
                        activation = origin
                    )
                }
            }

            val selectedUser = list.firstOrNull { it.second }?.first

            binding.logout.isEnabled = selectedUser != null
            binding.logout.setOnClickListener {
                if (leaving) return@setOnClickListener
                viewModel.logout(selectedUser?.toEntity(ext.type, ext.id))
                viewModel.setLoginUser(CurrentUser(ext.type, ext.id, null))
            }

            val usersByButton = mutableMapOf<Int, User>()
            var selectedButtonId: Int? = null
            list.forEach { (user, selected) ->
                val button = ItemExtensionButtonBinding.inflate(
                    layoutInflater, binding.accountListToggleGroup, false
                ).root
                button.id = View.generateViewId()
                usersByButton[button.id] = user
                button.text = user.name
                button.pressMotion()
                binding.accountListToggleGroup.addView(button)
                if (selected) selectedButtonId = button.id
                user.cover.loadAsCircle(button) {
                    if (it != null) {
                        button.icon = it
                        button.iconTint = null
                    } else button.setIconResource(R.drawable.ic_account_circle)
                }
            }

            selectedButtonId?.let { binding.accountListToggleGroup.check(it) }

            val checkedListener = OnButtonCheckedListener { _, id, isChecked ->
                if (isChecked && !leaving) {
                    usersByButton[id]?.let { user ->
                        closeAfter { viewModel.setLoginUser(user.toEntity(ext.type, ext.id)) }
                    }
                }
            }
            listener = checkedListener
            binding.accountListToggleGroup.addOnButtonCheckedListener(checkedListener)
        }
        // Populate before the first reveal frame; ignore the identical StateFlow replay.
        render(viewModel.allUsers.value)
        viewLifecycleOwner.observe(viewModel.allUsers) { render(it) }
    }
}