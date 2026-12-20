package top.niunaijun.blackboxa.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.widget.ImageView
import com.afollestad.materialdialogs.customview.customView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import androidx.appcompat.app.AppCompatActivity
import com.afollestad.materialdialogs.MaterialDialog
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.CloneInfo

/**
 * Links into the app, always in the same format:
 *
 *   appcloner://open                                   open the app
 *   appcloner://settings                               settings
 *   appcloner://google                                 Google services screen
 *   appcloner://all                                    all clones
 *   appcloner://backup                                 backup & transfer
 *   appcloner://folder/<folder>                        a folder
 *   appcloner://clone/<package>/<n>                    start a clone
 *   appcloner://folder/<folder>/clone/<package>/<n>    start a clone that is in a folder
 *
 * <n> is the clone's number on this phone (its virtual user), so a link keeps pointing at the
 * same clone even when other clones are renamed, moved or deleted. Names are URL-encoded.
 */
object Links {
    const val SCHEME = "appcloner"

    private fun link(path: String) = "$SCHEME://$path"

    fun open() = link("open")
    fun settings() = link("settings")
    fun google() = link("google")
    fun all() = link("all")
    fun backup() = link("backup")
    fun folder(name: String) = link("folder/${Uri.encode(name)}")
    fun clone(c: CloneInfo): String {
        val base = "clone/${Uri.encode(c.packageName)}/${c.userId}"
        return link(if (c.folder != null) "folder/${Uri.encode(c.folder)}/$base" else base)
    }

    sealed class Target {
        object Open : Target()
        object Settings : Target()
        object Google : Target()
        object All : Target()
        object Backup : Target()
        data class Folder(val name: String) : Target()
        data class Clone(val pkg: String, val userId: Int, val folder: String?) : Target()
    }

    fun parse(uri: Uri?): Target? {
        if (uri == null) return null
        if (uri.scheme != SCHEME) return null
        val parts = listOfNotNull(uri.host) + uri.pathSegments
        return when (parts.firstOrNull()) {
            "open", null -> Target.Open
            "settings" -> Target.Settings
            "google" -> Target.Google
            "all" -> Target.All
            "backup" -> Target.Backup
            "folder" -> {
                val name = parts.getOrNull(1) ?: return Target.Open
                if (parts.getOrNull(2) == "clone") {
                    val pkg = parts.getOrNull(3) ?: return Target.Folder(name)
                    val user = parts.getOrNull(4)?.toIntOrNull() ?: return Target.Folder(name)
                    Target.Clone(pkg, user, name)
                } else Target.Folder(name)
            }
            "clone" -> {
                val pkg = parts.getOrNull(1) ?: return Target.Open
                val user = parts.getOrNull(2)?.toIntOrNull() ?: return Target.Open
                Target.Clone(pkg, user, null)
            }
            else -> Target.Open
        }
    }

    /** Shows a link with Copy / Share. */
    fun showDialog(activity: AppCompatActivity, title: String, link: String) {
        MaterialDialog(activity).rounded().show {
            title(text = title)
            message(text = activity.getString(R.string.link_hint) + "\n\n" + link)
            positiveButton(R.string.copy) {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(title, link))
                toast(R.string.link_copied)
            }
            negativeButton(R.string.share) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)))
            }
            neutralButton(R.string.link_qr) { showQr(activity, title, link) }
        }
    }

    /** Shows the link as a QR code: scanning it with the camera opens the target directly. */
    fun showQr(activity: AppCompatActivity, title: String, link: String) {
        try {
            val size = 640
            val m = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
            val px = IntArray(size * size)
            for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (m[x, y]) Color.BLACK else Color.WHITE
            val bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
            val pad = (16 * activity.resources.displayMetrics.density).toInt()
            val image = ImageView(activity).apply {
                setImageBitmap(bmp); setBackgroundColor(Color.WHITE); setPadding(pad, pad, pad, pad)
                adjustViewBounds = true
            }
            MaterialDialog(activity).rounded().show {
                title(text = title)
                customView(view = image)
                message(R.string.link_qr_hint)
                positiveButton(R.string.done)
            }
        } catch (e: Throwable) {
            toast(R.string.link_qr_failed)
        }
    }
}
