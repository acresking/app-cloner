package top.niunaijun.blackboxa.view.main

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.CloneInfo
import top.niunaijun.blackboxa.bean.HomeItem
import top.niunaijun.blackboxa.databinding.ItemCloneBinding
import top.niunaijun.blackboxa.databinding.ItemFolderBinding

class CloneAdapter(
    private val onClone: (CloneInfo) -> Unit,
    private val onCloneMore: (View, CloneInfo) -> Unit,
    private val onFolder: (String) -> Unit,
    private val onFolderMore: (View, String) -> Unit
) : ListAdapter<HomeItem, RecyclerView.ViewHolder>(DIFF) {

    class CloneVH(val binding: ItemCloneBinding) : RecyclerView.ViewHolder(binding.root)
    class FolderVH(val binding: ItemFolderBinding) : RecyclerView.ViewHolder(binding.root)

    override fun getItemViewType(position: Int) = if (getItem(position) is HomeItem.Folder) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == 1) FolderVH(ItemFolderBinding.inflate(inflater, parent, false))
        else CloneVH(ItemCloneBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is HomeItem.Clone -> bindClone((holder as CloneVH).binding, item.info)
            is HomeItem.Folder -> bindFolder((holder as FolderVH).binding, item)
        }
    }

    private fun bindFolder(b: ItemFolderBinding, f: HomeItem.Folder) {
        val ctx = b.root.context
        b.name.text = f.name
        b.subtitle.text = ctx.resources.getQuantityString(R.plurals.clones_count, f.count, f.count)
        val slots = listOf(b.p1, b.p2, b.p3, b.p4)
        slots.forEachIndexed { i, view -> setPreview(view, f.previews.getOrNull(i)) }
        b.card.setOnClickListener { onFolder(f.name) }
        b.more.setOnClickListener { onFolderMore(it, f.name) }
        b.card.setOnLongClickListener { onFolderMore(b.more, f.name); true }
    }

    private fun setPreview(view: ImageView, d: android.graphics.drawable.Drawable?) {
        if (d != null) {
            view.visibility = View.VISIBLE
            view.setImageDrawable(d)
        } else {
            view.setImageDrawable(null)
            view.visibility = View.INVISIBLE
        }
    }

    private fun bindClone(b: ItemCloneBinding, item: CloneInfo) {
        val ctx = b.root.context

        if (item.icon != null) b.icon.setImageDrawable(item.icon)
        else b.icon.setImageResource(R.mipmap.ic_launcher)

        b.name.text = item.displayName
        b.subtitle.text = ctx.getString(R.string.clone_number, item.ordinal)

        when (item.gmsInstalled) {
            true -> {
                b.gmsChip.setText(R.string.gms_on)
                b.gmsChip.setBackgroundResource(R.drawable.bg_chip_ok)
                b.gmsChip.setTextColor(ctx.getColor(R.color.success))
            }
            false -> {
                b.gmsChip.setText(R.string.gms_off)
                b.gmsChip.setBackgroundResource(R.drawable.bg_chip_warn)
                b.gmsChip.setTextColor(ctx.getColor(R.color.warning))
            }
            null -> {
                b.gmsChip.setText(R.string.gms_unavailable)
                b.gmsChip.setBackgroundResource(R.drawable.bg_chip_neutral)
                b.gmsChip.setTextColor(ctx.getColor(R.color.secondary_text))
            }
        }

        b.card.setOnClickListener { onClone(item) }
        b.more.setOnClickListener { onCloneMore(it, item) }
        b.card.setOnLongClickListener { onCloneMore(b.more, item); true }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HomeItem>() {
            override fun areItemsTheSame(a: HomeItem, b: HomeItem) = when {
                a is HomeItem.Folder && b is HomeItem.Folder -> a.name == b.name
                a is HomeItem.Clone && b is HomeItem.Clone ->
                    a.info.userId == b.info.userId && a.info.packageName == b.info.packageName
                else -> false
            }

            override fun areContentsTheSame(a: HomeItem, b: HomeItem) = when {
                a is HomeItem.Folder && b is HomeItem.Folder -> a.name == b.name && a.count == b.count
                a is HomeItem.Clone && b is HomeItem.Clone ->
                    a.info.displayName == b.info.displayName &&
                        a.info.gmsInstalled == b.info.gmsInstalled &&
                        a.info.ordinal == b.info.ordinal && a.info.folder == b.info.folder
                else -> false
            }
        }
    }
}
