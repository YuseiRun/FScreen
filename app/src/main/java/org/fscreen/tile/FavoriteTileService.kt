package org.fscreen.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.fscreen.FScreenApp
import org.fscreen.cast.CastService
import org.fscreen.cast.CastState
import org.fscreen.data.Receiver

/**
 * One tile per favorite. The manifest declares four slots; [TileSupport]
 * enables only the slots that currently have a favorite.
 */
abstract class FavoriteTileService : TileService() {
    protected abstract val slot: Int

    private val app: FScreenApp
        get() = applicationContext as FScreenApp

    private fun favorite(): Receiver? = app.settingsNow().favorites.getOrNull(slot)

    override fun onStartListening() {
        super.onStartListening()
        val favorite = favorite()
        val casting = favorite != null && CastState.session.value?.receiver?.id == favorite.id
        qsTile?.apply {
            label = favorite?.label ?: "FScreen favorite ${slot + 1}"
            subtitle = when {
                favorite == null -> "No favorite set"
                casting -> "Casting"
                else -> "Tap to cast"
            }
            state = when {
                favorite == null -> Tile.STATE_UNAVAILABLE
                casting -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            updateTile()
        }
    }

    override fun onClick() {
        val favorite = favorite() ?: return
        if (CastState.session.value?.receiver?.id == favorite.id) {
            CastService.stop(this)
            return
        }
        val action = { startCast(favorite) }
        if (isLocked) unlockAndRun(action) else action()
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun startCast(receiver: Receiver) {
        val intent = TileSupport.castActivityIntent(this, receiver)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                receiver.id.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

class FavoriteTile1 : FavoriteTileService() {
    override val slot = 0
}

class FavoriteTile2 : FavoriteTileService() {
    override val slot = 1
}

class FavoriteTile3 : FavoriteTileService() {
    override val slot = 2
}

class FavoriteTile4 : FavoriteTileService() {
    override val slot = 3
}
