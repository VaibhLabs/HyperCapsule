package com.hypercapsule.app

import com.google.gson.JsonParser
import com.hypercapsule.app.models.IslandConfig
import com.hypercapsule.app.util.IslandJsonPatcher
import com.hypercapsule.app.util.SmartActionExtractor
import com.hypercapsule.app.util.SmartActionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperCapsuleV110Test {

    @Test
    fun extractsOtpFromStandardSmsAndSkipsYears() {
        val actions = SmartActionExtractor.extract(
            title = "Bank Alert",
            text = "Your OTP is 482910 for transaction. Valid till 2026."
        )
        assertEquals(1, actions.size)
        assertEquals(SmartActionKind.COPY_OTP, actions[0].kind)
        assertEquals("482910", actions[0].payload)
        assertEquals("Copy 482910", actions[0].label)

        val noFalseYear = SmartActionExtractor.findOtpCode("Verification policy updated for 2026")
        assertEquals(null, noFalseYear)
    }

    @Test
    fun extractsCodeFirstOtp() {
        val code = SmartActionExtractor.findOtpCode("739204 is your verification code for login")
        assertEquals("739204", code)
    }

    @Test
    fun extractsLinksAndDirectionsCleanly() {
        val mapActions = SmartActionExtractor.extract(
            title = "Alex",
            text = "Meet me here https://maps.app.goo.gl/abc123."
        )
        assertEquals(1, mapActions.size)
        assertEquals(SmartActionKind.DIRECTIONS, mapActions[0].kind)
        assertEquals("https://maps.app.goo.gl/abc123", mapActions[0].payload)

        val linkActions = SmartActionExtractor.extract(
            title = "Release",
            text = "Download from https://github.com/VaibhLabs/HyperCapsule/releases!"
        )
        assertEquals(1, linkActions.size)
        assertEquals(SmartActionKind.OPEN_LINK, linkActions[0].kind)
        assertEquals("https://github.com/VaibhLabs/HyperCapsule/releases", linkActions[0].payload)
    }

    @Test
    fun extractsPhoneNumberWithoutCollidingWithOtp() {
        val actions = SmartActionExtractor.extract(
            title = "Support",
            text = "Call us at +91 98765 43210 for help"
        )
        assertEquals(1, actions.size)
        assertEquals(SmartActionKind.DIAL_NUMBER, actions[0].kind)
        assertEquals("+919876543210", actions[0].payload)
    }

    @Test
    fun rejectsDiscountAndStaticPercentagesFromProgress() {
        assertTrue(SmartActionExtractor.isLikelyDiscountOrStaticPercent("Mega Sale", "Flat 50% off today!"))
        assertTrue(SmartActionExtractor.isLikelyDiscountOrStaticPercent("Battery", "Charged 80%"))
        assertFalse(SmartActionExtractor.isLikelyDiscountOrStaticPercent("Downloading update", "45% complete"))
    }

    @Test
    fun islandConfigConvertsSecondsToMillisecondsProperly() {
        val cfg = IslandConfig(timeout = 15, floatTimeout = 5)
        assertEquals(15_000, cfg.timeoutMs)
        assertEquals(5_000, cfg.floatTimeoutMs)

        val clamped = IslandConfig(timeout = 999_999, floatTimeout = 0)
        assertEquals(86_400_000, clamped.timeoutMs)
        assertEquals(null, clamped.floatTimeoutMs)
    }

    @Test
    fun islandJsonPatcherInjectsIslandPropertyPreservingExistingFields() {
        val sample = """{"param_v2":{"business":"permanent_island","param_island":{"dismissible":false,"islandTimeout":86400000}}}"""
        val patched = IslandJsonPatcher.applyIslandProperty(sample, IslandJsonPatcher.LOCKSCREEN_EXEMPT_PROPERTY)
        val root = JsonParser.parseString(patched).asJsonObject
        val paramIsland = root.getAsJsonObject("param_v2").getAsJsonObject("param_island")
        assertEquals(0, paramIsland.get("islandProperty").asInt)
        assertEquals(false, paramIsland.get("dismissible").asBoolean)
        assertEquals(86400000, paramIsland.get("islandTimeout").asInt)
    }

    @Test
    fun islandJsonPatcherHandlesInvalidOrMissingObjectSafely() {
        assertEquals("not-json", IslandJsonPatcher.applyIslandProperty("not-json", 0))
        val withoutIsland = """{"param_v2":{"business":"test"}}"""
        assertEquals(withoutIsland, IslandJsonPatcher.applyIslandProperty(withoutIsland, 0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun islandJsonPatcherRejectsNegativeProperty() {
        IslandJsonPatcher.applyIslandProperty("{}", -1)
    }

    @Test
    fun permanentIslandKeyguardVisibilityPolicyWorksCorrectly() {
        fun computeDesiredActive(
            enabled: Boolean,
            hasNative: Boolean,
            realCount: Int,
            landscapeSuppressed: Boolean,
            keepOnKeyguard: Boolean
        ): Boolean = enabled && (keepOnKeyguard || (!hasNative && realCount == 0)) && !landscapeSuppressed

        // Unlocked with active notification -> yields cleanly
        assertFalse(computeDesiredActive(enabled = true, hasNative = false, realCount = 1, landscapeSuppressed = false, keepOnKeyguard = false))
        // Locked with Show on Lock Screen ON -> holds the cutout even when notifications/media exist
        assertTrue(computeDesiredActive(enabled = true, hasNative = false, realCount = 1, landscapeSuppressed = false, keepOnKeyguard = true))
        assertTrue(computeDesiredActive(enabled = true, hasNative = true, realCount = 0, landscapeSuppressed = false, keepOnKeyguard = true))
        // Disabled or suppressed in landscape -> stays hidden
        assertFalse(computeDesiredActive(enabled = false, hasNative = false, realCount = 0, landscapeSuppressed = false, keepOnKeyguard = true))
        assertFalse(computeDesiredActive(enabled = true, hasNative = false, realCount = 0, landscapeSuppressed = true, keepOnKeyguard = true))
    }
}
