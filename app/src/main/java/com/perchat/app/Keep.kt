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

/** Foreground service whose only job is to keep PerChat (and its Perchance bridge) alive in the background. */
class KeepAliveService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") {
            getSharedPreferences("perchat", MODE_PRIVATE).edit().putBoolean("keep_on", false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
        }
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel("perchat_keep") == null)
            nm.createNotificationChannel(NotificationChannel("perchat_keep", "Running in background", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, KeepAliveService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "perchat_keep")
            .setSmallIcon(R.drawable.ic_chat).setContentTitle("PerChat is ready in the background")
            .setContentText("Keeps reminders, check-ins and replies working").setOngoing(true).setSilent(true)
            .setContentIntent(open).addAction(0, "Stop", stop).build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        return START_STICKY
    }
}

/** Helpers for the background-running and special-access settings. */
object Keep {
    fun start(c: Context) {
        try { ContextCompat.startForegroundService(c, Intent(c, KeepAliveService::class.java)) } catch (_: Exception) {}
    }
    fun stop(c: Context) { c.stopService(Intent(c, KeepAliveService::class.java)) }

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
