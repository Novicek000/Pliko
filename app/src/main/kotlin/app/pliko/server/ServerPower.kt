package app.pliko.server

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import app.pliko.core.server.HttpHandler
import app.pliko.core.server.HttpRequest
import app.pliko.core.server.HttpResponse
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Keeps the phone and Wi-Fi at full power for Web Access and the network drive.
 * With power saving on (the default) that happens only while something is being sent or received:
 * every request, FTP command or transferred block extends it, and it ends [IDLE_RELEASE_MS] after
 * the last one. With power saving off the locks are held for as long as a server runs.
 */
object ServerPower {
    const val IDLE_RELEASE_MS = 90_000L

    private var wifi: WifiManager.WifiLock? = null
    private var wake: PowerManager.WakeLock? = null
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "pliko-server-power").apply { isDaemon = true } }
    private var release: ScheduledFuture<*>? = null
    @Volatile private var lastNudge = 0L
    @Volatile private var running = false
    @Volatile var saving = true
        private set

    private lateinit var app: Context

    /** A server started (or the setting changed). */
    @Synchronized
    fun serversRunning(context: Context, powerSaving: Boolean) {
        app = context.applicationContext
        running = true
        saving = powerSaving
        if (!powerSaving) {
            release?.cancel(false); release = null
            acquire(permanent = true)
        } else if (release == null) {
            // Nothing is happening right now: back to normal power.
            releaseLocks()
        }
    }

    /** All servers stopped. */
    @Synchronized
    fun serversStopped() {
        running = false
        release?.cancel(false); release = null
        releaseLocks()
    }

    /** Something was requested or transferred: full power for a little while. */
    fun activity() {
        if (!running || !saving) return
        val now = android.os.SystemClock.elapsedRealtime()
        // Called for every transferred block: only act a few times a second.
        if (now - lastNudge < 2_000 && wifi?.isHeld == true) return
        lastNudge = now
        synchronized(this) {
            if (!running || !saving) return
            acquire(permanent = false)
            scheduleRelease()
        }
    }

    /** Back to normal power [IDLE_RELEASE_MS] after the last activity, unless a transfer is still running. */
    private fun scheduleRelease() {
        release?.cancel(false)
        release = timer.schedule({
            synchronized(this) {
                release = null
                if (!saving) return@synchronized
                if (inFlight.get() > 0) { acquire(permanent = false); scheduleRelease() } else releaseLocks()
            }
        }, IDLE_RELEASE_MS, TimeUnit.MILLISECONDS)
    }

    private fun acquire(permanent: Boolean) {
        if (!::app.isInitialized) return
        if (wifi?.isHeld != true) {
            val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "pliko:server").apply { setReferenceCounted(false); runCatching { acquire() } }
        }
        if (wake?.isHeld != true) {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pliko:server").apply {
                setReferenceCounted(false)
                runCatching { acquire(if (permanent) 6 * 60 * 60 * 1000L else IDLE_RELEASE_MS + 30_000L) }
            }
        } else if (!permanent) {
            runCatching { wake?.acquire(IDLE_RELEASE_MS + 30_000L) }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wifi?.isHeld == true) wifi?.release() }
        runCatching { if (wake?.isHeld == true) wake?.release() }
        wifi = null; wake = null
    }

    /** Requests being handled or still sending their response; full power is kept while any runs. */
    private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)

    /** Wraps a server handler so that requests and the data they send or receive count as activity. */
    fun track(handler: HttpHandler): HttpHandler = HttpHandler { req ->
        inFlight.incrementAndGet()
        activity()
        var handedOver = false
        try {
            val tracked = HttpRequest(req.method, req.path, req.rawPath, req.query, req.headers, ActiveStream(req.body) {}, req.remoteAddress)
            val res = handler.handle(tracked)
            val body = res.body
            if (body == null) res
            else {
                handedOver = true
                // The response is streamed after this returns: done when the server closes it.
                HttpResponse(res.status, res.headers, ActiveStream(body) { inFlight.decrementAndGet(); activity() }, res.length)
            }
        } finally {
            if (!handedOver) { inFlight.decrementAndGet(); activity() }
        }
    }

    /** FTP: a file transfer (RETR/STOR...) started or ended. */
    fun ftpTransfer(started: Boolean) {
        if (started) inFlight.incrementAndGet() else inFlight.updateAndGet { (it - 1).coerceAtLeast(0) }
        activity()
    }

    /** Counts reads as activity; [onClose] runs once when the stream is closed. */
    private class ActiveStream(input: InputStream, private val onClose: () -> Unit) : FilterInputStream(input) {
        private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        override fun read(): Int = super.read().also { activity() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { activity() }
        override fun close() {
            try { super.close() } finally { if (closed.compareAndSet(false, true)) onClose() }
        }
    }
}
