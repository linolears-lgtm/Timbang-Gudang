package com.example.data.fcm

import android.util.Log
import com.example.data.notification.NotificationHelper
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

private const val TAG = "TimbangFcmService"

class TimbangFcmService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "New FCM registration token received (len=${token.length})")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        Log.d(TAG, "FCM message received from: ${message.from}")

        val data = message.data
        val title = data["title"] ?: message.notification?.title ?: "ORDER / NOTA BARU DARI ADMIN"
        val body = data["body"] ?: message.notification?.body ?: "Peringatan layar penting dari gudang"
        val alertId = data["alertId"] ?: "al_fcm_${System.currentTimeMillis()}"

        // Wake CPU + screen briefly so lockscreen full-screen calling card shows immediately
        NotificationHelper.acquireWakeLock(applicationContext)

        // Dispatch through centralized IMPORTANCE_HIGH + Bypass DND channel
        NotificationHelper.showFcmCallingCardNotification(
            context = applicationContext,
            title = title,
            body = body,
            alertId = alertId
        )
    }
}
