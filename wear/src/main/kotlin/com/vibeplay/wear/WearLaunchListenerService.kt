package com.vibeplay.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.vibeplay.core.sync.WearSyncPaths

/**
 * Listens for phone-initiated `/vibeplay/launch_wear` messages and brings [WearMainActivity]
 * to the foreground (with a high-priority tap-to-open notification fallback when Wear OS
 * restricts background activity launches).
 */
class WearLaunchListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearSyncPaths.LAUNCH_WEAR) return

        val launchIntent = Intent(this, WearMainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
        }

        val launched = runCatching {
            startActivity(launchIntent)
            true
        }.getOrDefault(false)

        if (!launched) {
            postLaunchNotification(launchIntent)
        }
    }

    private fun postLaunchNotification(launchIntent: Intent) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channelId = CHANNEL_ID
        val channel = NotificationChannel(
            channelId,
            getString(R.string.wear_app_name),
            NotificationManager.IMPORTANCE_HIGH,
        )
        manager.createNotificationChannel(channel)

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.wear_app_name))
            .setContentText(getString(R.string.wear_auto_launch_notif_text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL_ID = "vibeplay_wear_launch"
        private const val NOTIFICATION_ID = 4201
    }
}
