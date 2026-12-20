package top.niunaijun.blackboxa.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.afollestad.materialdialogs.list.listItems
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

    /**
     * Web form of the links, so chat apps (WhatsApp, SMS…) make them clickable. There is no site
     * behind it: example.com is reserved by IANA for examples, so nobody can own or serve this host.
     * Once the user ticks it under Android's "Open by default" for this app, Android opens these
     * links straight in the app, on the device. appcloner://… links are accepted too.
     */
    const val WEB_HOST = "appcloner.example.com"
    const val WEB_BASE = "https://$WEB_HOST/"

    private fun link(path: String) = WEB_BASE + path

    /** The appcloner:// form of a link. */
    fun direct(link: String): String =
        if (link.startsWith(WEB_BASE)) "$SCHEME://" + link.removePrefix(WEB_BASE) else link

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
        val parts: List<String> = when {
            uri.scheme == SCHEME -> listOfNotNull(uri.host) + uri.pathSegments
            (uri.scheme == "https" || uri.scheme == "http") && uri.host == WEB_HOST -> uri.pathSegments
            else -> return null
        }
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
            message(text = activity.getString(R.string.link_hint) + "\n\n" + link +
                    "\n\n" + activity.getString(R.string.link_direct) + "\n" + direct(link) +
                    if (isDirectEnabled(activity)) "" else "\n\n" + activity.getString(R.string.link_not_enabled))
            positiveButton(R.string.copy) {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(title, link))
                toast(R.string.link_copied)
            }
            negativeButton(R.string.share) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)))
            }
            if (isDirectEnabled(activity)) neutralButton(R.string.link_qr) { showQr(activity, title, direct(link)) }
            else neutralButton(R.string.link_enable) { openDirectSettings(activity) }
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

    /** True when Android opens the https links straight in this app (no browser). */
    fun isDirectEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            val dvm = context.getSystemService(DomainVerificationManager::class.java) ?: return true
            val state = dvm.getDomainVerificationUserState(context.packageName) ?: return true
            if (!state.isLinkHandlingAllowed) return false
            val st = state.hostToStateMap[WEB_HOST] ?: return true
            st == DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                    st == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        } catch (e: Throwable) { true }
    }

    /** Opens Android's "Open by default" page for this app, where the link host is ticked. */
    fun openDirectSettings(activity: AppCompatActivity) {
        Toast.makeText(activity, R.string.link_enable_how, Toast.LENGTH_LONG).show()
        val pkg = Uri.parse("package:" + activity.packageName)
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            intents += Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, pkg)
        intents += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        for (i in intents) {
            try { activity.startActivity(i); return } catch (e: Throwable) { }
        }
    }

    /** The list of fixed app links (open, settings, Google, all, backup). */
    fun showList(activity: AppCompatActivity) {
        val items = listOf(
            activity.getString(R.string.link_open) to open(),
            activity.getString(R.string.link_settings) to settings(),
            activity.getString(R.string.link_google) to google(),
            activity.getString(R.string.link_all) to all(),
            activity.getString(R.string.link_backup) to backup()
        )
        MaterialDialog(activity).rounded().show {
            title(R.string.links_title)
            listItems(items = items.map { "${it.first}\n${it.second}" }) { _, index, _ ->
                showDialog(activity, items[index].first, items[index].second)
            }
            positiveButton(R.string.link_enable) { openDirectSettings(activity) }
            negativeButton(R.string.cancel)
        }
    }
}
