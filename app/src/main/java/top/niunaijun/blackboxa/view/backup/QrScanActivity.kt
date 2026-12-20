package top.niunaijun.blackboxa.view.backup

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.data.BackupManager
import top.niunaijun.blackboxa.databinding.ActivityQrScanBinding
import top.niunaijun.blackboxa.util.toast

/** Scans the QR code(s) shown by the old phone and collects every part. */
class QrScanActivity : AppCompatActivity() {

    private lateinit var binding: ActivityQrScanBinding
    private val parts = HashMap<Int, BackupManager.QrPart>()
    private var transferId: String? = null
    private var total = 0
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQrScanBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.scanner.barcodeView.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        binding.scanner.setStatusText("")
        binding.scanner.decodeContinuous { result -> onScanned(result.text ?: return@decodeContinuous) }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) binding.scanner.resume() else { toast(R.string.qr_need_camera); finish() }
    }

    private fun onScanned(text: String) {
        if (done) return
        val part = BackupManager.parseQrPart(text)
        if (part == null) {
            binding.scanStatus.setText(R.string.qr_not_ours)
            return
        }
        if (transferId != part.id) {
            // A new transfer (e.g. the old phone made a fresh code): start over.
            transferId = part.id
            total = part.total
            parts.clear()
        }
        parts[part.index] = part
        if (parts.size < total) {
            binding.scanStatus.text = getString(R.string.qr_progress, parts.size, total)
            return
        }
        done = true
        val json = try { BackupManager.fromQrParts(parts.values.toList()).toString() } catch (t: Throwable) { null }
        if (json == null) {
            done = false
            parts.clear()
            binding.scanStatus.setText(R.string.backup_bad_file)
            return
        }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, json))
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            binding.scanner.resume()
        }
    }

    override fun onPause() {
        super.onPause()
        binding.scanner.pause()
    }

    companion object {
        const val EXTRA_RESULT = "backup_json"
    }
}
