package com.hypercapsule.app.service

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import com.hypercapsule.app.R
import com.hypercapsule.app.data.AppPreferences
import com.hypercapsule.app.models.HyperIslandData
import com.hypercapsule.app.util.DeviceUtils
import com.hypercapsule.app.util.IslandJsonPatcher
import com.hypercapsule.app.util.ShizukuManager
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.TextInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds


class PermanentIslandManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val preferences: AppPreferences
) {
    private val TAG = "HyperCapsuleDebug"

    companion object {
        const val PERMANENT_BRIDGE_ID = 9999
        // The dismiss path posts 9999 right after cancelling the previous focus
        // island. Delaying the post lets HyperOS finish tearing that island down,
        // otherwise it can swallow the re-post and leave 9999 posted but hidden.
        private const val DISPATCH_DELAY_MS = 700L
    }

    private var isPermanentIslandEnabled = false
    private var isIslandActive = false
    private var currentRealNotifications = 0

    fun isIslandActive(): Boolean = isIslandActive
    private var hasNativeIsland = false
    private var currentWidth = 0
    private var isHideInLandscapeEnabled = false
    private var isLockScreenEnabled = false
    private var isDeviceLocked = false
    private var pendingDispatchJob: Job? = null

    init {
        isDeviceLocked = try {
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        } catch (_: Exception) {
            false
        }
        scope.launch {
            preferences.isPermanentIslandEnabledFlow.collectLatest { enabled ->
                synchronized(this@PermanentIslandManager) {
                    if (isPermanentIslandEnabled != enabled) {
                        isPermanentIslandEnabled = enabled
                        updateStateLocked()
                    }
                }
            }
        }
        scope.launch {
            preferences.hidePermanentIslandLandscapeFlow.collectLatest { hide ->
                synchronized(this@PermanentIslandManager) {
                    if (isHideInLandscapeEnabled != hide) {
                        isHideInLandscapeEnabled = hide
                        updateStateLocked()
                    }
                }
            }
        }
        scope.launch {
            preferences.permanentIslandLockScreenFlow.collectLatest { showOnLock ->
                synchronized(this@PermanentIslandManager) {
                    if (isLockScreenEnabled != showOnLock) {
                        isLockScreenEnabled = showOnLock
                        if (isPermanentIslandEnabled && desiredActive()) {
                            val jobToCancel = pendingDispatchJob
                            pendingDispatchJob = null
                            jobToCancel?.cancel()
                            dispatchPermanentIsland()
                        } else {
                            updateStateLocked()
                        }
                    }
                }
            }
        }
        scope.launch {
            preferences.permanentIslandWidthFlow.collectLatest { width ->
                synchronized(this@PermanentIslandManager) {
                    if (currentWidth != width) {
                        currentWidth = width
                        if (isIslandActive) {
                            dispatchPermanentIsland()
                        }
                    }
                }
            }
        }
    }

    @Synchronized
    fun onLockStateChanged(locked: Boolean) {
        if (isDeviceLocked != locked) {
            isDeviceLocked = locked
            val jobToCancel = pendingDispatchJob
            pendingDispatchJob = null
            jobToCancel?.cancel()
            updateStateLocked()
        }
    }

    @Synchronized
    fun stop() {
        pendingDispatchJob?.cancel()
        pendingDispatchJob = null
    }

    @Synchronized
    fun onActiveNotificationsChanged(count: Int, hasNative: Boolean = false) {
        currentRealNotifications = count
        hasNativeIsland = hasNative
        updateStateLocked()
    }

    @Synchronized
    fun onOrientationChanged() {
        updateStateLocked()
    }

    // isIslandPresent reflects whether PERMANENT_BRIDGE_ID is actually posted right now.
    // Presence only proves the notification exists, NOT that its island is visible:
    // HyperOS can keep 9999 posted while hiding its island (e.g. a bridged focus island
    // superseded it, or a re-post landed too soon after a cancel). So on a discrete
    // transition (screen on / unlock / (re)connect) callers pass refresh=true to re-assert
    // the island even when present; the periodic tick passes false, trusting presence.
    // Bridged islands deliberately do NOT hide the permanent island: HyperOS shows the newest
    // focus island on top, so keeping 9999 posted makes the permanent island reappear instantly
    // when a bridged island collapses or expires (removing it would leave a gap until the TTL).
    internal fun computeDesiredActive(
        enabled: Boolean,
        hasNative: Boolean,
        realCount: Int,
        landscapeSuppressed: Boolean,
        keepOnKeyguard: Boolean
    ): Boolean = enabled && (keepOnKeyguard || (!hasNative && realCount == 0)) && !landscapeSuppressed

    private fun desiredActive(): Boolean {
        val isLandscape = context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val isTablet = DeviceUtils.isTablet(context)
        val landscapeSuppressed = isHideInLandscapeEnabled && isLandscape && !isTablet
        // While locked with lock-screen mode enabled, HyperOS moves other islands off the cutout
        // into lock-screen cards, so holding the cutout avoids leaving it blank.
        val keepOnKeyguard = isLockScreenEnabled && isDeviceLocked
        return computeDesiredActive(
            enabled = isPermanentIslandEnabled,
            hasNative = hasNativeIsland,
            realCount = currentRealNotifications,
            landscapeSuppressed = landscapeSuppressed,
            keepOnKeyguard = keepOnKeyguard
        )
    }

    @Synchronized
    fun reconcile(count: Int, hasNative: Boolean, isIslandPresent: Boolean, refresh: Boolean) {
        currentRealNotifications = count
        hasNativeIsland = hasNative
        val shouldShow = desiredActive()
        val isLandscape = context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (shouldShow && isIslandPresent) {
            // On HyperOS, swiping the permanent pill left removes the island UI while keeping
            // notification 9999 posted, with no NLS callback. Re-asserting in place on refresh
            // or periodic sync brings the pill back without a cancel->post flicker.
            val jobToCancel = pendingDispatchJob
            pendingDispatchJob = null
            jobToCancel?.cancel()
            dispatchPermanentIsland()
            isIslandActive = true
            return
        }
        isIslandActive = isIslandPresent
        Log.d(TAG, "updateState: shouldShow=$shouldShow, isLandscape=$isLandscape, isHideInLandscapeEnabled=$isHideInLandscapeEnabled, refresh=$refresh")
        updateStateLocked()
    }

    private fun updateStateLocked() {
        if (desiredActive()) {
            if (!isIslandActive) {
                isIslandActive = true
                scheduleDispatchLocked()
            }
        } else {
            if (isIslandActive) {
                isIslandActive = false
                val jobToCancel = pendingDispatchJob
                pendingDispatchJob = null
                jobToCancel?.cancel()
                removePermanentIsland()
            }
        }
    }

    private fun scheduleDispatchLocked() {
        val jobToCancel = pendingDispatchJob
        pendingDispatchJob = null
        jobToCancel?.cancel()
        pendingDispatchJob = scope.launch {
            delay(DISPATCH_DELAY_MS.milliseconds)
            synchronized(this@PermanentIslandManager) {
                pendingDispatchJob = null
                // Re-check under the lock: the desired state may have flipped during the delay.
                if (desiredActive()) {
                    dispatchPermanentIsland()
                }
            }
        }
    }
    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun dispatchPermanentIsland() {
        try {
            Log.d(TAG, "Dispatching permanent island")
            
            val builder = HyperIslandNotification.Builder(context, "permanent_island", "Permanent Island")
            
            // Should not be dismissible and shouldn't show in shade
            builder.setEnableFloat(false)
            builder.setIslandConfig(timeout = 86400000, dismissible = false, highlightColor = "#FFFFFF", expandedTimeMs = 0)
            builder.setShowNotification(false)
            builder.setReopen(true)
            builder.setIslandFirstFloat(false)

            // Only big paramislands with empty values for textonleft and picKey = null
            // Use width spaces to change width
            val emptyString = "\u00A0".repeat(currentWidth)
            builder.setBigIslandInfo(
                left = ImageTextInfoLeft(1, null, TextInfo(emptyString, emptyString)),
                right = null
            )
            builder.setSmallIsland("")

            val rawData = HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())
            // HyperOS 4 exempts islandProperty = 0 from its SCREEN_LOCKED temp-hide; it must be
            // present in the payload posted while the screen is on.
            val finalJsonParam = if (isLockScreenEnabled) {
                IslandJsonPatcher.applyIslandProperty(
                    rawData.jsonParam,
                    IslandJsonPatcher.LOCKSCREEN_EXEMPT_PROPERTY
                )
            } else {
                rawData.jsonParam
            }
            val data = rawData.copy(jsonParam = finalJsonParam)

            val notifBuilder = NotificationCompat.Builder(context, "hyper_bridge_notification_channel")
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Permanent Island")
                .setContentText("Empty Island")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setVisibility(
                    if (isLockScreenEnabled) NotificationCompat.VISIBILITY_PUBLIC
                    else NotificationCompat.VISIBILITY_SECRET
                )
                .setOngoing(true)

            notifBuilder.addExtras(data.resources)

            val notification = notifBuilder.build()
            notification.extras.putString("miui.focus.param", data.jsonParam)

            ShizukuManager.notify(context, PERMANENT_BRIDGE_ID, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Error dispatching permanent island", e)
        }
    }

    private fun removePermanentIsland() {
        try {
            Log.d(TAG, "Removing permanent island")
            ShizukuManager.cancel(context, PERMANENT_BRIDGE_ID)
        } catch (e: Exception) {
            Log.e(TAG, "Error removing permanent island", e)
        }
    }
}
