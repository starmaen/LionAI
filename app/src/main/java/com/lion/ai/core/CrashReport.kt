package com.lion.ai.core

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import java.io.File

/**
 * يسجّل سبب خروج التطبيق ويعرضه عند الفتح التالي مع زر نسخ، بلا حاجة إلى logcat.
 * أعطال جافا تُلتقط بمعالجنا، والتجمّد ونفاد الذاكرة والأعطال الأصلية من سجل أندرويد (11+).
 */
object CrashReport {
    private const val FILE = "last_crash.txt"
    private const val MAX_CHARS = 8_000

    fun install(activity: Activity) {
        val app = activity.applicationContext
        hook(app)
        runCatching { show(activity) }
    }

    private var hooked = false

    private fun hook(app: Context) {
        if (hooked) return
        hooked = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(app.filesDir, FILE).writeText(("خيط: ${thread.name}\n" + error.stackTraceToString()).take(MAX_CHARS))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** يقتطع من أثر التجمّد كتلة الخيط الرئيسي. دالة نقية. */
    internal fun mainThread(trace: String): String {
        val start = trace.indexOf("\"main\"")
        if (start < 0) return trace.take(MAX_CHARS)
        val end = trace.indexOf("\n\n", start)
        return trace.substring(start, if (end < 0) trace.length else end).take(MAX_CHARS)
    }

    private fun systemReason(context: Context): Pair<Long, String>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = manager.getHistoricalProcessExitReasons(context.packageName, 0, 10).firstOrNull {
            it.processName == context.packageName && it.reason in setOf(
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE
            )
        } ?: return null
        val trace = if (info.reason == ApplicationExitInfo.REASON_ANR) {
            runCatching { info.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
        } else null
        val text = "reason=${info.reason} importance=${info.importance} rss=${info.rss}KB\n" +
            "${info.description.orEmpty()}\n" + trace?.let { mainThread(it) }.orEmpty()
        return info.timestamp to text
    }

    private fun show(activity: Activity) {
        val prefs = activity.getSharedPreferences("crash_report", Context.MODE_PRIVATE)
        val file = File(activity.filesDir, FILE)
        val java = if (file.isFile) file.readText() else ""
        val system = systemReason(activity)?.takeIf { it.first > prefs.getLong("seen", 0L) }
        if (java.isBlank() && system == null) return
        val version = runCatching {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        }.getOrNull().orEmpty()
        val report = "Lion AI $version · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}\n" +
            system?.second.orEmpty() + "\n" + java
        file.delete()
        system?.let { prefs.edit().putLong("seen", it.first).apply() }
        AlertDialog.Builder(activity)
            .setTitle("سبب خروج التطبيق")
            .setMessage(report.take(1_500))
            .setPositiveButton("نسخ التقرير") { _, _ ->
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("crash", report))
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }
}
