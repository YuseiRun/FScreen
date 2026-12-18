package org.fscreen.cast

import android.content.Context
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.util.Log
import org.fscreen.data.AudioSource
import org.fscreen.data.CaptureMode
import org.fscreen.data.Receiver
import org.fscreen.data.StreamFrameRate
import org.fscreen.data.StreamQuality
import org.fscreen.fcast.FcastClient
import org.fscreen.fcast.FcastListener
import org.fscreen.fcast.FcastV3Client
import org.fscreen.fcast.FcastV4Client
import kotlin.concurrent.thread

/**
 * One live cast: screen/audio capture -> MPEG-TS -> local HTTP -> FCast v3
 * receiver (Kodi) which plays the stream URL.
 */
class CastSession(
    private val context: Context,
    private val projection: MediaProjection,
    private val receiver: Receiver,
    @Suppress("unused") private val captureMode: CaptureMode,
    private val audioSource: AudioSource,
    private val quality: StreamQuality,
    private val frameRate: StreamFrameRate,
    private val catchUp: Boolean,
    private val onEnded: (reason: String?) -> Unit,
) {
    private val liveStream = LiveStream(if (catchUp) CATCH_UP_QUEUE else FULL_QUEUE)
    private val muxer = TsMuxer { liveStream.write(it) }
    private val server = LiveHttpServer(liveStream)
    private var screenEncoder: ScreenEncoder? = null
    private var audioEncoder: AudioEncoder? = null
    private var fcast: FcastClient? = null

    @Volatile private var stopped = false
    @Volatile private var playSent = false
    private var videoFrames = 0L
    private var autoThread: Thread? = null
    private var mutedByUs = false
    private var url: String = ""

    private val listener = object : FcastListener {
        override fun onReady(version: Int) {
            Log.i(TAG, "FCast receiver ready, protocol v$version")
            maybePlay()
        }

        override fun onClosed(reason: String?) {
            if (!stopped) onEnded(reason ?: "Connection to receiver closed")
        }

        override fun onRemoteStop() {
            if (!stopped) onEnded("Stopped from receiver")
        }

        override fun onRemotePause() = Unit

        override fun onRemoteResume() {
            screenEncoder?.requestKeyFrame()
        }
    }

    fun start() {
        val ip = LanAddress.find(context) ?: error("No Wi-Fi or LAN address available")
        val port = server.start()
        url = "http://$ip:$port${LiveHttpServer.STREAM_PATH}"
        liveStream.onClientConnected = {
            muxer.startStream()
            screenEncoder?.requestKeyFrame()
        }
        liveStream.onOverflow = {
            if (catchUp) muxer.requestResync()
            screenEncoder?.requestKeyFrame()
        }
        liveStream.onClientDisconnected = {
            if (!stopped) onEnded("Stream closed")
        }

        val wantsV4 = receiver.protocol >= 4 && receiver.fingerprint != null
        var client: FcastClient = if (wantsV4) {
            FcastV4Client(receiver.address, receiver.port, receiver.fingerprint!!, listener)
        } else {
            FcastV3Client(receiver.address, receiver.port, listener)
        }
        if (!client.connect()) {
            client.close()
            if (wantsV4) {
                // The receiver advertised v4 but could not take our stream over
                // v4; most v4 receivers also accept the v3 protocol.
                client = FcastV3Client(receiver.address, receiver.port, listener)
            }
            if (!client.connect()) {
                client.close()
                onEnded("Could not reach ${receiver.label}")
                return
            }
        }
        fcast = client

        val screen = ScreenEncoder(context, projection, quality, frameRate) { data, pts, key, csd ->
            videoFrames++
            if (videoFrames <= 3 || videoFrames % 60L == 0L) {
                Log.i(TAG, "video frame $videoFrames size=${data.size} key=$key pts=$pts")
            }
            muxer.writeVideo(pts, data, key, csd)
        }
        screenEncoder = screen
        screen.start()

        if (audioSource != AudioSource.OFF) {
            mutePhoneIfNeeded()
            val audio = AudioEncoder(context, projection, audioSource) { aac, pts, rate, channels ->
                muxer.writeAudio(pts, aac, rate, channels)
            }
            audioEncoder = audio
            audio.start()
        }

        CastState.start(
            CastState.Session(
                receiver = receiver,
                startedAt = System.currentTimeMillis(),
                streamUrl = url,
                audio = audioSource != AudioSource.OFF,
            )
        )
        Log.i(TAG, "Casting to ${receiver.label} at $url")
        maybePlay()
        startAutoQualityMonitor()
    }

    fun stop() {
        if (stopped) return
        stopped = true
        autoThread?.interrupt()
        autoThread = null
        restorePhoneVolume()
        runCatching { fcast?.close() }
        fcast = null
        runCatching { audioEncoder?.stop() }
        audioEncoder = null
        runCatching { screenEncoder?.stop() }
        screenEncoder = null
        runCatching { server.stop() }
        CastState.stop()
    }

    private fun maybePlay() {
        if (playSent || stopped) return
        val client = fcast ?: return
        playSent = true
        client.play("video/mp2t", url, "FScreen")
    }

    /**
     * Auto quality: starts at 480p and steps down (360p, then 144p) when the
     * receiver has been unable to keep up for a while. It never steps back up,
     * to avoid oscillating.
     */
    private fun startAutoQualityMonitor() {
        if (quality != StreamQuality.AUTO) return
        autoThread = thread(name = "fscreen-auto-quality") {
            var level = StreamQuality.P480
            try {
                while (!stopped) {
                    Thread.sleep(AUTO_CHECK_INTERVAL_MS)
                    if (stopped || !liveStream.hasClient()) continue
                    if (liveStream.backlog() <= AUTO_HIGH_WATERMARK) continue
                    val next = when (level) {
                        StreamQuality.P480 -> StreamQuality.P360
                        StreamQuality.P360 -> StreamQuality.P144
                        else -> null
                    } ?: continue
                    level = next
                    Log.i(TAG, "Auto quality: receiver is behind, dropping to ${next.label}")
                    screenEncoder?.changeQuality(next)
                }
            } catch (_: InterruptedException) {
                // session stopped
            }
        }
    }

    private fun mutePhoneIfNeeded() {
        if (audioSource != AudioSource.APP_AUDIO) return
        val audioManager = context.getSystemService(AudioManager::class.java) ?: return
        if (audioManager.isStreamMute(AudioManager.STREAM_MUSIC)) return
        runCatching {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            mutedByUs = true
        }
    }

    private fun restorePhoneVolume() {
        if (!mutedByUs) return
        mutedByUs = false
        val audioManager = context.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        }
    }

    companion object {
        private const val TAG = "CastSession"
        private const val CATCH_UP_QUEUE = 128
        private const val FULL_QUEUE = 512
        private const val AUTO_CHECK_INTERVAL_MS = 5000L
        private const val AUTO_HIGH_WATERMARK = 150
    }
}
