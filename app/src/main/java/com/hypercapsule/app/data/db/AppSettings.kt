package com.hypercapsule.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "settings")
data class AppSetting(
    @PrimaryKey val key: String,
    val value: String
)

object SettingsKeys {
    // Migration Flag
    const val MIGRATION_COMPLETE = "migration_to_room_complete"

    // Core Keys
    const val SETUP_COMPLETE = "setup_complete"
    const val LAST_VERSION = "last_version_code"
    const val PRIORITY_EDU = "priority_edu_shown"
    const val ALLOWED_PACKAGES = "allowed_packages"
    const val PRIORITY_ORDER = "priority_app_order"
    const val FEATURED_PERMISSION_WARNING = "featured_permission_warning"

    // Global Configs
    const val GLOBAL_FLOAT = "global_float"
    const val GLOBAL_SHADE = "global_shade"
    const val GLOBAL_TIMEOUT = "global_timeout"
    const val GLOBAL_FLOAT_TIMEOUT = "global_float_timeout"
    const val GLOBAL_REMOVE_NOTIF = "global_remove_original_notif"
    const val GLOBAL_DISMISS_WITH_ORIGINAL = "global_dismiss_with_original"
    const val GLOBAL_ENABLE_INLINE_REPLY = "global_enable_inline_reply"
    const val GLOBAL_BLOCKED_TERMS = "global_blocked_terms"
    const val GLOBAL_FLOAT_FIRST_ONLY = "global_float_first_only"
    const val GLOBAL_LESS_IN_LANDSCAPE = "global_less_in_landscape"
    const val PERMANENT_ISLAND_LOCKSCREEN = "permanent_island_lockscreen"

    // Smart Actions
    const val SMART_ACTIONS_ENABLED = "smart_actions_enabled"
    const val SMART_ACTION_OTP = "smart_action_otp"
    const val SMART_ACTION_LINK = "smart_action_link"
    const val SMART_ACTION_CALL = "smart_action_call"
    const val SMART_ACTION_DIRECTIONS = "smart_action_directions"

    // System Status Islands
    const val SYSTEM_CHARGING_ISLAND = "system_charging_island"
    const val SYSTEM_TOGGLES_ISLAND = "system_toggles_island"
    const val SYSTEM_ADB_ISLAND = "system_adb_island"

    // Nav
    const val NAV_LEFT = "nav_left_content"
    const val NAV_RIGHT = "nav_right_content"
}