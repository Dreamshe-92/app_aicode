package com.kimi.shiyandisplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        try {
            context.startActivity(launchIntent)
            Log.i(TAG, "Launch requested after boot")
        } catch (error: RuntimeException) {
            Log.e(TAG, "System rejected the post-boot launch", error)
        }
    }

    private companion object {
        const val TAG = "ShiyanDisplay"
    }
}
