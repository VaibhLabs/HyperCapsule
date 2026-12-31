package com.hypercapsule.app.service

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hypercapsule.app.R
import com.hypercapsule.app.data.AppPreferences
import com.hypercapsule.app.models.HyperIslandData
import com.hypercapsule.app.util.ShizukuManager
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoRight
import io.github.d4viddf.hyperisland_kit.models.TextInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Publishes lightweight native HyperOS system status capsules for:
 * - Charging status & live wattage readout
 * - Quick system toggle confirmations (DND, Battery Saver, Airplane, Ringer, Wi-Fi, Bluetooth)
 * - Active USB / Wireless Debugging alert
 */
class SystemIslandsManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val preferences: AppPreferences
) {
    companion object {
        const val CHARGING_ISLAND_ID = 8801
        const val TOGGLE_ISLAND_ID = 8802
        const val ADB_ISLAND_ID = 8803
        private const val TAG = "HyperCapsuleSystem"
        private const val TOGGLE_DURATION_MS = 3200L
        private const val CHARGING_INITIAL_DURATION_MS = 10_000L
        private const val CHANNEL_ID = "hyper_bridge_silent_channel"
    }

    private var chargingEnabled = true
    private var togglesEnabled = false
    private var adbEnabled = false

    private var isRegistered = false
    private var wasCharging = false
    private var lastToggleSignature = ""
    private var chargingHideJob: Job? = null
    private var toggleHideJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    wasCharging = true
                    if (chargingEnabled) {
                        postChargingIsland(stickyIntent = null, autoHide = true)
                    }
                    checkAdbIsland()
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    wasCharging = false
                    chargingHideJob?.cancel()
                    ShizukuManager.cancel(context, CHARGING_ISLAND_ID)
                    checkAdbIsland()
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val chargingNow = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    if (chargingNow && wasCharging && chargingEnabled && chargingHideJob?.isActive == true) {
                        postChargingIsland(stickyIntent = intent, autoHide = false)
                    } else if (chargingNow && !wasCharging) {
                        wasCharging = true
                        if (chargingEnabled) postChargingIsland(stickyIntent = intent, autoHide = true)
                    } else if (!chargingNow && wasCharging) {
                        wasCharging = false
                        chargingHideJob?.cancel()
                        ShizukuManager.cancel(context, CHARGING_ISLAND_ID)
                    }
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    if (!togglesEnabled) return
                    val pm = context.getSystemService(PowerManager::class.java)
                    val active = pm?.isPowerSaveMode == true
                    postToggleIsland(
                        title = "Battery Saver",
                        status = if (active) "On" else "Off",
                        accentHex = if (active) "#FF9F0A" else "#8E8E93",
                        settingsAction = Settings.ACTION_BATTERY_SAVER_SETTINGS
                    )
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    if (!togglesEnabled) return
                    val nm = context.getSystemService(NotificationManager::class.java)
                    val active = nm != null && nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                    postToggleIsland(
                        title = "Do Not Disturb",
                        status = if (active) "On" else "Off",
                        accentHex = if (active) "#5E5CE6" else "#8E8E93",
                        settingsAction = Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
                    )
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    if (!togglesEnabled) return
                    val active = intent.getBooleanExtra("state", false)
                    postToggleIsland(
                        title = "Airplane Mode",
                        status = if (active) "On" else "Off",
                        accentHex = if (active) "#FF9F0A" else "#8E8E93",
                        settingsAction = Settings.ACTION_AIRPLANE_MODE_SETTINGS
                    )
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    if (!togglesEnabled) return
                    val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, AudioManager.RINGER_MODE_NORMAL)
                    val (label, color) = when (mode) {
                        AudioManager.RINGER_MODE_SILENT -> "Silent" to "#FF453A"
                        AudioManager.RINGER_MODE_VIBRATE -> "Vibrate" to "#FF9F0A"
                        else -> "Ring" to "#30D158"
                    }
                    postToggleIsland(
                        title = "Sound",
                        status = label,
                        accentHex = color,
                        settingsAction = Settings.ACTION_SOUND_SETTINGS
                    )
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    if (!togglesEnabled) return
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) {
                        postToggleIsland(
                            title = "Bluetooth",
                            status = if (state == BluetoothAdapter.STATE_ON) "On" else "Off",
                            accentHex = if (state == BluetoothAdapter.STATE_ON) "#0A84FF" else "#8E8E93",
                            settingsAction = Settings.ACTION_BLUETOOTH_SETTINGS
                        )
                    }
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    if (!togglesEnabled) return
                    val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                    if (state == WifiManager.WIFI_STATE_ENABLED || state == WifiManager.WIFI_STATE_DISABLED) {
                        postToggleIsland(
                            title = "Wi-Fi",
                            status = if (state == WifiManager.WIFI_STATE_ENABLED) "On" else "Off",
                            accentHex = if (state == WifiManager.WIFI_STATE_ENABLED) "#30D158" else "#8E8E93",
                            settingsAction = Settings.ACTION_WIFI_SETTINGS
                        )
                    }
                }
            }
        }
    }

    fun start() {
        if (isRegistered) return
        scope.launch { preferences.systemChargingIslandFlow.collectLatest { chargingEnabled = it } }
        scope.launch { preferences.systemTogglesIslandFlow.collectLatest { togglesEnabled = it } }
        scope.launch {
            preferences.systemAdbIslandFlow.collectLatest {
                adbEnabled = it
                if (!it) ShizukuManager.cancel(context, ADB_ISLAND_ID) else checkAdbIsland()
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        isRegistered = true
        checkAdbIsland()
    }

    fun stop() {
        if (!isRegistered) return
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Exception) {}
        isRegistered = false
        chargingHideJob?.cancel()
        toggleHideJob?.cancel()
        ShizukuManager.cancel(context, CHARGING_ISLAND_ID)
        ShizukuManager.cancel(context, TOGGLE_ISLAND_ID)
        ShizukuManager.cancel(context, ADB_ISLAND_ID)
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun postChargingIsland(stickyIntent: Intent?, autoHide: Boolean) {
        try {
            val batteryIntent = stickyIntent ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val percent = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 0
            val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

            val bm = context.getSystemService(BatteryManager::class.java)
            val rawCurrent = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            val watts = estimateChargingWatts(rawCurrent, voltageMv)

            val headline = if (status == BatteryManager.BATTERY_STATUS_FULL) "Charged" else "Charging"
            val detail = buildString {
                append("$percent%")
                if (watts != null && watts >= 1f) {
                    append(" • ")
                    append("${watts.roundToInt()}W")
                }
            }
            val accent = when {
                status == BatteryManager.BATTERY_STATUS_FULL -> "#30D158"
                watts != null && watts >= 25f -> "#0A84FF"
                percent <= 20 -> "#FF9F0A"
                else -> "#30D158"
            }

            val builder = HyperIslandNotification.Builder(context, "system_charging", headline)
            builder.setEnableFloat(autoHide)
            builder.setIslandConfig(timeout = CHARGING_INITIAL_DURATION_MS.toInt(), dismissible = false, highlightColor = accent, expandedTimeMs = 2500)
            builder.setShowNotification(false)
            builder.setIslandFirstFloat(autoHide)
            builder.setBigIslandInfo(
                left = ImageTextInfoLeft(1, null, TextInfo(headline, detail)),
                right = ImageTextInfoRight(2, null, TextInfo("$percent%", if (watts != null && watts >= 1f) "${watts.roundToInt()}W" else ""))
            )
            builder.setSmallIsland("")

            val data = HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())
            val openBattery = PendingIntent.getActivity(
                context, CHARGING_ISLAND_ID,
                Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(headline)
                .setContentText(detail)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setContentIntent(openBattery)
                .addExtras(data.resources)
                .build()
            notification.extras.putString("miui.focus.param", data.jsonParam)
            ShizukuManager.notify(context, CHARGING_ISLAND_ID, notification)

            if (autoHide) {
                chargingHideJob?.cancel()
                chargingHideJob = scope.launch {
                    delay(CHARGING_INITIAL_DURATION_MS.milliseconds)
                    ShizukuManager.cancel(context, CHARGING_ISLAND_ID)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to post charging island", e)
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun postToggleIsland(title: String, status: String, accentHex: String, settingsAction: String) {
        val signature = "$title:$status"
        if (signature == lastToggleSignature && toggleHideJob?.isActive == true) return
        lastToggleSignature = signature

        try {
            val builder = HyperIslandNotification.Builder(context, "system_toggle", title)
            builder.setEnableFloat(true)
            builder.setIslandConfig(timeout = TOGGLE_DURATION_MS.toInt(), dismissible = false, highlightColor = accentHex, expandedTimeMs = 2000)
            builder.setShowNotification(false)
            builder.setIslandFirstFloat(true)
            builder.setBigIslandInfo(
                left = ImageTextInfoLeft(1, null, TextInfo(title, "")),
                right = ImageTextInfoRight(2, null, TextInfo(status, ""))
            )
            builder.setSmallIsland("")

            val data = HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())
            val settingsIntent = PendingIntent.getActivity(
                context, TOGGLE_ISLAND_ID,
                Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(status)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setContentIntent(settingsIntent)
                .addExtras(data.resources)
                .build()
            notification.extras.putString("miui.focus.param", data.jsonParam)
            ShizukuManager.notify(context, TOGGLE_ISLAND_ID, notification)

            toggleHideJob?.cancel()
            toggleHideJob = scope.launch {
                delay(TOGGLE_DURATION_MS.milliseconds)
                ShizukuManager.cancel(context, TOGGLE_ISLAND_ID)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to post toggle island", e)
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    fun checkAdbIsland() {
        if (!adbEnabled) return
        try {
            val usbAdb = Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
            val wifiAdb = Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
            if (!usbAdb && !wifiAdb) {
                ShizukuManager.cancel(context, ADB_ISLAND_ID)
                return
            }
            val label = when {
                usbAdb && wifiAdb -> "USB & Wireless ADB"
                wifiAdb -> "Wireless Debugging"
                else -> "USB Debugging"
            }
            val builder = HyperIslandNotification.Builder(context, "system_adb", label)
            builder.setEnableFloat(false)
            builder.setIslandConfig(timeout = 86_400_000, dismissible = false, highlightColor = "#FF9F0A", expandedTimeMs = 0)
            builder.setShowNotification(false)
            builder.setBigIslandInfo(
                left = ImageTextInfoLeft(1, null, TextInfo(label, "Active")),
                right = null
            )
            builder.setSmallIsland("")

            val data = HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())
            val devIntent = PendingIntent.getActivity(
                context, ADB_ISLAND_ID,
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(label)
                .setContentText("Debugging session active")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(devIntent)
                .addExtras(data.resources)
                .build()
            notification.extras.putString("miui.focus.param", data.jsonParam)
            ShizukuManager.notify(context, ADB_ISLAND_ID, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update ADB island", e)
        }
    }

    /**
     * Converts raw battery current (microamps or milliamps depending on OEM kernel)
     * and millivolts into a conservative wattage estimate.
     */
    internal fun estimateChargingWatts(rawCurrent: Int, voltageMv: Int): Float? {
        if (rawCurrent == 0 || voltageMv <= 0) return null
        val absCurrent = abs(rawCurrent).toFloat()
        val currentAmps = if (absCurrent > 10_000f) absCurrent / 1_000_000f else absCurrent / 1_000f
        val voltageVolts = voltageMv / 1_000f
        val watts = currentAmps * voltageVolts
        return if (watts in 0.5f..240f) watts else null
    }
}
