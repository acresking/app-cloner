package top.niunaijun.blackboxa.data

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import android.webkit.URLUtil
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.GmsCore
import top.niunaijun.blackbox.entity.pm.InstallResult
import androidx.preference.PreferenceManager
import top.niunaijun.blackboxa.app.App
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.bean.CloneInfo

/**
 * Clone = (app, virtual user). Every clone gets a virtual user of its own, so the same app can be
 * cloned as many times as wanted and every copy has separate data, accounts and Google services.
 */
class CloneRepository {

    class CreateResult(
        val created: Int,
        val failed: Int,
        val gmsFailed: Int,
        val lastError: String?,
        val lastGmsError: String?,
        val cancelled: Boolean,
        /** Virtual users of the clones made by this call, in order. */
        val createdUserIds: List<Int> = emptyList()
    )

    private val prefs get() = AppManager.mRemarkSharedPreferences

    private val labelCache = HashMap<String, String>()
    private val iconCache = HashMap<String, Drawable?>()

    private fun nameKey(userId: Int, pkg: String) = "CloneName_${userId}_$pkg"
    private fun folderKey(userId: Int, pkg: String) = "CloneFolder_${userId}_$pkg"
    private fun timeKey(userId: Int, pkg: String) = "CloneTime_${userId}_$pkg"
    /** true = the user wants Google services in this clone, false = turned off on purpose. */
    private fun gmsWantKey(userId: Int, pkg: String) = "CloneGms_${userId}_$pkg"

    // ---------------------------------------------------------------- listing

    fun load(): List<CloneInfo> {
        val core = BlackBoxCore.get()
        val gmsSupported = safe(false) { core.isSupportGms }
        val ordinals = HashMap<String, Int>()
        val result = ArrayList<CloneInfo>()
        val seenPackages = HashSet<String>()

        val users = safe(emptyList()) { core.users }.sortedBy { it.id }
        for (user in users) {
            val apps = safe(null) { core.getInstalledApplications(0, user.id) } ?: continue
            for (info in apps) {
                val pkg = info.packageName ?: continue
                if (GmsCore.isGoogleAppOrService(pkg)) continue
                seenPackages.add(pkg)
                val ordinal = (ordinals[pkg] ?: 0) + 1
                ordinals[pkg] = ordinal

                // Label and icon are the same for every clone of an app: load them once.
                val label = labelCache.getOrPut(pkg) {
                    safe(pkg) { BlackBoxCore.getPackageManager().getApplicationLabel(info).toString() }
                }
                val icon = if (iconCache.containsKey(pkg)) iconCache[pkg] else {
                    val d = safe<Drawable?>(null) {
                        val raw = BlackBoxCore.getPackageManager().getApplicationIcon(info)
                        BitmapDrawable(null as android.content.res.Resources?, raw.toBitmap(128, 128))
                    }
                    iconCache[pkg] = d
                    d
                }

                val custom = prefs.getString(nameKey(user.id, pkg), null)
                val display = custom?.takeIf { it.isNotBlank() }
                    ?: if (ordinal > 1) "$label $ordinal" else label
                val gms = if (gmsSupported) safe<Boolean?>(null) { core.isInstallGms(user.id) } else null
                val folder = prefs.getString(folderKey(user.id, pkg), null)?.takeIf { it.isNotBlank() }

                result.add(
                    CloneInfo(user.id, pkg, label, display, ordinal, icon, info.sourceDir ?: "", gms, folder,
                        prefs.getLong(timeKey(user.id, pkg), 0L))
                )
            }
        }
        labelCache.keys.retainAll(seenPackages)
        iconCache.keys.retainAll(seenPackages)
        return result
    }

    // --------------------------------------------------------------- creating

    /**
     * @param source package name of an app installed on this phone, a file path, or a content:// URI
     * @param folder optional folder every new clone is filed in
     */
    fun createClones(
        source: String,
        count: Int,
        withGms: Boolean,
        folder: String?,
        cancelled: () -> Boolean,
        onProgress: (current: Int) -> Unit
    ): CreateResult = createClones(source, count, withGms, folder, null, cancelled, onProgress)

