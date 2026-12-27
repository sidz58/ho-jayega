package com.hojayega.app.tasks

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.hojayega.app.R
import com.hojayega.app.ui.CallActivity

/** Rings the phone for a call from Future You, the way Android lets an app do it: a notification that opens full screen. */
object Calls {
    const val NOTIFICATION = 100_000
    private const val CHANNEL = "future_calls"

    /** The app's own ringtone. */
    fun ringtone(context: Context): Uri = Uri.parse("android.resource://${context.packageName}/raw/future_ring")

    /** How calls are played: as a ringtone, so the ringer volume and Do Not Disturb apply to them. */
    val sound: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()

    /** Why a call would arrive without a sound, or null when it will be heard. */
    fun whyQuiet(context: Context): String? {
        val audio = context.getSystemService(AudioManager::class.java)
        val filter = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        return when {
            filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN ->
                "Do Not Disturb is on, so calls may ring without a sound."
            audio.ringerMode != AudioManager.RINGER_MODE_NORMAL -> "The phone is on silent or vibrate, so calls will not be heard."
            audio.getStreamVolume(AudioManager.STREAM_RING) == 0 -> "The ringtone volume is at zero."
            else -> null
        }
    }

    fun ring(context: Context, taskId: Int) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("calls") // the channel of earlier builds, whose sound cannot be changed
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Calls from Future You", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(ringtone(context), Calls.sound)
            enableVibration(true)
        })
        val open = PendingIntent.getActivity(
            context, NOTIFICATION, CallActivity.intent(context, taskId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            NOTIFICATION,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_phone)
                .setContentTitle("Future You is calling").setContentText("Tap to answer")
                .setCategory(Notification.CATEGORY_CALL).setContentIntent(open).setFullScreenIntent(open, true)
                .setAutoCancel(true).setTimeoutAfter(45_000).build()
                // On an unlocked phone only the banner shows, and it keeps ringing until it is dealt with.
                .apply { flags = flags or Notification.FLAG_INSISTENT },
        )
    }

    /** For trying it out, and for showing it: rings shortly, so there is time to lock the phone. */
    fun ringSoon(context: Context, seconds: Int) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ ring(app, 0) }, seconds * 1_000L)
    }
}
