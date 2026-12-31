package com.neykoor.files

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

class TaskService : Service() {

    private companion object {
        const val CHANNEL = "tasks"
        const val RUNNING_ID = 1
        const val DONE_ID = 2
        const val CANCEL = "com.neykoor.files.CANCEL"
        const val MAX_AWAKE = 6L * 60 * 60 * 1000
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private val ticker = object : Runnable {
        override fun run() {
            val job = Tasks.job
            if (job == null || job.finished) {
                finish(job)
                return
            }
            manager().notify(RUNNING_ID, running(job))
            handler.postDelayed(this, 700)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager().createNotificationChannel(
            NotificationChannel(CHANNEL, "Operaciones de archivos", NotificationManager.IMPORTANCE_LOW)
        )
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "neykoor:tasks").apply {
            acquire(MAX_AWAKE)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) Tasks.job?.cancelled?.set(true)
        val notification = running(Tasks.job)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(RUNNING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(RUNNING_ID, notification)
        }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Tasks.job?.cancelled?.set(true)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun manager(): NotificationManager =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE
    )

    private fun running(job: Tasks.Job?): Notification {
        val cancel = PendingIntent.getService(
            this,
            1,
            Intent(this, TaskService::class.java).setAction(CANCEL),
            PendingIntent.FLAG_IMMUTABLE
        )
        val progress = job?.progress
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(job?.title ?: "Neykoor Files")
            .setContentText(progress?.current.orEmpty())
            .setSubText(progress?.summary().orEmpty())
            .setProgress(100, progress?.percent() ?: 0, (progress?.total ?: 0L) == 0L)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
            .build()
    }

    private fun finish(job: Tasks.Job?) {
        @Suppress("DEPRECATION")
        stopForeground(true)
        if (job != null) {
            manager().notify(
                DONE_ID,
                Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(job.title)
                    .setContentText(job.error ?: "Listo")
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .build()
            )
        }
        stopSelf()
    }
}
