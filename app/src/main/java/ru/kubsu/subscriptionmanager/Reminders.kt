package ru.kubsu.subscriptionmanager

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.Executors

class SubscriptionsApp : Application() {
    internal val io = Executors.newSingleThreadExecutor()
    internal val network = Executors.newSingleThreadExecutor()
    internal val store by lazy { Store(this, openDatabase(this)) }
    internal val reminders by lazy { Reminders(this, store) }
    internal val rates by lazy { Rates(this, store) }

    override fun onCreate() {
        super.onCreate()
        reminders.createChannel()
    }
}

internal const val subscriptionId = "subscription_id"
private const val paymentDate = "payment_date"
private const val channelId = "upcoming_payments"

internal class Reminders(private val context: Context, private val store: Store) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        notifications.createNotificationChannel(
            NotificationChannel(channelId, "Предстоящие списания", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Одно напоминание накануне каждого списания" }
        )
    }

    fun enabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun alarmIntent(id: Long) = Intent(context, ReminderReceiver::class.java)
        .setData(Uri.parse("subscriptionmanager://reminder/$id"))

    fun schedule(entry: AppDatabase.Subscription, now: ZonedDateTime = ZonedDateTime.now(),
                 handledDate: String = entry.lastNotified) {
        val (date, at) = Domain.reminderFor(LocalDate.parse(entry.billingDate), entry.anchorDay,
            entry.period, handledDate, now)
        val intent = alarmIntent(entry.id).putExtra(subscriptionId, entry.id)
            .putExtra(paymentDate, date.toString())
        val pending = PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    fun cancel(id: Long) {
        PendingIntent.getBroadcast(context, 0, alarmIntent(id),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
            alarms.cancel(it)
            it.cancel()
        }
        dismiss(id)
    }

    fun dismiss(id: Long) {
        notifications.cancel(id.toString(), 1)
    }

    fun fire(id: Long, dateText: String, now: ZonedDateTime = ZonedDateTime.now()) {
        val entry = store.snapshot(now.toLocalDate()).entries.find { it.id == id } ?: return
        val date = LocalDate.parse(dateText)
        if (entry.billingDate == dateText && Domain.canNotify(date, entry.lastNotified, now) && enabled()) {
            val open = Intent(context, MainActivity::class.java)
                .setData(Uri.parse("subscriptionmanager://subscription/$id"))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(subscriptionId, id)
            val action = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val amount = Domain.money(Domain.amount(entry.minorUnits), entry.currency)
            val name = entry.name
            try {
                notifications.notify(id.toString(), 1, Notification.Builder(context, channelId)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("Завтра списание · $name")
                    .setContentText(amount)
                    .setStyle(Notification.BigTextStyle().bigText("$name · $amount"))
                    .setContentIntent(action).setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .build())
                store.markNotified(id, date)
            } catch (_: SecurityException) {
                // Permission may be revoked between checking and posting.
            }
        }
        // An expired or disabled delivery still schedules the following billing cycle.
        if (date.minusDays(1) <= now.toLocalDate() && now.toLocalTime().hour >= 10 &&
            entry.billingDate == dateText) {
            schedule(entry, now, handledDate = dateText)
        } else {
            schedule(entry, now)
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(subscriptionId, 0)
        val date = intent.getStringExtra(paymentDate) ?: return
        if (id <= 0) return
        val pending = goAsync()
        val app = context.applicationContext as SubscriptionsApp
        app.io.execute {
            try {
                app.reminders.fire(id, date)
            } finally {
                pending.finish()
            }
        }
    }
}

class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext as SubscriptionsApp
        app.io.execute {
            try {
                app.store.snapshot().entries.forEach { app.reminders.schedule(it) }
            } finally {
                pending.finish()
            }
        }
    }
}
