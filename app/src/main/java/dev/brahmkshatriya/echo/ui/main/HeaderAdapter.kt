package dev.brahmkshatriya.echo.ui.main

import android.content.res.ColorStateList
import androidx.core.view.isVisible
import dev.brahmkshatriya.echo.ui.common.UiViewModel
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.fragment.app.Fragment
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.pressMotion
import dev.brahmkshatriya.echo.common.Extension
import dev.brahmkshatriya.echo.common.MusicExtension
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.databinding.ItemMainHeaderBinding
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toEntity
import dev.brahmkshatriya.echo.ui.common.GridAdapter
import dev.brahmkshatriya.echo.ui.extensions.list.ExtensionsListBottomSheet
import dev.brahmkshatriya.echo.ui.extensions.login.LoginUserListViewModel
import dev.brahmkshatriya.echo.ui.settings.SettingsBottomSheet
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadAsCircle
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollAnimRecyclerAdapter
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollAnimViewHolder
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class HeaderAdapter(
    private val fragment: Fragment,
) : ScrollAnimRecyclerAdapter<HeaderAdapter.ViewHolder>(), GridAdapter {
    private val viewModel by fragment.activityViewModel<LoginUserListViewModel>()

    override val adapter = this
    override fun getSpanSize(position: Int, width: Int, count: Int) = count
    override fun getItemCount() = 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val holder = ViewHolder(parent)
        val binding = holder.binding
        val parentFragmentManager = fragment.parentFragmentManager
        binding.accountsCont.pressMotion()
        binding.headerSearch.pressMotion()
        // Animate only the visible icon, not the full flexible header hit area.
        // Leave the brand text geometry stable for the modal's return anchor.
        binding.brandIcon.pressMotion()
        binding.extensionsCont.setOnClickListener {
            if (!parentFragmentManager.isStateSaved &&
                parentFragmentManager.findFragmentByTag(ExtensionsListBottomSheet.TAG) == null) {
                ExtensionsListBottomSheet.newInstance(ExtensionType.MUSIC, binding.brand)
                    .showNow(parentFragmentManager, ExtensionsListBottomSheet.TAG)
            }
        }

        binding.headerSearch.isVisible = fragment is HomeFragment
        binding.headerSearch.setOnClickListener {
            val ui by fragment.activityViewModel<UiViewModel>()
            ui.navigation.value = 1
        }
        binding.title.isVisible = fragment is HomeFragment
        binding.title.setOnClickListener {
            val ctx = it.context
            val input = android.widget.EditText(ctx).apply {
                setSingleLine()
                setText(ctx.getSettings().getString("neptune_display_name", ""))
                hint = ctx.getString(R.string.neptune_name_hint)
                filters = arrayOf(android.text.InputFilter.LengthFilter(32))
            }
            com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.neptune_name).setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    ctx.getSettings().edit().putString("neptune_display_name", input.text.toString().trim()).apply()
                    notifyItemChanged(0)
                }.show()
        }
        binding.accountsCont.setOnClickListener { anchor ->
            if (!parentFragmentManager.isStateSaved &&
                parentFragmentManager.findFragmentByTag("neptune_settings") == null) {
                SettingsBottomSheet().apply { setAnchor(anchor) }
                    .showNow(parentFragmentManager, "neptune_settings")
            }
        }
        return holder
    }

    private var extension: MusicExtension? = null
        set(value) {
            field = value
            notifyItemChanged(0)
        }

    private var triple: Triple<Extension<*>?, Boolean, List<Pair<User, Boolean>>> =
        Triple(null, false, emptyList())
        set(value) {
            field = value
            notifyItemChanged(0)
        }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = with(holder.binding) {
        super.onBindViewHolder(holder, position)
        val context = root.context
        extensionsCont.contentDescription = extension?.name ?: context.getString(R.string.extensions)
        val greeting = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
            in 5..11 -> R.string.neptune_morning
            in 12..17 -> R.string.neptune_afternoon
            else -> R.string.neptune_evening
        }
        val name = context.getSettings().getString("neptune_display_name", null)
            ?.takeIf { it.isNotBlank() } ?: triple.third.firstOrNull { it.second }?.first?.name
        title.text = if (name.isNullOrBlank()) context.getString(greeting)
        else context.getString(R.string.neptune_greeting, context.getString(greeting), name)
        extensionsCont.setLoopedLongClick(
            viewModel.extensionLoader.music.value.filter { it.isEnabled },
            { viewModel.extensionLoader.current.value }
        ) {
            viewModel.extensionLoader.setupMusicExtension(it, true)
        }

        val (ext, _, all) = triple
        accountsCont.setLoopedLongClick(all, { all.find { it.second } }) {
            ext ?: return@setLoopedLongClick
            viewModel.setLoginUser(it.first.toEntity(ext.type, ext.id))
        }
    }

    class ViewHolder(
        parent: ViewGroup,
        val binding: ItemMainHeaderBinding = ItemMainHeaderBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        ),
    ) : ScrollAnimViewHolder(binding.root)

    init {
        with(fragment) {

            observe(viewModel.extensionLoader.current) {
                viewModel.currentExtension.value = it
                extension = it
            }
            observe(viewModel.allUsersWithClient) {
                triple = it
            }
        }
    }

    companion object {
        fun <T> View.setLoopedLongClick(
            list: List<T>,
            getCurrent: (View) -> T?,
            onSelect: (T) -> Unit,
        ) {
            setOnLongClickListener {
                val current = getCurrent(this)
                val index = list.indexOf(current)
                if (index == -1) return@setOnLongClickListener false
                val next = list[(index + 1) % list.size]
                if (next == current) return@setOnLongClickListener false
                onSelect(next)
                true
            }
        }

        fun ImageView.loadBigIcon(image: ImageHolder?, placeholder: Int) {
            val color = ColorStateList.valueOf(
                MaterialColors.getColor(
                    this,
                    androidx.appcompat.R.attr.colorControlNormal
                )
            )
            image.loadAsCircle(this) {
                if (it == null) {
                    imageTintList = color
                    setImageResource(placeholder)
                } else {
                    imageTintList = null
                    setImageDrawable(it)
                }
            }
        }
    }
}