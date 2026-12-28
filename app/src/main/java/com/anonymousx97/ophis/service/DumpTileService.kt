package com.anonymousx97.ophis.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.OphisApp

/**
 * Quick Settings tile that dismisses the shade and saves a screen dump into the RAM DumpBuffer.
 */
@RequiresApi(Build.VERSION_CODES.N)
class DumpTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.qs_dump_tile_label)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext as? OphisApp ?: return
        if (app.securityGuard.isPaused()) {
            Toast.makeText(this, R.string.toast_session_paused, Toast.LENGTH_SHORT).show()
            return
        }
        val triggered = app.serviceBridge.requestNotificationDump()
        if (!triggered) {
            Toast.makeText(this, R.string.toast_dump_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
