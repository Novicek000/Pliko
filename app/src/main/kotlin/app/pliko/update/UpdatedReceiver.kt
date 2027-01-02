package app.pliko.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.pliko.BuildConfig
import app.pliko.MainActivity
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.i18n.AppLanguage
import java.io.File

/** Runs in the new version right after an update: one that came in the background is announced with a notification. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val updates = (context.applicationContext as PlikoApplication).container.updates
        val silent = updates.installing != null
        updates.installing = null
        updates.failedTag = null
        if (!silent) return
        updates.markAutoChecked()
        File(context.cacheDir, "updates").deleteRecursively()
        notify(AppLanguage.wrap(context))
    }

    private fun notify(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.updates), NotificationManager.IMPORTANCE_DEFAULT))
        // "What's new" opens by itself at the first start of a new version.
        val open = PendingIntent.getActivity(
            context, NOTIFICATION, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            NOTIFICATION,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.updated_title, BuildConfig.VERSION_NAME.substringBefore('-')))
                .setContentText(context.getString(R.string.updated_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        const val CHANNEL = "updates"
        const val NOTIFICATION = 14
    }
}
