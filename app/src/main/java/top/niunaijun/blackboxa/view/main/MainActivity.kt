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
import com.afollestad.materialdialogs.list.listItemsMultiChoice
import com.afollestad.materialdialogs.list.listItemsSingleChoice
import androidx.appcompat.widget.SearchView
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
import top.niunaijun.blackboxa.util.Links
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
    /** Text typed in the home-screen search (folders and clones). */
    private var query = ""

    companion object {
        private const val TAG = "MainActivity"
        private const val STORAGE_PERMISSION_REQUEST_CODE = 1001
        /** How many clones one batch may create. Run another batch for more. */
        private const val MAX_CLONES_AT_ONCE = 500
        const val EXTRA_FOLDER = "view_folder"
        const val EXTRA_ALL = "view_all"
        private const val MIN_COLUMNS = 1
        private const val MAX_COLUMNS = 6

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
        val defaultColumns = (widthDp / 170).toInt().coerceIn(2, 5)
        val columns = PreferenceManager.getDefaultSharedPreferences(this)
            .getInt("grid_columns", defaultColumns).coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        adapter.columns = columns
        viewBinding.recyclerView.layoutManager = GridLayoutManager(this, columns)
        viewBinding.recyclerView.adapter = adapter
        initPinchZoom()
        viewBinding.fastScroller.attach(viewBinding.recyclerView) { pos ->
            when (val item = adapter.currentList.getOrNull(pos)) {
                is HomeItem.Clone -> item.info.displayName.trim().take(1).uppercase()
                is HomeItem.Folder -> item.name.trim().take(1).uppercase()
                else -> null
            }
        }
        viewBinding.fab.setOnClickListener { pickApp() }
        viewBinding.fab.setOnLongClickListener { pickApp(multi = true); true }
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
            healGoogle()
        }
    }

    /** Clones already tried this session, so a failing reinstall is not retried in a loop. */
    private val healTried = HashSet<String>()

    /** Puts Google services back in clones that lost them without the user turning them off. */
    private fun healGoogle() {
        if (busy) return
        val missing = repo.clonesMissingGoogle(allClones)
            .filter { healTried.add("${it.userId}/${it.packageName}") }
        if (missing.isEmpty()) return
        setBusy(true)
        val bar = Snackbar.make(viewBinding.root, getString(R.string.gms_restoring, missing.size), Snackbar.LENGTH_INDEFINITE)
            .setAnchorView(viewBinding.fab)
        bar.show()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                missing.forEach { c -> try { repo.installGoogleServices(c) } catch (t: Throwable) { Log.w(TAG, "heal: $t") } }
            }
            bar.dismiss()
            setBusy(false)
            refresh()
        }
    }

    /** Builds what the grid shows for the current location (top level, a folder, or everything). */
    private fun render() {
        val items = ArrayList<HomeItem>()
        val title: String
        val q = query.trim()
        fun folderItem(name: String): HomeItem.Folder {
            val inside = allClones.filter { it.folder == name }
            return HomeItem.Folder(name, inside.size, inside.take(4).map { it.icon })
        }
        when {
            q.isNotEmpty() -> {
                // Search everywhere: matching folders first, then every matching clone.
                title = getString(R.string.search_results)
                val scope = if (currentFolder != null) allClones.filter { it.folder == currentFolder } else allClones
                if (currentFolder == null) {
                    sortFolders(repo.folders(allClones).filter { it.contains(q, true) })
                        .forEach { items.add(folderItem(it)) }
                }
                sortClones(scope.filter {
                    it.displayName.contains(q, true) || it.appLabel.contains(q, true) ||
                        it.packageName.contains(q, true) || (it.folder?.contains(q, true) ?: false)
                }).forEach { items.add(HomeItem.Clone(it)) }
            }
            showAll -> {
                title = getString(R.string.all_clones)
                sortClones(allClones).forEach { items.add(HomeItem.Clone(it)) }
            }
            currentFolder != null -> {
                title = currentFolder!!
                sortClones(allClones.filter { it.folder == currentFolder }).forEach { items.add(HomeItem.Clone(it)) }
            }
            else -> {
                title = getString(R.string.app_name)
                sortFolders(repo.folders(allClones)).forEach { items.add(folderItem(it)) }
                sortClones(allClones.filter { it.folder == null }).forEach { items.add(HomeItem.Clone(it)) }
            }
        }
        adapter.submitList(items)
        viewBinding.emptyView.visibility = if (items.isEmpty() && loadedOnce && q.isEmpty()) View.VISIBLE else View.GONE
        viewBinding.toolbarLayout.toolbar.title = title
        val nested = showAll || currentFolder != null
        supportActionBar?.setDisplayHomeAsUpEnabled(nested)
        backCallback.isEnabled = nested
    }

    // ------------------------------------------------------------------ sorting

    private val sortModes = listOf("created", "newest", "name", "name_desc", "app")

    private fun sortMode() =
        PreferenceManager.getDefaultSharedPreferences(this).getString("home_sort", "created") ?: "created"

    private fun sortClones(list: List<CloneInfo>): List<CloneInfo> = when (sortMode()) {
        "newest" -> list.sortedWith(compareByDescending<CloneInfo> { it.createdAt }.thenByDescending { it.userId })
        "name" -> list.sortedBy { it.displayName.lowercase() }
        "name_desc" -> list.sortedByDescending { it.displayName.lowercase() }
        "app" -> list.sortedWith(compareBy<CloneInfo> { it.appLabel.lowercase() }.thenBy { it.ordinal })
        else -> list
    }

    private fun sortFolders(list: List<String>): List<String> = when (sortMode()) {
        "name_desc" -> list.sortedByDescending { it.lowercase() }
        "newest" -> list.sortedByDescending { f -> allClones.filter { it.folder == f }.maxOfOrNull { it.createdAt } ?: 0L }
        "app" -> list.sortedByDescending { f -> allClones.count { it.folder == f } }
        else -> list.sortedBy { it.lowercase() }
    }

    /** Fixed links to the app's own places (a clone's or folder's link is in its own menu). */
    private fun showAppLinks() {
        val items = listOf(
            getString(R.string.link_open) to Links.open(),
            getString(R.string.link_settings) to Links.settings(),
            getString(R.string.link_google) to Links.google(),
            getString(R.string.link_all) to Links.all(),
            getString(R.string.link_backup) to Links.backup()
        )
        MaterialDialog(this).rounded().show {
            title(R.string.links_title)
            listItems(items = items.map { "${it.first}\n${it.second}" }) { _, index, _ ->
                Links.showDialog(this@MainActivity, items[index].first, items[index].second)
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun chooseSize() {
        val lm = viewBinding.recyclerView.layoutManager as GridLayoutManager
        val labels = (MIN_COLUMNS..MAX_COLUMNS).map { resources.getQuantityString(R.plurals.columns_n, it, it) }
        MaterialDialog(this).rounded().show {
            title(R.string.tile_size)
            message(R.string.tile_size_hint)
            listItemsSingleChoice(items = labels, initialSelection = lm.spanCount - MIN_COLUMNS) { _, index, _ ->
                setColumns(index + MIN_COLUMNS)
            }
            positiveButton(R.string.done)
        }
    }

    private fun chooseSort() {
        val labels = listOf(
            R.string.sort_created, R.string.sort_newest, R.string.sort_name,
            R.string.sort_name_desc, R.string.sort_app
        ).map { getString(it) }
        MaterialDialog(this).rounded().show {
            title(R.string.sort_title)
            listItemsSingleChoice(
                items = labels, initialSelection = sortModes.indexOf(sortMode()).coerceAtLeast(0)
            ) { _, index, _ ->
                PreferenceManager.getDefaultSharedPreferences(this@MainActivity).edit()
                    .putString("home_sort", sortModes[index]).apply()
                render()
            }
            positiveButton(R.string.done)
        }
    }

    // ------------------------------------------------------------------ pinch to zoom

    /** Pinch out = bigger tiles (fewer columns), pinch in = smaller tiles, like a gallery. */
    private fun initPinchZoom() {
        val rv = viewBinding.recyclerView
        var accumulated = 1f
        val detector = android.view.ScaleGestureDetector(this,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean {
                    accumulated = 1f
                    return true
                }

                override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                    accumulated *= d.scaleFactor
                    val lm = rv.layoutManager as GridLayoutManager
                    val next = when {
                        accumulated > 1.25f -> lm.spanCount - 1
                        accumulated < 0.8f -> lm.spanCount + 1
                        else -> return true
                    }.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
                    accumulated = 1f
                    if (next != lm.spanCount) setColumns(next)
                    return true
                }
            })
        rv.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(r: RecyclerView, e: android.view.MotionEvent): Boolean {
                detector.onTouchEvent(e)
                return e.pointerCount > 1 || detector.isInProgress
            }

            override fun onTouchEvent(r: RecyclerView, e: android.view.MotionEvent) {
                detector.onTouchEvent(e)
            }
        })
    }

    private fun setColumns(n: Int) {
        val rv = viewBinding.recyclerView
        val lm = rv.layoutManager as GridLayoutManager
        val first = lm.findFirstVisibleItemPosition()
        androidx.transition.TransitionManager.beginDelayedTransition(
            rv, androidx.transition.ChangeBounds().setDuration(220)
        )
        lm.spanCount = n
        adapter.columns = n
        if (first >= 0) lm.scrollToPosition(first)
        rv.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        PreferenceManager.getDefaultSharedPreferences(this).edit().putInt("grid_columns", n).apply()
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
                .setAction(R.string.crash_share) { DiagnosticsDialog.show(this@MainActivity) }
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

    private fun pickApp(multi: Boolean = false) {
        if (busy) return
        val intent = Intent(this, ListActivity::class.java)
        intent.putExtra("userID", -1) // -1: do not mark anything as "already installed"
        intent.putExtra(ListActivity.EXTRA_MULTI, multi)
        apkPathResult.launch(intent)
    }

    private val apkPathResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                val many = it.data?.getStringArrayListExtra(ListActivity.EXTRA_SOURCES)
                if (!many.isNullOrEmpty()) showMultiCloneDialog(many)
                else it.data?.getStringExtra("source")?.let { source -> showCloneDialog(source, null) }
            }
        }

    /** Several different apps were picked: clone each of them (N times) into one folder. */
    private fun showMultiCloneDialog(sources: List<String>) {
        val described = sources.map { describeSource(it, null) }
        val gmsSupported = try { BlackBoxCore.get().isSupportGms } catch (e: Throwable) { false }
        MaterialDialog(this).rounded().show {
            customView(R.layout.dialog_clone, scrollable = true)
            val v = getCustomView()
            val countView = v.findViewById<EditText>(R.id.count)
            val folderInput = v.findViewById<EditText>(R.id.folderInput)
            val gmsSwitch = v.findViewById<SwitchMaterial>(R.id.gmsSwitch)
            val gmsHint = v.findViewById<TextView>(R.id.gmsHint)
            v.findViewById<TextView>(R.id.dlgName).text = getString(
                R.string.multi_apps_title, sources.size, described.joinToString(", ") { it.first }
            )
            val iconView = v.findViewById<ImageView>(R.id.dlgIcon)
            described.firstOrNull()?.second?.let { iconView.setImageBitmap(it) }
                ?: iconView.setImageResource(R.mipmap.ic_launcher)
            folderInput.setText(currentFolder ?: "")

            fun count() = (countView.text.toString().toIntOrNull() ?: 1).coerceIn(1, MAX_CLONES_AT_ONCE)
            v.findViewById<View>(R.id.btnMinus).setOnClickListener {
                countView.setText((count() - 1).coerceAtLeast(1).toString())
            }
            v.findViewById<View>(R.id.btnPlus).setOnClickListener {
                countView.setText((count() + 1).coerceAtMost(MAX_CLONES_AT_ONCE).toString())
            }
            val quickRow = v.findViewById<LinearLayout>(R.id.quickRow)
            for (n in listOf(1, 2, 3, 5, 10, 25)) {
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
            gmsSwitch.isChecked = PreferenceManager.getDefaultSharedPreferences(this@MainActivity)
                .getBoolean("default_gms", true)
            if (!gmsSupported) {
                gmsSwitch.isChecked = false
                gmsSwitch.isEnabled = false
                gmsHint.setText(R.string.gms_missing_on_phone)
            }
            positiveButton(R.string.create) {
                val folder = folderInput.text.toString().trim().takeIf { it.isNotEmpty() }
                val gms = gmsSwitch.isChecked && gmsSupported
                val jobs = ArrayList<CloneRepository.BatchJob>()
                repeat(count()) { sources.forEach { src -> jobs.add(CloneRepository.BatchJob(src, folder, gms)) } }
                runBatch(jobs)
            }
            negativeButton(R.string.cancel)
        }
    }

    /** Creates a list of clones of different apps with one stoppable progress dialog. */
    private fun runBatch(jobs: List<CloneRepository.BatchJob>) {
        if (jobs.isEmpty()) return
        setBusy(true)
        val progress = showProgress()
        progress.update(getString(R.string.creating_clone, 1, jobs.size), 0, jobs.size)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                repo.createBatch(jobs, { progress.cancelled.get() }) { current, total ->
                    runOnUiThread {
                        progress.update(getString(R.string.creating_clone, current, total), current - 1, total)
                    }
                }
            }
            progress.dialog.dismiss()
            setBusy(false)
            refresh()
            showCreateResult(result)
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
            showCreateResult(result)
        }
    }

    private fun showCreateResult(result: CloneRepository.CreateResult) {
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
                    R.id.clone_link -> Links.showDialog(this, clone.displayName, Links.clone(clone))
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
                    R.id.folder_add_apps -> { openFolder(folder); pickApp(multi = true) }
                    R.id.folder_add_existing -> addExistingToFolder(folder)
                    R.id.folder_duplicate -> duplicateFolder(folder)
                    R.id.folder_gms -> GmsManagerActivity.start(this, folder)
                    R.id.folder_link -> Links.showDialog(this, folder, Links.folder(folder))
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

    /** Move clones that already exist (any app) into [folder]. */
    private fun addExistingToFolder(folder: String) {
        val candidates = sortClones(allClones.filter { it.folder != folder })
        if (candidates.isEmpty()) { toast(R.string.nothing_to_add); return }
        val labels = candidates.map { c -> c.displayName + (c.folder?.let { "  ·  $it" } ?: "") }
        MaterialDialog(this).rounded().show {
            title(text = getString(R.string.add_existing_to, folder))
            listItemsMultiChoice(items = labels) { _, indices, _ ->
                indices.forEach { repo.setFolder(candidates[it], folder) }
                refresh()
            }
            positiveButton(R.string.done)
            negativeButton(R.string.cancel)
        }
    }

    /**
     * Makes new folders with a fresh clone of every app in [folder] (same apps, same count,
     * Google services where the original had them). New clones start with empty data.
     */
    private fun duplicateFolder(folder: String) {
        val inside = allClones.filter { it.folder == folder }
        if (inside.isEmpty()) { toast(R.string.folder_empty); return }
        MaterialDialog(this).rounded().show {
            title(R.string.duplicate_folder)
            message(text = getString(R.string.duplicate_folder_hint, folder, inside.size))
            input(
                hintRes = R.string.how_many_folder_copies, prefill = "1",
                inputType = android.text.InputType.TYPE_CLASS_NUMBER, maxLength = 3
            ) { _, text ->
                val copies = (text.toString().toIntOrNull() ?: 1).coerceIn(1, 100)
                lifecycleScope.launch {
                    val jobs = withContext(Dispatchers.IO) {
                        val sources = inside.map { repo.sourceFor(it) to (it.gmsInstalled == true) }
                        val taken = HashSet<String>()
                        val list = ArrayList<CloneRepository.BatchJob>()
                        repeat(copies) {
                            val name = repo.freeFolderName(folder, allClones, taken)
                            taken.add(name)
                            sources.forEach { (src, gms) -> list.add(CloneRepository.BatchJob(src, name, gms)) }
                        }
                        list
                    }
                    runBatch(jobs)
                }
            }
            positiveButton(R.string.create)
            negativeButton(R.string.cancel)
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
        val searchItem = menu?.findItem(R.id.main_search)
        (searchItem?.actionView as? SearchView)?.apply {
            queryHint = getString(R.string.search_hint)
            maxWidth = Int.MAX_VALUE
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(q: String?) = true
                override fun onQueryTextChange(q: String?): Boolean {
                    this@MainActivity.query = q ?: ""
                    render()
                    return true
                }
            })
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.main_all -> { currentFolder = null; showAll = true; render() }
            R.id.main_sort -> chooseSort()
            R.id.main_backup -> startActivity(Intent(this, top.niunaijun.blackboxa.view.backup.BackupActivity::class.java))
            R.id.main_links -> showAppLinks()
            R.id.main_size -> chooseSize()
            R.id.main_multi -> pickApp(multi = true)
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
