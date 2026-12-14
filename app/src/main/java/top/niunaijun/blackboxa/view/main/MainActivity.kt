package top.niunaijun.blackboxa.view.main

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.customview.customView
import com.afollestad.materialdialogs.customview.getCustomView
import com.afollestad.materialdialogs.input.input
import com.afollestad.materialdialogs.list.listItems
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.CloneInfo
import top.niunaijun.blackboxa.bean.HomeItem
import top.niunaijun.blackboxa.data.CloneRepository
import top.niunaijun.blackboxa.databinding.ActivityMainBinding
import top.niunaijun.blackboxa.util.Diagnostics
import top.niunaijun.blackboxa.util.DiagnosticsDialog
import top.niunaijun.blackboxa.util.ShortcutHelper
import top.niunaijun.blackboxa.util.rounded
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.base.BaseActivity
import top.niunaijun.blackboxa.view.fake.FakeManagerActivity
import top.niunaijun.blackboxa.view.gms.GmsManagerActivity
import top.niunaijun.blackboxa.view.list.ListActivity
import top.niunaijun.blackboxa.view.setting.SettingActivity

class MainActivity : BaseActivity() {

    private val viewBinding: ActivityMainBinding by inflate()
    private val repo = CloneRepository()
    private lateinit var adapter: CloneAdapter
    private lateinit var backCallback: OnBackPressedCallback

    private var allClones: List<CloneInfo> = emptyList()
    private var currentFolder: String? = null
    private var showAll = false
    private var busy = false
    private var refreshJob: Job? = null
    private var loadedOnce = false

    companion object {
        private const val TAG = "MainActivity"
        private const val STORAGE_PERMISSION_REQUEST_CODE = 1001
        /** How many clones one batch may create. Run another batch for more. */
        private const val MAX_CLONES_AT_ONCE = 500
        private const val EXTRA_FOLDER = "view_folder"
        private const val EXTRA_ALL = "view_all"

        fun start(context: Context) {
            context.startActivity(Intent(context, MainActivity::class.java))
        }
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            BlackBoxCore.get().onBeforeMainActivityOnCreate(this)
        } catch (e: Exception) {
            Log.e(TAG, "onBeforeMainActivityOnCreate: ${e.message}")
        }

        setContentView(viewBinding.root)
        initToolbar(viewBinding.toolbarLayout.toolbar, R.string.app_name)
        viewBinding.toolbarLayout.toolbar.setNavigationOnClickListener { goUp() }

