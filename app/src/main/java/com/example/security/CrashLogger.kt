package com.example.security

import android.content.Context
import android.util.Log

/**
 * Lightweight local crash recorder so any unexpected runtime failure on a user
 * device can be viewed and copied on the next launch without needing ADB/logcat.
 */
object CrashLogger {
    private const val PREFS_NAME = "lockguard_crash_log"
    private const val KEY_LAST_CRASH = "last_crash_trace"

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val summary = buildString {
                    appendLine("${throwable::class.java.simpleName}: ${throwable.message.orEmpty()}")
                    appendLine("Thread: ${thread.name}")
                    appendLine(Log.getStackTraceString(throwable).take(1500))
                }
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LAST_CRASH, summary)
                    .commit()
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun readLastCrash(context: Context): String? = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_CRASH, null)
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun clearLastCrash(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_CRASH)
                .apply()
        }
    }
}
