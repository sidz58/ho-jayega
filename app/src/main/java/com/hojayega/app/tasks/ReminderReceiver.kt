package com.hojayega.app.tasks

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.ui.MainActivity
import java.time.LocalDateTime
import java.time.ZoneId

/** Schedules one reminder per dated to-do, plus a daily 9:00 summary. Times are approximate to save battery. */
object Reminders {
    const val EXTRA_TASK = "task"
    private const val DAILY = 0

    fun schedule(context: Context, task: Task) {
        val due = task.dueAt ?: return
        if (!task.done && due.isAfter(LocalDateTime.now())) set(context, task.id, due)
    }

    fun scheduleDaily(context: Context) {
        val nine = LocalDateTime.now().withHour(9).withMinute(0).withSecond(0).withNano(0)
        set(context, DAILY, if (nine.isAfter(LocalDateTime.now())) nine else nine.plusDays(1))
    }

    fun cancel(context: Context, taskId: Int) = context.getSystemService(AlarmManager::class.java).cancel(intent(context, taskId))

    private fun set(context: Context, id: Int, at: LocalDateTime) = context.getSystemService(AlarmManager::class.java)
        .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent(context, id))

    private fun intent(context: Context, id: Int) = PendingIntent.getBroadcast(
        context, id, Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_TASK, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = App.of(context).tasks
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            store.pending().forEach { Reminders.schedule(context, it) }
            Reminders.scheduleDaily(context)
            return
        }
        val id = intent.getIntExtra(Reminders.EXTRA_TASK, 0)
        if (id == 0) {
            Reminders.scheduleDaily(context)
            val today = LocalDateTime.now().toLocalDate().plusDays(1).atStartOfDay()
            val due = store.pending().filter { it.dueAt?.isBefore(today) == true }
            if (due.isNotEmpty()) notify(context, 0, "आपके ${due.size} काम pending हैं", due.joinToString("\n") { it.text })
        } else {
            store.pending().firstOrNull { it.id == id }?.let { notify(context, id, "ये काम pending है", it.text) }
        }
    }

    private fun notify(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            id,
            Notification.Builder(context, "reminders").setSmallIcon(R.drawable.ic_check).setContentTitle(title)
                .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build(),
        )
    }
}
