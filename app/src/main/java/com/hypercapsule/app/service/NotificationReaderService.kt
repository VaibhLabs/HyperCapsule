package com.hypercapsule.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hypercapsule.app.MainActivity
import com.hypercapsule.app.R
import com.hypercapsule.app.data.AppPreferences
import com.hypercapsule.app.data.db.AppDatabase
import com.hypercapsule.app.data.theme.RulesEngine
import com.hypercapsule.app.data.theme.ThemeRepository
import com.hypercapsule.app.data.widget.WidgetManager
import com.hypercapsule.app.models.ActiveIsland
import com.hypercapsule.app.models.HyperIslandData
import com.hypercapsule.app.models.IslandConfig
import com.hypercapsule.app.models.IslandLimitMode
import com.hypercapsule.app.models.NavContent
import com.hypercapsule.app.models.NotificationType
import com.hypercapsule.app.models.WidgetConfig
import com.hypercapsule.app.models.WidgetRenderMode
import com.hypercapsule.app.service.translators.CallTranslator
import com.hypercapsule.app.service.translators.LiveUpdateTranslator
import com.hypercapsule.app.service.translators.MediaTranslator
import com.hypercapsule.app.service.translators.MessageTranslator
import com.hypercapsule.app.service.translators.NavTranslator
import com.hypercapsule.app.service.translators.ProgressTranslator
import com.hypercapsule.app.service.translators.DownloadTranslator
import com.hypercapsule.app.service.translators.StandardTranslator
import com.hypercapsule.app.service.translators.TimerTranslator
import com.hypercapsule.app.service.translators.WidgetTranslator
import com.hypercapsule.app.util.ShizukuManager
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

class NotificationReaderService : NotificationListenerService() {

    companion object {
        const val ACTION_RELOAD_THEME = "com.hypercapsule.app.ACTION_RELOAD_THEME"
        const val ACTION_PERFORM_MIGRATION = "com.hypercapsule.app.ACTION_PERFORM_MIGRATION"

        fun requestServiceRebind(context: Context): Boolean {
            return try {
                requestRebind(android.content.ComponentName(context, NotificationReaderService::class.java))
                true
            } catch (e: Exception) {
                Log.e("HyperCapsuleDebug", "Failed to request listener rebind", e)
                false
            }
        }
    }

    private val TAG = "HyperCapsuleDebug"
    private val EXTRA_ORIGINAL_KEY = "hyper_original_key"

    // --- CHANNELS ---
    private val NOTIFICATION_CHANNEL_ID = "hyper_bridge_notification_channel"
    private val SILENT_NOTIFICATION_CHANNEL_ID = "hyper_bridge_silent_channel"
    private val WIDGET_CHANNEL_ID = "hyper_bridge_widget_channel"
    private val LIVE_UPDATE_CHANNEL_ID = "hyper_bridge_live_update_channel"
    private val WATCH_RELAY_CHANNEL_ID = "hyper_bridge_watch_relay_channel"
    private val serviceScope = CoroutineScope(Dispatchers.Default + Job())

    // --- STATE & CONFIG ---
    private var allowedPackageSet: Set<String> = emptySet()
    private var currentMode = IslandLimitMode.MOST_RECENT
    private var appPriorityList = emptyList<String>()
    private var globalBlockedTerms: Set<String> = emptySet()
    
    private var isDndModeEnabled = false
    private var autoDetectDnd = false

    // --- CACHES ---
    private val recentlyRemovedKeys = ConcurrentHashMap<String, Long>()
    private val nativeIslands = ConcurrentHashMap.newKeySet<String>()
    private val activeIslands = ConcurrentHashMap<String, ActiveIsland>()
    private val activeTranslations = ConcurrentHashMap<String, Int>()
    private val reverseTranslations = ConcurrentHashMap<Int, String>()
    private val processingJobs = ConcurrentHashMap<String, Job>()
    private val timeoutJobs = ConcurrentHashMap<String, Job>()
    private val removalJobs = ConcurrentHashMap<String, Job>()
    private lateinit var permanentIslandManager: PermanentIslandManager
    private val intentionallyRemovedKeys = ConcurrentHashMap.newKeySet<String>()
    private val widgetUpdateDebouncer = ConcurrentHashMap<Int, Long>()
    private val dismissedWidgetIds = ConcurrentHashMap.newKeySet<Int>()
    private val activeWidgets = ConcurrentHashMap.newKeySet<Int>()
    private val appLabelCache = ConcurrentHashMap<String, String>()

    private val MAX_ISLANDS = 9
    private val WIDGET_ID_BASE = 9000
    // Negative so these ids can never hit the >= WIDGET_ID_BASE branch in onNotificationRemoved
    private val WATCH_RELAY_ID_BASE = -20000
    private var watchRelaySlot = 0
    private val STANDARD_ISLAND_TIMEOUT_MS = 60_000L

    private lateinit var preferences: AppPreferences

    // --- THEME ENGINE ---
    private lateinit var themeRepository: ThemeRepository
    private lateinit var rulesEngine: RulesEngine

    // Translators
    private lateinit var callTranslator: CallTranslator
    private lateinit var navTranslator: NavTranslator
    private lateinit var timerTranslator: TimerTranslator
    private lateinit var progressTranslator: ProgressTranslator
    private lateinit var downloadTranslator: DownloadTranslator
    private lateinit var standardTranslator: StandardTranslator
    private lateinit var messageTranslator: MessageTranslator
    private lateinit var mediaTranslator: MediaTranslator
    private lateinit var widgetTranslator: WidgetTranslator
    private lateinit var liveUpdateTranslator: LiveUpdateTranslator
    private lateinit var systemIslandsManager: SystemIslandsManager

