package dev.brahmkshatriya.echo.ui.media.more

import android.view.LayoutInflater
import android.content.res.ColorStateList
import androidx.core.content.ContextCompat
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.R
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.ui.player.pressMotion
import android.view.ViewGroup
import androidx.recyclerview.widget.ListAdapter
import dev.brahmkshatriya.echo.databinding.ItemMoreButtonBinding
import dev.brahmkshatriya.echo.ui.common.GridAdapter
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollAnimViewHolder

class MoreButtonAdapter
    : ListAdapter<MoreButton, MoreButtonAdapter.ViewHolder>(MoreButton.DiffCallback), GridAdapter {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(parent)
    override fun onBindViewHolder(holder: ViewHolder, position: Int) =
        holder.bind(getItem(position))

    override val adapter = this
    override fun getSpanSize(position: Int, width: Int, count: Int) =
        if (currentList.getOrNull(position)?.id == "play") count else 1

    class ViewHolder(
        parent: ViewGroup,
        val binding: ItemMoreButtonBinding = ItemMoreButtonBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
    ) : ScrollAnimViewHolder(binding.root) {
        fun bind(item: MoreButton) = with(binding.root) {
            text = item.title
            setOnClickListener { item.onClick() }
            setIconResource(item.icon)
            val primary = item.id == "play"
            val background = if (primary) MaterialColors.getColor(this,
                androidx.appcompat.R.attr.colorPrimary, 0xffb76bfb.toInt())
            else ContextCompat.getColor(context,
                if (context.isAmoled() && (resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES)
                    R.color.neptune_popup_button_amoled else R.color.neptune_popup_button)
            val foreground = if (primary) MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnPrimary, 0xff27113b.toInt())
            else ContextCompat.getColor(context, R.color.neptune_popup_text)
            backgroundTintList = ColorStateList.valueOf(background)
            iconTint = ColorStateList.valueOf(foreground)
            setTextColor(foreground)
            pressMotion()
        }
    }
}