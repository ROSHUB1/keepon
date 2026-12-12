package com.keepon.keepon

import android.Manifest
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Full-screen alarm shown over the lock screen while the alarm rings.
 *
 *  - Shows the face photo (when "Take a photo" is on and a face is found) with a text over it.
 *  - Back, volume keys and the menu key do nothing; the siren volume is re-applied on every key.
 *  - If Home is pressed it comes back at once (best effort: Android may refuse a background launch,
 *    in which case ProtectionService re-posts the full-screen notification every 6 s).
 *  - With device-owner / lock-task permission it also pins the screen; otherwise it hides the system bars.
 *  - Owner exit: tap the status line 3 times within 1.5 s, then confirm the phone's PIN/pattern.
 */
class ThiefScreenActivity : ComponentActivity() {

    private lateinit var faceView: ImageView
    private lateinit var placeholder: TextView
    private lateinit var tagline: TextView
    private lateinit var status: TextView
    private lateinit var border: View

    private val handler = Handler(Looper.getMainLooper())
    private var pulse: Runnable? = null
    private var watch: Runnable? = null
    private var faceBitmap: Bitmap? = null
    private var photoEnabled = false
    private var round = 0
    private var stopped = false
    private var createdAt = 0L

    private var taps = 0
    private var lastTapAt = 0L

