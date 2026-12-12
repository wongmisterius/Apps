package com.linternabeat.app.torch

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.linternabeat.app.AppGraph
import com.linternabeat.app.music.MusicService

/** Botón en ajustes rápidos. */
class TorchTileService : TileService() {
    override fun onStartListening() = refresh()

    override fun onClick() {
        val p = AppGraph.pattern
        if (p.active.value != null) {
            p.stop()
        } else {
            MusicService.stop(this)
            p.start(LightMode.CONSTANT)
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        tile.state = if (AppGraph.pattern.active.value != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
