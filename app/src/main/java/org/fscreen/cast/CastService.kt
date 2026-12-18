package org.fscreen.cast

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import org.fscreen.FScreenApp
import org.fscreen.MainActivity
import org.fscreen.R
import org.fscreen.data.AudioSource
import org.fscreen.data.CaptureMode
import org.fscreen.data.Receiver
import org.fscreen.data.StreamFrameRate
import org.fscreen.data.StreamQuality
import org.json.JSONObject
import java.util.concurrent.Executors

class CastService : Service() {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    @Volatile private var session: CastSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> endSession()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val receiver = intent.getStringExtra(EXTRA_RECEIVER)?.let(::parseReceiver) ?: run {
            endSession()
            return
        }
        val captureMode = intent.getStringExtra(EXTRA_CAPTURE_MODE)
            ?.let { runCatching { CaptureMode.valueOf(it) }.getOrNull() }
            ?: CaptureMode.ENTIRE_SCREEN
        val audioSource = intent.getStringExtra(EXTRA_AUDIO_SOURCE)
            ?.let { runCatching { AudioSource.valueOf(it) }.getOrNull() }
            ?: AudioSource.APP_AUDIO
        val quality = intent.getStringExtra(EXTRA_QUALITY)
            ?.let { runCatching { StreamQuality.valueOf(it) }.getOrNull() }
            ?: StreamQuality.AUTO
        val frameRate = intent.getStringExtra(EXTRA_FRAME_RATE)
            ?.let { runCatching { StreamFrameRate.valueOf(it) }.getOrNull() }
            ?: StreamFrameRate.AUTO
        val catchUp = intent.getBooleanExtra(EXTRA_CATCH_UP, false)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            endSession()
            return
        }

        // A new consent token cannot be combined with an old session.
        teardown()

        startForeground(
            NOTIFICATION_ID,
            buildNotification("Connecting to ${receiver.label}…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )

        val manager = getSystemService(MediaProjectionManager::class.java)
        val mediaProjection = runCatching { manager.getMediaProjection(resultCode, resultData) }
            .getOrNull()
        if (mediaProjection == null) {
            Log.w(TAG, "MediaProjection was not granted")
            endSession()
            return
        }
        projection = mediaProjection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post { endSession() }
            }
        }
        projectionCallback = callback
        mediaProjection.registerCallback(callback, mainHandler)

        val app = application as FScreenApp
        app.appScope.launch {
            app.settings.rememberRecent(receiver)
            app.settings.refreshFavorite(receiver)
        }

        executor.execute {
            val newSession = CastSession(
                context = this,
                projection = mediaProjection,
                receiver = receiver,
                captureMode = captureMode,
                audioSource = audioSource,
                quality = quality,
                frameRate = frameRate,
                catchUp = catchUp,
                onEnded = { reason ->
                    if (reason != null) Log.i(TAG, "Cast ended: $reason")
                    mainHandler.post { endSession() }
                },
            )
            session = newSession
            try {
                newSession.start()
                updateNotification("Casting to ${receiver.label}")
            } catch (e: Exception) {
                Log.w(TAG, "Could not start cast", e)
                CastState.reportError(e.message ?: "Could not start casting")
                mainHandler.post { endSession() }
            }
        }
    }

    private fun teardown() {
        runCatching { session?.stop() }
        session = null
        projectionCallback?.let { callback ->
            runCatching { projection?.unregisterCallback(callback) }
        }
        projectionCallback = null
        runCatching { projection?.stop() }
        projection = null
        CastState.stop()
    }

    private fun endSession() {
        teardown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        teardown()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Casting", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CastService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle("FScreen")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .addAction(R.drawable.ic_cast, "Stop", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun parseReceiver(raw: String): Receiver? = runCatching {
        Receiver.fromJson(JSONObject(raw))
    }.getOrNull()

    companion object {
        private const val TAG = "CastService"
        private const val CHANNEL_ID = "casting"
        private const val NOTIFICATION_ID = 42

        const val ACTION_START = "org.fscreen.action.START"
        const val ACTION_STOP = "org.fscreen.action.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_RECEIVER = "receiver"
        const val EXTRA_CAPTURE_MODE = "capture_mode"
        const val EXTRA_AUDIO_SOURCE = "audio_source"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_FRAME_RATE = "frame_rate"
        const val EXTRA_CATCH_UP = "catch_up"

        fun stop(context: Context) {
            context.stopService(Intent(context, CastService::class.java))
        }

        fun start(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            receiver: Receiver,
            captureMode: CaptureMode,
            audioSource: AudioSource,
            quality: StreamQuality,
            frameRate: StreamFrameRate,
            catchUp: Boolean,
        ) {
            val intent = Intent(context, CastService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, resultData)
                .putExtra(EXTRA_RECEIVER, receiver.toJson().toString())
                .putExtra(EXTRA_CAPTURE_MODE, captureMode.name)
                .putExtra(EXTRA_AUDIO_SOURCE, audioSource.name)
                .putExtra(EXTRA_QUALITY, quality.name)
                .putExtra(EXTRA_FRAME_RATE, frameRate.name)
                .putExtra(EXTRA_CATCH_UP, catchUp)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
