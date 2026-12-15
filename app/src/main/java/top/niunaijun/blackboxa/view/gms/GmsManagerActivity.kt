package top.niunaijun.blackboxa.view.gms

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.customview.customView
import com.afollestad.materialdialogs.customview.getCustomView
import com.afollestad.materialdialogs.list.listItems
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.CloneInfo
import top.niunaijun.blackboxa.data.CloneRepository
import top.niunaijun.blackboxa.databinding.ActivityGmsBinding
import top.niunaijun.blackboxa.databinding.ItemGmsCloneBinding
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.util.rounded
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.base.BaseActivity

/** Per-clone Google services: switch one clone on/off, or all of them at once. */
class GmsManagerActivity : BaseActivity() {

    private val viewBinding: ActivityGmsBinding by inflate()
    private val repo = CloneRepository()
    private lateinit var adapter: Adapter
    private var clones: List<CloneInfo> = emptyList()
    private var busy = false
    /** Clones ticked with the checkboxes ("userId/package"). Empty = the buttons act on all. */
    private val selected = LinkedHashSet<String>()
    private fun key(c: CloneInfo) = "${c.userId}/${c.packageName}"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(viewBinding.root)
        initToolbar(viewBinding.toolbarLayout.toolbar, R.string.google_services, true)

        adapter = Adapter(
            onToggle = { clone, enable -> toggleOne(clone, enable) },
            isSelected = { key(it) in selected },
            onSelect = { clone, on ->
                if (on) selected.add(key(clone)) else selected.remove(key(clone))
                updateSelection()
            }
        )
        viewBinding.btnSelectAll.setOnClickListener {
            if (selected.size == clones.size) selected.clear() else clones.forEach { selected.add(key(it)) }
            adapter.notifyDataSetChanged()
            updateSelection()
        }
        viewBinding.btnSelectFolder.setOnClickListener { pickFolder() }
        viewBinding.recyclerView.layoutManager = LinearLayoutManager(this)
        viewBinding.recyclerView.adapter = adapter
        viewBinding.btnInstallAll.setOnClickListener { bulk(true) }
        intent.getStringExtra(EXTRA_FOLDER)?.let { preselectFolder = it }
        viewBinding.btnRemoveAll.setOnClickListener { bulk(false) }

