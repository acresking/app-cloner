package top.niunaijun.blackboxa.util

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.afollestad.materialdialogs.MaterialDialog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackboxa.R

/**
 * Diagnostics button: makes the log file now (never automatically) and lets the user share it or
 * save it where they choose. Nothing is uploaded anywhere.
 */
object DiagnosticsDialog {

    fun show(activity: AppCompatActivity) {
        activity.lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                try { Diagnostics.writeReportFile(activity) } catch (t: Throwable) { null }
            }
            if (file == null) {
                toast(R.string.diag_file_failed)
                return@launch
            }
            MaterialDialog(activity).rounded().show {
                title(R.string.diagnostics_title)
                message(
                    text = activity.getString(
                        R.string.diag_file_ready, file.name, Formatter.formatShortFileSize(activity, file.length())
                    )
                )
                positiveButton(R.string.diag_share_file) { shareFile(activity, file) }
                negativeButton(R.string.diag_save_file) { saveFile(activity, file) }
                neutralButton(R.string.cancel)
            }
        }
    }

    private fun shareFile(activity: AppCompatActivity, file: File) {
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".diagfiles", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, activity.getString(R.string.diag_share_file)))
    }

    /** "Save to device": the user picks the folder (Downloads etc.) in the system file picker. */
    private fun saveFile(activity: AppCompatActivity, file: File) {
        var launcher: androidx.activity.result.ActivityResultLauncher<String>? = null
        launcher = activity.activityResultRegistry.register(
            "diag_save_" + System.nanoTime(), ActivityResultContracts.CreateDocument("text/plain")
        ) { uri ->
            launcher?.unregister()
            if (uri == null) return@register
            activity.lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        activity.contentResolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { it.copyTo(out) }
                        } != null
                    } catch (t: Throwable) { false }
                }
                toast(if (ok) R.string.diag_saved else R.string.diag_file_failed)
            }
        }
        launcher.launch(file.name)
    }
}
