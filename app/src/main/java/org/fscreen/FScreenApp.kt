package org.fscreen

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.fscreen.data.AppSettings
import org.fscreen.data.SettingsRepository
import org.fscreen.discovery.LanScanner
import org.fscreen.discovery.ReceiverDiscovery
import org.fscreen.tile.TileSupport

class FScreenApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: SettingsRepository
        private set
    lateinit var discovery: ReceiverDiscovery
        private set
    lateinit var lanScanner: LanScanner
        private set

    @Volatile
    var cachedSettings: AppSettings = AppSettings()
        private set

    @Volatile
    private var settingsLoaded = false

    /** Settings for components (tiles) that cannot wait for the collector. */
    fun settingsNow(): AppSettings =
        if (settingsLoaded) cachedSettings else kotlinx.coroutines.runBlocking { settings.snapshot() }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        discovery = ReceiverDiscovery(this)
        lanScanner = LanScanner(this, appScope)
        appScope.launch {
            settings.settings.collect { current ->
                cachedSettings = current
                settingsLoaded = true
                TileSupport.syncFavoriteTiles(this@FScreenApp, current.favorites)
            }
        }
    }
}
