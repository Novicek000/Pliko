package app.pliko.transfer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.pliko.MainActivity
import app.pliko.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Foreground service showing the progress of a running file operation. */
class TransferService : Service() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.pliko.i18n.AppLanguage.wrap(newBase))
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        if (intent?.action == ACTION_CANCEL) {
            Transfers.cancel()
            return START_NOT_STICKY
        }
        val state = Transfers.state.value
        // startForegroundService() requires startForeground() even when the operation already ended.
        ServiceCompat.startForeground(
            this, NOTIFICATION_PROGRESS, progress(state ?: TransferState(0, getString(R.string.transfer_channel), "", null), actions = false),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (state == null || state.finished) {
            if (watcher == null) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (watcher == null) watcher = scope.launch { watch() }
        return START_NOT_STICKY
    }

    private suspend fun watch() {
        val nm = getSystemService(NotificationManager::class.java)
        var shownId = -1L
        var startedAt = System.currentTimeMillis()
        while (true) {
            val s = Transfers.state.value
            if (s == null) break
            if (s.finished) {
                // Short operations in the open app only get their toast.
                if (System.currentTimeMillis() - startedAt >= 2_000 || !app.pliko.util.AppVisibility.visible) done(s)
                // Another operation may have started meanwhile.
                val next = Transfers.state.value
                if (next != null && !next.finished && next.id != s.id) { shownId = -1; continue }
                break
            }
            if (s.id != shownId) { shownId = s.id; startedAt = System.currentTimeMillis() }
            if (System.currentTimeMillis() - startedAt >= 700 || !app.pliko.util.AppVisibility.visible) {
                runCatching { nm.notify(NOTIFICATION_PROGRESS, progress(s)) }
            }
            delay(300)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        watcher = null
        stopSelf()
    }

    private fun openApp(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

    /** Tapping the progress notification opens Pliko with the operation's progress dialog on screen. */
    private fun showOperation(): PendingIntent =
        PendingIntent.getActivity(
            this, 4,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_SHOW_OPERATION, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Without [actions] Android may defer showing it, so a quick copy does not flash a notification. */
    private fun progress(s: TransferState, actions: Boolean = true) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(s.title)
        .setContentText(s.currentName)
        .setSubText(
            listOfNotNull(
                s.fraction?.let { "${(it * 100).toInt().coerceIn(0, 100)}%" },
                app.pliko.util.Format.remaining(this, s.remainingMs),
            ).joinToString(" · ").ifEmpty { null },
        )
        .setProgress(100, ((s.fraction ?: 0f) * 100).toInt().coerceIn(0, 100), s.fraction == null)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setContentIntent(showOperation())
        .apply {
            if (actions) addAction(0, getString(R.string.cancel), PendingIntent.getService(this@TransferService, 3, Intent(this@TransferService, TransferService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE))
        }
        .build()

    private fun done(s: TransferState) {
        val nm = getSystemService(NotificationManager::class.java)
        val text = s.result ?: return
        val n = NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .setContentIntent(openApp())
            .build()
        runCatching { nm.notify(NOTIFICATION_DONE, n) }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "transfers"
        const val CHANNEL_DONE = "transfers_done"
        const val ACTION_CANCEL = "app.pliko.CANCEL_TRANSFER"
        const val NOTIFICATION_PROGRESS = 10
        const val NOTIFICATION_DONE = 11

        fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.transfer_channel), NotificationManager.IMPORTANCE_LOW))
            }
            if (nm.getNotificationChannel(CHANNEL_DONE) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, context.getString(R.string.transfer_done_channel), NotificationManager.IMPORTANCE_DEFAULT))
            }
        }
    }
}
