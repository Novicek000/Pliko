package app.pliko.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ExoPlayer set up for Pliko: big read-ahead buffer for network shares and clouds (streamed through
 * the local server with Range requests, so seeking works), and FFmpeg conversion on the fly for
 * files the phone cannot decode. [player] is what the UI and the media notification use: positions
 * and seeking there also work for converted files.
 */
@OptIn(UnstableApi::class)
class MediaEngine(context: Context, val video: Boolean) {
    private val app = context.applicationContext

    val exo: ExoPlayer = ExoPlayer.Builder(app)
        .setRenderersFactory(DefaultRenderersFactory(app).setEnableDecoderFallback(true))
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                RoutingFactory(app),
                DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true),
            ),
        )
        .setLoadControl(
            DefaultLoadControl.Builder()
                // Buffer well ahead so a slow Wi-Fi share or cloud does not stall playback.
                .setBufferDurationsMs(30_000, 180_000, 1_500, 3_000)
                .setBackBuffer(30_000, true)
                .build(),
        )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(if (video) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build()

    var queue: List<MediaRef> = emptyList()
        private set

    /** Items now converted by FFmpeg: index → (job id, start of the current FFmpeg run). */
    private val converted = HashMap<Int, Pair<String, Long>>()

    /** Audio and subtitle stream (FFmpeg's 0:a:N, 0:s:N; -1 = no subtitles) chosen for converted items, by index. */
    private val convertedAudio = HashMap<Int, Int>()
    private val convertedSubtitle = HashMap<Int, Int>()

    /** Set when an item can be played neither by the phone nor by FFmpeg. */
    var onFailed: ((MediaRef, PlaybackException?) -> Unit)? = null

    val player: Player = object : ForwardingPlayer(exo) {
        private fun offset(index: Int = exo.currentMediaItemIndex) = converted[index]?.second ?: 0L
        private fun convertedDuration(index: Int = exo.currentMediaItemIndex): Long? =
            converted[index]?.let { Transcoder.durations[it.first] ?: C.TIME_UNSET }

        override fun getCurrentPosition() = exo.currentPosition + offset()
        override fun getContentPosition() = exo.contentPosition + offset()
        override fun getBufferedPosition() = exo.bufferedPosition + offset()
        override fun getContentBufferedPosition() = exo.contentBufferedPosition + offset()
        override fun getDuration() = convertedDuration() ?: exo.duration
        override fun getContentDuration() = convertedDuration() ?: exo.contentDuration
        override fun isCurrentMediaItemSeekable() = if (converted.containsKey(exo.currentMediaItemIndex)) true else exo.isCurrentMediaItemSeekable

        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM).build()

        override fun isCommandAvailable(command: Int) =
            command == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM || super.isCommandAvailable(command)

        override fun seekTo(positionMs: Long) {
            val i = exo.currentMediaItemIndex
            if (converted.containsKey(i)) convert(i, positionMs) else exo.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (converted.containsKey(mediaItemIndex)) convert(mediaItemIndex, positionMs.coerceAtLeast(0)) else exo.seekTo(mediaItemIndex, positionMs)
        }

        override fun seekBack() = seekTo((currentPosition - 10_000).coerceAtLeast(0))
        override fun seekForward() = seekTo(currentPosition + 10_000)
    }

    init {
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val i = exo.currentMediaItemIndex
                val ref = queue.getOrNull(i) ?: return
                if (!converted.containsKey(i) && Transcoder.available(app)) {
                    convert(i, exo.currentPosition.coerceAtLeast(0))
                } else {
                    onFailed?.invoke(ref, error)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val i = exo.currentMediaItemIndex
                if (converted.containsKey(i) || !Transcoder.available(app) || tracks.isEmpty) return
                // A track the phone cannot decode (WMA audio in a video, AC3/DTS on many phones...): convert.
                val badAudio = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
                val badVideo = video && tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)
                if (badAudio || badVideo) convert(i, exo.currentPosition.coerceAtLeast(0))
            }
        })
    }

    private fun itemFor(index: Int, ref: MediaRef, uri: Uri) = MediaItem.Builder()
        .setUri(uri)
        .setMediaId(index.toString() + "|" + ref.key)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(ref.name.substringBeforeLast('.').ifEmpty { ref.name })
                .setDisplayTitle(ref.name)
                .build(),
        )
        .build()

    /** Plays [refs] from [startIndex]. */
    suspend fun setQueue(refs: List<MediaRef>, startIndex: Int, playWhenReady: Boolean = true, startMs: Long = 0) {
        val uris = withContext(Dispatchers.IO) { refs.map { runCatching { it.playUri(app) }.getOrDefault(Uri.EMPTY) } }
        // The player only accepts calls on the main thread, whatever dispatcher the caller resumes on.
        withContext(Dispatchers.Main.immediate) { load(refs, uris, startIndex, playWhenReady, startMs) }
    }

    private fun load(refs: List<MediaRef>, uris: List<Uri>, startIndex: Int, playWhenReady: Boolean, startMs: Long) {
        converted.clear()
        convertedAudio.clear()
        convertedSubtitle.clear()
        queue = refs
        exo.setMediaItems(refs.mapIndexed { i, r -> itemFor(i, r, uris[i]) }, startIndex.coerceIn(0, (refs.size - 1).coerceAtLeast(0)), startMs)
        exo.playWhenReady = playWhenReady
        exo.prepare()
    }

    /** Plays item [index] through FFmpeg from [startMs]. */
    private fun convert(index: Int, startMs: Long) {
        val ref = queue.getOrNull(index) ?: return
        val job = converted[index]?.first
        val uri = Transcoder.uri(ref, video, startMs, job, convertedAudio[index] ?: 0, convertedSubtitle[index] ?: -1)
        converted[index] = Transcoder.jobId(uri)!! to startMs
        val play = exo.playWhenReady || exo.playbackState == Player.STATE_IDLE
        exo.replaceMediaItem(index, itemFor(index, ref, uri))
        exo.seekTo(index, 0)
        exo.playWhenReady = play
        exo.prepare()
    }

    val isConverting: Boolean get() = converted.containsKey(exo.currentMediaItemIndex)

    /** FFmpeg job id and start position of the current item when it is converted. */
    val convertedRun: Pair<String, Long>? get() = converted[exo.currentMediaItemIndex]

    /** Audio stream and subtitle stream (-1 = none) FFmpeg uses now for the current item. */
    val convertedStreams: Pair<Int, Int> get() = exo.currentMediaItemIndex.let { (convertedAudio[it] ?: 0) to (convertedSubtitle[it] ?: -1) }

    /**
     * Switches the audio and / or subtitle stream FFmpeg uses (null = keep) and goes on from the same
     * position. A file the phone played itself until now is converted from here on (an audio track it
     * cannot decode, like DTS, was chosen).
     */
    fun convertWith(audio: Int? = null, subtitle: Int? = null) {
        if (!Transcoder.available(app)) return
        val i = exo.currentMediaItemIndex
        audio?.let { convertedAudio[i] = it }
        subtitle?.let { convertedSubtitle[i] = it }
        convert(i, player.currentPosition.coerceAtLeast(0))
    }

    val canConvert: Boolean get() = Transcoder.available(app)

    fun release() {
        exo.release()
        converted.values.forEach {
            Transcoder.durations.remove(it.first)
            Transcoder.streams.remove(it.first)
            Transcoder.subtitleFile(app, it.first).delete()
        }
        converted.clear()
    }

    /** file:// and http:// go to ExoPlayer's own sources, pliko-transcode:// to FFmpeg. */
    private class RoutingFactory(private val context: Context) : DataSource.Factory {
        private val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)

        override fun createDataSource(): DataSource = Routing(DefaultDataSource(context, http.createDataSource()), Transcoder.DataSource(context))
    }

    private class Routing(private val normal: DataSource, private val ffmpeg: DataSource) : DataSource {
        private var current: DataSource? = null
        override fun addTransferListener(transferListener: TransferListener) {
            normal.addTransferListener(transferListener)
            ffmpeg.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val ds = if (dataSpec.uri.scheme == Transcoder.SCHEME) ffmpeg else normal
            current = ds
            return ds.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = current?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        override fun getUri(): Uri? = current?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
        override fun close() {
            current?.close()
            current = null
        }
    }
}
