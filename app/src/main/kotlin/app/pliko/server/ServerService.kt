package app.pliko.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.pliko.MainActivity
import app.pliko.PlikoApplication
import app.pliko.R

/** Keeps the process alive (with a notification) while Web Access or the network drive runs. */
class ServerService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val servers = (application as PlikoApplication).container.localServers
        when (intent?.action) {
            ACTION_STOP -> { servers.stopAll(); stopSelf(); return START_NOT_STICKY }
            ACTION_STOP_WEB -> { servers.stopWeb(); return START_NOT_STICKY }
            ACTION_STOP_DRIVE -> { servers.stopDrive(); return START_NOT_STICKY }
        }
        val state = servers.state.value
        val nm = getSystemService(NotificationManager::class.java)
        ensureChannel(this)
        if (!state.anyRunning) {
            // Started with startForegroundService(): it must still enter the foreground once.
            runCatching {
                ServiceCompat.startForeground(
                    this, NOTIFICATION_MAIN,
                    NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(getString(R.string.web_access)).build(),
                    if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
                )
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            nm.cancel(NOTIFICATION_SECOND)
            stopSelf()
            return START_NOT_STICKY
        }
        val driveRunning = state.davRunning || state.ftpRunning
        val web = if (state.webRunning) webNotification(state) else null
        val drive = if (driveRunning) driveNotification(state) else null
        // One notification keeps the service in the foreground, the other one is a normal ongoing one.
        val main = web ?: drive!!
        ServiceCompat.startForeground(
            this, NOTIFICATION_MAIN, main,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        if (web != null && drive != null) runCatching { nm.notify(NOTIFICATION_SECOND, drive) } else nm.cancel(NOTIFICATION_SECOND)
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "pliko:server").apply { acquire() }
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pliko:server").apply { acquire(6 * 60 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    private fun open(screen: String): PendingIntent = PendingIntent.getActivity(
        this, screen.hashCode(),
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, screen).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, ServerService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private fun webNotification(state: ServersState): Notification {
        val settings = (application as PlikoApplication).container.settings.current
        val address = state.ip?.let { "http://$it:${settings.webPort}" } ?: getString(R.string.no_wifi)
        val text = getString(R.string.notif_web_text, address, state.webPassword)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_web_title))
            .setContentText(text.replace("\n", " · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open(MainActivity.SCREEN_WEB))
            .addAction(0, getString(R.string.notif_turn_off), action(ACTION_STOP_WEB, 2))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun driveNotification(state: ServersState): Notification {
        val settings = (application as PlikoApplication).container.settings.current
        val ip = state.ip ?: "–"
        val lines = buildList {
            if (state.davRunning) add("WebDAV: http://$ip:${settings.davPort}/")
            if (state.ftpRunning) add("FTP: ftp://$ip:${settings.ftpPort}/")
            add(getString(R.string.notif_drive_login, settings.serverUser, state.serverPassword))
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_drive_title))
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open(MainActivity.SCREEN_DRIVE))
            .addAction(0, getString(R.string.notif_turn_off), action(ACTION_STOP_DRIVE, 3))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_SECOND)
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "servers"
        const val ACTION_STOP = "app.pliko.STOP_SERVERS"
        const val ACTION_STOP_WEB = "app.pliko.STOP_WEB"
        const val ACTION_STOP_DRIVE = "app.pliko.STOP_DRIVE"
        const val NOTIFICATION_MAIN = 1
        const val NOTIFICATION_SECOND = 2

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.server_channel), NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}
