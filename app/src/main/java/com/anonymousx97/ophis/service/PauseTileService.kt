package com.anonymousx97.ophis.service

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.manager.SecurityGuard

/**
 * Quick Settings kill switch for Global Pause / Resume.
 *
 * Pausing always applies immediately (even on the lock screen) as a fail-safe.
 * Resuming from a locked screen requires unlocking first.
 */
@RequiresApi(Build.VERSION_CODES.N)
class PauseTileService : TileService() {

    private lateinit var securityGuard: SecurityGuard

    private fun guard(): SecurityGuard {
        if (!::securityGuard.isInitialized) {
            securityGuard = SecurityGuard(applicationContext)
        }
        return securityGuard
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val g = guard()
        if (!g.isPaused()) {
            g.setPaused(true)
            updateTile()
        } else if (isLocked) {
            unlockAndRun {
                g.setPaused(false)
                updateTile()
            }
        } else {
            g.setPaused(false)
            updateTile()
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val paused = guard().isPaused()
        tile.state = if (paused) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.icon = Icon.createWithResource(
            this,
            if (paused) R.drawable.ic_tile_paused else R.drawable.ic_tile_active
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.qs_tile_label)
            tile.subtitle = getString(
                if (paused) R.string.qs_tile_status_paused else R.string.qs_tile_status_active
            )
        } else {
            tile.label = getString(
                if (paused) R.string.qs_tile_label_paused else R.string.qs_tile_label_active
            )
        }
        tile.updateTile()
    }
}

private const val PAUSE_TILE_CLASS_NAME = "com.anonymousx97.ophis.service.PauseTileService"

/** Requests a Quick Settings tile refresh without loading [PauseTileService] on API 23. */
internal fun requestPauseTileUpdate(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        try {
            val appContext = context.applicationContext
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext.packageName, PAUSE_TILE_CLASS_NAME)
            )
        } catch (_: Exception) {
        }
    }
}
