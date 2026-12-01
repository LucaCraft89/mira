// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Pure formatting so it can be unit tested. */
object CrashReportFormatter {
    const val MAX_CHARS = 12_000

    fun format(
        error: Throwable,
        threadName: String,
        model: String,
        api: Int,
        appVersion: String,
        atMillis: Long,
    ): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val body = if (trace.length > MAX_CHARS) trace.take(MAX_CHARS) + "\n… (truncated)" else trace
        return buildString {
            appendLine("Mira crash report")
            appendLine("time      $atMillis")
            appendLine("device    $model (API $api)")
            appendLine("version   $appVersion")
            appendLine("thread    $threadName")
            appendLine()
            append(body)
        }
    }
}

/**
 * Keeps the last uncaught exception in a file so the next launch can show it (there is no network access and the
 * user rarely has logcat). Nothing leaves the device unless the user copies it.
 */
object CrashReporter {
    private const val FILE_NAME = "last_crash.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(app.noBackupFilesDir, FILE_NAME).writeText(
                    CrashReportFormatter.format(
                        error, thread.name, Build.MODEL, Build.VERSION.SDK_INT, BuildConfig.VERSION_NAME, System.currentTimeMillis(),
                    ),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(context: Context): String? =
        runCatching { File(context.noBackupFilesDir, FILE_NAME).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear(context: Context) {
        runCatching { File(context.noBackupFilesDir, FILE_NAME).delete() }
    }
}
