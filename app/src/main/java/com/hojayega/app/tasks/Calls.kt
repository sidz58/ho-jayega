package com.hojayega.app.tasks

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.hojayega.app.R
import com.hojayega.app.ui.CallActivity

/** Rings the phone for a call from tomorrow, the way Android lets an app do it: a notification that opens full screen. */
object Calls {
    const val NOTIFICATION = 100_000
    private const val CHANNEL = "calls"

    fun ring(context: Context, taskId: Int) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Calls from tomorrow", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build(),
            )
            enableVibration(true)
        })
        val open = PendingIntent.getActivity(
            context, NOTIFICATION, CallActivity.intent(context, taskId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            NOTIFICATION,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_check)
                .setContentTitle("कल वाला आप is calling").setContentText("Tap to answer")
                .setCategory(Notification.CATEGORY_CALL).setContentIntent(open).setFullScreenIntent(open, true)
                .setAutoCancel(true).setTimeoutAfter(45_000).build(),
        )
    }

    /** For trying it out, and for showing it: rings shortly, so there is time to lock the phone. */
    fun ringSoon(context: Context, seconds: Int) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ ring(app, 0) }, seconds * 1_000L)
    }
}
