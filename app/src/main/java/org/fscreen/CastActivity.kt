package org.fscreen

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fscreen.cast.CastService
import org.fscreen.cast.CastState
import org.fscreen.data.AudioSource
import org.fscreen.data.CaptureMode
import org.fscreen.data.Receiver
import org.fscreen.data.StreamFrameRate
import org.fscreen.data.StreamQuality
import org.json.JSONObject

/**
 * Invisible activity that obtains Android's screen-capture consent and starts
 * [CastService]. Used by the app UI and by the Quick Settings tiles.
 */
class CastActivity : ComponentActivity() {
    private var receiver: Receiver? = null
    private var captureMode = CaptureMode.ENTIRE_SCREEN
    private var audioSource = AudioSource.APP_AUDIO
    private var quality = StreamQuality.AUTO
    private var frameRate = StreamFrameRate.AUTO
    private var catchUp = true

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val target = receiver
                if (target != null) {
                    CastService.start(
                        context = this,
                        resultCode = result.resultCode,
                        resultData = data,
                        receiver = target,
                        captureMode = captureMode,
                        audioSource = audioSource,
                        quality = quality,
                        frameRate = frameRate,
                        catchUp = catchUp,
                    )
                }
            } else {
                Toast.makeText(this, "Screen capture was not granted", Toast.LENGTH_SHORT).show()
            }
            finish()
        }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants[Manifest.permission.RECORD_AUDIO] == false) {
                audioSource = AudioSource.OFF
            }
            launchProjection()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (CastState.isCasting) {
            CastService.stop(this)
            Toast.makeText(this, "Cast stopped", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val raw = intent.getStringExtra(EXTRA_RECEIVER)
        if (raw == null) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        receiver = runCatching { Receiver.fromJson(JSONObject(raw)) }.getOrNull()
        if (receiver == null) {
            finish()
            return
        }

        val app = application as FScreenApp
        lifecycleScope.launch {
            val settings = app.settings.snapshot()
            captureMode = settings.captureMode
            audioSource = settings.audioSource
            quality = settings.quality
            frameRate = settings.frameRate
            catchUp = settings.catchUp
            requestPermissionsThenProjection()
        }
    }

    private fun requestPermissionsThenProjection() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this@CastActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (audioSource != AudioSource.OFF &&
                ContextCompat.checkSelfPermission(this@CastActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= 37 &&
                ContextCompat.checkSelfPermission(this@CastActivity, "android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED
            ) {
                add("android.permission.ACCESS_LOCAL_NETWORK")
            }
        }
        if (needed.isEmpty()) launchProjection()
        else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun launchProjection() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val config = if (captureMode == CaptureMode.SINGLE_APP) {
                MediaProjectionConfig.createConfigForUserChoice()
            } else {
                MediaProjectionConfig.createConfigForDefaultDisplay()
            }
            manager.createScreenCaptureIntent(config)
        } else {
            if (captureMode == CaptureMode.SINGLE_APP) {
                Toast.makeText(this, "Single-app sharing needs Android 14+", Toast.LENGTH_SHORT).show()
            }
            manager.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    companion object {
        const val EXTRA_RECEIVER = "receiver"
    }
}
