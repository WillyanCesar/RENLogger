package br.redlogger

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

class LoggerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DriveStore(this).schedule()
    }
    internal val logger by lazy { LoggerModel(this) }
}

class RecordingService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = (application as LoggerApplication).logger
        if (intent?.action == STOP) {
            model.disconnect()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            if (!model.state.value.recording) {
                stopSelf()
                return START_NOT_STICKY
            }
            val notifications = getSystemService(NotificationManager::class.java)
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Gravação de telemetria",
                NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ren_recording_notification)
                .setContentTitle("RED Logger · gravação ativa")
                .setContentText("Coletando telemetria do adaptador Bluetooth")
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, "Encerrar sessão", stop).build())
                .setOngoing(true).setOnlyAlertOnce(true).build()
            startForeground(15, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "redlogger:acquisition")
                    .apply { setReferenceCounted(false); acquire() }
            }
        } catch (error: RuntimeException) {
            model.recordingServiceFailed(error)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "telemetry"
        const val STOP = "br.redlogger.STOP_RECORDING"
    }
}
