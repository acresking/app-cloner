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

    /** Grid columns: more columns = smaller tiles (pinch to zoom, like a gallery). */
    var columns = 2
        set(value) {
            if (field == value) return
            field = value
            notifyItemRangeChanged(0, itemCount)
        }

    private fun dp(v: View, d: Int) = (d * v.resources.displayMetrics.density).toInt()

    /** Icon size, padding and which lines are shown, by tile size. */
    private fun applySize(root: View, content: View, icon: View, name: android.widget.TextView,
                          extra: List<View>) {
        val iconDp = when (columns) { 1 -> 72; 2 -> 56; 3 -> 48; 4 -> 42; 5 -> 38; else -> 34 }
        val padDp = when (columns) { 1, 2 -> 14; 3 -> 11; 4 -> 9; else -> 7 }
        icon.layoutParams = icon.layoutParams.apply { width = dp(icon, iconDp); height = dp(icon, iconDp) }
        val p = dp(content, padDp)
        content.setPadding(p, p, p, p)
        name.textSize = when (columns) { 1 -> 17f; 2 -> 15f; 3 -> 13f; 4 -> 12f; else -> 11f }
        extra.forEach { it.visibility = if (columns >= 4) View.GONE else View.VISIBLE }
        (root.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            val m = dp(root, if (columns >= 4) 3 else 6)
            it.setMargins(m, m, m, m)
            root.layoutParams = it
        }
    }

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
        applySize(b.root, b.content, b.previewBox, b.name, listOf(b.subtitle, b.more))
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

        applySize(b.root, b.content, b.icon, b.name, listOf(b.subtitle, b.gmsChip, b.more))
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
