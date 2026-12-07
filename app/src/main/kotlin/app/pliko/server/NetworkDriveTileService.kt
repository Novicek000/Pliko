package app.pliko.server

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.pliko.PlikoApplication
import app.pliko.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Quick Settings tile that turns the phone-as-network-drive servers (WebDAV/FTP) on and off. */
class NetworkDriveTileService : TileService() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.pliko.i18n.AppLanguage.wrap(newBase))
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listening: Job? = null

    private val container get() = (application as PlikoApplication).container

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch { container.localServers.state.collect { render() } }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        render()
    }

    override fun onClick() {
        super.onClick()
        val servers = container.localServers
        val turnOn = !servers.state.value.let { it.davRunning || it.ftpRunning }
        qsTile?.let { it.state = Tile.STATE_UNAVAILABLE; it.updateTile() }
        scope.launch {
            withContext(Dispatchers.IO) {
                if (turnOn) {
                    // Settings (custom password, port) may not be loaded yet in a fresh process.
                    container.settings.current = container.settings.flow.first()
                    servers.startDrive()
                } else {
                    servers.stopDrive()
                }
            }
            render()
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val state = container.localServers.state.value
        val on = state.davRunning || state.ftpRunning
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.network_drive_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_drive)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (on) state.ip ?: getString(R.string.tile_on) else getString(R.string.tile_off)
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun refresh(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, NetworkDriveTileService::class.java)) }
        }
    }
}