        val supported = try { BlackBoxCore.get().isSupportGms } catch (e: Throwable) { false }
        if (!supported) {
            viewBinding.bulkRow.visibility = View.GONE
            viewBinding.selectRow.visibility = View.GONE
            viewBinding.info.visibility = View.GONE
            viewBinding.empty.visibility = View.VISIBLE
            viewBinding.empty.setText(R.string.gms_missing_on_phone)
            return
        }
        refresh()
    }

    private fun refresh() {
        lifecycleScope.launch {
            clones = withContext(Dispatchers.IO) { repo.load() }
            selected.retainAll(clones.map { key(it) }.toSet())
            preselectFolder?.let { f ->
                clones.filter { it.folder == f }.forEach { selected.add(key(it)) }
                preselectFolder = null
            }
            adapter.submitList(clones)
            adapter.notifyDataSetChanged()
            updateSelection()
            viewBinding.empty.visibility = if (clones.isEmpty()) View.VISIBLE else View.GONE
            viewBinding.empty.setText(R.string.empty_title)
            viewBinding.bulkRow.visibility = if (clones.isEmpty()) View.GONE else View.VISIBLE
            viewBinding.selectRow.visibility = viewBinding.bulkRow.visibility
        }
    }

    private fun toggleOne(clone: CloneInfo, enable: Boolean) {
        if (busy) { refresh(); return }
        runBatch(listOf(clone), enable)
    }

    private var preselectFolder: String? = null

    private fun updateSelection() {
        val n = selected.size
        viewBinding.selCount.text = if (n == 0) "" else getString(R.string.n_selected, n)
        viewBinding.btnSelectAll.setText(if (n > 0 && n == clones.size) R.string.select_none else R.string.select_all)
        viewBinding.btnInstallAll.text =
            if (n == 0) getString(R.string.gms_install_all) else getString(R.string.gms_install_selected, n)
        viewBinding.btnRemoveAll.text =
            if (n == 0) getString(R.string.gms_remove_all) else getString(R.string.gms_remove_selected, n)
    }

    private fun pickFolder() {
        val folders = repo.folders(clones)
        if (folders.isEmpty()) { toast(R.string.no_folders); return }
        MaterialDialog(this).rounded().show {
            title(R.string.select_folder)
            listItems(items = folders) { _, index, _ ->
                clones.filter { it.folder == folders[index] }.forEach { selected.add(key(it)) }
                adapter.notifyDataSetChanged()
                updateSelection()
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun bulk(enable: Boolean) {
        val pool = if (selected.isEmpty()) clones else clones.filter { key(it) in selected }
        val targets = pool.filter { (it.gmsInstalled == true) != enable }
        if (targets.isEmpty()) { toast(R.string.nothing_to_do); return }
        runBatch(targets, enable)
    }

    /** Runs on a background thread with a progress dialog that can be stopped. */
    private fun runBatch(targets: List<CloneInfo>, enable: Boolean) {
        busy = true
        val cancelled = AtomicBoolean(false)
        val dialog = MaterialDialog(this).rounded().show {
            customView(R.layout.dialog_progress)
            cancelable(false)
            cancelOnTouchOutside(false)
            noAutoDismiss()
            negativeButton(R.string.stop) { cancelled.set(true) }
        }
        val text = dialog.getCustomView().findViewById<TextView>(R.id.progressText)
        val bar = dialog.getCustomView()
            .findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressBar)
        bar.max = targets.size

        lifecycleScope.launch {
            var failed = 0
            var lastError: String? = null
            withContext(Dispatchers.IO) {
                for ((i, clone) in targets.withIndex()) {
                    if (cancelled.get()) break
                    runOnUiThread {
                        text.text = getString(
                            if (enable) R.string.gms_installing_progress else R.string.gms_removing_progress,
                            i + 1, targets.size
                        )
                        bar.progress = i
                    }
                    try {
                        if (enable) {
                            val (ok, msg) = repo.installGoogleServices(clone)
                            if (!ok) { failed++; lastError = msg }
                        } else {
                            repo.removeGoogleServices(clone)
                        }
                    } catch (t: Throwable) {
                        failed++
                        lastError = t.message
                    }
                }
            }
            dialog.dismiss()
            busy = false
            refresh()
            if (failed > 0) {
                MaterialDialog(this@GmsManagerActivity).rounded().show {
                    title(R.string.google_services)
                    message(text = getString(R.string.gms_installed_fail, lastError ?: getString(R.string.unknown_error)))
                    positiveButton(R.string.done)
                }
            } else {
                toast(if (enable) R.string.gms_installed_ok else R.string.gms_removed)
            }
        }
    }

    private class Adapter(
        private val onToggle: (CloneInfo, Boolean) -> Unit,
        private val isSelected: (CloneInfo) -> Boolean,
        private val onSelect: (CloneInfo, Boolean) -> Unit
    ) :
        ListAdapter<CloneInfo, Adapter.VH>(DIFF) {

        class VH(val b: ItemGmsCloneBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemGmsCloneBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val c = getItem(position)
            val b = holder.b
            if (c.icon != null) b.icon.setImageDrawable(c.icon) else b.icon.setImageResource(R.mipmap.ic_launcher)
            b.name.text = c.displayName
            b.subtitle.text = b.root.context.getString(R.string.clone_number, c.ordinal) +
                (c.folder?.let { "  ·  $it" } ?: "")
            b.check.setOnCheckedChangeListener(null)
            b.check.isChecked = isSelected(c)
            b.check.setOnCheckedChangeListener { _, on -> onSelect(c, on) }
            b.root.setOnClickListener { b.check.isChecked = !b.check.isChecked }
            b.toggle.setOnCheckedChangeListener(null)
            b.toggle.isChecked = c.gmsInstalled == true
            b.toggle.setOnCheckedChangeListener { button, checked ->
                if (button.isPressed) onToggle(c, checked)
            }
        }

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<CloneInfo>() {
                override fun areItemsTheSame(a: CloneInfo, b: CloneInfo) =
                    a.userId == b.userId && a.packageName == b.packageName

                override fun areContentsTheSame(a: CloneInfo, b: CloneInfo) =
                    a.gmsInstalled == b.gmsInstalled && a.displayName == b.displayName
            }
        }
    }

    companion object {
        const val EXTRA_FOLDER = "folder"

        fun start(context: Context, folder: String? = null) {
            context.startActivity(Intent(context, GmsManagerActivity::class.java).putExtra(EXTRA_FOLDER, folder))
        }
    }
}
