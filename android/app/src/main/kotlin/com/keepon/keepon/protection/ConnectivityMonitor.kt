package com.keepon.keepon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Fires when the phone has no active network for N consecutive polls, or when airplane mode
 * turns on. Alarm fires from ProtectionService's trigger path, not from here.
 */
class ConnectivityMonitor(
    private val ctx: Context,
    private val onDrop: (reason: String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var missStreak = 0
    private var reported = false
    private var running = false

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            if (Build.VERSION.SDK_INT >= 23) {
                if (cm.activeNetwork == null) {
                    missStreak++
                    // 4 x 5 s = 20 s offline, reported once per outage.
                    if (missStreak >= 4 && !reported) {
                        reported = true
                        onDrop("No active network for 20 s")
                    }
                } else {
                    missStreak = 0
                    reported = false
                }
            }
            handler.postDelayed(this, 5_000L)
        }
    }

    private val airplane = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_AIRPLANE_MODE_CHANGED) return
            val on = intent.getBooleanExtra("state", false)
            if (on) onDrop("Airplane mode turned on")
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(poll)
        val f = IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(airplane, f, Context.RECEIVER_EXPORTED)
        else ctx.registerReceiver(airplane, f)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(poll)
        try { ctx.unregisterReceiver(airplane) } catch (_: Exception) {}
    }
}
