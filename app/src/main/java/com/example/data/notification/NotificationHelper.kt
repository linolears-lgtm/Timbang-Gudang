package com.example.data.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.LanAlert

/**
 * Centralized notification channel registry and high-priority full-screen alert dispatcher.
 * All urgent notification channels MUST be registered here with IMPORTANCE_HIGH + setBypassDnd(true).
 */
object NotificationHelper {

    private const val TAG = "NotificationHelper"
    const val CHANNEL_FCM_CALLING_CARD = "timbang_calling_card_channel"
    const val CHANNEL_LAN_ALERT = "timbang_gudang_lan_alert"
    const val LAN_ALERT_NOTIFICATION_ID = 7701
    private const val WAKE_LOCK_TAG = "TimbangGudang:WakeLockCallingCard"

    private val URGENT_VIBRATION_PATTERN = longArrayOf(0, 500, 250, 500, 250, 1000)

    data class UrgentChannelSpec(
        val id: String,
        val nameRes: Int,
        val descriptionRes: Int
    )

    val registeredUrgentChannels: List<UrgentChannelSpec> = listOf(
        UrgentChannelSpec(
            id = CHANNEL_FCM_CALLING_CARD,
            nameRes = R.string.fcm_channel_name,
            descriptionRes = R.string.fcm_channel_desc
        ),
        UrgentChannelSpec(
            id = CHANNEL_LAN_ALERT,
            nameRes = R.string.alert_channel_name,
            descriptionRes = R.string.alert_channel_desc
        )
    )

    /** Ensures every urgent channel is registered with IMPORTANCE_HIGH and setBypassDnd(true). */
    fun ensureAllChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        registeredUrgentChannels.forEach { spec ->
            if (nm.getNotificationChannel(spec.id) == null) {
                val channel = NotificationChannel(
                    spec.id,
                    context.getString(spec.nameRes),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(spec.descriptionRes)
                    enableVibration(true)
                    vibrationPattern = URGENT_VIBRATION_PATTERN
                    setBypassDnd(true)
                    lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                    setSound(alarmUri, audioAttrs)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun isDndBypassGranted(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    /** Acquires a temporary wake lock to light up the screen when an urgent FCM alert arrives on lockscreen. */
    @Suppress("DEPRECATION")
    fun acquireWakeLock(context: Context, timeoutMs: Long = 15_000L) {
        try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wakeLock = powerManager?.newWakeLock(
                PowerManager.FULL_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                WAKE_LOCK_TAG
            )
            wakeLock?.acquire(timeoutMs)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to acquire WakeLock for calling card", e)
        }
    }

    fun showFcmCallingCardNotification(
        context: Context,
        title: String,
        body: String,
        alertId: String
    ) {
        ensureAllChannels(context)
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("fcm_alert_id", alertId)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                alertId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_FCM_CALLING_CARD)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setFullScreenIntent(pendingIntent, true)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setOngoing(true)

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(alertId.hashCode(), builder.build())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post FCM calling card notification: ${e.message}")
        }
    }

    fun showLanInterruptNotification(context: Context, alert: LanAlert) {
        ensureAllChannels(context)
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("lan_alert_id", alert.id)
                putExtra("lan_alert_message", alert.message)
                putExtra("lan_alert_sender", alert.senderName)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                LAN_ALERT_NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = if (alert.isOrderInvoice) {
                "ORDER / NOTA BARU • ${alert.senderName}"
            } else {
                "PANGGILAN ADMIN • ${alert.senderName}"
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_LAN_ALERT)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(alert.message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setFullScreenIntent(pendingIntent, true)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(LAN_ALERT_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post LAN interrupt notification: ${e.message}")
        }
    }

    fun cancelLanInterruptNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(LAN_ALERT_NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }
}
