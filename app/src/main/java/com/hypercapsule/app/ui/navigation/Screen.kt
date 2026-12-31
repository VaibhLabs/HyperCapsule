package com.hypercapsule.app.ui.navigation

import androidx.navigation3.runtime.NavKey
import com.hypercapsule.app.data.model.HyperCapsuleBackup
import kotlinx.serialization.Serializable

@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Onboarding : Screen
    @Serializable data object Home : Screen
    @Serializable data object Info : Screen
    @Serializable data object Setup : Screen
    @Serializable data object Licenses : Screen
    @Serializable data object Behavior : Screen
    @Serializable data object GlobalSettings : Screen
    @Serializable data object History : Screen
    @Serializable data object Backup : Screen
    @Serializable data class ImportPreview(val backup: HyperCapsuleBackup) : Screen
    @Serializable data class NavCustomization(val packageName: String?) : Screen
    @Serializable data object EngineSettings : Screen
    @Serializable data object AppPriority : Screen
    @Serializable data object GlobalBlocklist : Screen
    @Serializable data object BlocklistApps : Screen
    @Serializable data object IslandSettings : Screen
    @Serializable data object DndSettings : Screen
    @Serializable data object PermanentIslandConfig : Screen
    @Serializable data object SmartFeatures : Screen
    @Serializable data object ReplyCustomization : Screen
    @Serializable data object PrivacyPolicy : Screen
    @Serializable data object TermsOfUse : Screen
    @Serializable data object CopyrightAttribution : Screen
    @Serializable data object ContactSupport : Screen
}
