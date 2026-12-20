package top.niunaijun.blackboxa.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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

    fun open() = "$SCHEME://open"
    fun settings() = "$SCHEME://settings"
    fun google() = "$SCHEME://google"
    fun all() = "$SCHEME://all"
    fun backup() = "$SCHEME://backup"
    fun folder(name: String) = "$SCHEME://folder/${Uri.encode(name)}"
    fun clone(c: CloneInfo): String {
        val base = "clone/${Uri.encode(c.packageName)}/${c.userId}"
        return if (c.folder != null) "$SCHEME://folder/${Uri.encode(c.folder)}/$base" else "$SCHEME://$base"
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
        if (uri == null || uri.scheme != SCHEME) return null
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
            neutralButton(R.string.cancel)
        }
    }
}
