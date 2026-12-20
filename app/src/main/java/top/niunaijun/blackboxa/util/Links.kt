package top.niunaijun.blackboxa.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import com.afollestad.materialdialogs.MaterialDialog
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.CloneInfo

/**
 * Links into the app, always in the same format:
 *
 * Shared as https://acresking.github.io/appcloner/<path> (clickable everywhere), or directly:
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
     * Chat apps (WhatsApp, Telegram, SMS…) only make https links clickable, so links are written as
     * https://acresking.github.io/appcloner/<path>. Nothing is served there: once the user allows
     * "open supported links" for this host (Android settings, one tap from the link dialog), Android
     * opens these links straight in this app, on the device, without a browser or any server.
     * The host is the owner's own GitHub name, so no stranger's site can sit behind it.
     */
    const val WEB_HOST = "acresking.github.io"
    const val WEB_PATH = "/appcloner"
    const val WEB_BASE = "https://$WEB_HOST$WEB_PATH/"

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
                    uri.pathSegments.firstOrNull() == WEB_PATH.trim('/') -> uri.pathSegments.drop(1)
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
            if (isDirectEnabled(activity)) neutralButton(R.string.cancel)
            else neutralButton(R.string.link_enable) { openDirectSettings(activity) }
        }
    }

    /** True when Android opens our https links straight in this app (no browser). */
    fun isDirectEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            val dvm = context.getSystemService(DomainVerificationManager::class.java) ?: return true
            val state = dvm.getDomainVerificationUserState(context.packageName) ?: return true
            if (!state.isLinkHandlingAllowed) return false
            val s = state.hostToStateMap[WEB_HOST]
            s == null || s == DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                    s == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        } catch (e: Throwable) { true }
    }

    /** Opens Android's "Open by default" page for this app, where the link host is switched on. */
    fun openDirectSettings(activity: AppCompatActivity) {
        android.widget.Toast.makeText(activity, R.string.link_enable_how, android.widget.Toast.LENGTH_LONG).show()
        val pkg = Uri.parse("package:" + activity.packageName)
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            intents += Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, pkg)
        intents += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        for (i in intents) {
            try { activity.startActivity(i); return } catch (e: Throwable) { }
        }
    }
}
