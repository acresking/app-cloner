package top.niunaijun.blackboxa.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.afollestad.materialdialogs.MaterialDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackboxa.R

/** Shows the recent error log with Share / Copy. Nothing is uploaded automatically. */
object DiagnosticsDialog {

    fun show(activity: AppCompatActivity) {
        activity.lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { Diagnostics.collect() }
            MaterialDialog(activity).rounded().show {
                title(R.string.diagnostics_title)
                message(text = text)
                positiveButton(R.string.share) { share(activity, text) }
                negativeButton(R.string.copy) {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("diagnostics", text))
                    toast(R.string.copied)
                }
            }
        }
    }

    fun share(activity: AppCompatActivity, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)))
    }
}
