package com.hypercapsule.app.util

import java.util.Locale

enum class SmartActionKind {
    COPY_OTP,
    OPEN_LINK,
    DIAL_NUMBER,
    DIRECTIONS
}

data class DetectedSmartAction(
    val kind: SmartActionKind,
    val label: String,
    val payload: String
)

object SmartActionExtractor {

    private val otpKeywordRegex = Regex(
        """(?i)\b(otp|code|passcode|pin|verification|verify|verifying|one[\s-]*time|login\s+code|security\s+code|auth\s+code|2fa|c[oó]digo|ओटीपी|कोड)\b"""
    )

    private val labeledOtpRegex = Regex(
        """(?i)(?:otp|code|passcode|pin|verification(?:\s+code)?|security\s+code|login\s+code|one[\s-]*time(?:\s+password)?|c[oó]digo|ओटीपी|कोड)\s*(?:is|[:=\-]|है)?\s*([0-9]{4,8})(?![0-9])"""
    )

    private val codeFirstOtpRegex = Regex(
        """(?i)(?<![0-9$€£₹¥.,])([0-9]{4,8})(?![0-9.,])\s+(?:is\s+your\s+|is\s+the\s+)?(?:otp|verification|security|login|one[\s-]*time|auth)?\s*code\b"""
    )

    private val urlRegex = Regex(
        """https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""",
        RegexOption.IGNORE_CASE
    )

    private val mapsLinkRegex = Regex(
        """https?://(?:maps\.google\.com|www\.google\.com/maps|goo\.gl/maps|maps\.app\.goo\.gl)[^\s]*|geo:[-+]?\d+(?:\.\d+)?,[-+]?\d+(?:\.\d+)?(?:\?[^\s]*)?""",
        RegexOption.IGNORE_CASE
    )

    private val phoneRegex = Regex(
        """(?<![\w+])(?:\+?\d{1,3}[\s\-]?)?(?:\(?\d{2,5}\)?[\s\-]?)\d{3,5}(?:[\s\-]?\d{2,5})?(?!\w)"""
    )

    fun extract(
        title: String,
        text: String,
        allowOtp: Boolean = true,
        allowLink: Boolean = true,
        allowCall: Boolean = true,
        allowDirections: Boolean = true,
        maxActions: Int = 2
    ): List<DetectedSmartAction> {
        val combined = "$title\n$text".trim()
        if (combined.isEmpty() || maxActions <= 0) return emptyList()

        val results = mutableListOf<DetectedSmartAction>()
        var detectedOtp: String? = null

        if (allowOtp) {
            val otp = findOtpCode(combined)
            if (otp != null) {
                detectedOtp = otp
                results.add(
                    DetectedSmartAction(
                        kind = SmartActionKind.COPY_OTP,
                        label = "Copy $otp",
                        payload = otp
                    )
                )
            }
        }

        if (allowDirections && results.size < maxActions) {
            val mapMatch = mapsLinkRegex.find(combined)?.value?.trimEnd('.', ',', ';', ')', ']')
            if (!mapMatch.isNullOrEmpty()) {
                results.add(
                    DetectedSmartAction(
                        kind = SmartActionKind.DIRECTIONS,
                        label = "Directions",
                        payload = mapMatch
                    )
                )
            }
        }

        if (allowLink && results.size < maxActions) {
            val urlMatch = urlRegex.findAll(combined)
                .map { it.value.trimEnd('.', ',', ';', ':', ')', ']', '!') }
                .firstOrNull { candidate ->
                    val lower = candidate.lowercase(Locale.ROOT)
                    !(lower.contains("maps.google.") || lower.contains("goo.gl/maps") || lower.contains("maps.app.goo.gl"))
                }
            if (!urlMatch.isNullOrEmpty()) {
                results.add(
                    DetectedSmartAction(
                        kind = SmartActionKind.OPEN_LINK,
                        label = "Open",
                        payload = urlMatch
                    )
                )
            }
        }

        if (allowCall && results.size < maxActions) {
            val candidate = phoneRegex.findAll(combined)
                .map { it.value.trim() }
                .firstOrNull { raw ->
                    val digitsOnly = raw.filter { it.isDigit() }
                    digitsOnly.length in 7..15 &&
                        digitsOnly != detectedOtp &&
                        !isLikelyDateOrOrderNumber(raw, combined)
                }
            if (!candidate.isNullOrEmpty()) {
                results.add(
                    DetectedSmartAction(
                        kind = SmartActionKind.DIAL_NUMBER,
                        label = "Call",
                        payload = candidate.filter { it.isDigit() || it == '+' }
                    )
                )
            }
        }

        return results.take(maxActions)
    }

    fun findOtpCode(text: String): String? {
        if (!otpKeywordRegex.containsMatchIn(text)) return null

        val labeled = labeledOtpRegex.find(text)?.groupValues?.getOrNull(1)
        if (labeled != null && !isLikelyCurrencyOrYear(labeled, text)) return labeled

        val codeFirst = codeFirstOtpRegex.find(text)?.groupValues?.getOrNull(1)
        if (codeFirst != null && !isLikelyCurrencyOrYear(codeFirst, text)) return codeFirst

        val fallback = Regex("""(?<![0-9$€£₹¥.,/])([0-9]{4,8})(?![0-9.,/])""")
            .findAll(text)
            .map { it.groupValues[1] }
            .firstOrNull { !isLikelyCurrencyOrYear(it, text) }
        return fallback
    }

    private fun isLikelyCurrencyOrYear(code: String, context: String): Boolean {
        if (code.length == 4) {
            val num = code.toIntOrNull()
            if (num != null && num in 1990..2035) {
                val explicitLabel = Regex("""(?i)(?:otp|code|pin)\s*(?:is|[:=\-])\s*$code\b""")
                if (!explicitLabel.containsMatchIn(context)) return true
            }
        }
        return false
    }

    private fun isLikelyDateOrOrderNumber(raw: String, context: String): Boolean {
        if (Regex("""^\d{4}[-/]\d{1,2}[-/]\d{1,2}$""").matches(raw)) return true
        val idx = context.indexOf(raw)
        if (idx >= 0) {
            val prefix = context.substring(maxOf(0, idx - 16), idx).lowercase(Locale.ROOT)
            if (prefix.contains("order") || prefix.contains("invoice") || prefix.contains("ref") || prefix.contains("otp")) {
                return true
            }
        }
        return false
    }

    /**
     * Guards progress detection against marketing discounts (e.g. "50% off") or
     * battery/storage percentages that aren't active download/transfer operations.
     */
    fun isLikelyDiscountOrStaticPercent(title: String, text: String): Boolean {
        val combined = "$title $text".lowercase(Locale.ROOT)
        val discountHints = listOf(
            "% off", "off today", "discount", "cashback", "save ", "flat ", "upto ", "up to ",
            "sale", "offer", "promo", "coupon", "deal", "battery", "charged"
        )
        return discountHints.any { combined.contains(it) }
    }
}
