package com.hypercapsule.app.service.translators

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import com.hypercapsule.app.R
import com.hypercapsule.app.data.theme.ThemeRepository
import com.hypercapsule.app.models.HyperIslandData
import com.hypercapsule.app.models.IslandConfig
import com.hypercapsule.app.models.NavContent
import com.hypercapsule.app.models.theme.HyperTheme
import io.github.d4viddf.hyperisland_kit.HyperAction
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.HyperPicture
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoRight
import io.github.d4viddf.hyperisland_kit.models.PicInfo
import io.github.d4viddf.hyperisland_kit.models.TextInfo

class NavTranslator(context: Context, repo: ThemeRepository) : BaseTranslator(context, repo) {

    private val timeRegex = Regex("(\\d{1,2}:\\d{2})|(\\d+\\s*(?:h|hr|hrs|hours)\\s*\\d*\\s*(?:m|min|mins)?)|(\\d+\\s*(?:min|mins|minutes))", RegexOption.IGNORE_CASE)
    private val distanceRegex = Regex("(?:in\\s+)?(\\d+([,.]\\d+)?\\s*(?:m|km|ft|mi|yd|yards|miles|meters))\\b", RegexOption.IGNORE_CASE)
    private val arrivalKeywords by lazy { context.resources.getStringArray(R.array.nav_arrival_keywords).toList() }