        adapter = CloneAdapter(
            onClone = ::launchClone,
            onCloneMore = ::showCloneMenu,
            onFolder = ::openFolder,
            onFolderMore = ::showFolderMenu
        )
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val columns = (widthDp / 170).toInt().coerceIn(2, 5)
        viewBinding.recyclerView.layoutManager = GridLayoutManager(this, columns)
        viewBinding.recyclerView.adapter = adapter
        viewBinding.fab.setOnClickListener { pickApp() }
        viewBinding.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy > 6) viewBinding.fab.shrink() else if (dy < -6) viewBinding.fab.extend()
            }
        })

        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = goUp()
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        handleViewIntent(intent)

        checkStoragePermission()
        checkVpnPermission()

        try {
            BlackBoxCore.get().addServiceAvailableCallback { runOnUiThread { refresh() } }
        } catch (e: Exception) {
            Log.e(TAG, "addServiceAvailableCallback: ${e.message}")
        }

        try {
            BlackBoxCore.get().onAfterMainActivityOnCreate(this)
        } catch (e: Exception) {
            Log.e(TAG, "onAfterMainActivityOnCreate: ${e.message}")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
        render()
    }

    /** A pinned home-screen shortcut can open straight into a folder or the "all clones" view. */
    private fun handleViewIntent(intent: Intent?) {
        showAll = intent?.getBooleanExtra(EXTRA_ALL, false) ?: false
        currentFolder = intent?.getStringExtra(EXTRA_FOLDER)?.takeIf { it.isNotBlank() }
    }

    override fun onStart() {
        super.onStart()
        refresh()
        // The engine can come up a moment after the UI: look once more if nothing showed up.
        lifecycleScope.launch {
            delay(1500)
            if (allClones.isEmpty()) refresh()
        }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            if (!loadedOnce) viewBinding.loadingView.visibility = View.VISIBLE
            val clones = withContext(Dispatchers.IO) { repo.load() }
            allClones = clones
            loadedOnce = true
            viewBinding.loadingView.visibility = View.GONE
            render()
            checkForCrash()
        }
    }

    /** Builds what the grid shows for the current location (top level, a folder, or everything). */
    private fun render() {
        val items = ArrayList<HomeItem>()
        val title: String
        when {
            showAll -> {
                title = getString(R.string.all_clones)
                allClones.forEach { items.add(HomeItem.Clone(it)) }
            }
            currentFolder != null -> {
                title = currentFolder!!
                allClones.filter { it.folder == currentFolder }.forEach { items.add(HomeItem.Clone(it)) }
            }
            else -> {
                title = getString(R.string.app_name)
                for (name in repo.folders(allClones)) {
                    val inside = allClones.filter { it.folder == name }
                    items.add(HomeItem.Folder(name, inside.size, inside.take(4).map { it.icon }))
                }
                allClones.filter { it.folder == null }.forEach { items.add(HomeItem.Clone(it)) }
            }
        }
        adapter.submitList(items)
        viewBinding.emptyView.visibility = if (items.isEmpty() && loadedOnce) View.VISIBLE else View.GONE
        viewBinding.toolbarLayout.toolbar.title = title
        val nested = showAll || currentFolder != null
        supportActionBar?.setDisplayHomeAsUpEnabled(nested)
        backCallback.isEnabled = nested
    }

    private fun goUp() {
        showAll = false
        currentFolder = null
        render()
    }

    private fun openFolder(name: String) {
        currentFolder = name
        render()
    }

    private fun setBusy(value: Boolean) {
        busy = value
        viewBinding.progress.visibility = if (value) View.VISIBLE else View.INVISIBLE
        viewBinding.fab.isEnabled = !value
    }

    // ------------------------------------------------------------------ crash report banner

    /** If a cloned app crashed since last time, offer to share the report (never uploaded automatically). */
    private fun checkForCrash() {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) { Diagnostics.lastCrash() } ?: return@launch
            val prefs = PreferenceManager.getDefaultSharedPreferences(this@MainActivity)
            if (prefs.getString("last_crash_seen", null) == report.key) return@launch
            prefs.edit().putString("last_crash_seen", report.key).apply()
            Snackbar.make(viewBinding.root, R.string.crash_banner, Snackbar.LENGTH_INDEFINITE)
                .setAnchorView(viewBinding.fab)
                .setAction(R.string.crash_share) { DiagnosticsDialog.share(this@MainActivity, report.text) }
                .show()
        }
    }

    // ------------------------------------------------------------------ progress dialog

    private class Progress(val dialog: MaterialDialog, val cancelled: AtomicBoolean)

    private fun showProgress(): Progress {
        val cancelled = AtomicBoolean(false)
        val dialog = MaterialDialog(this).rounded().show {
            customView(R.layout.dialog_progress)
            cancelable(false)
            cancelOnTouchOutside(false)
            noAutoDismiss()
            negativeButton(R.string.stop) { cancelled.set(true) }
        }
        return Progress(dialog, cancelled)
    }

    private fun Progress.update(text: String, current: Int, max: Int) {
        val v = dialog.getCustomView()
        v.findViewById<TextView>(R.id.progressText).text = text
        v.findViewById<ProgressBar>(R.id.progressBar).apply {
            this.max = max
            progress = current
        }
    }

    // ------------------------------------------------------------------ adding clones

    private fun pickApp() {
        if (busy) return
        val intent = Intent(this, ListActivity::class.java)
        intent.putExtra("userID", -1) // -1: do not mark anything as "already installed"
        apkPathResult.launch(intent)
    }

    private val apkPathResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                it.data?.getStringExtra("source")?.let { source -> showCloneDialog(source, null) }
            }
        }

    /** Ask how many clones to create (and where to file them), then create them. */
    private fun showCloneDialog(source: String, known: CloneInfo?) {
        val (name, icon) = describeSource(source, known)
        val gmsSupported = try { BlackBoxCore.get().isSupportGms } catch (e: Throwable) { false }

        MaterialDialog(this).rounded().show {
            customView(R.layout.dialog_clone, scrollable = true)
            val v = getCustomView()
            val countView = v.findViewById<EditText>(R.id.count)
            val folderInput = v.findViewById<EditText>(R.id.folderInput)
            val gmsSwitch = v.findViewById<SwitchMaterial>(R.id.gmsSwitch)
            val gmsHint = v.findViewById<TextView>(R.id.gmsHint)

            v.findViewById<TextView>(R.id.dlgName).text = name
            val iconView = v.findViewById<ImageView>(R.id.dlgIcon)
            if (icon != null) iconView.setImageBitmap(icon) else iconView.setImageResource(R.mipmap.ic_launcher)

            fun count() = (countView.text.toString().toIntOrNull() ?: 1).coerceIn(1, MAX_CLONES_AT_ONCE)

            // Making several copies? File them in a folder named after the app, unless told otherwise.
            var programmatic = false
            var folderTouched = false
            fun suggestFolder() {
                if (folderTouched) return
                programmatic = true
                folderInput.setText(currentFolder ?: if (count() > 1) name else "")
                programmatic = false
            }
            folderInput.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { if (!programmatic) folderTouched = true }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
            countView.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { suggestFolder() }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
            suggestFolder()

            v.findViewById<View>(R.id.btnMinus).setOnClickListener {
                countView.setText((count() - 1).coerceAtLeast(1).toString())
            }
            v.findViewById<View>(R.id.btnPlus).setOnClickListener {
                countView.setText((count() + 1).coerceAtMost(MAX_CLONES_AT_ONCE).toString())
            }
            val quickRow = v.findViewById<LinearLayout>(R.id.quickRow)
            for (n in listOf(1, 5, 10, 25, 50, 100, 250)) {
                val chip = MaterialButton(
                    this@MainActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
                )
                chip.text = n.toString()
                chip.minWidth = 0
                chip.minimumWidth = 0
                chip.setOnClickListener { countView.setText(n.toString()) }
                quickRow.addView(
                    chip,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).also { it.marginEnd = 8 }
                )
            }

            val defaultGms = PreferenceManager.getDefaultSharedPreferences(this@MainActivity)
                .getBoolean("default_gms", true)
            gmsSwitch.isChecked = defaultGms
            if (!gmsSupported) {
                gmsSwitch.isChecked = false
                gmsSwitch.isEnabled = false
                gmsHint.setText(R.string.gms_missing_on_phone)
            }

            positiveButton(R.string.create) {
                startCreating(
                    source, count(), gmsSwitch.isChecked && gmsSupported,
                    folderInput.text.toString().trim().takeIf { it.isNotEmpty() }
                )
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun describeSource(source: String, known: CloneInfo?): Pair<String, android.graphics.Bitmap?> {
        if (known != null) return known.appLabel to known.icon?.toBitmap()
        return try {
            val info = BlackBoxCore.getPackageManager().getApplicationInfo(source, 0)
            val pm = BlackBoxCore.getPackageManager()
            pm.getApplicationLabel(info).toString() to pm.getApplicationIcon(info).toBitmap(128, 128)
        } catch (e: Exception) {
            (Uri.parse(source).lastPathSegment ?: source) to null
        }
    }

    private fun startCreating(source: String, count: Int, withGms: Boolean, folder: String?) {
        setBusy(true)
        val progress = showProgress()
        progress.update(getString(R.string.creating_clone, 1, count), 0, count)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                repo.createClones(source, count, withGms, folder, { progress.cancelled.get() }) { current ->
                    runOnUiThread {
                        progress.update(getString(R.string.creating_clone, current, count), current - 1, count)
                    }
                }
            }
            progress.dialog.dismiss()
            setBusy(false)
            refresh()

            when {
                result.created == 0 && result.cancelled -> {}
                result.created == 0 ->
                    MaterialDialog(this@MainActivity).rounded().show {
                        title(R.string.clone_failed_title)
                        message(text = result.lastError ?: getString(R.string.unknown_error))
                        positiveButton(R.string.done)
                    }
                result.gmsFailed > 0 ->
                    MaterialDialog(this@MainActivity).rounded().show {
                        title(R.string.gms_partial_title)
                        message(
                            text = getString(
                                R.string.gms_partial_msg,
                                result.gmsFailed,
                                result.lastGmsError ?: getString(R.string.unknown_error)
                            )
                        )
                        positiveButton(R.string.done)
                    }
                result.cancelled -> toast(getString(R.string.stopped_after, result.created))
                else -> toast(getString(R.string.clones_created, result.created))
            }
        }
    }

    // ------------------------------------------------------------------ per-clone actions

    private fun launchClone(clone: CloneInfo) {
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try { repo.launch(clone) } catch (e: Exception) { Log.e(TAG, "launch: ${e.message}"); false }
            }
            setBusy(false)
            if (!ok) toast(R.string.start_fail)
        }
    }

    private fun showCloneMenu(anchor: View, clone: CloneInfo) {
        PopupMenu(this, anchor).also { menu ->
            menu.inflate(R.menu.clone_menu)
            menu.menu.findItem(R.id.clone_gms).isVisible = clone.gmsInstalled == false
            menu.menu.findItem(R.id.clone_gms_remove).isVisible = clone.gmsInstalled == true
            menu.menu.findItem(R.id.clone_play).isVisible = clone.gmsInstalled == true
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.clone_rename -> renameClone(clone)
                    R.id.clone_move -> moveToFolder(clone)
                    R.id.clone_duplicate -> showCloneDialog(repo.sourceFor(clone), clone)
                    R.id.clone_gms -> installGms(clone)
                    R.id.clone_gms_remove -> removeGms(clone)
                    R.id.clone_install_apk -> {
                        apkTarget = clone
                        pickApkForClone.launch("application/vnd.android.package-archive")
                    }
                    R.id.clone_play -> {
                        // microG has its own settings screen (sign in there); Google's GMS has none,
                        // then the Play Store is opened instead.
                        val core = BlackBoxCore.get()
                        val ok = listOf("com.google.android.gms", "com.android.vending").any { pkg ->
                            try { core.isInstalled(pkg, clone.userId) && core.launchApk(pkg, clone.userId) } catch (e: Exception) { false }
                        }
                        if (!ok) toast(R.string.play_not_in_clone)
                    }
                    R.id.clone_shortcut -> createShortcut(clone)
                    R.id.clone_stop -> {
                        repo.stop(clone)
                        toast(getString(R.string.is_stop, clone.displayName))
                    }
                    R.id.clone_clear -> confirmClear(clone)
                    R.id.clone_delete -> confirmDelete(clone)
                }
                true
            }
            menu.show()
        }
    }

    private fun renameClone(clone: CloneInfo) {
        MaterialDialog(this).rounded().show {
            title(R.string.rename)
            input(hintRes = R.string.rename_hint, prefill = clone.displayName) { _, text ->
                repo.rename(clone, text.toString())
                refresh()
            }
            positiveButton(R.string.done)
            negativeButton(R.string.cancel)
        }
    }

    private fun moveToFolder(clone: CloneInfo) {
        val folders = repo.folders(allClones)
        val options = ArrayList<String>()
        options.add(getString(R.string.no_folder))
        options.add(getString(R.string.new_folder))
        options.addAll(folders)
        MaterialDialog(this).rounded().show {
            title(R.string.move_to_folder)
            listItems(items = options) { _, index, _ ->
                when (index) {
                    0 -> { repo.setFolder(clone, null); refresh() }
                    1 -> askFolderName(null) { name -> repo.setFolder(clone, name); refresh() }
                    else -> { repo.setFolder(clone, folders[index - 2]); refresh() }
                }
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun askFolderName(prefill: String?, onName: (String) -> Unit) {
        MaterialDialog(this).rounded().show {
            title(if (prefill == null) R.string.new_folder else R.string.rename_folder)
            input(hintRes = R.string.folder_name_hint, prefill = prefill ?: "") { _, text ->
                val name = text.toString().trim()
                if (name.isNotEmpty()) onName(name)
            }
            positiveButton(R.string.done)
            negativeButton(R.string.cancel)
        }
    }

    private fun installGms(clone: CloneInfo) {
        setBusy(true)
        lifecycleScope.launch {
            val (ok, msg) = withContext(Dispatchers.IO) {
                try { repo.installGoogleServices(clone) } catch (e: Exception) { false to e.message }
            }
            setBusy(false)
            refresh()
            if (ok) toast(R.string.gms_installed_ok)
            else toast(getString(R.string.gms_installed_fail, msg ?: getString(R.string.unknown_error)))
        }
    }

    private fun removeGms(clone: CloneInfo) {
        setBusy(true)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { try { repo.removeGoogleServices(clone) } catch (e: Exception) { Log.e(TAG, "removeGms: ${e.message}") } }
            setBusy(false)
            refresh()
            toast(R.string.gms_removed)
        }
    }

    private fun createShortcut(clone: CloneInfo) = ShortcutHelper.pinClone(this, clone)

    /** Clone waiting for an APK picked with "Install APK into this clone" (e.g. microG). */
    private var apkTarget: CloneInfo? = null

    private val pickApkForClone =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val clone = apkTarget ?: return@registerForActivityResult
            apkTarget = null
            if (uri == null) return@registerForActivityResult
            setBusy(true)
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    try { BlackBoxCore.get().installPackageAsUser(uri, clone.userId) } catch (e: Exception) { null }
                }
                setBusy(false)
                refresh()
                if (result != null && result.success) toast(getString(R.string.apk_installed_in_clone, result.packageName ?: ""))
                else toast(getString(R.string.gms_installed_fail, result?.msg ?: getString(R.string.unknown_error)))
            }
        }

    private fun confirmClear(clone: CloneInfo) {
        MaterialDialog(this).rounded().show {
            title(R.string.app_clear)
            message(text = getString(R.string.app_clear_hint, clone.displayName))
            positiveButton(R.string.done) {
                repo.clearData(clone)
                toast(R.string.clear_success)
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun confirmDelete(clone: CloneInfo) {
        MaterialDialog(this).rounded().show {
            title(R.string.delete_clone)
            message(text = getString(R.string.delete_clone_hint, clone.displayName))
            positiveButton(R.string.done) { deleteClones(listOf(clone)) }
            negativeButton(R.string.cancel)
        }
    }

    /** Deletes in the background with a progress dialog that can be stopped. */
    private fun deleteClones(list: List<CloneInfo>) {
        if (list.isEmpty()) return
        setBusy(true)
        val progress = showProgress()
        progress.update(getString(R.string.deleting_clone, 1, list.size), 0, list.size)
        lifecycleScope.launch {
            val done = withContext(Dispatchers.IO) {
                repo.deleteMany(list, { progress.cancelled.get() }) { current ->
                    runOnUiThread {
                        progress.update(getString(R.string.deleting_clone, current, list.size), current - 1, list.size)
                    }
                }
            }
            progress.dialog.dismiss()
            setBusy(false)
            refresh()
            toast(getString(R.string.clones_deleted, done))
        }
    }

    // ------------------------------------------------------------------ folders

    private fun showFolderMenu(anchor: View, folder: String) {
        PopupMenu(this, anchor).also { menu ->
            menu.inflate(R.menu.folder_menu)
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.folder_rename -> askFolderName(folder) { name ->
                        repo.renameFolder(folder, name, allClones)
                        refresh()
                    }
                    R.id.folder_pin -> pinView(folder, false)
                    R.id.folder_delete_keep -> {
                        repo.deleteFolder(folder, allClones)
                        refresh()
                    }
                    R.id.folder_delete_all -> {
                        val inside = allClones.filter { it.folder == folder }
                        MaterialDialog(this).rounded().show {
                            title(R.string.delete_folder_all)
                            message(text = getString(R.string.delete_folder_all_hint, folder, inside.size))
                            positiveButton(R.string.done) {
                                repo.deleteFolder(folder, allClones)
                                deleteClones(inside)
                            }
                            negativeButton(R.string.cancel)
                        }
                    }
                }
                true
            }
            menu.show()
        }
    }

    /**
     * Android does not let an app create a real launcher folder, so this pins a shortcut that opens
     * the chosen folder (or the list of all clones) directly inside this app.
     */
    private fun pinView(folder: String?, all: Boolean) {
        val label = folder ?: getString(R.string.all_clones)
        val sample = allClones.firstOrNull { folder == null || it.folder == folder }
        ShortcutHelper.pinView(this, "view_${folder ?: if (all) "all" else "root"}", label, sample) {
            putExtra(EXTRA_FOLDER, folder ?: "")
            putExtra(EXTRA_ALL, all)
        }
    }

    // ------------------------------------------------------------------ menu

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.main_all -> { currentFolder = null; showAll = true; render() }
            R.id.main_pin -> pinView(currentFolder, showAll || currentFolder == null)
            R.id.main_delete_all -> {
                val list = allClones
                if (list.isEmpty()) return true
                MaterialDialog(this).rounded().show {
                    title(R.string.delete_all_clones)
                    message(text = getString(R.string.delete_all_hint, list.size))
                    positiveButton(R.string.done) { deleteClones(list) }
                    negativeButton(R.string.cancel)
                }
            }
            R.id.main_gms -> startActivity(Intent(this, GmsManagerActivity::class.java))
            R.id.main_diag -> DiagnosticsDialog.show(this)
            R.id.main_setting -> SettingActivity.start(this)
            R.id.fake_location ->
                startActivity(Intent(this, FakeManagerActivity::class.java).putExtra("userID", 0))
            android.R.id.home -> goUp()
        }
        return true
    }

    // ------------------------------------------------------------------ permissions

    private fun checkStoragePermission() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                if (!android.os.Environment.isExternalStorageManager()) showStoragePermissionDialog()
            } else {
                val granted = listOf(
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    android.Manifest.permission.READ_EXTERNAL_STORAGE
                ).all {
                    androidx.core.content.ContextCompat.checkSelfPermission(this, it) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                }
                if (!granted) {
                    androidx.core.app.ActivityCompat.requestPermissions(
                        this,
                        arrayOf(
                            android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                        ),
                        STORAGE_PERMISSION_REQUEST_CODE
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "checkStoragePermission: ${e.message}")
        }
    }

    private fun showStoragePermissionDialog() {
        MaterialDialog(this).rounded().show {
            title(text = "Storage permission")
            message(
                text = "Cloned apps need “All files access” to run correctly. " +
                    "Tap Grant and enable it on the next screen."
            )
            positiveButton(text = "Grant") { openAllFilesAccessSettings() }
            negativeButton(text = "Later")
            cancelable(false)
        }
    }

    private fun openAllFilesAccessSettings() {
        try {
            val intent = Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            intent.data = Uri.parse("package:$packageName")
            storagePermissionResult.launch(intent)
        } catch (e: Exception) {
            try {
                storagePermissionResult.launch(
                    Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                )
            } catch (e2: Exception) {
                Log.e(TAG, "openAllFilesAccessSettings: ${e2.message}")
            }
        }
    }

    private val storagePermissionResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    private fun checkVpnPermission() {
        try {
            VpnService.prepare(this)?.let { vpnPermissionResult.launch(it) }
        } catch (e: Exception) {
            Log.e(TAG, "checkVpnPermission: ${e.message}")
        }
    }

    private val vpnPermissionResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
}
