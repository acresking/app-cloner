package top.niunaijun.blackboxa.data

import android.content.Context
import android.util.Base64
import androidx.preference.PreferenceManager
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import org.json.JSONArray
import org.json.JSONObject
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.bean.CloneInfo

/**
 * Backup of the whole setup (settings, folders, clones with their names / folders / Google
 * services) so it can be rebuilt on another phone. App data inside the clones is not part of it:
 * a new phone gets fresh clones, made from the apps installed there.
 *
 * File format (JSON, "format": "appcloner-backup", "version": 1):
 *   settings  - app settings (only known keys are written and read back)
 *   folders   - folder names, including empty ones
 *   history   - "cloned before" list
 *   clones    - in creation order: pkg, label, name (only if renamed), folder, gms, createdAt
 */
object BackupManager {

    const val FORMAT = "appcloner-backup"
    const val VERSION = 1

    /** Settings that are copied: key -> type. Nothing else from a backup is ever applied. */
    private val SETTINGS = mapOf(
        "default_gms" to "b", "home_sort" to "s", "grid_columns" to "i"
    )

    class Summary(val clones: Int, val apps: Int, val folders: Int)

    class RestoreResult(
        val created: Int,
        val missingApps: List<String>,
        val gmsProblems: Int,
        val cancelled: Boolean
    )

    fun build(context: Context, repo: CloneRepository, clones: List<CloneInfo>): JSONObject {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("created", System.currentTimeMillis())

        val settings = JSONObject()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        for ((key, type) in SETTINGS) {
            if (!prefs.contains(key)) continue
            when (type) {
                "b" -> settings.put(key, prefs.getBoolean(key, false))
                "i" -> settings.put(key, prefs.getInt(key, 0))
                else -> settings.put(key, prefs.getString(key, "") ?: "")
            }
        }
        val loader = AppManager.mBlackBoxLoader
        settings.put("hide_root", loader.hideRoot())
        settings.put("daemon", loader.daemonEnable())
        settings.put("vpn", loader.useVpnNetwork())
        settings.put("no_flag_secure", loader.disableFlagSecure())
        root.put("settings", settings)

        val folders = LinkedHashSet<String>(repo.allFolders())
        clones.mapNotNull { it.folder }.forEach { folders.add(it) }
        root.put("folders", JSONArray(folders.sortedBy { it.lowercase() }))
        root.put("history", JSONArray(repo.cloneHistory()))

        val arr = JSONArray()
        clones.sortedWith(compareBy<CloneInfo> { if (it.createdAt > 0) it.createdAt else Long.MAX_VALUE }.thenBy { it.userId })
            .forEach { c ->
                val o = JSONObject()
                o.put("pkg", c.packageName)
                o.put("label", c.appLabel)
                repo.customName(c)?.let { o.put("name", it) }
                c.folder?.let { o.put("folder", it) }
                if (repo.wantsGoogle(c)) o.put("gms", true)
                if (c.createdAt > 0) o.put("createdAt", c.createdAt)
                arr.put(o)
            }
        root.put("clones", arr)
        return root
    }

    /** Checks that [text] is one of our backups and returns it, or throws with a readable reason. */
    fun parse(text: String): JSONObject {
        val root = JSONObject(text.trim())
        require(root.optString("format") == FORMAT) { "not an App Cloner backup" }
        require(root.optInt("version", 0) in 1..VERSION) { "backup made by a newer version" }
        return root
    }

    fun summary(root: JSONObject): Summary {
        val clones = root.optJSONArray("clones") ?: JSONArray()
        val apps = HashSet<String>()
        for (i in 0 until clones.length()) apps.add(clones.getJSONObject(i).optString("pkg"))
        return Summary(clones.length(), apps.size, root.optJSONArray("folders")?.length() ?: 0)
    }

