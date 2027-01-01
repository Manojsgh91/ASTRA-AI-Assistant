package com.astra.assistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray

/** Re-registers user-created reminders after Android finishes booting. */
class AstraReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = runCatching { JSONArray(prefs.getString(KEY_ITEMS, "[]")) }
            .getOrElse { JSONArray() }
        val now = System.currentTimeMillis()
        val remaining = JSONArray()
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        for (index in 0 until stored.length()) {
            val item = stored.optJSONObject(index) ?: continue
            val id = item.optInt("id", -1)
            val message = item.optString("message", "").trim()
            val time = item.optLong("time", 0L)
            if (id < 0 || message.isBlank() || time <= now) continue

            val reminderIntent = Intent(context, ReminderReceiver::class.java).apply {
                putExtra(ReminderReceiver.EXTRA_MESSAGE, message)
                putExtra(ReminderReceiver.EXTRA_ID, id)
            }
            val pending = PendingIntent.getBroadcast(
                context, id, reminderIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
            remaining.put(item)
        }
        prefs.edit().putString(KEY_ITEMS, remaining.toString()).apply()
    }

    companion object {
        const val PREFS = "astra_scheduled_reminders"
        const val KEY_ITEMS = "items"
    }
}
