package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R

/**
 * 24/7 Keep-Alive Foreground Service compatible from Android 7.0 (API 24) through Android 16/17 (API 36+).
 * Continues running cleanly with WakeLock even if optional notification permissions are denied,
 * and auto-recovers via START_STICKY unless explicitly stopped by the user.
 */
class HostForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var manuallyStopped: Boolean = false
    private var lastPort: Int = 8090
    private var lastFileName: String = "Encrypted Sandbox"
    private var lastMaint: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            manuallyStopped = true
            releaseWakeLock()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        manuallyStopped = false
        lastPort = intent?.getIntExtra(EXTRA_PORT, lastPort) ?: lastPort
        lastFileName = intent?.getStringExtra(EXTRA_FILE_NAME) ?: lastFileName
        lastMaint = intent?.getBooleanExtra(EXTRA_MAINTENANCE, lastMaint) ?: lastMaint

        acquireWakeLock()

        val notification = buildNotification(lastPort, lastFileName, lastMaint)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Keep service alive gracefully on Android 7-17 even if notification display is restricted
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!manuallyStopped) {
            scheduleWatchdogRestart()
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun scheduleWatchdogRestart() {
        try {
            val restartIntent = Intent(applicationContext, HostForegroundService::class.java).apply {
                putExtra(EXTRA_PORT, lastPort)
                putExtra(EXTRA_FILE_NAME, lastFileName)
                putExtra(EXTRA_MAINTENANCE, lastMaint)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_ONE_SHOT
            }
            val pendingIntent = PendingIntent.getService(applicationContext, 2408, restartIntent, flags)
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            alarmManager?.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1500L,
                pendingIntent
            )
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "SRTermHost::KeepAlive24x7"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SR TermHost 24/7 Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the encrypted host daemon running 24/7 unless stopped by user."
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(port: Int, fileName: String, maintenance: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getActivity(this, 0, openIntent, piFlags)

        val stopIntent = Intent(this, HostForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(this, 2409, stopIntent, piFlags)

        val statusText = if (maintenance) {
            "Maintenance Mode (HTTP 503) • Operator: SR"
        } else {
            "AI 24/7 Guard on 127.0.0.1:$port • $fileName"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SR TermHost Active 24/7")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_stat_termhost)
            .setContentIntent(pendingIntent)
            .addAction(0, "STOP", stopPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "sr_termhost_24x7"
        private const val NOTIFICATION_ID = 2407
        private const val ACTION_STOP = "com.example.service.ACTION_STOP_HOST"
        private const val EXTRA_PORT = "extra_port"
        private const val EXTRA_FILE_NAME = "extra_file_name"
        private const val EXTRA_MAINTENANCE = "extra_maintenance"

        fun start24x7(context: Context, port: Int, fileName: String, maintenance: Boolean) {
            val intent = Intent(context.applicationContext, HostForegroundService::class.java).apply {
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_MAINTENANCE, maintenance)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            } catch (_: Exception) {
                try {
                    context.applicationContext.startService(intent)
                } catch (_: Exception) {
                }
            }
        }

        fun stop24x7(context: Context) {
            val intent = Intent(context.applicationContext, HostForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.applicationContext.stopService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
