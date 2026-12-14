package top.niunaijun.blackboxa.view.list

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.inputmethod.InputMethodManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import java.text.Normalizer
import java.util.Locale
import cbfg.rvadapter.RVAdapter
import com.ferfalk.simplesearchview.SimpleSearchView
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.InstalledAppBean
import top.niunaijun.blackboxa.databinding.ActivityListBinding
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.view.base.BaseActivity

class ListActivity : BaseActivity() {

    private val viewBinding: ActivityListBinding by inflate()

    private lateinit var mAdapter: RVAdapter<InstalledAppBean>

    private lateinit var viewModel: ListViewModel

    private var appList: List<InstalledAppBean> = ArrayList()

    /** Text typed in the search box, and the letter picked in the A–Z / א–ת strip (null = all). */
    private var query = ""
    private var letter: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(viewBinding.root)

        initToolbar(viewBinding.toolbarLayout.toolbar, R.string.installed_app, true)

        mAdapter =
                RVAdapter<InstalledAppBean>(this, ListAdapter())
                        .bind(viewBinding.recyclerView)
                        .setItemClickListener { _, item, _ -> finishWithResult(item.packageName) }

        viewBinding.recyclerView.layoutManager = LinearLayoutManager(this)

        initSearchView()
        initViewModel()
    }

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
                this.appList = it.sortedBy { app -> app.name.lowercase() }
                viewBinding.searchView.setQuery("", false)
                query = ""
                letter = null
                buildLetterStrip()
                filterApp()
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
        val newList =
                this.appList.filter {
                    (letter == null || letterOf(it.name) == letter) &&
                            (query.isEmpty() || it.name.contains(query, true) ||
                                    it.packageName.contains(query, true))
                }
        mAdapter.setItems(newList)
    }

    /** First letter used for the strip: ignores case, accents and Hebrew final forms (ך→כ ...). */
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

    /** One chip per first letter that actually exists in the list, plus "All". */
    private fun buildLetterStrip() {
        val group = viewBinding.letterGroup
        group.removeAllViews()
        val hebrewFirst = Locale.getDefault().language.let { it == "he" || it == "iw" }
        fun rank(l: String): Int {
            val c = l[0]
            return when {
                l == "#" -> 3
                c in 'א'..'ת' -> if (hebrewFirst) 0 else 1
                c in 'A'..'Z' -> if (hebrewFirst) 1 else 0
                else -> 2
            }
        }
        val letters = appList.map { letterOf(it.name) }.distinct()
                .sortedWith(compareBy({ rank(it) }, { it }))

        fun addChip(text: String, value: String?) {
            val chip = layoutInflater.inflate(R.layout.chip_letter, group, false) as Chip
            chip.text = text
            chip.tag = value
            chip.id = View.generateViewId()
            group.addView(chip)
            chip.setOnClickListener {
                // Tapping the selected chip again clears the filter.
                letter = if (letter == value) null else value
                for (i in 0 until group.childCount) {
                    val c = group.getChildAt(i) as Chip
                    c.isChecked = (c.tag == letter)
                }
                filterApp()
            }
        }
        addChip(getString(R.string.all_letters), null)
        letters.forEach { addChip(it, it) }
        (group.getChildAt(0) as Chip).isChecked = true
        viewBinding.letterGroup.visibility = if (letters.size > 1) View.VISIBLE else View.GONE
        (group.parent as View).visibility = group.visibility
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
