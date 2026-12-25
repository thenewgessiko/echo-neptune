package dev.brahmkshatriya.echo.ui.media.more

import android.view.LayoutInflater
import android.content.res.ColorStateList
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
            val background = MaterialColors.getColor(this,
                if (primary) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorSurfaceContainerHigh,
                0xff343238.toInt())
            val foreground = MaterialColors.getColor(this,
                if (primary) com.google.android.material.R.attr.colorOnPrimary else com.google.android.material.R.attr.colorOnSurface,
                0xffeeeeee.toInt())
            backgroundTintList = ColorStateList.valueOf(background)
            iconTint = ColorStateList.valueOf(foreground)
            setTextColor(foreground)
            pressMotion()
        }
    }
}