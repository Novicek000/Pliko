package app.pliko.server

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.pliko.AppContainer
import app.pliko.core.fs.FileSource
import app.pliko.core.server.FtpServerHost
import app.pliko.core.server.HttpServer
import app.pliko.core.server.LoopbackHandler
import app.pliko.core.server.WebAccessHandler
import app.pliko.core.server.WebDavHandler
import app.pliko.data.StorageRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlinx.coroutines.launch
import app.pliko.R
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom

data class ServersState(
    val webRunning: Boolean = false,
    val ftpRunning: Boolean = false,
    val davRunning: Boolean = false,
    val webPassword: String = "",
    val serverPassword: String = "",
    val ip: String? = null,
    val error: String? = null,
) {
    val anyRunning: Boolean get() = webRunning || ftpRunning || davRunning
}

/**
 * Owns every server Pliko runs: the private 127.0.0.1 server (media streaming, OAuth redirect),
 * Web Access, and "phone as network drive" (FTP + WebDAV).
 */
class LocalServers(private val context: Context, private val container: AppContainer) {
    companion object {
        /** Two hours without use. */
        const val WEB_IDLE_MS = 2 * 60 * 60 * 1000L
    }

    private val random = SecureRandom()
    private val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)

    val loopbackHandler = LoopbackHandler().apply {
        oauthMessage = { ok -> context.getString(if (ok) app.pliko.R.string.oauth_done else app.pliko.R.string.oauth_failed) }
    }
    private var loopback: HttpServer? = null
    private var web: HttpServer? = null
    private var dav: HttpServer? = null
    private var ftp: FtpServerHost? = null

    private val _state = MutableStateFlow(ServersState(serverPassword = serverPassword()))
    val state: StateFlow<ServersState> = _state

    fun serverPassword(): String = prefs.getString("password", null) ?: newServerPassword()

    fun newServerPassword(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val pw = (1..8).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        prefs.edit().putString("password", pw).apply()
        _stateOrNull()?.let { _state.value = it.copy(serverPassword = pw) }
        return pw
    }

    /** The user's own password for the network drive (WebDAV/FTP). */
    fun setServerPassword(pw: String) {
        prefs.edit().putString("password", pw).apply()
        _state.value = _state.value.copy(serverPassword = pw)
    }

    @Suppress("FunctionName")
    private fun _stateOrNull(): ServersState? = runCatching { _state.value }.getOrNull()

    @Synchronized
    private fun loopback(): HttpServer {
        loopback?.takeIf { it.isRunning }?.let { return it }
        val server = try {
            HttpServer(app.pliko.core.cloud.OAuth.REDIRECT_PORT, InetAddress.getByName("127.0.0.1"), loopbackHandler).also { it.start() }
        } catch (e: Exception) {
            // Port taken: streaming still works on a random port (cloud sign-in needs the fixed one).
            HttpServer(0, InetAddress.getByName("127.0.0.1"), loopbackHandler).also { it.start() }
        }
        loopback = server
        return server
    }

    /** URL a media player can open to play [path] from any [source]. */
    fun streamUrl(source: FileSource, path: String): String {
        val server = loopback()
        return "http://127.0.0.1:${server.actualPort}" + loopbackHandler.register(source, path)
    }

    fun ensureOAuthServer(): Boolean = loopback().actualPort == app.pliko.core.cloud.OAuth.REDIRECT_PORT

    fun wifiAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("ap") || it.name.startsWith("swlan")) 1 else 2 }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    private fun roots(): Map<String, String> {
        val storage = StorageRepository(context)
        val volumes = runCatching { storage.volumes() }.getOrDefault(emptyList())
        val out = LinkedHashMap<String, String>()
        volumes.forEach { v ->
            val label = if (v.isPrimary) context.getString(app.pliko.R.string.device_storage) else v.label.ifBlank { context.getString(app.pliko.R.string.sd_card) }
            out[label] = v.path
        }
        if (out.isEmpty()) out[context.getString(app.pliko.R.string.device_storage)] = storage.primaryRoot
        return out
    }

    @Synchronized
    fun startWeb(): Boolean {
        if (web?.isRunning == true) return true
        val pw = container.settings.current.webCustomPassword.ifBlank { (1..6).map { random.nextInt(10) }.joinToString("") }
        return try {
            val handler = WebAccessHandler(
                    container.localSource, roots(), pw,
                    // Deleted from the browser: to "Ostatnio usunięte" when the trash is on (not for Android/data and obb).
                    trash = if (container.settings.current.trashEnabled) {
                        { path -> !container.localSource.isRestricted(path) && container.trash.moveToTrash(path) }
                    } else null,
                    hasTrash = { path -> container.trash.accepts(path) },
                )
            // Every request (browsing, download, upload, edit) counts as use; see [watchIdleWeb].
            val server = HttpServer(container.settings.current.webPort, null, ServerPower.track(app.pliko.core.server.HttpHandler { req ->
                webLastUsed = android.os.SystemClock.elapsedRealtime()
                try { handler.handle(req) } finally { webLastUsed = android.os.SystemClock.elapsedRealtime() }
            }))
            server.start()
            web = server
            webLastUsed = android.os.SystemClock.elapsedRealtime()
            watchIdleWeb()
            update { it.copy(webRunning = true, webPassword = pw, error = null) }
            true
        } catch (e: Exception) {
            update { it.copy(error = e.message) }
            false
        }
    }

    @Volatile private var webLastUsed = 0L
    private var idleJob: kotlinx.coroutines.Job? = null

    /** Web Access switches itself off after [WEB_IDLE_MS] without any request, to save battery. */
    private fun watchIdleWeb() {
        idleJob?.cancel()
        idleJob = container.scope.launch {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                if (web?.isRunning != true) break
                if (container.settings.current.webAutoOff && android.os.SystemClock.elapsedRealtime() - webLastUsed >= WEB_IDLE_MS) {
                    stopWeb()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        app.pliko.util.MainToast.makeText(context, R.string.web_idle_stopped, android.widget.Toast.LENGTH_LONG).show()
                    }
                    break
                }
            }
        }
    }

    @Synchronized
    fun stopWeb() {
        idleJob?.cancel(); idleJob = null
        web?.stop()
        web = null
        update { it.copy(webRunning = false, webPassword = "") }
    }

    @Synchronized
    fun startDrive(): Boolean {
        val s = container.settings.current
        val root = StorageRepository(context).primaryRoot
        val pw = serverPassword()
        return try {
            if (s.davEnabled && dav?.isRunning != true) {
                dav = HttpServer(s.davPort, null, ServerPower.track(WebDavHandler(container.localSource, root, s.serverUser, pw, s.serverReadOnly))).also { it.start() }
            }
            if (s.ftpEnabled && ftp?.isRunning != true) {
                ftp = FtpServerHost(File(root), s.ftpPort, s.serverUser, pw, allowAnonymous = false, readOnly = s.serverReadOnly, onActivity = { ServerPower.activity() }, onTransfer = { ServerPower.ftpTransfer(it) }).also { it.start() }
            }
            update { it.copy(davRunning = dav?.isRunning == true, ftpRunning = ftp?.isRunning == true, serverPassword = pw, error = null) }
            true
        } catch (e: Exception) {
            stopDrive()
            update { it.copy(error = e.message) }
            false
        }
    }

    @Synchronized
    fun stopDrive() {
        dav?.stop(); dav = null
        ftp?.stop(); ftp = null
        update { it.copy(davRunning = false, ftpRunning = false) }
    }

    fun stopAll() {
        stopWeb()
        stopDrive()
    }

    private fun update(f: (ServersState) -> ServersState) {
        val next = f(_state.value).copy(ip = wifiAddress())
        _state.value = next
        WebAccessTileService.refresh(context)
        NetworkDriveTileService.refresh(context)
        val intent = Intent(context, ServerService::class.java)
        if (next.anyRunning) {
            runCatching { ContextCompat.startForegroundService(context, intent) }
        } else {
            context.stopService(intent)
        }
    }
}
