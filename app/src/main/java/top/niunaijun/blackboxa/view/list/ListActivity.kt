package top.niunaijun.blackboxa.view.list

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import java.text.Normalizer
import java.util.Locale
import com.ferfalk.simplesearchview.SimpleSearchView
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.InstalledAppBean
import top.niunaijun.blackboxa.data.CloneRepository
import top.niunaijun.blackboxa.databinding.ActivityListBinding
import top.niunaijun.blackboxa.databinding.ItemPackageBinding
import top.niunaijun.blackboxa.databinding.ItemRecentAppBinding
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.view.base.BaseActivity

class ListActivity : BaseActivity() {

    private val viewBinding: ActivityListBinding by inflate()

    private val mAdapter = AppsAdapter()

    /** Multi-select: pick several different apps and clone them all in one go. */
    private var multi = false
    private val selected = LinkedHashSet<String>()

    private lateinit var viewModel: ListViewModel

    private lateinit var layoutManager: LinearLayoutManager

    /** All apps, sorted the same way as the side index (Hebrew/Latin groups, then name). */
    private var appList: List<InstalledAppBean> = ArrayList()

    /** What the list currently shows (after the text search). */
    private var shown: List<InstalledAppBean> = ArrayList()

    /** Text typed in the search box. */
    private var query = ""