    @Volatile
    private var isScreenOn = true

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_UNLOCKED, Intent.ACTION_USER_PRESENT -> {
                    if (intent.action == Intent.ACTION_USER_UNLOCKED) {
                        WidgetManager.init(this@NotificationReaderService)
                    }
                    permanentIslandManager.onLockStateChanged(false)
                    syncNotifications(refresh = true)
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    val km = getSystemService(android.app.KeyguardManager::class.java)
                    permanentIslandManager.onLockStateChanged(km?.isKeyguardLocked == true)
                    syncNotifications(refresh = true)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    permanentIslandManager.onLockStateChanged(true)
                }
            }
        }
    }

    private val islandClickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == "com.hypercapsule.app.ISLAND_CLICKED") {
                val sbnKey = intent.getStringExtra("sbn_key")
                val bridgeId = intent.getIntExtra("bridge_id", -1)
                @Suppress("DEPRECATION")
                val originalIntent = intent.getParcelableExtra<PendingIntent>("original_intent")

                if (originalIntent != null) {
                    try {
                        originalIntent.send()
                    } catch (e: PendingIntent.CanceledException) {
                        Log.e(TAG, "PendingIntent canceled", e)
                    }
                }

                if (sbnKey != null) {
                    cancelNotification(sbnKey)
                }

                if (bridgeId != -1) {
                    ShizukuManager.cancel(context, bridgeId)
                }
            }
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    override fun onCreate() {
        super.onCreate()
        
        val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED).apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(systemReceiver, filter)
        
        val clickFilter = IntentFilter("com.hypercapsule.app.ISLAND_CLICKED")
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            islandClickReceiver,
            clickFilter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        
        preferences = AppPreferences(applicationContext)
        createChannels()

        // [INIT] Theme Engine
        themeRepository = ThemeRepository(this)
        rulesEngine = RulesEngine()

        // Pass ThemeRepository to Translators
        callTranslator = CallTranslator(this, themeRepository)
        navTranslator = NavTranslator(this, themeRepository)
        timerTranslator = TimerTranslator(this, themeRepository)
        progressTranslator = ProgressTranslator(this, themeRepository)
        downloadTranslator = DownloadTranslator(this, themeRepository)
        standardTranslator = StandardTranslator(this, themeRepository)
        messageTranslator = MessageTranslator(this, themeRepository)
        liveUpdateTranslator = LiveUpdateTranslator(this, themeRepository)

        mediaTranslator = MediaTranslator(this)
        widgetTranslator = WidgetTranslator(this)

        val userManager = getSystemService(USER_SERVICE) as android.os.UserManager
        if (userManager.isUserUnlocked) {
            WidgetManager.init(this)
        }

        permanentIslandManager = PermanentIslandManager(this, serviceScope, preferences)
        systemIslandsManager = SystemIslandsManager(this, serviceScope, preferences)
        systemIslandsManager.start()

        serviceScope.launch { preferences.allowedPackagesFlow.collectLatest { allowedPackageSet = it } }
        serviceScope.launch { preferences.limitModeFlow.collectLatest { currentMode = it } }
        serviceScope.launch { preferences.appPriorityListFlow.collectLatest { appPriorityList = it } }
        serviceScope.launch { preferences.globalBlockedTermsFlow.collectLatest { globalBlockedTerms = it } }
        serviceScope.launch { preferences.isDndModeEnabledFlow.collectLatest { isDndModeEnabled = it } }
        serviceScope.launch { preferences.autoDetectDndFlow.collectLatest { autoDetectDnd = it } }

        // Listen for Theme Changes
        serviceScope.launch {
            preferences.activeThemeIdFlow.collectLatest { themeId ->
                Log.d(TAG, "Service detected theme change: $themeId")
                if (themeId != null) {
                    themeRepository.activateTheme(themeId)
                } else {
                    themeRepository.activateTheme("")
                }
            }
        }

        // --- WIDGET LISTENER ---
        serviceScope.launch {
            WidgetManager.widgetUpdates.collect { updatedId ->
                if (dismissedWidgetIds.contains(updatedId)) return@collect
                val savedIds = preferences.savedWidgetIdsFlow.first()
                if (savedIds.contains(updatedId)) {
                    val config = preferences.getWidgetConfigFlow(updatedId).first()
                    if (shouldProcessWidgetUpdate(updatedId, config)) {
                        launch(Dispatchers.Main) {
                            processSingleWidget(updatedId, config)
                        }
                    }
                }
            }
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "ACTION_TEST_WIDGET") {
            val widgetId = intent.getIntExtra("WIDGET_ID", -1)
            if (widgetId != -1) {
                dismissedWidgetIds.remove(widgetId)
                serviceScope.launch(Dispatchers.Main) {
                    val config = preferences.getWidgetConfigFlow(widgetId).first()
                    processSingleWidget(widgetId, config)
                }
            }
        } else if (intent?.action == ACTION_RELOAD_THEME) {
            serviceScope.launch {
                val themeId = preferences.activeThemeIdFlow.first()
                if (themeId != null) {
                    Log.d(TAG, "Hot-reloading theme: $themeId")
                    themeRepository.activateTheme(themeId)
                }
            }
        } else if (intent?.action == ACTION_PERFORM_MIGRATION) {
            serviceScope.launch(Dispatchers.IO) {
                AppDatabase.performMigration(applicationContext) { progress ->
                    launch(Dispatchers.Main) {
                        showMigrationProgress(progress)
                    }
                }
            }
        }
        return START_STICKY
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun showMigrationProgress(progress: Int) {
        val title = getString(R.string.migration_title)
        val message = if (progress >= 100) getString(R.string.migration_complete) else getString(R.string.migration_message)
        val bridgeId = "migration_update".hashCode()

        serviceScope.launch {
            val useNative = getEffectiveEngine(packageName)
            
            if (useNative) {
                val notificationBuilder = liveUpdateTranslator.translateToLiveUpdate(
                    sbn = null,
                    channelId = LIVE_UPDATE_CHANNEL_ID,
                    type = NotificationType.PROGRESS,
                    navRight = null,
                    config = null
                )
                notificationBuilder.setContentTitle(title)
                notificationBuilder.setContentText(message)
                notificationBuilder.setProgress(100, progress, progress < 0)
                notificationBuilder.setOngoing(progress in 0..99)
                notificationBuilder.setSmallIcon(R.drawable.ic_launcher_foreground)

                val notification = notificationBuilder.build()
                ShizukuManager.notify(this@NotificationReaderService, bridgeId, notification)
            } else {
                val builder = HyperIslandNotification.Builder(this@NotificationReaderService, "migration", title)
                builder.setProgressBar(progress, "#007AFF")
                builder.setChatInfo(title, message, "migration_icon", packageName)
                builder.setShowNotification(true)
                builder.setIslandFirstFloat(true)

                val data = HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())

                val notificationBuilder = NotificationCompat.Builder(this@NotificationReaderService, NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setOngoing(progress in 0..99)
                    .setProgress(100, progress, progress < 0)
                    .addExtras(data.resources)

                val notification = notificationBuilder.build()
                notification.extras.putString("miui.focus.param", data.jsonParam)

                ShizukuManager.notify(this@NotificationReaderService, bridgeId, notification)
            }

            if (progress >= 100) {
                delay(3000)
                NotificationManagerCompat.from(this@NotificationReaderService).cancel(bridgeId)
            }
        }
    }

    // =========================================================================
    //  EFFECTIVE BEHAVIOR RESOLUTION (Theme > App > Global)
    // =========================================================================

    private fun getEffectiveTypes(pkg: String): Set<String> {
        val themeOverride = themeRepository.activeTheme.value?.apps?.get(pkg)
        val rawTypes = if (themeOverride?.activeNotificationTypes != null) {
            themeOverride.activeNotificationTypes
        } else {
            val localPref = preferences.getAppConfigSync(pkg)
            localPref ?: preferences.getGlobalNotificationTypesSync()
        }

        // Fallback: if PROGRESS is enabled but DOWNLOAD is missing, implicitly enable DOWNLOAD
        val baseTypes = if (rawTypes.contains("PROGRESS") && !rawTypes.contains("DOWNLOAD")) {
            rawTypes + "DOWNLOAD"
        } else {
            rawTypes
        }
        // Ensure navigation apps (Google Maps, Waze) always have NAVIGATION enabled by default
        return if ((pkg.contains("maps") || pkg.contains("waze")) && !baseTypes.contains("NAVIGATION")) {
            baseTypes + "NAVIGATION"
        } else {
            baseTypes
        }
    }

    private fun getEffectiveEngine(pkg: String): Boolean {
        val activeTheme = themeRepository.activeTheme.value

        // 1. Theme App Override (Creator explicitly configured this app)
        val themeAppOverride = activeTheme?.apps?.get(pkg)?.useNativeLiveUpdates
        if (themeAppOverride != null) return themeAppOverride

        // 2. User App Override (User explicitly configured this app via Home Screen)
        val userAppOverride = preferences.getAppEnginePreferenceSync(pkg)
        if (userAppOverride != null) return userAppOverride

        // 3. Theme Global Override (Creator explicitly forced an engine for the whole theme)
        val themeGlobalOverride = activeTheme?.global?.useNativeLiveUpdates
        if (themeGlobalOverride != null) return themeGlobalOverride

        // 4. User Global Fallback (The main Engine Setting on the Home Screen!)
        return preferences.useNativeLiveUpdatesSync()
    }

    private fun getEffectiveNav(pkg: String): Pair<NavContent, NavContent> {
        return preferences.getEffectiveNavLayoutSync(pkg)
    }

    // =========================================================================
    //  NOTIFICATION REMOVAL LOGIC
    // =========================================================================

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        sbn?.let {
            if (nativeIslands.remove(it.key)) {
                updatePermanentIsland()
            }

            val isOurApp = it.packageName == packageName
            val notifId = it.id
            val notifKey = it.key

            if (intentionallyRemovedKeys.remove(notifKey)) {
                return
            }

            recentlyRemovedKeys[notifKey] = System.currentTimeMillis()

            processingJobs[notifKey]?.cancel()
            processingJobs.remove(notifKey)

            timeoutJobs[notifKey]?.cancel()
            timeoutJobs.remove(notifKey)

            if (isOurApp) {
                // Only process user-initiated dismissals for our notifications. 
                // Ignore programmatic cancels (e.g., during updates or Shizuku workarounds).
                if (reason != REASON_CANCEL && reason != REASON_CANCEL_ALL) {
                    return
                }

                if (notifId >= WIDGET_ID_BASE) {
                    val widgetId = notifId - WIDGET_ID_BASE
                    dismissedWidgetIds.add(widgetId)
                    activeWidgets.remove(widgetId)
                    updatePermanentIsland()
                    return
                }

                var originalKey = reverseTranslations[notifId]
                if (originalKey == null) {
                    originalKey = it.notification.extras.getString(EXTRA_ORIGINAL_KEY)
                }

                if (originalKey != null) {
                    Log.d(TAG, "Our notification $notifId removed. Cleaning up cache for $originalKey")
                    // [FIX] We no longer kill the source notification when our Island is dismissed or timed out
                    try {
                        activeIslands[originalKey]?.deleteIntent?.send()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error sending delete intent for original notification", e)
                    }
                    cleanupCache(originalKey)
                }
                return
            }

            if (activeTranslations.containsKey(notifKey)) {
                val hyperId = activeTranslations[notifKey] ?: return

                val job = serviceScope.launch(Dispatchers.IO) {
                    val appConfig = preferences.getAppIslandConfigSync(sbn.packageName)
                    val globalConfig = preferences.getGlobalConfigSync()
                    val finalConfig = appConfig.mergeWith(globalConfig)

                    val islandType = activeIslands[notifKey]?.type
                    val forceDismiss = islandType == NotificationType.CALL || 
                                       islandType == NotificationType.MEDIA || 
                                       islandType == NotificationType.NAVIGATION

                    if (finalConfig.dismissWithOriginal == true || forceDismiss) {
                        // Debounce updates if the app canceled it programmatically
                        if (reason == REASON_APP_CANCEL) {
                            kotlinx.coroutines.delay(300)
                        }
                        try {
                            NotificationManagerCompat.from(this@NotificationReaderService).cancel(hyperId)
                        } catch (_: Exception) {}
                        cleanupCache(notifKey)
                    }
                    removalJobs.remove(notifKey)
                }
                removalJobs[notifKey] = job
            }
        }
    }

    private fun cancelSourceNotification(targetKey: String) {
        try {
            val currentNotifications = try {
                activeNotifications
            } catch (_: Exception) {
                cancelNotification(targetKey)
                return
            }

            val targetSbn = currentNotifications.find { it.key == targetKey }
            cancelNotification(targetKey)

            if (targetSbn != null) {
                val groupKey = targetSbn.groupKey
                val pkg = targetSbn.packageName
                if (groupKey == null) return

                val remainingGroupMembers = currentNotifications.filter {
                    it.packageName == pkg &&
                            it.groupKey == groupKey &&
                            it.key != targetKey
                }

                if (remainingGroupMembers.size == 1) {
                    val survivor = remainingGroupMembers[0]
                    val isSummary = (survivor.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                    if (isSummary) {
                        cancelNotification(survivor.key)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error during smart dismissal", e)
        }
    }

    private fun cleanupCache(originalKey: String) {
        val hyperId = activeTranslations[originalKey]
        activeIslands.remove(originalKey)
        activeTranslations.remove(originalKey)
        timeoutJobs[originalKey]?.cancel()
        timeoutJobs.remove(originalKey)

        if (hyperId != null) {
            reverseTranslations.remove(hyperId)
        }
        updatePermanentIsland()
    }

    private fun handlePostNotificationSideEffects(originalKey: String, bridgeId: Int, config: IslandConfig, type: NotificationType, isLiveUpdate: Boolean, sbn: StatusBarNotification? = null, title: String = "", text: String = "") {
        // 1. Remove original if enabled (EXCEPT for Media)
        if (config.removeOriginalNotification == true && type != NotificationType.MEDIA && type != NotificationType.CALL && type != NotificationType.NAVIGATION) {
            // Relay a brief silent copy so paired wearables still receive the alert
            if (sbn != null && !isLiveUpdate && (type == NotificationType.MESSAGE || type == NotificationType.STANDARD)) {
                postWatchRelayNotification(sbn, title, text)
            }
            val realSourceKey = sbn?.key ?: originalKey
            intentionallyRemovedKeys.add(realSourceKey)
            cancelNotification(realSourceKey)
            // If that leaves an empty group summary behind, retire it cleanly
            if (sbn != null) {
                try {
                    val active = activeNotifications ?: emptyArray()
                    val groupKey = sbn.groupKey
                    if (groupKey != null) {
                        val remaining = active.filter {
                            it.packageName == sbn.packageName &&
                                it.groupKey == groupKey &&
                                it.key != realSourceKey
                        }
                        if (remaining.size == 1 && (remaining[0].notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
                            intentionallyRemovedKeys.add(remaining[0].key)
                            cancelNotification(remaining[0].key)
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        // 2. Schedule timeout ONLY for Live Update notifications
        if (isLiveUpdate) {
            val timeoutSeconds = config.timeout ?: 0
            timeoutJobs[originalKey]?.cancel()
            if (timeoutSeconds > 0) {
                timeoutJobs[originalKey] = serviceScope.launch {
                    delay((timeoutSeconds * 1000L).milliseconds)
                    Log.d(TAG, "Timeout reached for $originalKey, removing translated notification $bridgeId")
                    NotificationManagerCompat.from(this@NotificationReaderService).cancel(bridgeId)
                    cleanupCache(originalKey)
                    timeoutJobs.remove(originalKey)
                }
            }
        } else if (type == NotificationType.MESSAGE || type == NotificationType.STANDARD) {
            val isAudioPlaying = nativeIslands.isNotEmpty() || activeIslands.values.any { it.type == NotificationType.MEDIA }
            val autoDismissDelayMs = if (isAudioPlaying) {
                // When audio/music is playing, Xiaomi's status bar island slot is occupied by the media player,
                // which prevents HyperOS from auto-collapsing floating notifications into a small island pill.
                // Auto-dismiss the bridge notification after the float duration (default 5s) so it never gets
                // stuck permanently expanded (big) on screen.
                val ftSeconds = config.floatTimeout ?: 5
                (ftSeconds * 1000L).coerceIn(3000L, 10000L)
            } else {
                val timeoutSeconds = config.timeout ?: 10
                if (timeoutSeconds > 0) (timeoutSeconds * 1000L).coerceIn(5000L, 30000L) else STANDARD_ISLAND_TIMEOUT_MS
            }

            timeoutJobs[originalKey]?.cancel()
            timeoutJobs[originalKey] = serviceScope.launch {
                delay(autoDismissDelayMs)
                Log.d(TAG, "Island timeout reached for $originalKey ($autoDismissDelayMs ms), removing translated notification $bridgeId")
                NotificationManagerCompat.from(this@NotificationReaderService).cancel(bridgeId)
                cleanupCache(originalKey)
                timeoutJobs.remove(originalKey)
            }
        }
    }

    private fun postWatchRelayNotification(sbn: StatusBarNotification, title: String, text: String) {
        try {
            val appLabel = getCachedAppLabel(sbn.packageName)
            val relayId = WATCH_RELAY_ID_BASE - (watchRelaySlot++ and 0x0F)
            val notification = NotificationCompat.Builder(this, WATCH_RELAY_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(if (title.isNotBlank()) "$appLabel · $title" else appLabel)
                .setContentText(text)
                .setSilent(true)
                .setAutoCancel(true)
                .setTimeoutAfter(10_000L)
                .build()
            NotificationManagerCompat.from(this).notify(relayId, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Error posting watch relay notification", e)
        }
    }

    private fun logStateChange(isLandscape: Boolean) {
        val orientation = if (isLandscape) "Landscape" else "Portrait"
        val isIslandExhibited = activeIslands.isNotEmpty() || activeWidgets.isNotEmpty() || nativeIslands.isNotEmpty() || permanentIslandManager.isIslandActive()
        val islandState = if (isIslandExhibited) "Showing Island" else "No Island"
        Log.d(TAG, "State: $orientation | $islandState")
    }

    private fun updatePermanentIsland() {
        permanentIslandManager.onActiveNotificationsChanged(activeIslands.size + activeWidgets.size, nativeIslands.isNotEmpty())
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        logStateChange(isLandscape)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        permanentIslandManager.onOrientationChanged()
        logStateChange(newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
    }

    // =========================================================================
    //  STANDARD NOTIFICATION LOGIC
    // =========================================================================

    private fun isMediaPlaying(sbn: StatusBarNotification): Boolean {
        try {
            val extras = sbn.notification.extras ?: return false

            // 1. Check MediaSession.Token via MediaController
            val token = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token
            }

            if (token != null) {
                try {
                    val controller = MediaController(this, token)
                    val state = controller.playbackState?.state
                    if (state != null) {
                        return state == PlaybackState.STATE_PLAYING ||
                               state == PlaybackState.STATE_FAST_FORWARDING ||
                               state == PlaybackState.STATE_REWINDING ||
                               state == PlaybackState.STATE_BUFFERING ||
                               state == PlaybackState.STATE_CONNECTING
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "Could not check MediaController state: ${e.message}")
                }
            }

            // 2. Fallback: Inspect notification action titles (Pause button means playing; Play button means paused)
            val actions = sbn.notification.actions
            if (actions != null && actions.isNotEmpty()) {
                val hasPauseAction = actions.any { action ->
                    val title = action.title?.toString()?.lowercase() ?: ""
                    title.contains("pause") || title.contains("pausar") || title.contains("pausa") ||
                    title.contains("unterbrechen") || title.contains("stop") || title.contains("suspendre")
                }
                val hasPlayAction = actions.any { action ->
                    val title = action.title?.toString()?.lowercase() ?: ""
                    title.contains("play") || title.contains("reproducir") || title.contains("abspielen") ||
                    title.contains("reprendre") || title.contains("lecture")
                }
                if (hasPauseAction && !hasPlayAction) return true
                if (hasPlayAction && !hasPauseAction) return false
            }

            // 3. Fallback: Ongoing status
            return sbn.isOngoing
        } catch (e: Exception) {
            Log.e(TAG, "Error checking media playing state", e)
            return sbn.isOngoing
        }
    }

    private fun isAppBridgingMedia(packageName: String): Boolean {
        if (!isAppAllowed(packageName)) return false
        val types = getEffectiveTypes(packageName)
        return types.contains(NotificationType.MEDIA.name)
    }

    private fun isAppBridgingNavigation(packageName: String): Boolean {
        if (!isAppAllowed(packageName)) return false
        val types = getEffectiveTypes(packageName)
        return types.contains(NotificationType.NAVIGATION.name)
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun isNativeIslandNotification(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName == packageName) return false
        val extras = sbn.notification.extras ?: return false
        if (extras.containsKey("miui.focus.param") || extras.containsKey("miui.system.focus.param")) {
            return true
        }
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val isMedia = template == "androidx.media.app.NotificationCompat\$MediaStyle" ||
            template == "android.app.Notification\$MediaStyle" ||
            template == "android.app.Notification\$DecoratedMediaCustomViewStyle" ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            sbn.notification.category == Notification.CATEGORY_TRANSPORT

        if (isMedia) {
            // If the user enabled this app for Music/Media in HyperCapsule, HyperCapsule owns it
            // and will translate it into a Music Island (do NOT treat it as an external native island).
            if (isAppBridgingMedia(sbn.packageName)) {
                return false
            }
            return isMediaPlaying(sbn)
        }

        val category = sbn.notification.category
        val isNavApp = category == Notification.CATEGORY_NAVIGATION ||
            sbn.packageName.let { it.contains("maps") || it.contains("waze") }
        if (isNavApp && sbn.isOngoing) {
            // If the user enabled this app for Navigation in HyperCapsule, HyperCapsule owns it
            // and will translate it into a Navigation Island (do NOT treat it as an external native island).
            if (isAppBridgingNavigation(sbn.packageName)) {
                return false
            }
            return true
        }
        return false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn?.let {
            if (it.packageName != packageName) {
                if (isNativeIslandNotification(it)) {
                    if (nativeIslands.add(it.key)) updatePermanentIsland()
                    return
                } else {
                    if (nativeIslands.remove(it.key)) updatePermanentIsland()
                }
            }

            if (shouldIgnore(it.packageName)) return
            if (!isAppAllowed(it.packageName)) return

            processingJobs[it.key]?.cancel()

            val job = serviceScope.launch {
                if (isJunkNotification(it)) return@launch
                processStandardNotification(it)
            }
            processingJobs[it.key] = job
            job.invokeOnCompletion { processingJobs.remove(sbn.key) }
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private suspend fun processStandardNotification(rawSbn: StatusBarNotification) {
        val manager = getSystemService(NotificationManager::class.java)
        val isSystemDndActive = manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        val dndActive = isDndModeEnabled || (autoDetectDnd && isSystemDndActive)

        if (dndActive) {
            Log.d(TAG, "DND active. Skipping notification ${rawSbn.packageName}")
            return
        }

        val sbn = ensureValidSbn(rawSbn)

        try {
            val extras = sbn.notification.extras

            // [LOGIC] 1. Resolve Info intelligently
            var effectiveTitle = resolveTitle(sbn)
            val effectiveText = resolveText(sbn.notification.extras)

            // [LOGIC] 2. State Preservation
            val key = sbn.key
            val previous = activeIslands[key]

            if (effectiveTitle.isEmpty()) {
                if (previous != null && previous.title.isNotEmpty() && previous.title != sbn.packageName) {
                    effectiveTitle = previous.title
                } else {
                    effectiveTitle = getCachedAppLabel(sbn.packageName)
                }
            }

            // [LOGIC] 3. Hard Stop
            val isNav = detectNotificationType(sbn) == NotificationType.NAVIGATION
            if (isNav && effectiveTitle.isEmpty()) {
                effectiveTitle = effectiveText.ifEmpty { getCachedAppLabel(sbn.packageName).ifEmpty { "Navigation" } }
            }
            val hasProgress = hasProgressNotification(sbn, effectiveTitle, effectiveText)

            if (effectiveTitle.isEmpty() && !hasProgress && !isNav) return

            val appBlockedTerms = preferences.getAppBlockedTermsSync(sbn.packageName)
            if (appBlockedTerms.isNotEmpty()) {
                val content = "$effectiveTitle $effectiveText"
                if (appBlockedTerms.any { term -> content.contains(term, ignoreCase = true) }) return
            }

            // [LOGIC] 4. Theme & Rules Interception
            val activeTheme = themeRepository.activeTheme.value
            val ruleMatch = rulesEngine.match(sbn, effectiveTitle, effectiveText, activeTheme)

            val type = if (ruleMatch?.targetLayout != null) {
                try { NotificationType.valueOf(ruleMatch.targetLayout) }
                catch (_: Exception) { detectNotificationType(sbn) }
            } else {
                detectNotificationType(sbn)
            }

            // --- LAYERED TRIGGERS LOGIC ---
            val effectiveTypes = getEffectiveTypes(sbn.packageName)
            if (!effectiveTypes.contains(type.name)) {
                Log.d(TAG, " ABORTING: Type $type disabled by user/theme for ${sbn.packageName}")
                return
            }

            var effectiveKey = key
            removalJobs[effectiveKey]?.cancel()
            removalJobs.remove(effectiveKey)
            if (rawSbn.key != effectiveKey) {
                removalJobs[rawSbn.key]?.cancel()
                removalJobs.remove(rawSbn.key)
            }

            // [CALL FOLLOW-UP FIX] Tear down an active call island if the app rewrites the notification into ended/missed state
            if (previous != null && previous.type == NotificationType.CALL && isCallEndedFollowUp(sbn, effectiveTitle, effectiveText)) {
                Log.d(TAG, "Call transitioned to follow-up state for ${sbn.packageName}. Dismissing call island.")
                val existingBridgeId = activeTranslations[effectiveKey]
                if (existingBridgeId != null) {
                    ShizukuManager.cancel(this@NotificationReaderService, existingBridgeId)
                }
                cleanupCache(effectiveKey)
                return
            }

            // [MEDIA CHECK] If media is paused or stopped, do not keep or post an island
            if (type == NotificationType.MEDIA && !isMediaPlaying(sbn)) {
                Log.d(TAG, "Media is paused or stopped for ${sbn.packageName}. Clearing active island.")
                val existingBridgeId = activeTranslations[effectiveKey]
                if (existingBridgeId != null) {
                    try {
                        NotificationManagerCompat.from(this@NotificationReaderService).cancel(existingBridgeId)
                    } catch (_: Exception) {}
                }
                cleanupCache(effectiveKey)
                return
            }
            var isUpdate = activeIslands.containsKey(effectiveKey)
            var bridgeId = sbn.key.hashCode()

            if (!isUpdate && type == NotificationType.MESSAGE && sbn.groupKey != null) {
                val existingEntry = activeIslands.entries.find {
                    it.value.type == NotificationType.MESSAGE &&
                    it.value.packageName == sbn.packageName &&
                    it.value.groupKey == sbn.groupKey
                }

                if (existingEntry != null) {
                    val oldKey = existingEntry.key
                    bridgeId = existingEntry.value.id
                    effectiveKey = oldKey
                    isUpdate = true

                    activeIslands.remove(oldKey)
                    activeTranslations.remove(oldKey)
                    timeoutJobs[oldKey]?.cancel()
                    timeoutJobs.remove(oldKey)

                    effectiveKey = key
                    activeTranslations[effectiveKey] = bridgeId
                    reverseTranslations[bridgeId] = effectiveKey
                }
            }

            if (!isUpdate && (type == NotificationType.DOWNLOAD || type == NotificationType.PROGRESS)) {
                val existingEntries = activeIslands.entries.filter {
                    it.value.packageName == sbn.packageName &&
                    (it.value.type == NotificationType.DOWNLOAD || it.value.type == NotificationType.PROGRESS)
                }
                
                val existingEntry = if (existingEntries.size == 1) {
                    existingEntries.first()
                } else {
                    existingEntries.find { it.value.title == effectiveTitle }
                }

                if (existingEntry != null) {
                    val oldKey = existingEntry.key
                    bridgeId = existingEntry.value.id
                    effectiveKey = oldKey
                    isUpdate = true

                    activeIslands.remove(oldKey)
                    activeTranslations.remove(oldKey)
                    timeoutJobs[oldKey]?.cancel()
                    timeoutJobs.remove(oldKey)
                    removalJobs[oldKey]?.cancel()
                    removalJobs.remove(oldKey)

                    effectiveKey = key
                    activeTranslations[effectiveKey] = bridgeId
                    reverseTranslations[bridgeId] = effectiveKey
                }
            }

            if (!isUpdate && activeIslands.size >= MAX_ISLANDS) {
                handleLimitReached(type, sbn.packageName)
                if (activeIslands.size >= MAX_ISLANDS) return
            }

            val appIslandConfig = preferences.getAppIslandConfigSync(sbn.packageName)
            val globalConfig = preferences.getGlobalConfigSync()
            val mergedConfig = appIslandConfig.mergeWith(globalConfig)
            val isLandscapeNow = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val suppressFloat = (isUpdate && preferences.floatFirstOnlySync()) ||
                (isLandscapeNow && !com.hypercapsule.app.util.DeviceUtils.isTablet(this) && preferences.lessInLandscapeSync())
            val finalConfig = if (suppressFloat && mergedConfig.isFloat == true) {
                mergedConfig.copy(isFloat = false)
            } else {
                mergedConfig
            }
            val picKey = "pic_${bridgeId}"

            // --- LAYERED ENGINE LOGIC ---
            val useLiveUpdates = getEffectiveEngine(sbn.packageName)

            if (useLiveUpdates) {
                Log.i(TAG, " POSTING Native Live Update -> ID: $bridgeId, Type: $type")

                // [FIX] Fetch the user's custom layout so the Live Update can use it!
                val navLayout = if (type == NotificationType.NAVIGATION) getEffectiveNav(sbn.packageName) else null

                // [FIX] Pass the type, appropriate channel, and the right layout to the translator
                val targetChannelId = if (finalConfig.isShowShade == false) SILENT_NOTIFICATION_CHANNEL_ID else LIVE_UPDATE_CHANNEL_ID
                val builder = liveUpdateTranslator.translateToLiveUpdate(
                    sbn = sbn,
                    channelId = targetChannelId,
                    type = type,
                    navRight = navLayout?.second,
                    config = finalConfig
                )

                builder.extras.putString(EXTRA_ORIGINAL_KEY, sbn.key)

                val shouldAlertOnce = isUpdate && (type == NotificationType.PROGRESS || type == NotificationType.DOWNLOAD || type == NotificationType.MEDIA || type == NotificationType.NAVIGATION)
                builder.setOnlyAlertOnce(shouldAlertOnce)

                val hasPermission = com.hypercapsule.app.util.XiaomiNotificationHelper.hasFocusPermission(this)
                if (!hasPermission && com.hypercapsule.app.util.XiaomiNotificationHelper.isSupportIsland()) {
                    serviceScope.launch {
                        preferences.setFeaturedPermissionWarning(true)
                    }
                    val intent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        putExtra("open_troubleshoot", true)
                    }
                    val pendingIntent = PendingIntent.getActivity(
                        this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.addAction(
                        android.R.drawable.ic_dialog_info,
                        getString(R.string.troubleshoot_featured_notification),
                        pendingIntent
                    )
                }

                val notification = builder.build()

                val actualProgress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
                val actualMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
                val isIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                val actionState = sbn.notification.actions?.joinToString { it.title?.toString() ?: "" } ?: ""

                val newContentHash = effectiveTitle.hashCode() * 31 +
                        effectiveText.hashCode() + actualProgress + actualMax +
                        isIndeterminate.hashCode() + actionState.hashCode()

                if (isUpdate && previous != null && previous.lastContentHash == newContentHash) return

                if (!shouldAlertOnce) {
                    ShizukuManager.notify(this, bridgeId, notification)
                } else {
                    ShizukuManager.notify(this, bridgeId, notification)
                }

                activeTranslations[effectiveKey] = bridgeId
                reverseTranslations[bridgeId] = effectiveKey
                activeIslands[effectiveKey] = ActiveIsland(
                    id = bridgeId, type = type, postTime = System.currentTimeMillis(),
                    packageName = sbn.packageName, groupKey = sbn.groupKey, title = effectiveTitle, text = effectiveText,
                    subText = "LiveUpdate", lastContentHash = newContentHash, deleteIntent = sbn.notification.deleteIntent
                )
                updatePermanentIsland()

                handlePostNotificationSideEffects(effectiveKey, bridgeId, finalConfig, type, true, sbn, effectiveTitle, effectiveText)
                return
            }

            val smartActions = if (
                (type == NotificationType.MESSAGE || type == NotificationType.STANDARD) &&
                preferences.smartActionsEnabledSync()
            ) {
                com.hypercapsule.app.util.SmartActionExtractor.extract(
                    title = effectiveTitle,
                    text = effectiveText,
                    allowOtp = preferences.smartActionOtpSync(),
                    allowLink = preferences.smartActionLinkSync(),
                    allowCall = preferences.smartActionCallSync(),
                    allowDirections = preferences.smartActionDirectionsSync()
                )
            } else {
                emptyList()
            }

            // --- LAYERED CUSTOM ISLAND LOGIC ---
            val data: HyperIslandData = when (type) {
                NotificationType.CALL -> callTranslator.translate(sbn, picKey, finalConfig, activeTheme)
                NotificationType.NAVIGATION -> {
                    // --- LAYERED NAVIGATION LOGIC ---
                    val navLayout = getEffectiveNav(sbn.packageName)
                    navTranslator.translate(sbn, picKey, finalConfig, navLayout.first, navLayout.second, activeTheme)
                }
                NotificationType.TIMER -> timerTranslator.translate(sbn, picKey, finalConfig, activeTheme)
                NotificationType.PROGRESS -> progressTranslator.translate(sbn, effectiveTitle, picKey, finalConfig, activeTheme, isUpdate)
                NotificationType.DOWNLOAD -> downloadTranslator.translate(sbn, effectiveTitle, picKey, finalConfig, activeTheme, isUpdate)
                NotificationType.MEDIA -> mediaTranslator.translate(sbn, picKey, finalConfig)
                NotificationType.MESSAGE -> messageTranslator.translate(sbn, effectiveTitle, effectiveText, picKey, finalConfig, activeTheme, smartActions, bridgeId)
                else -> standardTranslator.translate(sbn, effectiveTitle, effectiveText, picKey, finalConfig, activeTheme, smartActions, bridgeId)
            }

            val newContentHash = data.jsonParam.hashCode()
            if (isUpdate && previous != null && previous.lastContentHash == newContentHash) return

            kotlinx.coroutines.yield()

            val isOngoingOrSpecial = sbn.isOngoing ||
                type == NotificationType.CALL ||
                type == NotificationType.NAVIGATION ||
                type == NotificationType.MEDIA

            val removedTime = recentlyRemovedKeys[rawSbn.key]
            if (removedTime != null && System.currentTimeMillis() - removedTime < 2000) {
                if (isOngoingOrSpecial) {
                    Log.d(TAG, "Allowing ongoing/special notification repost despite recent removal: ${rawSbn.key}")
                    recentlyRemovedKeys.remove(rawSbn.key)
                } else {
                    Log.d(TAG, "Skipping post because notification was recently removed: ${rawSbn.key}")
                    return
                }
            }

            val shouldAlertOnce = isUpdate && (type == NotificationType.PROGRESS || type == NotificationType.DOWNLOAD || type == NotificationType.MEDIA || type == NotificationType.NAVIGATION)

            Log.i(TAG, " POSTING Island -> ID: $bridgeId, Type: $type, FinalTitle: '$effectiveTitle', FinalText: '$effectiveText'")
            postStandardNotification(sbn, bridgeId, data, shouldAlertOnce, finalConfig.isShowShade)

            activeIslands[effectiveKey] = ActiveIsland(
                id = bridgeId, type = type, postTime = System.currentTimeMillis(),
                packageName = sbn.packageName, groupKey = sbn.groupKey, title = effectiveTitle, text = effectiveText,
                subText = "", lastContentHash = newContentHash, deleteIntent = sbn.notification.deleteIntent
            )
            updatePermanentIsland()

            handlePostNotificationSideEffects(effectiveKey, bridgeId, finalConfig, type, false, sbn, effectiveTitle, effectiveText)

        } catch (e: Exception) {
            Log.e(TAG, "💥 Error processing standard notification", e)
        }
    }

    private fun isDownloadNotification(sbn: StatusBarNotification, title: String, text: String): Boolean {
        val pkg = sbn.packageName.lowercase()
        val titleLower = title.lowercase()
        val textLower = text.lowercase()
        val channelId = sbn.notification.channelId?.lowercase() ?: ""
        
        val isMatch = if (pkg.contains("download") || pkg.contains("downloader") || pkg.contains("chrome") || 
            pkg.contains("browser") || pkg.contains("firefox") || pkg.contains("market") || 
            pkg.contains("vending") || pkg.contains("play.store") || pkg.contains("playstore") || 
            pkg.contains("store") || pkg.contains("fdroid") || pkg.contains("samsungapps") || 
            pkg.contains("mipicks") || pkg.contains("venezia") || pkg.contains("packageinstaller") || 
            pkg.contains("installer") || pkg.contains("gms") || channelId.contains("download") || 
            channelId.contains("install")) {
            true
        } else {
            val extras = sbn.notification.extras
            val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.lowercase() ?: ""
            val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.lowercase() ?: ""
            
            val downloadKeywords = listOf(
                // English
                "download", "install", "update", "updat", "upload", "transfer",
                // Spanish / Portuguese / Italian / French
                "descarg", "baix", "telecharg", "instal", "actuali", "carg", "subi", "transf",
                // German
                "laden", "gelad", "aktualis",
                // Polish
                "pobier", "pobran", "aktual",
                // Russian / Ukrainian
                "скач", "загруз", "устан", "обнов"
            )
            downloadKeywords.any { 
                titleLower.contains(it) || 
                textLower.contains(it) || 
                subText.contains(it) || 
                infoText.contains(it) 
            }
        }

        Log.d(TAG, "🔍 isDownloadNotification check: pkg=$pkg, channelId='$channelId', title='$title', text='$text', resolved=$isMatch")
        return isMatch
    }

    private fun hasProgressNotification(sbn: StatusBarNotification, title: String, text: String): Boolean {
        val extras = sbn.notification.extras
        val hasExplicitBar = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
            extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        if (hasExplicitBar) return true

        // Ignore promotional discount percentages (e.g. "50% off") or static percentages
        if (com.hypercapsule.app.util.SmartActionExtractor.isLikelyDiscountOrStaticPercent(title, text)) {
            return false
        }

        val isDownload = isDownloadNotification(sbn, title, text)
        val hasPercent = extractTextPercentage(title, text) != null
        return isDownload && hasPercent
    }

    private fun isCallEndedFollowUp(sbn: StatusBarNotification, title: String, text: String): Boolean {
        val n = sbn.notification
        val hasChronometer = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        if (sbn.isOngoing || hasChronometer || n.category == Notification.CATEGORY_CALL) return false
        val combined = "$title $text".lowercase()
        val endKeywords = listOf("missed call", "call ended", "ended", "declined", "voicemail", "no answer", "busy")
        return endKeywords.any { combined.contains(it) }
    }

    private fun extractTextPercentage(title: String?, text: String?): Int? {
        val pattern = Regex("""\b(\d{1,3})\s*%""")
        val textMatch = text?.let { pattern.find(it) }
        val titleMatch = title?.let { pattern.find(it) }
        val match = textMatch ?: titleMatch
        if (match != null) {
            val value = match.groupValues[1].toIntOrNull()
            if (value != null && value in 0..100) {
                return value
            }
        }
        return null
    }

    private fun resolveTitle(sbn: StatusBarNotification): String {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim()
        val pkg = sbn.packageName

        if ((title.isEmpty() || title.equals(pkg, ignoreCase = true)) && !bigTitle.isNullOrEmpty()) {
            return bigTitle
        }
        if (title.equals(pkg, ignoreCase = true)) return ""
        return title
    }

    private fun resolveText(extras: Bundle): String {
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()

        if (!text.isNullOrEmpty()) return text
        return bigText ?: ""
    }

    private suspend fun ensureValidSbn(sbn: StatusBarNotification): StatusBarNotification {
        val extras = sbn.notification.extras
        val title = resolveTitle(sbn)
        val text = resolveText(extras)
        val hasProgress = hasProgressNotification(sbn, title, text)
        if (hasProgress) return sbn

        val pkg = sbn.packageName

        val isSuspicious = title.isEmpty() || text.equals(pkg, ignoreCase = true)

        if (isSuspicious) {
            delay(150.milliseconds)
            try {
                val activeList = activeNotifications
                val updatedSbn = activeList?.firstOrNull { it.key == sbn.key }
                if (updatedSbn != null) return updatedSbn
            } catch (_: Exception) { }
        }
        return sbn
    }

    private fun detectNotificationType(sbn: StatusBarNotification): NotificationType {
        val n = sbn.notification
        val extras = n.extras
        val template = extras.getString(Notification.EXTRA_TEMPLATE) ?: ""
        val isCall = n.category == Notification.CATEGORY_CALL || template == "android.app.Notification\$CallStyle"
        val isNav = n.category == Notification.CATEGORY_NAVIGATION || sbn.packageName.let { it.contains("maps") || it.contains("waze") }
        val isTimer = (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) || n.category == Notification.CATEGORY_ALARM) && n.`when` > 0
        val isMedia = template.contains("MediaStyle") || n.category == Notification.CATEGORY_TRANSPORT
        val isMessage = n.category == Notification.CATEGORY_MESSAGE || template == "android.app.Notification.MessagingStyle"
        
        val title = resolveTitle(sbn)
        val text = resolveText(extras)
        val isDownload = isDownloadNotification(sbn, title, text)
        val hasProgress = hasProgressNotification(sbn, title, text)

        return when {
            isCall -> NotificationType.CALL
            isNav -> NotificationType.NAVIGATION
            isTimer -> NotificationType.TIMER
            isMedia -> NotificationType.MEDIA
            isMessage -> NotificationType.MESSAGE
            hasProgress -> {
                if (isDownload) {
                    NotificationType.DOWNLOAD
                } else {
                    NotificationType.PROGRESS
                }
            }
            else -> NotificationType.STANDARD
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun postStandardNotification(
        sbn: StatusBarNotification,
        bridgeId: Int,
        data: HyperIslandData,
        shouldAlertOnce: Boolean,
        isShowShade: Boolean? = true
    ) {
        val targetChannel = if (isShowShade == false) SILENT_NOTIFICATION_CHANNEL_ID else NOTIFICATION_CHANNEL_ID
        val targetPriority = if (isShowShade == false) NotificationCompat.PRIORITY_MIN else NotificationCompat.PRIORITY_HIGH

        val detectedType = detectNotificationType(sbn)
        val shouldBeOngoing = when (detectedType) {
            NotificationType.CALL,
            NotificationType.TIMER,
            NotificationType.PROGRESS,
            NotificationType.DOWNLOAD,
            NotificationType.NAVIGATION -> true
            NotificationType.MEDIA -> isMediaPlaying(sbn)
            else -> sbn.isOngoing
        }

        val sourceVisibility = sbn.notification.visibility
        val bridgedVisibility = when (sourceVisibility) {
            Notification.VISIBILITY_SECRET -> NotificationCompat.VISIBILITY_SECRET
            Notification.VISIBILITY_PRIVATE -> NotificationCompat.VISIBILITY_PRIVATE
            else -> NotificationCompat.VISIBILITY_PUBLIC
        }

        val builder = NotificationCompat.Builder(this, targetChannel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_went_wrong))
            .setPriority(targetPriority)
            .setVisibility(bridgedVisibility)
            .setOngoing(shouldBeOngoing)
            .setOnlyAlertOnce(shouldAlertOnce)

        if (isShowShade == false) {
            builder.setSilent(true)
        }

        val extras = Bundle()
        extras.putString(EXTRA_ORIGINAL_KEY, sbn.key)
        builder.addExtras(extras)
        builder.addExtras(data.resources)

        val hasPermission = com.hypercapsule.app.util.XiaomiNotificationHelper.hasFocusPermission(this)
        if (!hasPermission) {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra("open_troubleshoot", true)
            }
            val pendingIntent = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(pendingIntent)
            builder.addAction(
                android.R.drawable.ic_dialog_info,
                getString(R.string.troubleshoot_featured_notification),
                pendingIntent
            )
        } else {
            // Launch the source app directly to avoid Android 15+ background broadcast trampoline restrictions
            sbn.notification.contentIntent?.let { originalIntent ->
                builder.setContentIntent(originalIntent)
            }
        }

        val notification = builder.build()
        notification.extras.putString("miui.focus.param", data.jsonParam)

        if (!shouldAlertOnce) {
            ShizukuManager.notifyWithCancel(this, bridgeId, notification)
        } else {
            ShizukuManager.notify(this, bridgeId, notification)
        }

        activeTranslations[sbn.key] = bridgeId
        reverseTranslations[bridgeId] = sbn.key
    }

    // =========================================================================
    //  HELPERS & SETUP
    // =========================================================================

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        val notifChannel = NotificationChannel(NOTIFICATION_CHANNEL_ID, getString(R.string.channel_active_islands), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        }
        manager.createNotificationChannel(notifChannel)

        val silentChannel = NotificationChannel(SILENT_NOTIFICATION_CHANNEL_ID, "Silent Active Islands", NotificationManager.IMPORTANCE_MIN).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        }
        manager.createNotificationChannel(silentChannel)

        val widgetChannel = NotificationChannel(WIDGET_CHANNEL_ID, "Widgets Overlay", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        }
        manager.createNotificationChannel(widgetChannel)

        val liveUpdateChannel = NotificationChannel(LIVE_UPDATE_CHANNEL_ID, getString(R.string.channel_live_updates), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        }
        manager.createNotificationChannel(liveUpdateChannel)

        val watchRelayChannel = NotificationChannel(WATCH_RELAY_CHANNEL_ID, "Watch Relay", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        }
        manager.createNotificationChannel(watchRelayChannel)
    }

    private fun shouldProcessWidgetUpdate(widgetId: Int, config: WidgetConfig): Boolean {
        val now = System.currentTimeMillis()
        val lastTime = widgetUpdateDebouncer[widgetId] ?: 0L
        val throttleTime = if (config.renderMode == WidgetRenderMode.SNAPSHOT) 1500L else 200L
        if (now - lastTime < throttleTime) return false
        widgetUpdateDebouncer[widgetId] = now
        return true
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private suspend fun processSingleWidget(widgetId: Int, config: WidgetConfig) {
        try {
            val data = widgetTranslator.translate(widgetId)
            postWidgetNotification(WIDGET_ID_BASE + widgetId, data)
            activeWidgets.add(widgetId)
            updatePermanentIsland()
        } catch (e: Exception) { Log.e(TAG, "Failed widget $widgetId", e) }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun postWidgetNotification(notificationId: Int, data: HyperIslandData) {
        val builder = NotificationCompat.Builder(this, WIDGET_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Widget Overlay").setContentText(getString(R.string.widget_went_wrong))
            .setPriority(NotificationCompat.PRIORITY_LOW).setOngoing(true)
            .setOnlyAlertOnce(true).addExtras(data.resources)

        val intent = Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK }
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        builder.setContentIntent(pendingIntent)

        val notification = builder.build()
        notification.extras.putString("miui.focus.param", data.jsonParam)
        ShizukuManager.notify(this, notificationId, notification)
    }

    private fun handleLimitReached(newType: NotificationType, newPkg: String) {
        val oldest = activeIslands.minByOrNull { it.value.postTime } ?: return

        when (currentMode) {
            IslandLimitMode.FIRST_COME -> {
                // Ignore the new notification by removing it immediately (or simply returning, but returning here means the caller won't add it)
                // The logic in the caller says:
                // if (!isUpdate && activeIslands.size >= MAX_ISLANDS) {
                //    handleLimitReached(type, sbn.packageName)
                //    if (activeIslands.size >= MAX_ISLANDS) return
                // }
                // So if we do nothing here, the size remains >= MAX_ISLANDS, and the caller will return.
                return
            }
            IslandLimitMode.MOST_RECENT -> {
                NotificationManagerCompat.from(this).cancel(oldest.value.id)
                cleanupCache(oldest.key)
            }
            IslandLimitMode.PRIORITY -> {
                // Check if newPkg has higher priority than existing ones.
                // Priority is determined by its index in appPriorityList (lower index = higher priority).
                // If it's not in the list, it has the lowest priority (Int.MAX_VALUE).
                val newPriority = appPriorityList.indexOf(newPkg).let { if (it == -1) Int.MAX_VALUE else it }
                
                // Find the existing active island with the lowest priority (highest index value)
                val lowestPriorityIsland = activeIslands.maxByOrNull {
                    appPriorityList.indexOf(it.value.packageName).let { idx -> if (idx == -1) Int.MAX_VALUE else idx }
                }

                if (lowestPriorityIsland != null) {
                    val lowestPriority = appPriorityList.indexOf(lowestPriorityIsland.value.packageName).let { if (it == -1) Int.MAX_VALUE else it }
                    if (newPriority <= lowestPriority) {
                        // The new notification has equal or higher priority than the lowest existing one.
                        // Remove the lowest priority existing notification.
                        NotificationManagerCompat.from(this).cancel(lowestPriorityIsland.value.id)
                        cleanupCache(lowestPriorityIsland.key)
                    } else {
                        // The new notification has lower priority than all existing ones. Do nothing, which will ignore it.
                        return
                    }
                }
            }
        }
    }

    private fun isJunkNotification(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification
        val extras = notification.extras
        val pkg = sbn.packageName

        val isNavApp = notification.category == Notification.CATEGORY_NAVIGATION ||
                pkg.contains("maps") || pkg.contains("waze")

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""

        val hasProgress = hasProgressNotification(sbn, title, text)
        val isSpecial = notification.category == Notification.CATEGORY_TRANSPORT ||
                notification.category == Notification.CATEGORY_CALL ||
                isNavApp ||
                extras.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true
        if (hasProgress || isSpecial) return false
        if (title.isEmpty() && text.isEmpty()) return true
        if (title.equals(pkg, ignoreCase = true) || text.equals(pkg, ignoreCase = true)) return true
        if (globalBlockedTerms.any { "$title $text".contains(it, true) }) return true

        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            val type = detectNotificationType(sbn)
            if (type == NotificationType.NAVIGATION) return false
            if (type != NotificationType.MESSAGE) return true
            if (text.isEmpty() || title.isEmpty()) return true
            // A summary with live children is a duplicate: messaging apps post the real
            // per-conversation notification plus an "N new messages" summary. With
            // "remove original notification" disabled the summary survives and would
            // become a second island. Only islandify a summary that stands alone
            // (some apps post only the summary).
            val group = notification.group
            if (group != null) {
                val hasLiveChild = try {
                    activeNotifications?.any {
                        it.packageName == pkg && it.key != sbn.key &&
                            (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                            it.notification.group == group
                    } == true
                } catch (_: Exception) { false }
                if (hasLiveChild) return true
            }
        }

        return false
    }

    private fun getCachedAppLabel(pkg: String): String = appLabelCache.getOrPut(pkg) {
        try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { "" }
    }

    private fun shouldIgnore(packageName: String): Boolean = packageName == this.packageName || packageName == "android" || packageName.contains("miui.notification")
    private fun isAppAllowed(packageName: String): Boolean {
        if (allowedPackageSet.contains(packageName)) return true
        // Allow Google Maps & Waze navigation by default so navigation always works seamlessly
        if (packageName == "com.google.android.apps.maps" || packageName == "com.google.android.apps.mapslite" || packageName == "com.waze") {
            return true
        }
        return false
    }

    private var syncJob: Job? = null

    override fun onListenerConnected() { 
        Log.i(TAG, "HyperCapsule Service Connected")
        syncNotifications(refresh = true)
        syncJob?.cancel()
        syncJob = serviceScope.launch {
            while (true) {
                delay(60_000) // 1 minute periodic sync
                // Screen off: nothing to keep in sync visually, and SCREEN_ON runs a full
                // refresh sync on wake — skip the tick instead of waking up all night.
                if (isScreenOn) {
                    syncNotifications()
                }
            }
        }
    }

    private fun syncNotifications(refresh: Boolean = false) {
        val now = System.currentTimeMillis()
        recentlyRemovedKeys.entries.removeIf { now - it.value > 10000 }

        serviceScope.launch(Dispatchers.IO) {
            try {
                val currentNotifications = activeNotifications ?: return@launch
                val systemNotificationKeys = currentNotifications.map { it.key }.toSet()

                var nativeChanged = false
                for (sbn in currentNotifications) {
                    if (sbn.packageName != packageName) {
                        if (isNativeIslandNotification(sbn)) {
                            if (nativeIslands.add(sbn.key)) nativeChanged = true
                        } else {
                            if (nativeIslands.remove(sbn.key)) nativeChanged = true
                        }
                    }
                }
                val currentNatives = nativeIslands.toList()
                for (key in currentNatives) {
                    if (!systemNotificationKeys.contains(key)) {
                        if (nativeIslands.remove(key)) nativeChanged = true
                    }
                }
                if (nativeChanged) updatePermanentIsland()

                val currentKeys = currentNotifications.map { it.key }.toSet()
                
                val keysToRemove = mutableListOf<String>()
                for ((originalKey, activeIsland) in activeIslands) {
                    if (!currentKeys.contains(originalKey)) {
                        val appConfig = preferences.getAppIslandConfigSync(activeIsland.packageName)
                        val globalConfig = preferences.getGlobalConfigSync()
                        val finalConfig = appConfig.mergeWith(globalConfig)

                        val forceDismiss = activeIsland.type == NotificationType.CALL || 
                                           activeIsland.type == NotificationType.MEDIA || 
                                           activeIsland.type == NotificationType.NAVIGATION

                        // If the app intentionally removes the original notification, it's expected to be missing from currentKeys.
                        if (!forceDismiss && finalConfig.removeOriginalNotification == true) {
                            continue
                        }

                        if (finalConfig.dismissWithOriginal == true || forceDismiss) {
                            keysToRemove.add(originalKey)
                        }
                    } else if (activeIsland.type == NotificationType.MEDIA) {
                        // Original media notification is still in shade, but check if playback has paused or stopped
                        val originalSbn = currentNotifications.find { it.key == originalKey }
                        if (originalSbn != null && !isMediaPlaying(originalSbn)) {
                            Log.d(TAG, "Sync: Media notification is paused/stopped for $originalKey, clearing active island.")
                            keysToRemove.add(originalKey)
                        }
                    }
                }

                for (key in keysToRemove) {
                    Log.d(TAG, "Sync: Found stuck notification $key, removing.")
                    val hyperId = activeTranslations[key]
                    if (hyperId != null) {
                        try {
                            NotificationManagerCompat.from(this@NotificationReaderService).cancel(hyperId)
                        } catch (_: Exception) {}
                    }
                    cleanupCache(key)
                }

                // Bridged notifications we no longer track (e.g. left over from a service restart)
                // keep their island slot occupied forever, since island-swipe never removes them.
                for (sbn in currentNotifications) {
                    if (sbn.packageName != packageName) continue
                    val id = sbn.id
                    if (id == PermanentIslandManager.PERMANENT_BRIDGE_ID) continue
                    if (id >= WIDGET_ID_BASE) continue
                    if (id in (WATCH_RELAY_ID_BASE - 0x0F)..WATCH_RELAY_ID_BASE) continue
                    if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
                    if (reverseTranslations.containsKey(id) || activeTranslations.containsValue(id) || activeIslands.values.any { it.id == id }) continue
                    val originalKeyExtra = sbn.notification.extras?.getString(EXTRA_ORIGINAL_KEY)
                    if (originalKeyExtra != null && (activeIslands.containsKey(originalKeyExtra) || activeTranslations.containsKey(originalKeyExtra))) continue
                    if (System.currentTimeMillis() - sbn.postTime < 5000) continue
                    Log.d(TAG, "Sync: Reaping orphan bridge notification $id")
                    try {
                        NotificationManagerCompat.from(this@NotificationReaderService).cancel(id)
                    } catch (_: Exception) {}
                }

                // Reconcile activeWidgets with actual notifications posted
                val currentWidgetIds = currentNotifications
                    .filter { it.packageName == packageName && it.id >= WIDGET_ID_BASE }
                    .map { it.id - WIDGET_ID_BASE }
                    .toSet()
                activeWidgets.retainAll(currentWidgetIds)

                val islandPresent = currentNotifications.any {
                    it.packageName == packageName && it.id == PermanentIslandManager.PERMANENT_BRIDGE_ID
                }
                permanentIslandManager.reconcile(
                    activeIslands.size + activeWidgets.size,
                    nativeIslands.isNotEmpty(),
                    islandPresent,
                    refresh
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing notifications", e)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::systemIslandsManager.isInitialized) {
            systemIslandsManager.stop()
        }
        if (::permanentIslandManager.isInitialized) {
            permanentIslandManager.stop()
        }
        unregisterReceiver(systemReceiver)
        unregisterReceiver(islandClickReceiver)
        syncJob?.cancel()
        serviceScope.cancel() 
    }
}