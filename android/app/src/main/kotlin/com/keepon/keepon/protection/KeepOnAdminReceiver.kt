package com.keepon.keepon

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/** Device admin entry point. KEEPON only asks for the "lock screen" policy. */
class KeepOnAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        EventStore.add(
            context, "permissionUnavailable", "info",
            "Device admin was turned on. KEEPON can now lock the phone when an alarm triggers.",
            "Policy: lock screen only", false, "Lock available"
        )
    }

    /** Shown by Android when someone tries to turn device admin off. */
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence? =
        if (Store.prefs(context).getBoolean("armed", false))
            "KEEPON protection is on. Turning off device admin will sound the alarm. Turn protection off in KEEPON first."
        else null

    override fun onDisabled(context: Context, intent: Intent) {
        val prefs = Store.prefs(context)
        val byOwner = System.currentTimeMillis() < prefs.getLong("admin_removal_ok_until", 0L)
        if (!byOwner && prefs.getBoolean("armed", false)) {
            EventStore.add(
                context, "tamperDetected", "critical",
                "Device admin was turned off while protection was on.",
                "Turned off in Android settings", false, "Raising alarm"
            )
            ProtectionService.raiseAlarm(
                context, "tamperDetected",
                "Someone turned off KEEPON device admin.", "Device admin removed while armed"
            )
            return
        }
        EventStore.add(
            context, "permissionUnavailable", "attention",
            "Device admin was turned off. KEEPON can no longer lock the phone.",
            "Turned off by the owner", false, "Lock unavailable"
        )
    }

    // Wrong lock-screen codes (needs the watch-login policy declared in device_admin.xml)
    override fun onPasswordFailed(context: Context, intent: Intent) {
        super.onPasswordFailed(context, intent)
        val prefs = Store.prefs(context)
        val now = System.currentTimeMillis()

        val lastAt = prefs.getLong("pin_last_fail_at", 0L)
        if (now - lastAt > 10 * 60_000L) prefs.edit().putInt("pin_fail_count", 0).apply()
        val local = prefs.getInt("pin_fail_count", 0) + 1
        val system = try {
            (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).currentFailedPasswordAttempts
        } catch (e: Exception) {
            0
        }
        val count = maxOf(local, system)
        prefs.edit().putInt("pin_fail_count", count).putLong("pin_last_fail_at", now).apply()

        EventStore.add(
            context, "pinFailed", "attention", "Wrong lock-screen code entered.",
            "Attempt $count in current window", false, "Recorded"
        )
        if (count >= 3 && prefs.getBoolean("armed", false)) {
            ProtectionService.raiseAlarm(
                context, "pinFailed", "Three wrong lock-screen attempts.", "Threshold reached"
            )
        }
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        super.onPasswordSucceeded(context, intent)
        Store.prefs(context).edit().putInt("pin_fail_count", 0).apply()
    }
}

object AdminLock {
    fun component(ctx: Context) = ComponentName(ctx, KeepOnAdminReceiver::class.java)

    private fun dpm(ctx: Context) = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun isActive(ctx: Context): Boolean = try {
        dpm(ctx).isAdminActive(component(ctx))
    } catch (e: Exception) {
        false
    }

    /** Locks the screen. Returns false when device admin is not enabled. */
    fun lock(ctx: Context): Boolean {
        if (!isActive(ctx)) return false
        return try {
            dpm(ctx).lockNow()
            true
        } catch (e: SecurityException) {
            false
        }
    }

    /** The owner removes KEEPON's admin rights (needed before uninstalling). */
    fun remove(ctx: Context) {
        // Tell onDisabled this was the owner, so it does not sound the alarm.
        Store.prefs(ctx).edit().putLong("admin_removal_ok_until", System.currentTimeMillis() + 15_000L).apply()
        try {
            dpm(ctx).removeActiveAdmin(component(ctx))
        } catch (_: Exception) {
        }
    }
}
