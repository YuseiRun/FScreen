package org.fscreen.cast

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.util.Log
import org.fscreen.data.AudioSource
import kotlin.concurrent.thread

/**
 * Captures app playback (AudioPlaybackCapture) or the microphone and encodes
 * it to AAC access units.
 */
class AudioEncoder(
    private val context: Context,
    private val projection: MediaProjection,
    private val source: AudioSource,
    private val onFrame: (aac: ByteArray, ptsUs: Long, sampleRate: Int, channels: Int) -> Unit,
) {
    private var record: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    private var sampleRate = 44100
    private var channels = 2

    fun start() {
        if (running || source == AudioSource.OFF) return
        running = true
        thread = thread(name = "fscreen-audio") {
            try {
                runLoop()
            } catch (e: Exception) {
                Log.w(TAG, "Audio capture failed", e)
            } finally {
                release()
            }
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
        runCatching { record?.stop() }
        release()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun runLoop() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("RECORD_AUDIO permission is required for audio capture")
        }
        val isPlayback = source == AudioSource.APP_AUDIO
        channels = if (isPlayback) 2 else 1
        val channelMask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        require(minBuffer > 0) { "AudioRecord unavailable" }

        val builder = AudioRecord.Builder()
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build()
            )
            .setBufferSizeInBytes(minBuffer * 2)

        if (isPlayback) {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            builder.setAudioPlaybackCaptureConfig(config)
        } else {
            builder.setAudioSource(MediaRecorder.AudioSource.MIC)
        }

        val audioRecord = builder.build()
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            throw IllegalStateException("AudioRecord could not be initialized")
        }
        record = audioRecord

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        codec = encoder

        audioRecord.startRecording()
        val pcm = ShortArray(2048)
        val startUs = System.nanoTime() / 1000
        var samplesRead = 0L
        val info = MediaCodec.BufferInfo()

        while (running) {
            val read = audioRecord.read(pcm, 0, pcm.size)
            if (read <= 0) continue
            val ptsUs = startUs + samplesRead * 1_000_000L / sampleRate
            samplesRead += read

            val inputIndex = encoder.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                val input = encoder.getInputBuffer(inputIndex)!!
                input.clear()
                val byteCount = read * 2
                input.put(shortArrayToBytes(pcm, read, byteCount))
                encoder.queueInputBuffer(inputIndex, 0, byteCount, ptsUs, 0)
            }

            while (true) {
                val outIndex = encoder.dequeueOutputBuffer(info, 0)
                if (outIndex < 0) break
                val out = encoder.getOutputBuffer(outIndex)
                if (out != null &&
                    info.size > 0 &&
                    info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                ) {
                    val data = ByteArray(info.size)
                    out.position(info.offset)
                    out.limit(info.offset + info.size)
                    out.get(data)
                    onFrame(data, info.presentationTimeUs, sampleRate, channels)
                }
                encoder.releaseOutputBuffer(outIndex, false)
            }
        }
    }

    private fun shortArrayToBytes(shorts: ShortArray, count: Int, byteCount: Int): ByteArray {
        val bytes = ByteArray(byteCount)
        var j = 0
        for (i in 0 until count) {
            val value = shorts[i].toInt()
            bytes[j++] = (value and 0xFF).toByte()
            bytes[j++] = ((value shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun release() {
        running = false
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
    }

    companion object {
        private const val TAG = "AudioEncoder"
    }
}
