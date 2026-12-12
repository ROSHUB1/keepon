package com.keepon.keepon

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Watchdog: an exact AlarmManager tick every 30 s while armed.
 *
 * ProtectionService lives in this app's process, so a process that has just been created
 * to deliver this broadcast has no running service. The watchdog then restarts it normally
 * (sensors, session and alarm are restored from device-protected storage). Android kills
 * background processes all the time, so this never sounds an alarm by itself; it only
 * records an event. Real tamper signals are handled elsewhere: device admin disabled,
 * wrong lock-screen codes, SIM removal, airplane mode.
 */
class WatchdogAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val prefs = Store.prefs(ctx)
        if (!prefs.getBoolean("armed", false)) return

        if (!ProtectionService.running) {
            try {
                val i = Intent(ctx, ProtectionService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {
            }
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("watchdog_logged", 0L) > 5 * 60_000L) {
                prefs.edit().putLong("watchdog_logged", now).apply()
                EventStore.add(
                    ctx, "serviceInterrupted", "attention",
                    "The protection service stopped and was restarted.",
                    "Watchdog restart", false, "Protection resumed"
                )
            }
        }
        scheduleNext(ctx)
    }

    companion object {
        private const val REQ = 7741

        private fun pending(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
            ctx, REQ,
            Intent(ctx, WatchdogAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        fun scheduleNext(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pending(ctx)
            val next = System.currentTimeMillis() + 30_000L
            try {
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
                }
            } catch (_: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        }

        fun cancel(ctx: Context) {
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending(ctx))
        }
    }
}