    fun translate(
        sbn: StatusBarNotification,
        picKey: String,
        config: IslandConfig,
        leftLayout: NavContent,
        rightLayout: NavContent,
        theme: HyperTheme?
    ): HyperIslandData {

        // 1. Resolve Theme Colors (Apple Navigation Green #30D158 fallback)
        val highlightColor = theme?.global?.highlightColor
            ?: resolveColor(theme, sbn.packageName, "#30D158")
        val themeProgressBarColor = theme?.defaultNavigation?.progressBarColor
            ?: highlightColor

        // 2. Resolve Custom Icons
        val navStartBitmap = getThemeBitmap(theme, "nav_start")
        val navEndBitmap = getThemeBitmap(theme, "nav_end")

        // 3. Parse Notification Content
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.replace("\n", " ")?.trim() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.replace("\n", " ")?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.replace("\n", " ")?.trim() ?: ""
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.replace("\n", " ")?.trim() ?: ""

        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val current = extras.getInt(Notification.EXTRA_PROGRESS, 0)
        val hasProgress = max > 0
        val percent = if (hasProgress) ((current.toFloat() / max.toFloat()) * 100).toInt() else 0

        var instruction = ""
        var distance = ""
        var eta = ""

        fun isTimeInfo(s: String): Boolean = timeRegex.containsMatchIn(s) || arrivalKeywords.any { s.contains(it, true) }
        fun isDistanceInfo(s: String): Boolean = distanceRegex.containsMatchIn(s)

        // A. Extract ETA / Time Info
        if (isTimeInfo(subText)) {
            eta = subText
        } else if (isTimeInfo(text) && !isDistanceInfo(text)) {
            eta = text
        }

        // B. Extract Distance & Instruction intelligently across Google Maps, Waze, etc.
        val fields = listOf(bigText, title, text).filter { it.isNotEmpty() }
        val distanceField = fields.firstOrNull { isDistanceInfo(it) }

        if (distanceField != null) {
            val match = distanceRegex.find(distanceField)
            if (match != null) {
                distance = match.groups[1]?.value ?: match.value
                val remaining = distanceField.replace(match.value, "").trim { it == '·' || it == '-' || it == ',' || it.isWhitespace() }
                if (remaining.isNotEmpty()) {
                    instruction = remaining
                }
            }
        }

        if (instruction.isEmpty()) {
            val nonDistanceField = fields.firstOrNull { it != distanceField && !isTimeInfo(it) }
            instruction = nonDistanceField ?: title.ifEmpty { text }
        }

        instruction = instruction.removePrefix("in ").removePrefix("In ").trim { it == '·' || it == '-' || it == ',' || it.isWhitespace() }
        if (instruction.isEmpty()) instruction = context.getString(R.string.maps_title)

        // 4. Build Notification
        val builder = HyperIslandNotification.Builder(context, "bridge_${sbn.packageName}", instruction)
        builder.setEnableFloat(config.isFloat ?: false)
        builder.setShowNotification(config.isShowShade ?: true)
        builder.setIslandFirstFloat(config.isFloat ?: false)

        val hiddenKey = "hidden_pixel"
        val navStartKey = "nav_start_icon"
        val navEndKey = "nav_end_icon"

        // Add Images
        builder.addPicture(resolveIcon(sbn, picKey))
        builder.addPicture(getTransparentPicture(hiddenKey))

        if (navStartBitmap != null) {
            builder.addPicture(HyperPicture(navStartKey, navStartBitmap))
        } else {
            builder.addPicture(getColoredPicture(navStartKey, R.drawable.ic_nav_start, themeProgressBarColor))
        }

        if (navEndBitmap != null) {
            builder.addPicture(HyperPicture(navEndKey, navEndBitmap))
        } else {
            builder.addPicture(getColoredPicture(navEndKey, R.drawable.ic_nav_end, themeProgressBarColor))
        }

        // 5. Actions (Important: Nav needs Text Buttons like "Exit")
        val rawActions = sbn.notification.actions ?: emptyArray()
        val actionKeys = mutableListOf<String>()

        rawActions.forEachIndexed { index, action ->
            val uniqueKey = "act_${sbn.key.hashCode()}_$index"

            val hyperAction = HyperAction(
                key = uniqueKey,
                title = action.title?.toString() ?: "",
                icon = null, // Navigation usually works better with text-only pills in the shade
                pendingIntent = action.actionIntent,
                actionIntentType = 1,
                actionBgColor = null, // Transparent/Default
                titleColor = "#FFFFFF"
            )

            builder.addAction(hyperAction)
            actionKeys.add(uniqueKey)
        }

        // 6. Shade Layout
        val shadeContent = listOf(distance, eta).filter { it.isNotEmpty() }.joinToString(" • ")

        builder.setBaseInfo(
            type = 1, // Standard Template
            title = instruction,
            content = shadeContent,
            pictureKey = picKey,
            actionKeys = actionKeys
        )

        // 7. Progress Bar
        if (hasProgress) {
            builder.setProgressBar(
                progress = percent,
                color = themeProgressBarColor,
                picForwardKey = navStartKey,
                picEndKey = navEndKey
            )
        }

        // 8. Island Layout (Dynamic from App Preference / Global, Apple-styled)
        fun getTextInfo(type: NavContent): TextInfo {
            return when (type) {
                NavContent.INSTRUCTION -> TextInfo(instruction, null)
                NavContent.DISTANCE -> TextInfo(distance.ifEmpty { instruction }, null)
                NavContent.ETA -> TextInfo(eta.ifEmpty { distance }, null)
                NavContent.DISTANCE_ETA -> {
                    if (distance.isNotEmpty() && eta.isNotEmpty()) {
                        TextInfo(distance, eta)
                    } else if (distance.isNotEmpty()) {
                        TextInfo(distance, instruction)
                    } else {
                        TextInfo(instruction, eta)
                    }
                }
                NavContent.NONE -> TextInfo("", "")
            }
        }

        builder.setBigIslandInfo(
            left = ImageTextInfoLeft(1, PicInfo(1, picKey), getTextInfo(leftLayout)),
            right = ImageTextInfoRight(2, PicInfo(1, hiddenKey), getTextInfo(rightLayout))
        )

        builder.setSmallIsland(picKey)
        builder.setIslandConfig(
            timeout = 86_400_000,
            dismissible = false,
            highlightColor = highlightColor,
            expandedTimeMs = config.floatTimeoutMs
        )

        return HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())
    }
}