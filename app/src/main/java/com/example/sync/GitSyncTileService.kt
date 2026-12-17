package com.example.sync

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class GitSyncTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = "Sync Repos"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = "GitNconnect"
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val tile = qsTile
        if (tile != null) {
            tile.state = Tile.STATE_ACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Sync queued"
            }
            tile.updateTile()
        }
        SyncScheduler.triggerImmediateSyncAll(applicationContext)
    }
}
