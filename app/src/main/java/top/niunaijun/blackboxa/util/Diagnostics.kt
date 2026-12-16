package top.niunaijun.blackboxa.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.niunaijun.blackboxa.app.App

/**
 * Collects this app's own crash information (cloned apps run inside this app's processes, so their
 * crashes are ours to see). Android only lets an app read its own data, so nothing else is exposed,
 * and nothing is uploaded: the user chooses to share it.
 *
 * Three sources, because Android's in-memory log is often already gone after a crash:
 *  1. crash files written by [installCrashRecorder] at the moment a process crashes,
 *  2. Android's own record of why our processes ended (Android 11+), incl. native crashes and ANRs,
 *  3. the recent error lines from the log.
 */
object Diagnostics {

    class CrashReport(val key: String, val text: String)

    private const val MAX_CRASH_FILES = 12
    private val stamp get() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    private fun crashDir(context: Context) = File(context.filesDir, "crashes")

    /** Saves every uncaught exception of this process to a file, then lets the crash go on as usual. */
    fun installCrashRecorder(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Recorder) return
        Thread.setDefaultUncaughtExceptionHandler(Recorder(context.applicationContext ?: context, previous))
    }

    private class Recorder(val context: Context, val previous: Thread.UncaughtExceptionHandler?) :
        Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try { save(context, t, e) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e) ?: run {
                Process.killProcess(Process.myPid())
                System.exit(10)
            }
        }
    }

    private fun save(context: Context, t: Thread, e: Throwable) {
        val dir = crashDir(context).apply { mkdirs() }
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val clone = try {
            val pkg = top.niunaijun.blackbox.app.BActivityThread.getAppPackageName()
            val user = top.niunaijun.blackbox.app.BActivityThread.getUserId()
            if (pkg.isNullOrEmpty()) "-" else "$pkg (clone user $user)"
        } catch (_: Throwable) { "-" }
        val text = buildString {
            append("time: ").append(stamp.format(Date())).append('\n')
            append("process: ").append(processName()).append('\n')
            append("cloned app: ").append(clone).append('\n')
            append("thread: ").append(t.name).append('\n')
            append(sw.toString().lineSequence().take(70).joinToString("\n"))
        }
        File(dir, "crash_${System.currentTimeMillis()}.txt").writeText(text)
        dir.listFiles()?.sortedByDescending { it.name }?.drop(MAX_CRASH_FILES)?.forEach { it.delete() }
    }

    private fun processName(): String = try {
        File("/proc/self/cmdline").readText().trim { it <= ' ' || it == '\u0000' }
    } catch (_: Throwable) { "?" }

    private fun savedCrashes(context: Context): List<File> =
        crashDir(context).listFiles()?.filter { it.name.startsWith("crash_") }
            ?.sortedByDescending { it.name } ?: emptyList()

    /** The most recent crash (a cloned app or the engine), or null. */
    fun lastCrash(): CrashReport? {
        savedCrashes(App.getContext()).firstOrNull()?.let { f ->
            return try { CrashReport(f.name, f.readText()) } catch (_: Throwable) { null }
        }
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

    private const val MAX_LINES = 250
    private const val MAX_CHARS = 120_000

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

        out.append("---- saved crashes (newest first) ----\n")
        val crashes = savedCrashes(context).take(5)
        if (crashes.isEmpty()) out.append("(none)\n")
        crashes.forEach { f ->
            try { out.append(f.readText()).append("\n--\n") } catch (_: Throwable) {}
        }

        val engineLogs = File(context.filesDir, "crash_logs").listFiles()
            ?.sortedByDescending { it.lastModified() }?.take(3) ?: emptyList()
        if (engineLogs.isNotEmpty()) {
            out.append("---- engine crash logs ----\n")
            engineLogs.forEach { f ->
                try { out.append(f.readText().lineSequence().take(60).joinToString("\n")).append("\n--\n") } catch (_: Throwable) {}
            }
        }

        out.append("---- how processes ended (Android) ----\n")
        out.append(exitReasons(context))

        out.append("---- recent errors ----\n")
        try {
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime", "-t", "6000"))
            val lines = process.inputStream.bufferedReader().readLines()
            process.destroy()
            val interesting = lines.filter {
                it.contains(" E ") || it.contains(" F ") || it.contains("FATAL") ||
                    it.contains("Caused by") || it.contains(" has died") || it.contains("ANR in")
            }
            val tail = interesting.takeLast(MAX_LINES)
            if (tail.isEmpty()) out.append("(no errors recorded yet)\n") else tail.forEach { out.append(it).append('\n') }
        } catch (t: Throwable) {
            out.append("Could not read log: ").append(t.message).append('\n')
        }
        val text = out.toString()
        return if (text.length > MAX_CHARS) text.take(MAX_CHARS) else text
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
