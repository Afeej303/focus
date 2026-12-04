package com.example

import android.app.Application
import com.example.service.FocusSessionController

/**
 * Custom Application entry point that immediately evaluates persisted focus windows on
 * cold process start and restarts FocusOverlayService if a window is currently active.
 */
class VesperFocusApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FocusSessionController.onProcessStart(this)
    }
}
