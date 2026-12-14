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
import cbfg.rvadapter.RVAdapter
import com.ferfalk.simplesearchview.SimpleSearchView
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.InstalledAppBean
import top.niunaijun.blackboxa.data.CloneRepository
import top.niunaijun.blackboxa.databinding.ActivityListBinding
import top.niunaijun.blackboxa.databinding.ItemRecentAppBinding
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.view.base.BaseActivity

class ListActivity : BaseActivity() {

    private val viewBinding: ActivityListBinding by inflate()

    private lateinit var mAdapter: RVAdapter<InstalledAppBean>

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

        mAdapter =
                RVAdapter<InstalledAppBean>(this, ListAdapter())
                        .bind(viewBinding.recyclerView)
                        .setItemClickListener { _, item, _ -> finishWithResult(item.packageName) }

        layoutManager = LinearLayoutManager(this)
        viewBinding.recyclerView.layoutManager = layoutManager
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
            holder.b.root.setOnClickListener { finishWithResult(item.packageName) }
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
        viewBinding.toolbarLayout.toolbar.setTitle(R.string.installed_app)

        viewModel.loadingLiveData.observe(this) {
            if (it) {
                viewBinding.stateView.showLoading()
            } else {
                viewBinding.stateView.showContent()
            }
        }

        viewModel.appsLiveData.observe(this) {
            if (it != null) {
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
            }
        }
    }

    private fun filterApp() {
        shown = this.appList.filter {
            query.isEmpty() || it.name.contains(query, true) ||
                    it.packageName.contains(query, true)
        }
        mAdapter.setItems(shown)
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
        } else {
            super.onBackPressed()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.list_choose) {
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

    override fun onStop() {
        super.onStop()
        viewModel.loadingLiveData.postValue(true)
        viewModel.loadingLiveData.removeObservers(this)
        viewModel.appsLiveData.postValue(null)
        viewModel.appsLiveData.removeObservers(this)
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, ListActivity::class.java)
            context.startActivity(intent)
        }
    }
}
