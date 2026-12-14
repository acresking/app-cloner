package top.niunaijun.blackboxa.util

import android.os.Build

/**
 * Collects this app's own recent error log (cloned apps run inside this app's processes, so their
 * crashes show up here too). Android only lets an app read its own log, so nothing else is exposed.
 */
object Diagnostics {

    private const val MAX_LINES = 500
    private const val MAX_CHARS = 90_000

    fun collect(): String {
        val out = StringBuilder()
        out.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT)
            .append("), ABI ").append(Build.SUPPORTED_ABIS.firstOrNull() ?: "?").append('\n')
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
        return if (text.length > MAX_CHARS) text.takeLast(MAX_CHARS) else text
    }
}
