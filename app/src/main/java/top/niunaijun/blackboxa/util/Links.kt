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
 * Shared as https://acresking.github.io/app-cloner/go/#<path> (clickable everywhere), or directly:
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
     * Chat apps (WhatsApp, Telegram, SMS…) only make https links clickable, so shared links point at a
     * tiny static page that hands the part after "#" to the app (appcloner://<path>). The part after
     * "#" never leaves the phone: browsers do not send it to the server.
     */
    const val WEB_HOST = "acresking.github.io"
    const val WEB_PATH = "/app-cloner/go"
    const val WEB_BASE = "https://$WEB_HOST$WEB_PATH/#"

    private fun link(path: String) = WEB_BASE + path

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

    /** The direct appcloner:// form of a link (works where custom schemes are clickable). */
    fun direct(link: String): String =
        if (link.startsWith(WEB_BASE)) "$SCHEME://" + link.removePrefix(WEB_BASE) else link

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
            (uri.scheme == "https" || uri.scheme == "http") && uri.host == WEB_HOST &&
                    (uri.path ?: "").startsWith(WEB_PATH) ->
                (uri.encodedFragment ?: "").trim('/').split('/').filter { it.isNotEmpty() }.map { Uri.decode(it) }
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
                    "\n\n" + activity.getString(R.string.link_direct) + "\n" + direct(link))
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