    /** Applies settings and folders, then makes the clones of every app that is on this phone. */
    fun restore(
        context: Context,
        repo: CloneRepository,
        root: JSONObject,
        cancelled: () -> Boolean,
        onProgress: (current: Int, total: Int, label: String) -> Unit
    ): RestoreResult {
        val settings = root.optJSONObject("settings") ?: JSONObject()
        val e = PreferenceManager.getDefaultSharedPreferences(context).edit()
        for ((key, type) in SETTINGS) {
            if (!settings.has(key)) continue
            when (type) {
                "b" -> e.putBoolean(key, settings.optBoolean(key))
                "i" -> e.putInt(key, settings.optInt(key))
                else -> e.putString(key, settings.optString(key))
            }
        }
        e.apply()
        val loader = AppManager.mBlackBoxLoader
        if (settings.has("hide_root")) loader.invalidHideRoot(settings.optBoolean("hide_root"))
        if (settings.has("daemon")) loader.invalidDaemonEnable(settings.optBoolean("daemon"))
        if (settings.has("vpn")) loader.invalidUseVpnNetwork(settings.optBoolean("vpn"))
        if (settings.has("no_flag_secure")) loader.invalidDisableFlagSecure(settings.optBoolean("no_flag_secure"))

        root.optJSONArray("folders")?.let { for (i in 0 until it.length()) repo.addFolder(it.optString(i)) }
        root.optJSONArray("history")?.let { h -> repo.restoreHistory((0 until h.length()).map { h.optString(it) }) }

        val clones = root.optJSONArray("clones") ?: JSONArray()
        val missing = LinkedHashSet<String>()
        val unavailable = HashSet<String>()
        var created = 0
        var gmsProblems = 0
        val gmsSupported = try { BlackBoxCore.get().isSupportGms } catch (t: Throwable) { false }
        val occupied = repo.newOccupiedSet()
        for (i in 0 until clones.length()) {
            if (cancelled()) return RestoreResult(created, missing.toList(), gmsProblems, true)
            val o = clones.getJSONObject(i)
            val pkg = o.optString("pkg")
            val label = o.optString("label", pkg)
            onProgress(i + 1, clones.length(), label)
            if (pkg.isEmpty() || pkg in unavailable) continue
            val (userId, err) = repo.restoreOne(
                pkg,
                o.optString("name").takeIf { o.has("name") },
                o.optString("folder").takeIf { o.has("folder") },
                o.optBoolean("gms") && gmsSupported,
                o.optLong("createdAt", 0L),
                occupied
            )
            if (userId == null) {
                // Not on this phone (or cannot be cloned): skip its other copies too.
                unavailable.add(pkg)
                missing.add(label)
            } else {
                created++
                if (err != null) gmsProblems++
            }
        }
        return RestoreResult(created, missing.toList(), gmsProblems, false)
    }

    // ------------------------------------------------------------------- QR transfer

    private const val QR_PREFIX = "ACQR1"
    private const val QR_CHUNK = 900

    /** The backup squeezed (deflate + base64) and cut into parts, one QR code each. */
    fun toQrParts(root: JSONObject): List<String> {
        val raw = root.toString().toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(raw); deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        val data = Base64.encodeToString(out.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val id = (1000 + (System.nanoTime() % 9000).toInt().let { if (it < 0) -it else it }).toString()
        val chunks = data.chunked(QR_CHUNK)
        return chunks.mapIndexed { i, c -> "$QR_PREFIX|$id|${i + 1}|${chunks.size}|$c" }
    }

    class QrPart(val id: String, val index: Int, val total: Int, val data: String)

    fun parseQrPart(text: String): QrPart? {
        val p = text.split('|', limit = 5)
        if (p.size != 5 || p[0] != QR_PREFIX) return null
        val index = p[2].toIntOrNull() ?: return null
        val total = p[3].toIntOrNull() ?: return null
        if (total !in 1..200 || index !in 1..total) return null
        return QrPart(p[1], index, total, p[4])
    }

    fun fromQrParts(parts: List<QrPart>): JSONObject {
        val data = parts.sortedBy { it.index }.joinToString("") { it.data }
        val bytes = Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val inflater = Inflater()
        inflater.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buf, 0, n)
            require(out.size() < 4_000_000) { "too large" }
        }
        inflater.end()
        return parse(out.toString("UTF-8"))
    }
}
