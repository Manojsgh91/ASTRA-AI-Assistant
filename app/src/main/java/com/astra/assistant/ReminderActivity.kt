package com.astra.assistant

import android.Manifest
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.text.DateFormat
import java.util.Calendar
import java.util.Locale

class ReminderActivity : ComponentActivity() {
    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)

        val calendar = Calendar.getInstance().apply { add(Calendar.MINUTE, 5); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        setContent {
            var reminderText by remember { mutableStateOf("") }
            var selectedTime by remember { mutableStateOf(calendar.timeInMillis) }
            val formattedTime = remember(selectedTime) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
                    .format(selectedTime)
            }
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("ASTRA reminders", style = MaterialTheme.typography.headlineMedium)
                        Text("Create a notification reminder on this phone.")
                        OutlinedTextField(
                            value = reminderText,
                            onValueChange = { reminderText = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("What should ASTRA remind you about?") },
                            minLines = 2
                        )
                        Text("Reminder time: $formattedTime")
                        Button(onClick = {
                            val current = Calendar.getInstance().apply { timeInMillis = selectedTime }
                            DatePickerDialog(
                                this@ReminderActivity,
                                { _, year, month, day ->
                                    current.set(Calendar.YEAR, year)
                                    current.set(Calendar.MONTH, month)
                                    current.set(Calendar.DAY_OF_MONTH, day)
                                    TimePickerDialog(
                                        this@ReminderActivity,
                                        { _, hour, minute ->
                                            current.set(Calendar.HOUR_OF_DAY, hour)
                                            current.set(Calendar.MINUTE, minute)
                                            current.set(Calendar.SECOND, 0)
                                            current.set(Calendar.MILLISECOND, 0)
                                            selectedTime = current.timeInMillis
                                        },
                                        current.get(Calendar.HOUR_OF_DAY),
                                        current.get(Calendar.MINUTE),
                                        android.text.format.DateFormat.is24HourFormat(this@ReminderActivity)
                                    ).show()
                                },
                                current.get(Calendar.YEAR),
                                current.get(Calendar.MONTH),
                                current.get(Calendar.DAY_OF_MONTH)
                            ).apply { datePicker.minDate = System.currentTimeMillis() }.show()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Choose date and time") }
                        Button(
                            onClick = { scheduleReminder(reminderText.trim(), selectedTime) },
                            enabled = reminderText.isNotBlank() && selectedTime > System.currentTimeMillis(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Save reminder") }
                        Text(
                            "Android may deliver inexact alarms a little later to save battery. Allow ASTRA notifications when asked.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    private fun scheduleReminder(message: String, time: Long) {
        if (message.isBlank() || time <= System.currentTimeMillis()) {
            Toast.makeText(this, "Choose a message and a future time.", Toast.LENGTH_SHORT).show()
            return
        }
        val id = (System.currentTimeMillis() and 0x7fffffff).toInt()
        val intent = Intent(this, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_MESSAGE, message)
            putExtra(ReminderReceiver.EXTRA_ID, id)
        }
        val pending = PendingIntent.getBroadcast(
            this, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = getSystemService(ALARM_SERVICE) as AlarmManager
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
        val store = getSharedPreferences(AstraReminderBootReceiver.PREFS, MODE_PRIVATE)
        val reminders = org.json.JSONArray(store.getString(AstraReminderBootReceiver.KEY_ITEMS, "[]"))
        reminders.put(org.json.JSONObject().put("id", id).put("message", message).put("time", time))
        store.edit().putString(AstraReminderBootReceiver.KEY_ITEMS, reminders.toString()).apply()
        Toast.makeText(this, "Reminder saved on this phone.", Toast.LENGTH_LONG).show()
        finish()
    }
}
