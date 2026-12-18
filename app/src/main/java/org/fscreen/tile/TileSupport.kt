package org.fscreen.tile

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import org.fscreen.CastActivity
import org.fscreen.data.Receiver
import org.json.JSONObject

object TileSupport {
    const val FAVORITE_TILE_COUNT = 4

    fun favoriteTileClass(index: Int): Class<out TileService> = when (index) {
        0 -> FavoriteTile1::class.java
        1 -> FavoriteTile2::class.java
        2 -> FavoriteTile3::class.java
        3 -> FavoriteTile4::class.java
        else -> throw IllegalArgumentException("No tile slot $index")
    }

    /**
     * Favorite tiles are predeclared in the manifest but disabled. Only the
     * slots that have a favorite are enabled, so they appear in the QS tile
     * picker.
     */
    fun syncFavoriteTiles(context: Context, favorites: List<Receiver>) {
        val pm = context.packageManager
        for (index in 0 until FAVORITE_TILE_COUNT) {
            val component = ComponentName(context, favoriteTileClass(index))
            val desired = if (index < favorites.size) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            if (pm.getComponentEnabledSetting(component) != desired) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
            }
            if (desired == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                runCatching { TileService.requestListeningState(context, component) }
            }
        }
    }

    fun receiverJson(receiver: Receiver): String = receiver.toJson().toString()

    fun parseReceiver(raw: String?): Receiver? {
        if (raw == null) return null
        return runCatching { Receiver.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun castActivityIntent(context: Context, receiver: Receiver): android.content.Intent =
        android.content.Intent(context, CastActivity::class.java)
            .putExtra(CastActivity.EXTRA_RECEIVER, receiverJson(receiver))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
}
