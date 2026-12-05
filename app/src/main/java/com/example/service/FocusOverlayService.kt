package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import com.example.AppLog
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.R
import com.example.data.FocusPreferences
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.VesperFocusDatabase
import com.example.ui.components.NeuDepth
import com.example.ui.components.neuRaised
import com.example.ui.screens.FocusSessionOverlayScreen
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperFocusTheme
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurface
import com.example.ui.theme.VesperSurfaceContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service that attaches a full-screen, touch-blocking TYPE_APPLICATION_OVERLAY
 * window over all other apps while a focus timer or scheduled focus session is active.
 */
class FocusOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationUpdateJob: Job? = null
    private var passThroughJob: Job? = null
    private var screenInteractiveJob: Job? = null

    private var windowManager: WindowManager? = null
    private var overlayRoot: OverlayRootFrameLayout? = null
    private var overlayLifecycleOwner: OverlayLifecycleOwner? = null
    private var isCurrentlyCompactPill: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            removeOverlayWindow()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        // Always promote immediately after startForegroundService() so Android never throws
        // ForegroundServiceDidNotStartInTimeException even if the window just ended.
        val initialState = FocusSessionController.timerState.value
        val initialNotification = buildNotification(initialState.sessionTitle, initialState.formattedTime)
        promoteToForeground(initialNotification)

        if (!FocusSessionController.isFocusActiveNow(applicationContext)) {
            isRunning = false
            removeOverlayWindow()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        FocusSessionController.syncEnforcementFromClock(
            context = applicationContext,
            startOverlayIfActive = false,
        )
        val state = FocusSessionController.timerState.value
        val notification = buildNotification(state.sessionTitle, state.formattedTime)
        promoteToForeground(notification)
        isRunning = true

        if (Settings.canDrawOverlays(this)) {
            attachOverlayWindowIfNeeded()
        }

        FocusSessionController.ensureUiRefreshLoopRunning(applicationContext)
        observeSessionForNotificationAndLifecycle()
        return START_STICKY
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        isRunning = false
        notificationUpdateJob?.cancel()
        passThroughJob?.cancel()
        screenInteractiveJob?.cancel()
        removeOverlayWindow()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeSessionForNotificationAndLifecycle() {
        notificationUpdateJob?.cancel()
        notificationUpdateJob = serviceScope.launch {
            val notifManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            FocusSessionController.timerState.collectLatest { timer ->
                if (!timer.isActive) {
                    removeOverlayWindow()
                    stopForegroundCompat()
                    stopSelf()
                    return@collectLatest
                }
                if (overlayRoot == null && Settings.canDrawOverlays(this@FocusOverlayService)) {
                    attachOverlayWindowIfNeeded()
                }
                notifManager?.notify(
                    NOTIFICATION_ID,
                    buildNotification(timer.sessionTitle, timer.formattedTime),
                )
            }
        }

        passThroughJob?.cancel()
        passThroughJob = serviceScope.launch {
            FocusSessionController.allowedAppPassThrough.collectLatest { passThroughApp ->
                updateOverlayWindowMode(compactPill = passThroughApp != null)
            }
        }

        screenInteractiveJob?.cancel()
        screenInteractiveJob = serviceScope.launch {
            FocusSessionController.isScreenInteractive.collectLatest { interactive ->
                overlayLifecycleOwner?.setScreenInteractive(interactive)
            }
        }
    }

    private fun updateOverlayWindowMode(compactPill: Boolean) {
        val root = overlayRoot ?: return
        val wm = windowManager ?: return
        if (isCurrentlyCompactPill == compactPill) return
        isCurrentlyCompactPill = compactPill
        val params = if (compactPill) buildCompactPillLayoutParams() else buildFullScreenLayoutParams()
        runCatching {
            wm.updateViewLayout(root, params)
        }
    }

    private fun attachOverlayWindowIfNeeded() {
        if (overlayRoot != null) return
        val wm = windowManager ?: return

        val lifecycleOwner = OverlayLifecycleOwner().apply {
            performRestore()
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            handleLifecycleEvent(Lifecycle.Event.ON_START)
            handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        overlayLifecycleOwner = lifecycleOwner

        val repo = FocusRepository(
            VesperFocusDatabase.getInstance(applicationContext).focusDao(),
            FocusPreferencesStore(applicationContext),
        )
        serviceScope.launch(Dispatchers.IO) {
            repo.ensureSeeded()
        }

        val overlayUiStateFlow = combine(
            repo.permittedAppRules,
            repo.preferences,
            FocusSessionController.timerState,
            FocusSessionController.ambientTrack,
        ) { permitted, prefs, timer, track ->
            VesperUiState(
                permittedAppRules = permitted,
                preferences = prefs,
                timer = timer,
                activeAmbientTrack = track,
                isLoaded = true,
            )
        }.combine(repo.customAllowedApps) { state, customApps ->
            state.copy(customAllowedApps = customApps)
        }.combine(repo.packageRules) { state, pkgRules ->
            state.copy(packageRules = pkgRules)
        }.combine(FocusSessionController.appBlockNotice) { state, notice ->
            state.copy(appBlockNotice = notice)
        }

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeOnBackPressedDispatcherOwner(lifecycleOwner)

            setContent {
                val uiState by overlayUiStateFlow.collectAsState(
                    initial = VesperUiState(
                        preferences = FocusPreferences(),
                        timer = FocusSessionController.timerState.value,
                        activeAmbientTrack = FocusSessionController.ambientTrack.value,
                        isLoaded = true,
                    )
                )
                val passThroughApp by FocusSessionController.allowedAppPassThrough.collectAsState()
                val isScreenInteractive by FocusSessionController.isScreenInteractive.collectAsState()

                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides lifecycleOwner,
                ) {
                    VesperFocusTheme {
                        if (passThroughApp != null) {
                            AllowedAppFloatingPill(
                                appName = passThroughApp!!,
                                formattedTime = uiState.timer.formattedTime,
                                onReturnToLock = {
                                    FocusSessionController.exitAllowedAppPassThrough()
                                },
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(VesperSurface)
                                    .safeDrawingPadding(),
                            ) {
                                FocusSessionOverlayScreen(
                                    uiState = uiState,
                                    hasOverlayPermission = true,
                                    isSystemOverlayWindow = true,
                                    isScreenInteractive = isScreenInteractive,
                                    onStartFocus = { FocusSessionController.startCurrentPreviewSession(this@FocusOverlayService) },
                                    onSaveNotes = { text ->
                                        serviceScope.launch(Dispatchers.IO) {
                                            repo.saveFocusNotes(text)
                                        }
                                    },
                                    onSelectAmbientTrack = FocusSessionController::selectAmbientTrack,
                                    onOpenRules = {},
                                    onRequestOverlayPermission = {},
                                    onDismissAppBlockNotice = FocusSessionController::clearAppBlockNotice,
                                )
                            }
                        }
                    }
                }
            }
        }

        val container = OverlayRootFrameLayout(this, lifecycleOwner.onBackPressedDispatcher).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeOnBackPressedDispatcherOwner(lifecycleOwner)
            addView(
                composeView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        val startCompact = FocusSessionController.allowedAppPassThrough.value != null
        isCurrentlyCompactPill = startCompact
        val params = if (startCompact) buildCompactPillLayoutParams() else buildFullScreenLayoutParams()

        runCatching {
            wm.addView(container, params)
            overlayRoot = container
        }.onFailure {
            lifecycleOwner.destroy()
            overlayLifecycleOwner = null
        }
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    @Suppress("DEPRECATION")
    private fun buildFullScreenLayoutParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

    private fun buildCompactPillLayoutParams(): WindowManager.LayoutParams {
        val topOffsetPx = (36 * resources.displayMetrics.density).toInt()
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topOffsetPx
        }
    }

    private fun removeOverlayWindow() {
        val root = overlayRoot
        overlayRoot = null
        if (root != null) {
            runCatching { windowManager?.removeViewImmediate(root) }
        }
        overlayLifecycleOwner?.destroy()
        overlayLifecycleOwner = null
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.fgs_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, remainingFormatted: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.fgs_notification_title, title))
            .setContentText(getString(R.string.fgs_notification_body, remainingFormatted))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    private class OverlayRootFrameLayout(
        context: Context,
        private val backDispatcher: OnBackPressedDispatcher,
    ) : FrameLayout(context) {
        init {
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) {
                    backDispatcher.onBackPressed()
                }
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_APP_SWITCH) {
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    private class OverlayLifecycleOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner,
        OnBackPressedDispatcherOwner {

        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateRegistryController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()
        private val dispatcher = OnBackPressedDispatcher()

        override val lifecycle: Lifecycle
            get() = lifecycleRegistry

        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateRegistryController.savedStateRegistry

        override val viewModelStore: ViewModelStore
            get() = store

        override val onBackPressedDispatcher: OnBackPressedDispatcher
            get() = dispatcher

        fun performRestore() {
            savedStateRegistryController.performAttach()
            savedStateRegistryController.performRestore(null)
        }

        fun handleLifecycleEvent(event: Lifecycle.Event) {
            lifecycleRegistry.handleLifecycleEvent(event)
        }

        fun setScreenInteractive(interactive: Boolean) {
            val current = lifecycleRegistry.currentState
            if (!current.isAtLeast(Lifecycle.State.STARTED)) return
            if (interactive && current != Lifecycle.State.RESUMED) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            } else if (!interactive && current == Lifecycle.State.RESUMED) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            }
        }

        fun destroy() {
            if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val TAG = "FocusOverlayService"
        private const val CHANNEL_ID = "vesper_focus_lock_channel"
        private const val NOTIFICATION_ID = 1042
        private const val ACTION_START = "com.example.action.START_FOCUS_OVERLAY"
        private const val ACTION_STOP = "com.example.action.STOP_FOCUS_OVERLAY"

        fun startOrUpdate(context: Context): Boolean {
            val intent = Intent(context, FocusOverlayService::class.java).apply {
                action = ACTION_START
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure { error ->
                AppLog.w(TAG) { "Unable to start FocusOverlayService from current state: ${error.message}" }
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FocusOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.stopService(intent)
            }
        }
    }
}

@Composable
private fun AllowedAppFloatingPill(
    appName: String,
    formattedTime: String,
    onReturnToLock: () -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .neuRaised(
                cornerRadius = 999.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .clip(CircleShape)
            .clickable(onClick = onReturnToLock)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = null,
            tint = VesperPrimary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = formattedTime,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                fontFeatureSettings = "tnum",
            ),
            color = VesperOnSurface,
        )
        Text(
            text = stringResource(R.string.overlay_using_allowed_app, appName),
            style = MaterialTheme.typography.labelSmall,
            color = VesperOnSurface,
        )
        Box(
            modifier = Modifier
                .background(VesperPrimary, CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = stringResource(R.string.overlay_return_to_lock),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnPrimary,
            )
        }
    }
}
