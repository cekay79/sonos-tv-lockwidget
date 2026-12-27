package de.cekay.sonostvwidget.widget

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import de.cekay.sonostvwidget.MainActivity
import de.cekay.sonostvwidget.sonos.SonosController
import de.cekay.sonostvwidget.sonos.SonosPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SonosVolumeTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        updateTileAppearance()
        if (SonosPreferences.getConfig(this).isConfigured) {
            tileScope.launch {
                SonosController.refreshState(applicationContext)
                updateTileAppearance()
            }
        }
    }

    override fun onClick() {
        super.onClick()
        val config = SonosPreferences.getConfig(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(SonosActionReceiver.overlayOrSetupPendingIntent(this, 600))
        } else {
            val targetClass = if (config.isConfigured) {
                LockScreenOverlayActivity::class.java
            } else {
                MainActivity::class.java
            }
            val intent = Intent(this, targetClass).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTileAppearance() {
        val tile = qsTile ?: return
        val config = SonosPreferences.getConfig(this)
        val state = SonosPreferences.getLiveState(this)

        if (!config.isConfigured) {
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Sonos TV"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Einrichten"
            }
        } else {
            tile.state = if (state.isMuted) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            tile.label = config.displayTitle.take(18)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (state.isMuted) "Stumm" else "Lautstärke ${state.volume}%"
            }
        }
        tile.updateTile()
    }
}