    /** [sharedOccupied]: virtual users already known to be taken (shared across a batch). */
    private fun createClones(
        source: String,
        count: Int,
        withGms: Boolean,
        folder: String?,
        sharedOccupied: HashSet<Int>?,
        cancelled: () -> Boolean,
        onProgress: (current: Int) -> Unit
    ): CreateResult {
        val core = BlackBoxCore.get()
        var created = 0
        var failed = 0
        var gmsFailed = 0
        var lastError: String? = null
        var lastGmsError: String? = null
        var wasCancelled = false
        val createdIds = ArrayList<Int>()

        val isPackageName = !URLUtil.isValidUrl(source) && !source.startsWith("/")
        var knownPkg: String? = if (isPackageName) source else null

        // Work out which virtual users are taken once, instead of once per clone.
        val occupied = sharedOccupied ?: occupiedUsers()

        for (i in 1..count) {
            if (cancelled()) { wasCancelled = true; break }
            onProgress(i)

            var userId = 0
            while (userId in occupied) userId++

            try {
                core.createUser(userId)

                // Fast path: the engine already knows this app -> just add the new user.
                var install: InstallResult? = null
                knownPkg?.let { pkg ->
                    val fast = core.installExistingPackageAsUser(pkg, userId)
                    if (fast.success) install = fast
                }
                if (install == null) {
                    install = when {
                        URLUtil.isValidUrl(source) -> core.installPackageAsUser(Uri.parse(source), userId)
                        source.startsWith("/") && File(source).exists() ->
                            core.installPackageAsUser(File(source), userId)
                        else -> core.installPackageAsUser(source, userId)
                    }
                }
                val res = install!!

                if (!res.success) {
                    failed++
                    lastError = res.msg
                    cleanupIfEmpty(userId)
                    continue
                }
                created++
                createdIds.add(userId)
                occupied.add(userId)
                val pkg = res.packageName ?: knownPkg
                if (pkg != null) {
                    knownPkg = pkg
                    if (created == 1) rememberCloned(pkg)
                    prefs.edit().putLong(timeKey(userId, pkg), System.currentTimeMillis()).apply()
                    if (!folder.isNullOrBlank()) {
                        prefs.edit().putString(folderKey(userId, pkg), folder.trim()).apply()
                        addFolder(folder)
                    }
                }

                if (withGms && core.isSupportGms) {
                    val gms = installGoogle(userId)
                    knownPkg?.let { prefs.edit().putBoolean(gmsWantKey(userId, it), gms.success).apply() }
                    if (!gms.success) {
                        gmsFailed++
                        lastGmsError = gms.msg
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "createClones failed for $source (user $userId)", t)
                failed++
                lastError = t.message
                cleanupIfEmpty(userId)
            }
        }
        return CreateResult(created, failed, gmsFailed, lastError, lastGmsError, wasCancelled, createdIds)
    }

    // ------------------------------------------------------------ backup / restore helpers

    /** Name the user gave this clone, or null if it still has the automatic one. */
    fun customName(clone: CloneInfo): String? =
        prefs.getString(nameKey(clone.userId, clone.packageName), null)?.takeIf { it.isNotBlank() }

    /** Whether the user wants Google services in this clone. */
    fun wantsGoogle(clone: CloneInfo): Boolean =
        clone.gmsInstalled == true || prefs.getBoolean(gmsWantKey(clone.userId, clone.packageName), false)

    fun allFolders(): Set<String> = prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()

    fun newOccupiedSet(): HashSet<Int> = occupiedUsers()

    /**
     * Makes one clone of [pkg] for a restore and gives it the saved name, folder and creation time.
     * Returns the new clone's virtual user, or null if the app could not be cloned here.
     */
    fun restoreOne(
        pkg: String, name: String?, folder: String?, gms: Boolean, createdAt: Long, occupied: HashSet<Int>
    ): Pair<Int?, String?> {
        val r = createClones(pkg, 1, gms, folder, occupied, { false }) { }
        val userId = r.createdUserIds.firstOrNull() ?: return null to r.lastError
        val e = prefs.edit()
        if (!name.isNullOrBlank()) e.putString(nameKey(userId, pkg), name)
        if (createdAt > 0) e.putLong(timeKey(userId, pkg), createdAt)
        e.apply()
        return userId to r.lastGmsError
    }

    fun restoreHistory(pkgs: List<String>) {
        val merged = LinkedHashSet<String>()
        merged.addAll(cloneHistory()); merged.addAll(pkgs)
        prefs.edit().putString(HISTORY_KEY, merged.take(30).joinToString(",")).apply()
    }

    /** One app to clone in a batch: where it comes from, which folder it goes to, with Google or not. */
    class BatchJob(val source: String, val folder: String?, val withGms: Boolean)

    /**
     * Clones several different apps in one go (one clone per job), e.g. a whole folder or a
     * multi-selection from the app list. [onProgress] gets (current, total).
     */
    fun createBatch(
        jobs: List<BatchJob>,
        cancelled: () -> Boolean,
        onProgress: (current: Int, total: Int) -> Unit
    ): CreateResult {
        var created = 0; var failed = 0; var gmsFailed = 0
        var lastError: String? = null; var lastGmsError: String? = null
        var wasCancelled = false
        // Which virtual users are taken is worked out once for the whole batch, not once per app.
        val occupied = occupiedUsers()
        for ((i, job) in jobs.withIndex()) {
            if (cancelled()) { wasCancelled = true; break }
            onProgress(i + 1, jobs.size)
            val r = createClones(job.source, 1, job.withGms, job.folder, occupied, { false }) { }
            created += r.created; failed += r.failed; gmsFailed += r.gmsFailed
            r.lastError?.let { lastError = it }
            r.lastGmsError?.let { lastGmsError = it }
        }
        return CreateResult(created, failed, gmsFailed, lastError, lastGmsError, wasCancelled)
    }

    /** A folder name that is not used yet: "Work 2", "Work 3", ... */
    fun freeFolderName(base: String, clones: List<CloneInfo>, taken: Set<String> = emptySet()): String {
        val used = folders(clones).toHashSet() + taken
        val stem = base.replace(Regex("\\s+\\d+$"), "")
        var n = 2
        while ("$stem $n" in used) n++
        return "$stem $n"
    }

    private fun occupiedUsers(): HashSet<Int> {
        val occupied = HashSet<Int>()
        for (u in safe(emptyList()) { BlackBoxCore.get().users }) if (hasUserApps(u.id)) occupied.add(u.id)
        return occupied
    }

    private fun userApps(userId: Int) =
        (safe(null) { BlackBoxCore.get().getInstalledApplications(0, userId) } ?: emptyList())
            .filter { it.packageName != null && !GmsCore.isGoogleAppOrService(it.packageName) }

    private fun hasUserApps(userId: Int) = userApps(userId).isNotEmpty()

    private fun cleanupIfEmpty(userId: Int) {
        if (hasUserApps(userId)) return
        safe(Unit) { BlackBoxCore.get().deleteUser(userId) }
    }

    // --------------------------------------------------------------- per-clone

    /** What to pass to [createClones] to make another copy of [clone]. */
    fun sourceFor(clone: CloneInfo): String {
        val installedOnPhone = safe(false) {
            BlackBoxCore.getPackageManager().getPackageInfo(clone.packageName, 0)
            true
        }
        return if (installedOnPhone) clone.packageName else clone.sourceDir
    }

    fun rename(clone: CloneInfo, name: String) {
        prefs.edit().putString(nameKey(clone.userId, clone.packageName), name.trim()).apply()
    }

    fun installGoogleServices(clone: CloneInfo): Pair<Boolean, String?> {
        val core = BlackBoxCore.get()
        if (!core.isSupportGms) return false to null
        val r = installGoogle(clone.userId)
        if (r.success) prefs.edit().putBoolean(gmsWantKey(clone.userId, clone.packageName), true).apply()
        return r.success to r.msg
    }

    fun removeGoogleServices(clone: CloneInfo) {
        prefs.edit().putBoolean(gmsWantKey(clone.userId, clone.packageName), false).apply()
        BlackBoxCore.get().uninstallGms(clone.userId)
    }

    /**
     * Clones whose Google services went missing although the user never turned them off.
     * Also remembers every clone that has them now, so they can be brought back later.
     */
    fun clonesMissingGoogle(clones: List<CloneInfo>): List<CloneInfo> {
        val e = prefs.edit()
        val missing = ArrayList<CloneInfo>()
        for (c in clones) {
            val key = gmsWantKey(c.userId, c.packageName)
            when (c.gmsInstalled) {
                true -> if (!prefs.contains(key)) e.putBoolean(key, true)
                false -> if (prefs.getBoolean(key, false)) missing.add(c)
                null -> {}
            }
        }
        e.apply()
        return missing
    }

    /** Every clone gets microG as its Google services (the only set that works with license checks). */
    private fun installGoogle(userId: Int): InstallResult = installMicroG(userId)

    // ------------------------------------------------------------ clone history

    /** Package names of apps that were cloned before, most recent first. */
    fun cloneHistory(): List<String> =
        (prefs.getString(HISTORY_KEY, "") ?: "").split(',').filter { it.isNotBlank() }

    private fun rememberCloned(pkg: String) {
        val list = cloneHistory().toMutableList()
        list.remove(pkg)
        list.add(0, pkg)
        prefs.edit().putString(HISTORY_KEY, list.take(30).joinToString(",")).apply()
    }

    /** microG (downloaded once from its official GitHub release) as the clone's Google services. */
    private fun installMicroG(userId: Int): InstallResult {
        val core = BlackBoxCore.get()
        val apks = try {
            top.niunaijun.blackboxa.util.MicroG.ensure(App.getContext())
        } catch (e: Exception) {
            return InstallResult().installError("microG download failed: ${e.message}")
        }
        // GSF from the phone (microG uses it for the device id when present).
        try { if (!core.isInstalled("com.google.android.gsf", userId)) core.installPackageAsUser("com.google.android.gsf", userId) } catch (_: Exception) {}
        val r = core.installPackageAsUser(apks.services, userId)
        if (!r.success) return r
        apks.companion?.let { core.installPackageAsUser(it, userId) }
        return r
    }

    /** Deletes the clone. When it is the only app of its virtual user the whole user goes at once. */
    fun delete(clone: CloneInfo) {
        val core = BlackBoxCore.get()
        val others = userApps(clone.userId).count { it.packageName != clone.packageName }
        if (others == 0) {
            core.deleteUser(clone.userId)
        } else {
            core.uninstallPackageAsUser(clone.packageName, clone.userId)
        }
        prefs.edit()
            .remove(nameKey(clone.userId, clone.packageName))
            .remove(folderKey(clone.userId, clone.packageName))
            .remove(timeKey(clone.userId, clone.packageName))
            .remove(gmsWantKey(clone.userId, clone.packageName))
            .apply()
    }

    fun deleteMany(
        clones: List<CloneInfo>,
        cancelled: () -> Boolean,
        onProgress: (current: Int) -> Unit
    ): Int {
        var done = 0
        for ((index, clone) in clones.withIndex()) {
            if (cancelled()) break
            onProgress(index + 1)
            try {
                delete(clone)
                done++
            } catch (t: Throwable) {
                Log.e(TAG, "delete failed for ${clone.packageName}", t)
            }
        }
        return done
    }

    fun launch(clone: CloneInfo): Boolean = BlackBoxCore.get().launchApk(clone.packageName, clone.userId)

    fun stop(clone: CloneInfo) = BlackBoxCore.get().stopPackage(clone.packageName, clone.userId)

    fun clearData(clone: CloneInfo) = BlackBoxCore.get().clearPackage(clone.packageName, clone.userId)

    // ---------------------------------------------------------------- folders

    fun folders(clones: List<CloneInfo>): List<String> {
        val all = LinkedHashSet<String>(prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet())
        clones.mapNotNull { it.folder }.forEach { all.add(it) }
        return all.sortedBy { it.lowercase() }
    }

    fun addFolder(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        val set = HashSet(prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet())
        if (set.add(n)) prefs.edit().putStringSet(KEY_FOLDERS, set).apply()
    }

    fun setFolder(clone: CloneInfo, folder: String?) {
        val e = prefs.edit()
        if (folder.isNullOrBlank()) e.remove(folderKey(clone.userId, clone.packageName))
        else { e.putString(folderKey(clone.userId, clone.packageName), folder.trim()); addFolder(folder) }
        e.apply()
    }

    fun renameFolder(old: String, new: String, clones: List<CloneInfo>) {
        val n = new.trim()
        if (n.isEmpty() || n == old) return
        val e = prefs.edit()
        clones.filter { it.folder == old }.forEach { e.putString(folderKey(it.userId, it.packageName), n) }
        val set = HashSet(prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet())
        set.remove(old); set.add(n)
        e.putStringSet(KEY_FOLDERS, set)
        e.apply()
    }

    /** Removes the folder; its clones go back to the top level. */
    fun deleteFolder(name: String, clones: List<CloneInfo>) {
        val e = prefs.edit()
        clones.filter { it.folder == name }.forEach { e.remove(folderKey(it.userId, it.packageName)) }
        val set = HashSet(prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet())
        set.remove(name)
        e.putStringSet(KEY_FOLDERS, set)
        e.apply()
    }

    private inline fun <T> safe(default: T, block: () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "safe() swallowed: ${t.message}")
            default
        }

    companion object {
        private const val TAG = "CloneRepository"
        private const val HISTORY_KEY = "clone_history"
        private const val KEY_FOLDERS = "CloneFolders"
    }
}
