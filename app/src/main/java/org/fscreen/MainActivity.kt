package org.fscreen

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fscreen.cast.CastService
import org.fscreen.cast.CastState
import org.fscreen.ui.FScreenTheme
import org.fscreen.ui.HomeScreen
import org.fscreen.util.LocalNetworkAccess

class MainActivity : ComponentActivity() {
    private val app: FScreenApp
        get() = application as FScreenApp

    private var localNetworkGranted by mutableStateOf(true)
    private var askedLocalNetwork = false

    private val localNetworkLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            localNetworkGranted = granted || !LocalNetworkAccess.isSupported()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localNetworkGranted = LocalNetworkAccess.isGranted(this)
        if (!localNetworkGranted) {
            askedLocalNetwork = true
            localNetworkLauncher.launch(LocalNetworkAccess.PERMISSION)
        }
        enableEdgeToEdge()
        setContent {
            FScreenTheme {
                val settings by app.settings.settings.collectAsStateWithLifecycle(app.cachedSettings)
                val mdnsReceivers by app.discovery.receivers.collectAsStateWithLifecycle()
                val scannedReceivers by app.lanScanner.results.collectAsStateWithLifecycle()
                val scanning by app.lanScanner.scanning.collectAsStateWithLifecycle()
                val scanMessage by app.lanScanner.message.collectAsStateWithLifecycle()
                val session by CastState.session.collectAsStateWithLifecycle()
                val error by CastState.error.collectAsStateWithLifecycle()

                HomeScreen(
                    settings = settings,
                    discovered = (mdnsReceivers + scannedReceivers).distinctBy { it.id },
                    scanning = scanning,
                    scanMessage = scanMessage,
                    onScan = { app.lanScanner.scan() },
                    localNetworkGranted = localNetworkGranted,
                    onRequestLocalNetwork = ::requestLocalNetwork,
                    onOpenSettings = ::openAppSettings,
                    session = session,
                    error = error,
                    onDismissError = CastState::clearError,
                    onToggleFavorite = { receiver ->
                        lifecycleScope.launch { app.settings.toggleFavorite(receiver) }
                    },
                    onRename = { receiver, name ->
                        lifecycleScope.launch { app.settings.renameFavorite(receiver.id, name) }
                    },
                    onCast = { receiver -> openCast(receiver) },
                    onStop = { CastService.stop(this@MainActivity) },
                    onCaptureModeChange = { mode ->
                        lifecycleScope.launch { app.settings.setCaptureMode(mode) }
                    },
                    onAudioSourceChange = { source ->
                        lifecycleScope.launch { app.settings.setAudioSource(source) }
                    },
                    onQualityChange = { quality ->
                        lifecycleScope.launch { app.settings.setQuality(quality) }
                    },
                    onFrameRateChange = { frameRate ->
                        lifecycleScope.launch { app.settings.setFrameRate(frameRate) }
                    },
                    onCatchUpChange = { enabled ->
                        lifecycleScope.launch { app.settings.setCatchUp(enabled) }
                    },
                    onAddReceiver = { receiver ->
                        lifecycleScope.launch { app.settings.toggleFavorite(receiver) }
                    },
                )
            }
        }
    }

    private fun openCast(receiver: org.fscreen.data.Receiver) {
        startActivity(
            Intent(this, CastActivity::class.java)
                .putExtra(CastActivity.EXTRA_RECEIVER, receiver.toJson().toString())
        )
    }

    private fun requestLocalNetwork() {
        if (!LocalNetworkAccess.isSupported()) {
            localNetworkGranted = true
            return
        }
        if (shouldShowRequestPermissionRationale(LocalNetworkAccess.PERMISSION) || !askedLocalNetwork) {
            askedLocalNetwork = true
            localNetworkLauncher.launch(LocalNetworkAccess.PERMISSION)
        } else {
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            )
        )
    }

    override fun onResume() {
        super.onResume()
        localNetworkGranted = LocalNetworkAccess.isGranted(this)
    }

    override fun onStart() {
        super.onStart()
        app.discovery.start()
    }

    override fun onStop() {
        app.discovery.stop()
        super.onStop()
    }
}
