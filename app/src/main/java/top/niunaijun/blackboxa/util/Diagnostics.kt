package top.niunaijun.blackboxa.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.niunaijun.blackboxa.app.App

/**
 * Collects this app's own crash information (cloned apps run inside this app's processes, so their
 * crashes are ours to see). Android only lets an app read its own data, so nothing else is exposed,
 * and nothing is uploaded: the user chooses to share it.
 *
 * Two sources: Android's own record of why our processes ended (Android 11+, incl. native
 * crashes and ANRs), and the recent warnings/errors of the log. Nothing is written to the device
 * except when the user presses Diagnostics.
 */
object Diagnostics {

    class CrashReport(val key: String, val text: String)

    private val stamp get() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    /**
     * Older versions kept crash files on the device automatically. Nothing is stored anymore
     * unless the user presses Diagnostics, so remove what earlier versions left behind.
     */
    fun purgeStoredLogs(context: Context) {
        listOf("crashes", "crash_logs").forEach { File(context.filesDir, it).deleteRecursively() }
    }

    /** The most recent crash (a cloned app or the engine), or null. */
    fun lastCrash(): CrashReport? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime", "-t", "4000"))
            val lines = process.inputStream.bufferedReader().readLines()
            process.destroy()
            val idx = lines.indexOfLast { it.contains("FATAL EXCEPTION") }
            if (idx < 0) return null
            // threadtime: "MM-DD HH:MM:SS.mmm  PID  TID L Tag: message"
            val parts = lines[idx].trim().split(Regex("\\s+"), limit = 6)
            val key = parts.take(3).joinToString(" ")
            val pid = parts.getOrNull(2)
            val body = lines.subList(idx, minOf(lines.size, idx + 80))
                .filter { pid == null || it.contains(" $pid ") }
                .take(45)
            CrashReport(key, body.joinToString("\n"))
        } catch (t: Throwable) {
            null
        }
    }

    private const val MAX_LINES = 12000
    private const val MAX_CHARS = 4_000_000

    fun collect(): String {
        val context = App.getContext()
        val out = StringBuilder()
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: Throwable) { "?" }
        out.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT)
            .append("), ABI ").append(Build.SUPPORTED_ABIS.firstOrNull() ?: "?")
            .append(", ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(", app ").append(version).append('\n')

        out.append("---- how processes ended (Android) ----\n")
        out.append(exitReasons(context))

        out.append("---- log (this app and its clones) ----\n")
        try {
            // Warnings and errors only (the debug chatter would bury them), most recent last.
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime", "-t", "30000", "*:W"))
            val lines = process.inputStream.bufferedReader().readLines()
            process.destroy()
            val tail = lines.takeLast(MAX_LINES)
            if (tail.isEmpty()) out.append("(nothing recorded)\n") else tail.forEach { out.append(it).append('\n') }
        } catch (t: Throwable) {
            out.append("Could not read log: ").append(t.message).append('\n')
        }
        val text = out.toString()
        return if (text.length > MAX_CHARS) text.takeLast(MAX_CHARS) else text
    }

    /**
     * Writes the report to a file, only when the user asks for it (Diagnostics button). The file
     * sits in the app's cache, and the previous one is removed, so nothing piles up on the device.
     */
    fun writeReportFile(context: Context): File {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val name = "AppCloner-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        return File(dir, name).apply { writeText(collect()) }
    }

    private fun exitReasons(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "(needs Android 11+)\n"
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val list = am.getHistoricalProcessExitReasons(context.packageName, 0, 25)
                .filter { it.reason != ApplicationExitInfo.REASON_USER_REQUESTED &&
                    it.reason != ApplicationExitInfo.REASON_EXIT_SELF }
            if (list.isEmpty()) return "(nothing unusual)\n"
            val sb = StringBuilder()
            for ((i, info) in list.withIndex()) {
                sb.append(stamp.format(Date(info.timestamp))).append("  ").append(reasonName(info.reason))
                    .append("  ").append(info.processName)
                    .append("  status=").append(info.status)
                    .append("  ").append(info.description ?: "").append('\n')
                // Native crash and ANR records carry a trace: show the start of the newest few.
                if (i < 3 && (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        info.reason == ApplicationExitInfo.REASON_ANR)) {
                    try {
                        info.traceInputStream?.bufferedReader()?.useLines { lines ->
                            lines.filter { it.isNotBlank() }.take(40).forEach { sb.append("    ").append(it).append('\n') }
                        }
                    } catch (_: Throwable) {}
                }
            }
            sb.toString()
        } catch (t: Throwable) {
            "(could not read: ${t.message})\n"
        }
    }

    private fun reasonName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_SIGNALED -> "KILLED_BY_SIGNAL"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCES"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        else -> "reason $r"
    }
}
