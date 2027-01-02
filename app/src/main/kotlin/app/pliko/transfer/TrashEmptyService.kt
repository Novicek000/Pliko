package app.pliko.transfer

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.trash.Trash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Deletes the files of an emptied trash in the background. The trash list is already empty
 * when this starts; the notification only shows a progress bar and disappears when done,
 * without a "deleted" message.
 */
class TrashEmptyService : Service() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(app.pliko.i18n.AppLanguage.wrap(newBase))
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TransferService.ensureChannels(this)
        ServiceCompat.startForeground(
            this, NOTIFICATION, notification(0, 0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (!running) {
            running = true
            scope.launch { purge() }
        }
        return START_NOT_STICKY
    }

    private fun purge() {
        val nm = getSystemService(NotificationManager::class.java)
        val trash = (application as PlikoApplication).container.trash
        // Loop: "Empty" may be tapped again while the first batch is still being deleted.
        while (true) {
            val pending: List<File> = trash.pendingPurge()
            if (pending.isEmpty()) break
            val total = Trash.countEntries(pending)
            var lastShown = 0L
            eta.reset()
            Trash.deleteDetached(pending, total) { done, all ->
                val now = System.currentTimeMillis()
                if (now - lastShown > 400) {
                    lastShown = now
                    val left = eta.update(if (all > 0) done.toFloat() / all else null)
                    runCatching { nm.notify(NOTIFICATION, notification(done, all, left)) }
                }
            }
        }
        running = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private val eta = app.pliko.core.progress.Eta()

    private fun notification(done: Int, total: Int, remainingMs: Long? = null) = NotificationCompat.Builder(this, TransferService.CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.trash_emptying))
        .setProgress(100, if (total > 0) (done * 100L / total).toInt() else 0, total == 0)
        .setSubText(
            listOfNotNull(
                if (total > 0) "${(done * 100L / total).toInt()}%" else null,
                app.pliko.util.Format.remaining(this, remainingMs),
            ).joinToString(" · ").ifEmpty { null },
        )
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .build()

    override fun onDestroy() {
        scope.cancel()
        running = false
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION = 12
        /** Whether the trash is being emptied right now. */
        @Volatile var running = false
            private set

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, TrashEmptyService::class.java)) }
        }
    }
}
