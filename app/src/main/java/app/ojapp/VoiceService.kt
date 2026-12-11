package app.ojapp

import android.content.Context

/**
 * Android 11 feeds silence to an app that is not on screen unless it runs a microphone foreground service. The bubble mic
 * starts a session over another app, and "เปิด YouTube" sends OJApp to the background mid-session, so every session holds
 * this service. It may start from the background because OJApp always has an overlay window on screen (status-bar icons).
 */
class VoiceService : android.app.Service() {
    override fun onBind(i: android.content.Intent?): android.os.IBinder? = null
    override fun onCreate() { super.onCreate(); current = this }
    override fun onDestroy() { current = null; started = false; super.onDestroy() }

    override fun onStartCommand(i: android.content.Intent?, flags: Int, id: Int): Int {
        try {
            getSystemService(android.app.NotificationManager::class.java)
                .createNotificationChannel(android.app.NotificationChannel("voice", "ผู้ช่วยเสียง", android.app.NotificationManager.IMPORTANCE_LOW))
            startForeground(3, android.app.Notification.Builder(this, "voice").setContentTitle("C5 App ผู้ช่วยเสียง")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).build(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            started = true
        } catch (_: Throwable) {}
        if (!VoiceAssistant.isRunning()) stopSelf() // the session ended before the service came up
        return START_NOT_STICKY
    }

    companion object {
        @Volatile private var current: VoiceService? = null
        // stopSelf before startForeground crashes Android 11; onStartCommand stops it itself when the session is already gone
        @Volatile private var started = false
        fun start(c: Context) { try { c.startForegroundService(android.content.Intent(c, VoiceService::class.java)) } catch (_: Throwable) {} }
        fun stop() { if (started) current?.stopSelf() }
    }
}