    private val hebrewFirst = Locale.getDefault().language.let { it == "he" || it == "iw" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(viewBinding.root)

        initToolbar(viewBinding.toolbarLayout.toolbar, R.string.installed_app, true)

        layoutManager = LinearLayoutManager(this)
        viewBinding.recyclerView.layoutManager = layoutManager
        viewBinding.recyclerView.adapter = mAdapter
        viewBinding.multiFab.setOnClickListener { finishWithSelection() }
        if (intent.getBooleanExtra(EXTRA_MULTI, false)) setMulti(true)
        viewBinding.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val pos = layoutManager.findFirstVisibleItemPosition()
                viewBinding.letterIndex.highlight(shown.getOrNull(pos)?.let { letterOf(it.name) })
            }
        })

        viewBinding.recentList.layoutManager =
                LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)

        initLetterIndex()
        initSearchView()
        initViewModel()
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    // ---------------------------------------------------------------- side index

    private fun initLetterIndex() {
        val bubble = viewBinding.letterBubble
        viewBinding.letterIndex.onLetter = { l, centerY ->
            if (l == null) {
                bubble.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(180)
                        .withEndAction { bubble.visibility = View.INVISIBLE }.start()
            } else {
                bubble.text = l
                val y = (centerY - dp(32f)).coerceIn(0f,
                        (viewBinding.letterIndex.height - dp(64f)).coerceAtLeast(0f))
                if (bubble.visibility != View.VISIBLE) {
                    bubble.translationY = y
                    bubble.scaleX = 0f; bubble.scaleY = 0f; bubble.alpha = 0f
                    bubble.visibility = View.VISIBLE
                    bubble.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200)
                            .setInterpolator(OvershootInterpolator()).withEndAction(null).start()
                } else {
                    bubble.animate().translationY(y).setDuration(90).start()
                }
                scrollToLetter(l)
            }
        }
    }

    private fun scrollToLetter(l: String) {
        val target = shown.indexOfFirst { letterOf(it.name) == l }
        if (target < 0) return
        val rv = viewBinding.recyclerView
        rv.stopScroll()
        // Far away: jump close first so the animated part stays short and quick.
        val first = layoutManager.findFirstVisibleItemPosition()
        if (first >= 0 && Math.abs(first - target) > 12) {
            layoutManager.scrollToPositionWithOffset(if (target > first) target - 8 else target + 8, 0)
        }
        val scroller = object : LinearSmoothScroller(this) {
            override fun getVerticalSnapPreference() = SNAP_TO_START
            override fun calculateSpeedPerPixel(dm: android.util.DisplayMetrics) =
                    40f / dm.densityDpi
        }
        scroller.targetPosition = target
        rv.post { layoutManager.startSmoothScroll(scroller) }
    }

    private fun rank(l: String): Int {
        val c = l[0]
        return when {
            l == "#" -> 3
            c in 'א'..'ת' -> if (hebrewFirst) 0 else 1
            c in 'A'..'Z' -> if (hebrewFirst) 1 else 0
            else -> 2
        }
    }

    private fun buildLetterIndex() {
        val letters = shown.map { letterOf(it.name) }.distinct()
        viewBinding.letterIndex.letters = letters
        viewBinding.letterIndex.visibility = if (letters.size > 1) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------ cloned before

    private fun buildRecent() {
        val byPkg = appList.associateBy { it.packageName }
        val history = CloneRepository().cloneHistory()
        val recent = LinkedHashMap<String, InstalledAppBean>()
        history.forEach { p -> byPkg[p]?.let { recent[p] = it } }
        appList.filter { it.isInstall }.forEach { recent.putIfAbsent(it.packageName, it) }
        val items = recent.values.toList()
        viewBinding.recentList.adapter = RecentAdapter(items)
        updateRecentVisibility(items.isNotEmpty())
    }

    private fun updateRecentVisibility(hasItems: Boolean = (viewBinding.recentList.adapter?.itemCount ?: 0) > 0) {
        viewBinding.recentSection.visibility =
                if (hasItems && query.isEmpty()) View.VISIBLE else View.GONE
    }

    private inner class RecentAdapter(val items: List<InstalledAppBean>) :
            RecyclerView.Adapter<RecentAdapter.VH>() {
        inner class VH(val b: ItemRecentAppBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                VH(ItemRecentAppBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.b.icon.setImageDrawable(item.icon)
            holder.b.name.text = item.name
            holder.b.root.setOnClickListener { onAppTapped(item) }
        }
    }

    // ------------------------------------------------------------------- search

    private fun initSearchView() {
        viewBinding.searchView.setOnQueryTextListener(
                object : SimpleSearchView.OnQueryTextListener {
                    override fun onQueryTextChange(newText: String): Boolean {
                        query = newText
                        filterApp()
                        return true
                    }

                    override fun onQueryTextCleared(): Boolean {
                        return true
                    }

                    override fun onQueryTextSubmit(query: String): Boolean {
                        return true
                    }
                }
        )
    }

    private fun initViewModel() {
        viewModel =
                ViewModelProvider(this, InjectionUtil.getListFactory())
                        .get(ListViewModel::class.java)
        val userID = intent.getIntExtra("userID", 0)
        viewModel.getInstallAppList(userID)
        if (!multi) viewBinding.toolbarLayout.toolbar.setTitle(R.string.installed_app)

        viewModel.loadingLiveData.observe(this) {
            if (it) {
                viewBinding.stateView.showLoading()
            } else {
                viewBinding.stateView.showContent()
            }
        }

        viewModel.appsLiveData.observe(this) {
            if (it != null) try {
                this.appList = it.sortedWith(compareBy(
                        { app -> rank(letterOf(app.name)) },
                        { app -> letterOf(app.name) },
                        { app -> app.name.lowercase() }))
                viewBinding.searchView.setQuery("", false)
                query = ""
                filterApp()
                buildRecent()
                if (it.isNotEmpty()) {
                    viewBinding.stateView.showContent()
                    viewModel.previewInstalledList()
                } else {
                    viewBinding.stateView.showEmpty()
                }
            } catch (t: Throwable) {
                // Never leave the picker stuck on the spinner (or take the app down) over one bad entry.
                android.util.Log.e("ListActivity", "showing app list failed", t)
                shown = it
                mAdapter.notifyDataSetChanged()
                viewBinding.stateView.showContent()
            }
        }
    }

    private fun filterApp() {
        shown = this.appList.filter {
            query.isEmpty() || it.name.contains(query, true) ||
                    it.packageName.contains(query, true)
        }
        mAdapter.notifyDataSetChanged()
        buildLetterIndex()
        updateRecentVisibility()
    }

    /** First letter used for the index: ignores case, accents and Hebrew final forms (ך→כ ...). */
    private fun letterOf(name: String): String {
        val first = name.trim().firstOrNull { it.isLetterOrDigit() } ?: return "#"
        if (first.isDigit()) return "#"
        val plain = Normalizer.normalize(first.toString(), Normalizer.Form.NFD).first().uppercaseChar()
        val mapped = when (plain) {
            'ך' -> 'כ'
            'ם' -> 'מ'
            'ן' -> 'נ'
            'ף' -> 'פ'
            'ץ' -> 'צ'
            else -> plain
        }
        return if (mapped.isLetter()) mapped.toString() else "#"
    }

    // ------------------------------------------------------------- main list

    private fun onAppTapped(item: InstalledAppBean) {
        if (!multi) { finishWithResult(item.packageName); return }
        if (!selected.remove(item.packageName)) selected.add(item.packageName)
        mAdapter.notifyDataSetChanged()
        updateMultiFab()
    }

    private fun setMulti(on: Boolean) {
        multi = on
        if (!on) selected.clear()
        mAdapter.notifyDataSetChanged()
        updateMultiFab()
        viewBinding.toolbarLayout.toolbar.title =
                getString(if (on) R.string.pick_apps_title else R.string.installed_app)
    }

    private fun updateMultiFab() {
        val fab = viewBinding.multiFab
        if (multi && selected.isNotEmpty()) {
            fab.text = getString(R.string.clone_selected, selected.size)
            if (fab.visibility != View.VISIBLE) {
                fab.visibility = View.VISIBLE
                fab.translationY = dp(80f)
                fab.animate().translationY(0f).setDuration(220).start()
            }
        } else {
            fab.visibility = View.GONE
        }
    }

    private fun finishWithSelection() {
        if (selected.isEmpty()) return
        if (selected.size == 1) { finishWithResult(selected.first()); return }
        intent.putStringArrayListExtra(EXTRA_SOURCES, ArrayList(selected))
        setResult(Activity.RESULT_OK, intent)
        finish()
    }

    private inner class AppsAdapter : RecyclerView.Adapter<AppsAdapter.VH>() {
        inner class VH(val b: ItemPackageBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                VH(ItemPackageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = shown[position]
            val b = holder.b
            b.icon.setImageDrawable(item.icon)
            b.name.text = item.name
            b.packageName.text = item.packageName
            b.cornerLabel.visibility = if (item.isInstall) View.VISIBLE else View.GONE
            b.check.visibility = if (multi) View.VISIBLE else View.GONE
            b.check.setImageResource(
                    if (item.packageName in selected) R.drawable.ic_check_circle else R.drawable.ic_circle_outline)
            b.root.setOnClickListener { onAppTapped(item) }
            b.root.setOnLongClickListener {
                if (!multi) setMulti(true)
                onAppTapped(item)
                true
            }
        }
    }

    private val openDocumentedResult =
            registerForActivityResult(ActivityResultContracts.GetContent()) {
                it?.run { finishWithResult(it.toString()) }
            }

    private fun finishWithResult(source: String) {
        intent.putExtra("source", source)
        setResult(Activity.RESULT_OK, intent)
        val imm: InputMethodManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        window.peekDecorView()?.run { imm.hideSoftInputFromWindow(windowToken, 0) }
        finish()
    }

    override fun onBackPressed() {
        if (viewBinding.searchView.isSearchOpen) {
            viewBinding.searchView.closeSearch()
        } else if (multi && !intent.getBooleanExtra(EXTRA_MULTI, false)) {
            setMulti(false)
        } else {
            super.onBackPressed()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.list_multi) {
            setMulti(!multi)
        } else if (item.itemId == R.id.list_choose) {
            openDocumentedResult.launch("application/vnd.android.package-archive")
        }
        return true
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_list, menu)
        val item = menu!!.findItem(R.id.list_search)
        viewBinding.searchView.setMenuItem(item)

        return true
    }


    companion object {
        /** Start already in multi-select mode. */
        const val EXTRA_MULTI = "multi"
        /** Result: several package names (multi-select). A single pick comes back as "source". */
        const val EXTRA_SOURCES = "sources"

        fun start(context: Context) {
            val intent = Intent(context, ListActivity::class.java)
            context.startActivity(intent)
        }
    }
}
