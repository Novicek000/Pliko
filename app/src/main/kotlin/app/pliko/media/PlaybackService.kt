package app.pliko.media

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.pliko.MainActivity

/**
 * Keeps music going with the screen off or Pliko in the background: a media session with the
 * standard media notification (lock screen, headphones buttons, Bluetooth). The player itself lives
 * in [MusicPlayer].
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val engine = MusicPlayer.engine(this)
        val open = PendingIntent.getActivity(
            this, 41,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SHOW_PLAYER, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, engine.player)
            .setId("pliko-music")
            .setSessionActivity(open)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away from recents while paused: nothing left to keep running.
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            MusicPlayer.close(this)
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }
}
