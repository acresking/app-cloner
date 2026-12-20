package top.niunaijun.blackboxa.view.backup

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.customview.customView
import com.afollestad.materialdialogs.customview.getCustomView
import com.afollestad.materialdialogs.callbacks.onDismiss
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.data.BackupManager
import top.niunaijun.blackboxa.data.CloneRepository
import top.niunaijun.blackboxa.databinding.ActivityBackupBinding
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.util.rounded
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.base.BaseActivity

/** Backup to a file / restore from a file, and moving to a new phone with QR codes. */
class BackupActivity : BaseActivity() {

    private val viewBinding: ActivityBackupBinding by inflate()
    private val repo = CloneRepository()
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(viewBinding.root)
        initToolbar(viewBinding.toolbarLayout.toolbar, R.string.backup_title, true)

        viewBinding.btnExport.setOnClickListener {
            if (busy) return@setOnClickListener
            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            exportFile.launch("AppCloner-backup-$stamp.json")
        }
        viewBinding.btnImport.setOnClickListener {
            if (!busy) importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
        }
        viewBinding.btnShowQr.setOnClickListener { if (!busy) showQr() }
        viewBinding.btnScanQr.setOnClickListener {
            if (!busy) scanQr.launch(Intent(this, QrScanActivity::class.java))
        }
    }

    private suspend fun buildBackup(): JSONObject = withContext(Dispatchers.IO) {
        BackupManager.build(this@BackupActivity, repo, repo.load())
    }

    // ------------------------------------------------------------------ file

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            busy = true
            val count = try {
                val root = buildBackup()
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(root.toString(2).toByteArray()) }
                }
                BackupManager.summary(root).clones
            } catch (t: Throwable) { -1 }
            busy = false
            if (count >= 0) toast(getString(R.string.backup_exported, count)) else toast(R.string.backup_failed)
        }
    }

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val root = withContext(Dispatchers.IO) {
                try {
                    val text = contentResolver.openInputStream(uri)!!.use { input ->
                        val bytes = input.readBytes()
                        require(bytes.size < 8_000_000) { "file too large" }
                        String(bytes, Charsets.UTF_8)
                    }
                    BackupManager.parse(text)
                } catch (t: Throwable) { null }
            }
            if (root == null) toast(R.string.backup_bad_file) else confirmRestore(root)
        }
    }

    // ------------------------------------------------------------------ QR

    private fun qrBitmap(text: String, size: Int = 720): Bitmap {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 1)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val px = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (m[x, y]) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    /** Shows the setup as QR codes; when it needs several, they take turns automatically. */
    private fun showQr() {
        lifecycleScope.launch {
            val parts = try { BackupManager.toQrParts(buildBackup()) } catch (t: Throwable) { null }
            if (parts == null) { toast(R.string.backup_failed); return@launch }
            val bitmaps = withContext(Dispatchers.Default) { parts.map { qrBitmap(it) } }
            var job: Job? = null
            val dialog = MaterialDialog(this@BackupActivity).rounded().show {
                title(R.string.backup_show_qr)
                customView(R.layout.dialog_qr, scrollable = true)
                positiveButton(R.string.done)
                onDismiss { job?.cancel() }
            }
            val image = dialog.getCustomView().findViewById<ImageView>(R.id.qrImage)
            val label = dialog.getCustomView().findViewById<TextView>(R.id.qrPart)
            job = lifecycleScope.launch {
                var i = 0
                while (isActive) {
                    image.setImageBitmap(bitmaps[i])
                    label.text = if (bitmaps.size == 1) getString(R.string.qr_single)
                    else getString(R.string.qr_part, i + 1, bitmaps.size)
                    if (bitmaps.size == 1) break
                    delay(1100)
                    i = (i + 1) % bitmaps.size
                }
            }
        }
    }

    private val scanQr = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringExtra(QrScanActivity.EXTRA_RESULT) ?: return@registerForActivityResult
        try { confirmRestore(JSONObject(text)) } catch (t: Throwable) { toast(R.string.backup_bad_file) }
    }

    // ------------------------------------------------------------------ restore

    private fun confirmRestore(root: JSONObject) {
        val s = BackupManager.summary(root)
        MaterialDialog(this).rounded().show {
            title(R.string.backup_restore_title)
            message(text = getString(R.string.backup_restore_msg, s.clones, s.apps, s.folders))
            positiveButton(R.string.backup_restore_go) { restore(root) }
            negativeButton(R.string.cancel)
        }
    }

    private fun restore(root: JSONObject) {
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
        val bar = dialog.getCustomView().findViewById<ProgressBar>(R.id.progressBar)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    BackupManager.restore(this@BackupActivity, repo, root, { cancelled.get() }) { cur, total, label ->
                        runOnUiThread {
                            text.text = getString(R.string.backup_restoring, cur, total, label)
                            bar.max = total
                            bar.progress = cur - 1
                        }
                    }
                } catch (t: Throwable) { null }
            }
            dialog.dismiss()
            busy = false
            if (result == null) { toast(R.string.backup_failed); return@launch }
            val msg = StringBuilder(getString(R.string.backup_restored, result.created))
            if (result.missingApps.isNotEmpty()) {
                msg.append("\n\n").append(getString(R.string.backup_missing_apps))
                result.missingApps.forEach { msg.append("\n• ").append(it) }
            }
            if (result.gmsProblems > 0) msg.append("\n\n").append(getString(R.string.backup_gms_problems, result.gmsProblems))
            MaterialDialog(this@BackupActivity).rounded().show {
                title(R.string.backup_restore_title)
                message(text = msg.toString())
                positiveButton(R.string.done)
            }
        }
    }
}
