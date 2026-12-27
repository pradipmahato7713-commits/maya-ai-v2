package com.maya.ai.reminder

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.maya.ai.data.PrefsManager
import com.maya.ai.data.ReminderItem
import java.util.Calendar

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> scheduleAll(context, PrefsManager(context))

            ACTION_REMINDER -> {
                val reminderId = intent.getIntExtra(EXTRA_REMINDER_ID, -1)
                val prefs = PrefsManager(context)
                val reminder = prefs.getReminders().firstOrNull { it.id == reminderId }
                if (reminder != null && reminder.enabled && prefs.personalCareEnabled) {
                    showReminder(context, reminder)
                    scheduleOne(context, reminder)
                }
            }
        }
    }

    companion object {
        const val ACTION_REMINDER = "com.maya.ai.ACTION_REMINDER"
        private const val EXTRA_REMINDER_ID = "reminder_id"
        private const val CHANNEL_ID = "maya_reminders"

        fun scheduleAll(context: Context, prefs: PrefsManager) {
            if (!prefs.personalCareEnabled) {
                prefs.getReminders().forEach { cancelOne(context, it.id) }
                return
            }
            prefs.getReminders().forEach { reminder ->
                if (reminder.enabled) scheduleOne(context, reminder) else cancelOne(context, reminder.id)
            }
        }

        fun scheduleOne(context: Context, reminder: ReminderItem) {
            val prefs = PrefsManager(context)
            if (!prefs.personalCareEnabled || !reminder.enabled) {
                cancelOne(context, reminder.id)
                return
            }

            val triggerAt = nextTriggerTime(reminder) ?: run {
                cancelOne(context, reminder.id)
                return
            }
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pendingIntent = reminderPendingIntent(context, reminder)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        }

        fun cancelOne(context: Context, id: Int) {
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                id,
                Intent(context, ReminderReceiver::class.java).setAction(ACTION_REMINDER),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }

        private fun reminderPendingIntent(context: Context, reminder: ReminderItem): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                reminder.id,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ACTION_REMINDER)
                    .putExtra(EXTRA_REMINDER_ID, reminder.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun nextTriggerTime(reminder: ReminderItem): Long? {
            val allowedDays = reminder.daysMask
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .filter { it in 1..7 }
                .toSet()
            if (allowedDays.isEmpty()) return null

            val now = Calendar.getInstance()
            return allowedDays.mapNotNull { day ->
                val calendarDay = when (day) {
                    7 -> Calendar.SUNDAY
                    else -> day + 1
                }
                val candidate = Calendar.getInstance().apply {
                    set(Calendar.DAY_OF_WEEK, calendarDay)
                    set(Calendar.HOUR_OF_DAY, reminder.hour)
                    set(Calendar.MINUTE, reminder.minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 7)
                }
                candidate.timeInMillis
            }.minOrNull()
        }

        private fun showReminder(context: Context, reminder: ReminderItem) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            val notificationManager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                notificationManager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "MAYA Reminders", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            notificationManager.notify(
                reminder.id,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle(reminder.title)
                    .setContentText(reminder.message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(reminder.message))
                    .setAutoCancel(true)
                    .build()
            )
        }
    }
}
