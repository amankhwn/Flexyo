package com.musheer360.swiftslate.flexyo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            ChatStore.init(context.applicationContext)
            if (FloatingBubbleService.isEnabled(context)) {
                FloatingBubbleService.start(context)
            }
        } catch (_: Exception) {}
    }
}
