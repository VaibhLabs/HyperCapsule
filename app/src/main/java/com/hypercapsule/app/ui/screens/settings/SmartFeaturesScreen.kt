package com.hypercapsule.app.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material.icons.outlined.UpdateDisabled
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hypercapsule.app.data.AppPreferences
import com.hypercapsule.app.ui.designsystem.color.LocalHyperCapsuleColors
import com.hypercapsule.app.ui.designsystem.components.HyperCapsuleGlassCard
import com.hypercapsule.app.ui.designsystem.components.HyperCapsuleScaffold
import com.hypercapsule.app.ui.designsystem.components.HyperCapsuleSectionHeader
import com.hypercapsule.app.ui.designsystem.components.HyperCapsuleTopBar
import com.hypercapsule.app.ui.designsystem.spacing.LocalHyperCapsuleSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartFeaturesScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { AppPreferences(context) }
    val scope = rememberCoroutineScope()
    val colors = LocalHyperCapsuleColors.current
    val spacing = LocalHyperCapsuleSpacing.current

    val smartEnabled by prefs.smartActionsEnabledFlow.collectAsState(initial = true)
    val smartOtp by prefs.smartActionOtpFlow.collectAsState(initial = true)
    val smartLink by prefs.smartActionLinkFlow.collectAsState(initial = true)
    val smartCall by prefs.smartActionCallFlow.collectAsState(initial = true)
    val smartDirections by prefs.smartActionDirectionsFlow.collectAsState(initial = true)

    val chargingIsland by prefs.systemChargingIslandFlow.collectAsState(initial = true)
    val togglesIsland by prefs.systemTogglesIslandFlow.collectAsState(initial = false)
    val adbIsland by prefs.systemAdbIslandFlow.collectAsState(initial = false)

    val floatFirstOnly by prefs.floatFirstOnlyFlow.collectAsState(initial = false)
    val lessInLandscape by prefs.lessInLandscapeFlow.collectAsState(initial = false)

    HyperCapsuleScaffold(
        topBar = {
            HyperCapsuleTopBar(
                title = "Smart Actions & System",
                onBackClick = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = spacing.default)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(spacing.small))

            HyperCapsuleSectionHeader(title = "Smart Action Buttons")
            HyperCapsuleGlassCard(contentPadding = 0.dp, modifier = Modifier.fillMaxWidth()) {
                Column {
                    SettingsSwitchItem(
                        icon = Icons.Outlined.AutoAwesome,
                        title = "Enable Smart Actions",
                        subtitle = "Show contextual one-tap pills on messages and alerts",
                        checked = smartEnabled,
                        onCheckedChange = { scope.launch { prefs.setSmartActionsEnabled(it) } }
                    )
                    if (smartEnabled) {
                        HorizontalDivider(color = colors.borderSubtle)
                        SettingsSwitchItem(
                            icon = Icons.Outlined.Pin,
                            title = "One-Tap OTP Copy",
                            subtitle = "Instantly copy verification codes from SMS & chat alerts",
                            checked = smartOtp,
                            onCheckedChange = { scope.launch { prefs.setSmartActionOtp(it) } }
                        )
                        HorizontalDivider(color = colors.borderSubtle)
                        SettingsSwitchItem(
                            icon = Icons.Outlined.Link,
                            title = "Open Links",
                            subtitle = "Detect URLs and launch them with one tap",
                            checked = smartLink,
                            onCheckedChange = { scope.launch { prefs.setSmartActionLink(it) } }
                        )
                        HorizontalDivider(color = colors.borderSubtle)
                        SettingsSwitchItem(
                            icon = Icons.Outlined.Call,
                            title = "Dial Numbers",
                            subtitle = "Quick-call phone numbers inside notifications",
                            checked = smartCall,
                            onCheckedChange = { scope.launch { prefs.setSmartActionCall(it) } }
                        )
                        HorizontalDivider(color = colors.borderSubtle)
                        SettingsSwitchItem(
                            icon = Icons.Outlined.Directions,
                            title = "Map Directions",
                            subtitle = "Launch navigation directly from shared map links",
                            checked = smartDirections,
                            onCheckedChange = { scope.launch { prefs.setSmartActionDirections(it) } }
                        )
                    }
                }
            }

            Spacer(Modifier.height(spacing.large))

            HyperCapsuleSectionHeader(title = "System Status Islands")
            HyperCapsuleGlassCard(contentPadding = 0.dp, modifier = Modifier.fillMaxWidth()) {
                Column {
                    SettingsSwitchItem(
                        icon = Icons.Outlined.BatteryChargingFull,
                        title = "Charging Wattage Island",
                        subtitle = "Show battery level and live estimated wattage when plugged in",
                        checked = chargingIsland,
                        onCheckedChange = { scope.launch { prefs.setSystemChargingIsland(it) } }
                    )
                    HorizontalDivider(color = colors.borderSubtle)
                    SettingsSwitchItem(
                        icon = Icons.Outlined.ToggleOn,
                        title = "System Toggles Island",
                        subtitle = "Brief capsule when toggling Wi-Fi, Bluetooth, DND, Battery Saver, Airplane or Ringer",
                        checked = togglesIsland,
                        onCheckedChange = { scope.launch { prefs.setSystemTogglesIsland(it) } }
                    )
                    HorizontalDivider(color = colors.borderSubtle)
                    SettingsSwitchItem(
                        icon = Icons.Outlined.BugReport,
                        title = "USB / Wireless Debugging",
                        subtitle = "Keep a subtle indicator visible while ADB debugging is active",
                        checked = adbIsland,
                        onCheckedChange = { scope.launch { prefs.setSystemAdbIsland(it) } }
                    )
                }
            }

            Spacer(Modifier.height(spacing.large))

            HyperCapsuleSectionHeader(title = "Smart Alert Behavior")
            HyperCapsuleGlassCard(contentPadding = 0.dp, modifier = Modifier.fillMaxWidth()) {
                Column {
                    SettingsSwitchItem(
                        icon = Icons.Outlined.UpdateDisabled,
                        title = "Float Only on First Alert",
                        subtitle = "Suppress repeated heads-up popups on frequently updating notifications",
                        checked = floatFirstOnly,
                        onCheckedChange = { scope.launch { prefs.setFloatFirstOnly(it) } }
                    )
                    HorizontalDivider(color = colors.borderSubtle)
                    SettingsSwitchItem(
                        icon = Icons.Outlined.ScreenRotation,
                        title = "Less in Landscape",
                        subtitle = "Skip heads-up popups while watching videos or gaming on phones",
                        checked = lessInLandscape,
                        onCheckedChange = { scope.launch { prefs.setLessInLandscape(it) } }
                    )
                }
            }

            Spacer(Modifier.height(spacing.huge))
        }
    }
}
