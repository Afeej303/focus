package com.example

import android.util.Log

/**
 * Debug-only application logger.
 *
 * In release builds ([BuildConfig.DEBUG] == false), [d], [w], and [e] are no-ops and their
 * [message] lambdas are never evaluated.
 */
object AppLog {

    inline fun d(tag: String, message: () -> String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.d(tag, message()) }
        }
    }

    inline fun w(tag: String, message: () -> String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.w(tag, message()) }
        }
    }

    inline fun e(tag: String, message: () -> String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.e(tag, message()) }
        }
    }
}
