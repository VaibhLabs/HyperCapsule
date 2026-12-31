package com.hypercapsule.app.service.translators

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import com.hypercapsule.app.R
import com.hypercapsule.app.data.theme.ThemeRepository
import com.hypercapsule.app.models.HyperIslandData
import com.hypercapsule.app.models.IslandConfig
import com.hypercapsule.app.models.theme.HyperTheme
import com.hypercapsule.app.util.DetectedSmartAction
import io.github.d4viddf.hyperisland_kit.HyperAction
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoRight
import io.github.d4viddf.hyperisland_kit.models.PicInfo
import io.github.d4viddf.hyperisland_kit.models.TextInfo

class StandardTranslator(
    context: Context,
    repo: ThemeRepository
) : BaseTranslator(context, repo) {

    fun translate(
        sbn: StatusBarNotification,
        title: String,
        text: String,
        picKey: String,
        config: IslandConfig,
        theme: HyperTheme?,
        smartActions: List<DetectedSmartAction> = emptyList(),
        bridgeId: Int = sbn.key.hashCode()
    ): HyperIslandData {
        val extras = sbn.notification.extras
        val template = extras.getString(Notification.EXTRA_TEMPLATE) ?: ""
        val subText = extras.getString(Notification.EXTRA_SUB_TEXT) ?: ""

        val isMedia = template.contains("MediaStyle")
        val isCall = sbn.notification.category == Notification.CATEGORY_CALL

        val displayContent = when {
            isMedia -> context.getString(R.string.status_now_playing)
            isCall && subText.isNotEmpty() -> "$text • $subText"
            subText.isNotEmpty() -> if (text.isNotEmpty()) "$text • $subText" else subText
            else -> text
        }

        val highlightColor = resolveColor(theme, sbn.packageName, "#FFFFFF")

        val builder = HyperIslandNotification.Builder(context, "bridge_${sbn.packageName}", title)

        // --- CONFIGURATION ---
        builder.setEnableFloat(config.isFloat ?: false)
        builder.setIslandConfig(
            timeout = config.timeoutMs,
            dismissible = false,
            highlightColor = highlightColor,
            expandedTimeMs = config.floatTimeoutMs
        )
        builder.setShowNotification(config.isShowShade ?: false)
        builder.setReopen(true)
        builder.setIslandFirstFloat(config.isFloat ?: false)

        val hiddenKey = "hidden_pixel"
        builder.addPicture(resolveIcon(sbn, picKey))
        builder.addPicture(getTransparentPicture(hiddenKey))

        val bridgeActions = extractBridgeActions(
            sbn = sbn,
            config = config,
            theme = theme
        )

        // Base Info (Shade)
        builder.setBaseInfo(
            type = 2,
            title = title,
            content = displayContent
        )
        builder.setIconTextInfo(
            picKey= picKey,
            title = title,
            content = displayContent
        )

        // Island Layout
        if (isMedia) {
            builder.setBigIslandInfo(left = ImageTextInfoLeft(1, PicInfo(1, picKey), TextInfo("", "")))
        } else {
            builder.setBigIslandInfo(
                left = ImageTextInfoLeft(1, PicInfo(1, picKey), TextInfo("", "")),
                right = ImageTextInfoRight(1, PicInfo(1, hiddenKey), TextInfo(title, displayContent))
            )
        }

        builder.setSmallIsland(picKey)

        // Add Actions (Smart Actions first so OTP Copy is always instant)
        val combinedActions = mutableListOf<HyperAction>()
        if (smartActions.isNotEmpty()) {
            combinedActions.addAll(buildSmartBridgeActions(sbn.key, bridgeId, smartActions))
        }
        if (bridgeActions.isNotEmpty()) {
            combinedActions.addAll(
                bridgeActions.map { it.action }.map { original ->
                    HyperAction(
                        key = original.key,
                        title = original.title,
                        icon = original.icon,
                        pendingIntent = original.pendingIntent,
                        actionIntentType = original.actionIntentType,
                        actionBgColor = null,
                        titleColor = "#FFFFFF"
                    )
                }
            )
            bridgeActions.forEach {
                it.actionImage?.let { pic -> builder.addPicture(pic) }
            }
        }
        if (combinedActions.isNotEmpty()) {
            val textActions = combinedActions.take(3).toTypedArray()
            builder.setTextButtons(*textActions)
            textActions.forEach { builder.addHiddenAction(it) }
        }


        return HyperIslandData(builder.buildResourceBundle(), builder.buildJsonParam())
    }
}