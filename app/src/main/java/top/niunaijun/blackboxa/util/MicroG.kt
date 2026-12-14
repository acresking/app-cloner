package top.niunaijun.blackboxa.util

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the official microG release (Services = com.google.android.gms, Companion =
 * com.android.vending) from GitHub once and keeps it in the app's files, so clones can get
 * Google sign-in / Play licensing without the user installing anything by hand.
 */
object MicroG {

    private const val LATEST = "https://api.github.com/repos/microg/GmsCore/releases/latest"

    data class Apks(val services: File, val companion: File?)

    private fun dir(context: Context) = File(context.filesDir, "microg").apply { mkdirs() }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AppCloner")
            setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        }

    /** Cached copies if present, otherwise downloads the latest release. Throws on failure. */
    fun ensure(context: Context, onProgress: (String) -> Unit = {}): Apks {
        val d = dir(context)
        fun cached(prefix: String) = d.listFiles()?.firstOrNull { it.name.startsWith(prefix) && it.length() > 0 }
        cached("com.google.android.gms-")?.let { gms -> return Apks(gms, cached("com.android.vending-")) }

        onProgress("microG")
        val json = open(LATEST).run {
            try { inputStream.bufferedReader().readText() } finally { disconnect() }
        }
        val assets = JSONObject(json).getJSONArray("assets")
        fun pick(prefix: String): Pair<String, String>? {
            var fallback: Pair<String, String>? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.getString("name")
                if (!name.startsWith(prefix) || !name.endsWith(".apk")) continue
                val entry = name to a.getString("browser_download_url")
                if (!name.contains("-hw")) return entry
                if (fallback == null) fallback = entry
            }
            return fallback
        }
        val gms = pick("com.google.android.gms-") ?: error("microG Services not found in the release")
        val vending = pick("com.android.vending-")

        fun download(entry: Pair<String, String>): File {
            val out = File(d, entry.first)
            val tmp = File(d, entry.first + ".part")
            open(entry.second).run {
                try {
                    inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                } finally { disconnect() }
            }
            if (!tmp.renameTo(out)) error("Could not save ${entry.first}")
            return out
        }
        val gmsFile = download(gms)
        val vendingFile = vending?.let { runCatching { download(it) }.getOrNull() }
        return Apks(gmsFile, vendingFile)
    }

    fun clearCache(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }
}
