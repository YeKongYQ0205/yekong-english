package io.github.wordbar.system

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.wordbar.WordBarApplication
import io.github.wordbar.overlay.OverlayWordService

class WordBarTileService : TileService() {

    // 用户可能在应用内或通知栏停止播放，快捷面板每次可见时都要重新同步状态。
    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val running = (application as WordBarApplication).container.coordinator.snapshot.value.isOverlayRunning
        if (running) {
            OverlayWordService.stop(this)
            updateTile(active = false)
            return
        }

        updateTile(active = OverlayWordService.startSafely(this))
    }

    private fun refreshTileState() {
        val running = (application as WordBarApplication).container.coordinator.snapshot.value.isOverlayRunning
        updateTile(active = running)
    }

    private fun updateTile(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "运行中" else "已关闭"
        }
        tile.updateTile()
    }
}
