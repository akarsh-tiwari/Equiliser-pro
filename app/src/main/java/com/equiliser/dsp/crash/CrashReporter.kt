package com.equiliser.dsp.crash

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import com.equiliser.dsp.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Isolated crash capture and non-fatal startup diagnostics recorder.
 * Uses pure StringWriter/PrintWriter rather than android.util.Log so release R8
 * log-stripping never removes exception details.
 */
object CrashReporter {

    const val CRASH_PROCESS_SUFFIX = ":crash"
    const val CRASH_FILE_NAME = "equiliser_last_crash.txt"
    const val WARNINGS_FILE_NAME = "equiliser_startup_warnings.txt"
    const val EXTRA_CRASH_REPORT = "extra_crash_report"
    const val EXTRA_CRASH_FILE_PATH = "extra_crash_file_path"

    private const val MAX_INTENT_REPORT_CHARS = 24_000
    private const val MAX_PERSISTED_REPORT_CHARS = 64_000
    private const val MAX_WARNINGS_BYTES = 64 * 1024L

    @Volatile
    private var installed = false

    private val handlingCrash = AtomicBoolean(false)

    fun isCrashProcess(context: Context): Boolean {
        val processName = runCatching { Application.getProcessName() }.getOrNull()
        return processName?.endsWith(CRASH_PROCESS_SUFFIX) == true
    }

    @Synchronized
    fun install(context: Context) {
        if (installed || isCrashProcess(context)) return
        val appCtx = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (!handlingCrash.compareAndSet(false, true)) {
                previousHandler?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            val reportText = runCatching { buildCrashReport(appCtx, thread, throwable) }
                .getOrElse { "=== Equiliser Pro Crash Report ===\nFailed to format crash report: ${it.javaClass.simpleName}" }
            val savedPath = persistCrashReportText(appCtx, reportText)
            val truncated = if (reportText.length > MAX_INTENT_REPORT_CHARS) {
                reportText.take(MAX_INTENT_REPORT_CHARS) + "\n...[truncated]..."
            } else {
                reportText
            }
            val launched = runCatching {
                val intent = Intent(appCtx, CrashReportActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                    putExtra(EXTRA_CRASH_REPORT, truncated)
                    putExtra(EXTRA_CRASH_FILE_PATH, savedPath)
                }
                appCtx.startActivity(intent)
                true
            }.getOrDefault(false)

            if (launched) {
                runCatching { Thread.sleep(120L) }
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } else {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
        installed = true
    }

    fun recordNonFatal(context: Context, tag: String, throwable: Throwable) {
        runCatching {
            val appCtx = context.applicationContext
            val outFile = File(appCtx.filesDir, WARNINGS_FILE_NAME)
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val entry = buildString {
                append('[').append(timestamp).append("] ").append(tag).append('\n')
                append(sw.toString()).append('\n')
            }
            synchronized(this) {
                if (outFile.exists() && outFile.length() > MAX_WARNINGS_BYTES) {
                    val tail = outFile.readText(Charsets.UTF_8).takeLast((MAX_WARNINGS_BYTES / 2).toInt())
                    outFile.writeText(tail + "\n" + entry, Charsets.UTF_8)
                } else {
                    outFile.appendText(entry, Charsets.UTF_8)
                }
            }
        }
    }

    internal fun capReportText(reportText: String, maxChars: Int = MAX_PERSISTED_REPORT_CHARS): String {
        return if (reportText.length > maxChars) {
            reportText.take(maxChars) + "\n...[truncated]..."
        } else {
            reportText
        }
    }

    private fun persistCrashReportText(context: Context, rawReportText: String): String {
        val reportText = capReportText(rawReportText, MAX_PERSISTED_REPORT_CHARS)
        val internalFile = File(context.filesDir, CRASH_FILE_NAME)
        runCatching {
            internalFile.parentFile?.mkdirs()
            internalFile.writeText(reportText, Charsets.UTF_8)
        }
        val externalFile = runCatching {
            context.getExternalFilesDir(null)?.let { dir ->
                dir.mkdirs()
                File(dir, CRASH_FILE_NAME).also { file ->
                    file.writeText(reportText, Charsets.UTF_8)
                }
            }
        }.getOrNull()
        return externalFile?.absolutePath ?: internalFile.absolutePath
    }

    private fun buildCrashReport(context: Context, thread: Thread, throwable: Throwable): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        val processName = runCatching { Application.getProcessName() }.getOrElse { context.packageName }
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return buildString {
            appendLine("=== Equiliser Pro Crash Report ===")
            appendLine("Time: $timestamp")
            appendLine("App: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
            appendLine("Package: ${context.packageName}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Process: $processName")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(sw.toString())
        }
    }
}
