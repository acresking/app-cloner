package top.niunaijun.blackboxa.view.base

import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.customview.customView
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.util.rounded

/** Shows a small rounded spinner dialog while something is working. */
abstract class LoadingActivity : BaseActivity() {

    private var loadingDialog: MaterialDialog? = null

    fun showLoading() {
        if (loadingDialog?.isShowing == true || isFinishing) return
        loadingDialog = MaterialDialog(this).rounded().show {
            customView(R.layout.dialog_loading)
            cancelable(false)
            cancelOnTouchOutside(false)
        }
    }

    fun hideLoading() {
        loadingDialog?.dismiss()
        loadingDialog = null
    }
}
