package com.perchat.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/** Foreground service that keeps PerChat alive in the background and hosts the floating voice bubble. */
class KeepAliveService : Service() {
    companion object {
        @Volatile var instance: KeepAliveService? = null
        /** The bubble is hidden while PerChat itself is on screen. */
        fun bubbleVisible(v: Boolean) { instance?.let { it.wanted = v; it.syncBubble() } }
    }

    private var bubble: View? = null
    private var wanted = true
    private val prefs by lazy { getSharedPreferences("perchat", MODE_PRIVATE) }
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); instance = this }

    override fun onDestroy() { removeBubble(); instance = null; super.onDestroy() }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") {
            prefs.edit().putBoolean("keep_on", false).putBoolean("bubble_on", false).apply()
            removeBubble(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
        }
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel("perchat_keep") == null)
            nm.createNotificationChannel(NotificationChannel("perchat_keep", "Running in background", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, KeepAliveService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val talk = PendingIntent.getActivity(this, 3, Intent(this, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "perchat_keep")
            .setSmallIcon(R.drawable.ic_chat).setContentTitle("PerChat is ready in the background")
            .setContentText("Tap Talk to speak to the AI from anywhere").setOngoing(true).setSilent(true)
            .setContentIntent(open).addAction(0, "Talk", talk).addAction(0, "Stop", stop).build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        syncBubble()
        return START_STICKY
    }

    fun syncBubble() {
        val want = prefs.getBoolean("bubble_on", false) && Settings.canDrawOverlays(this) && wanted
        if (want && bubble == null) addBubble() else if (!want && bubble != null) removeBubble()
    }

    private fun removeBubble() { bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }; bubble = null }

    private fun addBubble() {
        val d = resources.displayMetrics
        val size = (56 * d.density).toInt()
        val v = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF4285F4.toInt(), 0xFF9B72CB.toInt(), 0xFFD96570.toInt())).apply { shape = GradientDrawable.OVAL }
            elevation = 8 * d.density
            val pad = (15 * d.density).toInt()
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_voice); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()); setPadding(pad, pad, pad, pad)
            }, FrameLayout.LayoutParams(-1, -1))
            contentDescription = "Talk to PerChat"
        }
        val lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("bubble_x", d.widthPixels - size - (6 * d.density).toInt())
            y = prefs.getInt("bubble_y", (d.heightPixels * 0.72f).toInt())
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        val slop = 10 * d.density
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - downX) > slop || Math.abs(e.rawY - downY) > slop) moved = true
                    if (moved) {
                        lp.x = (startX + e.rawX - downX).toInt().coerceIn(0, d.widthPixels - size)
                        lp.y = (startY + e.rawY - downY).toInt().coerceIn(0, d.heightPixels - size)
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        lp.x = if (lp.x + size / 2 < d.widthPixels / 2) (6 * d.density).toInt() else d.widthPixels - size - (6 * d.density).toInt()
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
                        prefs.edit().putInt("bubble_x", lp.x).putInt("bubble_y", lp.y).apply()
                    } else {
                        startActivity(Intent(this@KeepAliveService, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                    }
                    true
                }
                else -> false
            }
        }
        try { wm.addView(v, lp); bubble = v } catch (_: Exception) {}
    }
}

/** Helpers for the background-running and special-access settings. */
object Keep {
    fun start(c: Context) {
        try { ContextCompat.startForegroundService(c, Intent(c, KeepAliveService::class.java)) } catch (_: Exception) {}
    }
    fun stop(c: Context) { c.stopService(Intent(c, KeepAliveService::class.java)) }

    /** Runs the service while either "keep running" or the voice bubble is wanted. */
    fun refresh(c: Context) {
        val p = c.getSharedPreferences("perchat", Context.MODE_PRIVATE)
        if (p.getBoolean("keep_on", false) || p.getBoolean("bubble_on", false)) start(c) else stop(c)
    }

    fun canOverlay(c: Context) = Settings.canDrawOverlays(c)
    fun askOverlay(a: AppCompatActivity) = go(a, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${a.packageName}")))

    fun batteryUnrestricted(c: Context) = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)
    fun canWriteSettings(c: Context) = Settings.System.canWrite(c)
    fun notificationsOk(c: Context) = Build.VERSION.SDK_INT < 33 ||
        c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED

    fun accessibilityOn(c: Context): Boolean {
        val enabled = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(c, PerChatAccessibility::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, true) }
    }

    private fun go(a: AppCompatActivity, i: Intent) {
        try { a.startActivity(i) } catch (_: Exception) {
            try { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) } catch (_: Exception) {}
        }
    }

    fun askBattery(a: AppCompatActivity) =
        go(a, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}")))

    fun askWriteSettings(a: AppCompatActivity) =
        go(a, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${a.packageName}")))

    fun openAccessibility(a: AppCompatActivity) = go(a, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    fun openAppDetails(a: AppCompatActivity) =
        go(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))

    /** Opens the "Pause app activity if unused" / hibernation page for this app. */
    fun openHibernation(a: AppCompatActivity) {
        try { go(a, IntentCompat.createManageUnusedAppRestrictionsIntent(a, a.packageName)) } catch (_: Exception) { openAppDetails(a) }
    }
}
