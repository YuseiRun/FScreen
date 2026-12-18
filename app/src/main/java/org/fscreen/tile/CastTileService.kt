package org.fscreen.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.fscreen.FScreenApp
import org.fscreen.MainActivity
import org.fscreen.cast.CastService
import org.fscreen.cast.CastState
import org.fscreen.data.Receiver

/**
 * Main tile: shows the cast state, stops an active cast, or starts one for the
 * most recent receiver (falling back to the first favorite or the app).
 */
class CastTileService : TileService() {
    private val app: FScreenApp
        get() = applicationContext as FScreenApp

    override fun onStartListening() {
        super.onStartListening()
        val session = CastState.session.value
        val settings = app.settingsNow()
        qsTile?.apply {
            label = "FScreen"
            subtitle = session?.receiver?.label
                ?: settings.recent?.label
                ?: settings.favorites.firstOrNull()?.label
                ?: "Open FScreen"
            state = if (session != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (CastState.isCasting) {
            CastService.stop(this)
            return
        }
        val target = app.settingsNow().recent ?: app.settingsNow().favorites.firstOrNull()
        if (target == null) {
            openMain()
        } else {
            withUnlock { startCast(target) }
        }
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

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMain() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun withUnlock(action: () -> Unit) {
        if (isLocked) unlockAndRun(action) else action()
    }
}
