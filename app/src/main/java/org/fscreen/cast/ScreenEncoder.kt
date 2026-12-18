package org.fscreen.cast

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import android.view.WindowManager
import org.fscreen.data.StreamFrameRate
import org.fscreen.data.StreamQuality
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.concurrent.thread

/**
 * MediaProjection -> VirtualDisplay -> hardware H.264 encoder.
 */
class ScreenEncoder(
    private val context: Context,
    private val projection: MediaProjection,
    private var quality: StreamQuality = StreamQuality.AUTO,
    private var frameRate: StreamFrameRate = StreamFrameRate.AUTO,
    private val onFrame: (data: ByteArray, ptsUs: Long, keyFrame: Boolean, csd: ByteArray?) -> Unit,
) {
    private var codec: MediaCodec? = null
    private var surface: android.view.Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var drainThread: Thread? = null
    @Volatile private var running = false
    private var csd: ByteArray? = null

    @Volatile var width: Int = 0
        private set
    @Volatile var height: Int = 0
        private set

    @Synchronized
    fun start() {
        if (running) return
        val maxLongEdge = quality.maxLongEdge ?: AUTO_MAX_LONG_EDGE
        val fps = frameRate.fps ?: DEFAULT_FRAME_RATE
        val (w, h, dpi) = targetSize(context, maxLongEdge)
        width = w
        height = h
        val bitrate = (w.toLong() * h * fps * 0.12)
            .toInt()
            .coerceIn(1_000_000, 12_000_000)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()
        codec = encoder
        surface = inputSurface
        virtualDisplay = projection.createVirtualDisplay(
            "FScreen",
            w,
            h,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            inputSurface,
            null,
            null,
        )
        running = true
        drainThread = thread(name = "fscreen-video") { drain(encoder) }
        Log.i(TAG, "Video capture started at ${w}x$h, $bitrate bps")
    }

    fun requestKeyFrame() {
        val encoder = codec ?: return
        runCatching {
            encoder.setParameters(android.os.Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            })
        }
    }

    /**
     * Restarts the video encoder at a different resolution. Used by Auto
     * quality when the receiver falls behind. The muxer keeps running, so the
     * receiver just sees a new SPS/PPS and keyframe.
     */
    @Synchronized
    fun changeQuality(newQuality: StreamQuality) {
        if (quality == newQuality) return
        quality = newQuality
        if (running) {
            stop()
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { surface?.release() }
        surface = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        csd = null
        drainThread?.interrupt()
        drainThread = null
    }

    private fun drain(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var frames = 0
        try {
            while (running) {
                when (val index = encoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = encoder.outputFormat
                        val sps = outFormat.getByteBuffer("csd-0")?.let(::toBytes)
                        val pps = outFormat.getByteBuffer("csd-1")?.let(::toBytes)
                        csd = when {
                            sps != null && pps != null -> sps + pps
                            sps != null -> sps
                            else -> null
                        }
                        Log.i(TAG, "Output format changed, csd=${csd?.size ?: 0} bytes")
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else -> {
                        if (index >= 0) {
                            val buffer = encoder.getOutputBuffer(index)
                            if (buffer != null &&
                                info.size > 0 &&
                                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                frames++
                                if (frames <= 3 || frames % 60 == 0) {
                                    Log.i(
                                        TAG,
                                        "encoded frame $frames size=${info.size} flags=${info.flags} pts=${info.presentationTimeUs}",
                                    )
                                }
                                val data = ByteArray(info.size)
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                buffer.get(data)
                                val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                                onFrame(data, info.presentationTimeUs, key, csd)
                            }
                            encoder.releaseOutputBuffer(index, false)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (running) Log.w(TAG, "Video drain failed", e)
        }
        Log.i(TAG, "Video drain stopped after $frames frames")
    }

    private fun toBytes(buffer: ByteBuffer): ByteArray {
        val copy = buffer.duplicate()
        val bytes = ByteArray(copy.remaining())
        copy.get(bytes)
        return bytes
    }

    private fun targetSize(context: Context, maxLongEdge: Int): Triple<Int, Int, Int> {
        val dpi = context.resources.displayMetrics.densityDpi
        val screenWidth: Int
        val screenHeight: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
        } else {
            @Suppress("DEPRECATION")
            val metrics = android.util.DisplayMetrics().also {
                context.getSystemService(DisplayManager::class.java)
                    .getDisplay(android.view.Display.DEFAULT_DISPLAY)
                    .getRealMetrics(it)
            }
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
        }
        val longest = max(screenWidth, screenHeight)
        val scale = min(1f, maxLongEdge.toFloat() / longest)
        val w = ((screenWidth * scale).roundToInt() / 2 * 2).coerceAtLeast(320)
        val h = ((screenHeight * scale).roundToInt() / 2 * 2).coerceAtLeast(240)
        return Triple(w, h, dpi)
    }

    companion object {
        private const val TAG = "ScreenEncoder"
        private const val DEFAULT_FRAME_RATE = 30
        const val MAX_LONG_EDGE = 1280
        private const val AUTO_MAX_LONG_EDGE = 854 // 480p starting point for Auto
    }
}