    companion object {
        private const val TAG = "KEEPON_THIEF"
        private const val REQ_OWNER_UNLOCK = 9001
        private const val MAX_ROUNDS = 3
        private const val ROUND_GAP_MS = 6_000L
        private const val TAP_WINDOW_MS = 1500L

        @Volatile
        var isVisible = false

        fun intent(ctx: Context): Intent = Intent(ctx, ThiefScreenActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )

        /** Tries a direct launch. Android 10+ often blocks this from the background; the notification covers that. */
        fun launch(ctx: Context) {
            try {
                ctx.startActivity(intent(ctx))
            } catch (e: Exception) {
                Log.w(TAG, "launch failed: ${e.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (AlarmPlayer.stoppedByOwner || !AlarmPlayer.ringing) {
            finish()
            return
        }
        createdAt = System.currentTimeMillis()
        configureWindow()
        setContentView(R.layout.activity_thief)
        faceView = findViewById(R.id.thief_face)
        placeholder = findViewById(R.id.thief_face_placeholder)
        tagline = findViewById(R.id.thief_tagline)
        status = findViewById(R.id.thief_status)
        border = findViewById(R.id.thief_border)
        status.setOnClickListener { onStatusTapped() }

        val cfg = ProtectionService.parse(Store.prefs(this).getString("config", null))
        tagline.text = if (cfg?.trackLocation == true)
            "This phone is protected.\nYour photo and location are being recorded."
        else
            "This phone is protected.\nYour photo is being recorded."
        photoEnabled = cfg?.intruderPhoto == true &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        placeholder.text = if (photoEnabled) "CAPTURING" else "KEEPON"

        configureLockTask()
        startVisuals()
        refreshStatus()
        if (photoEnabled) startCapture()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        refreshStatus()
    }

    override fun onStart() {
        super.onStart()
        isVisible = true
    }

    override fun onResume() {
        super.onResume()
        if (AlarmPlayer.stoppedByOwner) finish()
    }

    override fun onStop() {
        isVisible = false
        super.onStop()
    }

    override fun onDestroy() {
        stopped = true
        pulse?.let { handler.removeCallbacks(it) }
        watch?.let { handler.removeCallbacks(it) }
        handler.removeCallbacksAndMessages(null)
        try { stopLockTask() } catch (_: Exception) {}
        super.onDestroy()
    }

    // ---------- window ----------

    private fun configureWindow() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        // FLAG_SECURE: no screenshots or screen recording of this screen.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun configureLockTask() {
        try {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (dpm.isLockTaskPermitted(packageName)) {
                startLockTask()
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "lock task unavailable: ${e.message}")
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    // ---------- visuals ----------

    private fun startVisuals() {
        border.startAnimation(AlphaAnimation(1f, 0.25f).apply {
            duration = 550
            repeatMode = Animation.REVERSE
            repeatCount = Animation.INFINITE
        })
        val colors = intArrayOf(Color.WHITE, Color.parseColor("#FFB3B3"), Color.parseColor("#FF6666"), Color.parseColor("#FFB3B3"))
        var i = 0
        val p = object : Runnable {
            override fun run() {
                if (stopped) return
                tagline.setTextColor(colors[i++ % colors.size])
                handler.postDelayed(this, 350)
            }
        }
        pulse = p
        handler.post(p)

        // Close when the siren has stopped (owner stop, or the siren timer ran out).
        val w = object : Runnable {
            override fun run() {
                if (stopped) return
                if (AlarmPlayer.stoppedByOwner || (!AlarmPlayer.ringing && System.currentTimeMillis() - createdAt > 3_000L)) {
                    finish()
                    return
                }
                handler.postDelayed(this, 1_000L)
            }
        }
        watch = w
        handler.postDelayed(w, 1_000L)
    }

    private fun refreshStatus() {
        status.text = when {
            !photoEnabled -> "KEEPON · ALARM ACTIVE"
            faceBitmap != null -> "KEEPON · ALARM ACTIVE · PHOTO SAVED"
            round >= MAX_ROUNDS -> "KEEPON · ALARM ACTIVE · NO FACE SEEN"
            else -> "KEEPON · ALARM ACTIVE · LOOKING FOR A FACE"
        }
    }

    // ---------- photo ----------

    private fun startCapture() {
        if (stopped || faceBitmap != null || round >= MAX_ROUNDS) return
        round++
        refreshStatus()
        FaceCapture.capture(this, this) { bmp ->
            if (stopped || isFinishing) return@capture
            if (bmp != null) {
                faceBitmap = bmp
                faceView.setImageBitmap(bmp)
                faceView.visibility = View.VISIBLE
                placeholder.visibility = View.GONE
                val saved = VaultStore.save(applicationContext, bmp, "thief_${System.currentTimeMillis()}")
                EventStore.add(
                    applicationContext, "tamperDetected", "critical",
                    "A photo of the person holding the phone was taken.",
                    "Front camera and on-device face detection",
                    true, if (saved) "Photo saved in Recovery" else "Photo shown but could not be saved"
                )
            } else if (round < MAX_ROUNDS) {
                handler.postDelayed({ startCapture() }, ROUND_GAP_MS)
            }
            refreshStatus()
        }
    }

    // ---------- input guards ----------

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_MUTE, KeyEvent.KEYCODE_MENU -> {
                AlarmPlayer.reassert()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Blocked on purpose while the alarm rings")
    override fun onBackPressed() {
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (stopped) return
        handler.postDelayed({
            if (!stopped && AlarmPlayer.ringing && !AlarmPlayer.stoppedByOwner) launch(applicationContext)
        }, 350L)
    }

    // ---------- owner exit ----------

    private fun onStatusTapped() {
        val now = System.currentTimeMillis()
        if (now - lastTapAt > TAP_WINDOW_MS) taps = 0
        taps++
        lastTapAt = now
        if (taps < 3) return
        taps = 0
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isDeviceSecure) {
            val i = km.createConfirmDeviceCredentialIntent("KEEPON", "Confirm your PIN or pattern to stop the alarm.")
            if (i != null) {
                @Suppress("DEPRECATION")
                startActivityForResult(i, REQ_OWNER_UNLOCK)
                return
            }
        }
        // No screen lock is set, so there is nothing to confirm.
        ownerStop("Owner stopped the alarm (no screen lock set)")
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_OWNER_UNLOCK) return
        if (resultCode == RESULT_OK) {
            ownerStop("Owner confirmed the screen lock on the alarm screen")
        } else {
            EventStore.add(
                applicationContext, "pinFailed", "attention",
                "An unlock attempt on the alarm screen was rejected.", "Wrong PIN or pattern", false, "Recorded"
            )
            AlarmPlayer.reassert()
        }
    }

    private fun ownerStop(reason: String) {
        stopped = true
        AlarmPlayer.stop(applicationContext, reason)
        try { stopLockTask() } catch (_: Exception) {}
        finish()
    }
}
