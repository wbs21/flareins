package com.flareins.app.lan

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Pairing diagnostics that survive logcat being unavailable (some OEM builds
 * drop it). Written to files/flareins/pairing.log inside the app sandbox so it
 * can be read with `adb shell run-as <pkg> cat files/flareins/pairing.log`.
 */
object LanLog {
    private const val MAX_BYTES = 512 * 1024L
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile private var logFile: File? = null
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()

    fun init(context: Context) {
        if (logFile != null) return
        // No disk access here: the first write creates the directory on IO.
        logFile = File(File(context.filesDir, "flareins"), "pairing.log")
    }

    fun i(tag: String, message: String) = write("I", tag, message, null)

    fun w(tag: String, message: String, error: Throwable? = null) =
        write("W", tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) =
        write("E", tag, message, error)

    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        when (level) {
            "E" -> Log.e(tag, message, error)
            "W" -> Log.w(tag, message, error)
            else -> Log.i(tag, message)
        }
        val file = logFile ?: return
        writeScope.launch {
            synchronized(writeLock) {
                val line = buildString {
                    append(timeFormat.format(Date()))
                    append(' ')
                    append(level)
                    append('/')
                    append(tag)
                    append(' ')
                    append(message)
                    if (error != null) {
                        append('\n')
                        append(error.stackTraceToString())
                    }
                    append('\n')
                }
                runCatching {
                    file.parentFile?.mkdirs()
                    if (file.length() > MAX_BYTES) {
                        val old = File(file.parentFile, "pairing.log.1")
                        old.delete()
                        file.renameTo(old)
                    }
                    file.appendText(line)
                }
            }
        }
    }

    /** Overload kept for places that only have a Throwable. */
    fun stack(error: Throwable): String {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        return writer.toString()
    }
}
