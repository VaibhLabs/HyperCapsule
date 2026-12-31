package com.hypercapsule.app.receiver

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.hypercapsule.app.util.ShizukuManager

class SmartActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SMART_EXEC = "com.hypercapsule.app.ACTION_SMART_EXEC"
        const val EXTRA_KIND = "smart_kind"
        const val EXTRA_PAYLOAD = "smart_payload"
        const val EXTRA_BRIDGE_ID = "smart_bridge_id"
        private const val TAG = "HyperCapsuleSmart"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SMART_EXEC) return
        val kind = intent.getStringExtra(EXTRA_KIND) ?: return
        val payload = intent.getStringExtra(EXTRA_PAYLOAD) ?: return
        val bridgeId = intent.getIntExtra(EXTRA_BRIDGE_ID, -1)

        try {
            when (kind) {
                "COPY_OTP" -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("OTP Code", payload))
                    Toast.makeText(context, "Copied: $payload", Toast.LENGTH_SHORT).show()
                }
                "OPEN_LINK" -> {
                    val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(payload)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(viewIntent)
                }
                "DIAL_NUMBER" -> {
                    val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$payload")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(dialIntent)
                }
                "DIRECTIONS" -> {
                    val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse(payload)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(mapIntent)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to run smart action $kind", e)
        }

        if (kind == "COPY_OTP" && bridgeId != -1) {
            ShizukuManager.cancel(context, bridgeId)
        }
    }
}
