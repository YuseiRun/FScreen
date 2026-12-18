package org.fscreen.fcast

import android.util.Log
import com.google.flatbuffers.FlatBufferBuilder
import org.fscreen.fcast.v4.flat.DeviceInfo
import org.fscreen.fcast.v4.flat.Load
import org.fscreen.fcast.v4.flat.MediaItem
import org.fscreen.fcast.v4.flat.MediaSource
import org.fscreen.fcast.v4.flat.Message
import org.fscreen.fcast.v4.flat.Packet
import org.fscreen.fcast.v4.flat.ReceiverIntroduction
import org.fscreen.fcast.v4.flat.SenderIntroduction
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * FCast v4 (FlatBuffers over pinned TLS) control client.
 *
 * Mirrors the desktop sender's media path: once the receiver's capabilities
 * are known, it sends a `Load` for the live MPEG-TS URL the app serves.
 */
class FcastV4Client(
    private val address: String,
    private val port: Int,
    private val fingerprint: String,
    private val listener: FcastListener,
    private val tlsUpgrader: TlsUpgrader = TlsUpgrader { socket, host, port, fingerprint ->
        upgradeToTls(socket, host, port, fingerprint)
    },
) : FcastClient {

    fun interface TlsUpgrader {
        fun upgrade(socket: Socket, host: String, port: Int, fingerprint: String): Socket
    }

    private val writeLock = Any()
    private val closed = AtomicBoolean(false)

    @Volatile private var socket: Socket? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var running = false
    @Volatile private var receiverVersion = 0
    private var input: DataInputStream? = null
    private var reader: Thread? = null

    override fun connect(timeoutMs: Int): Boolean {
        try {
            val raw = Socket()
            raw.connect(InetSocketAddress(InetAddress.getByName(address), port), timeoutMs)
            raw.tcpNoDelay = true
            raw.soTimeout = timeoutMs

            writePacket(raw.getOutputStream(), OP_VERSION, JSONObject().put("version", VERSION).toString().toByteArray())
            val versionPacket = readPacket(DataInputStream(raw.getInputStream()))
            if (versionPacket == null || versionPacket.first != OP_VERSION) {
                raw.close()
                return false
            }
            receiverVersion = runCatching {
                JSONObject(String(versionPacket.second)).optInt("version", 0)
            }.getOrDefault(0)
            if (receiverVersion < 4) {
                raw.close()
                return false
            }

            val sslSocket = tlsUpgrader.upgrade(raw, address, port, fingerprint)
            sslSocket.soTimeout = timeoutMs

            socket = sslSocket
            output = BufferedOutputStream(sslSocket.getOutputStream())
            running = true
            val inputStream = DataInputStream(BufferedInputStream(sslSocket.getInputStream()))
            input = inputStream

            sendIntroduction()
            if (!awaitReceiverIntroduction(inputStream)) {
                close()
                return false
            }
            sslSocket.soTimeout = 0
            reader = thread(name = "fcast-v4-reader") { readLoop(inputStream) }
            listener.onReady(receiverVersion)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "connect failed", e)
            close()
            return false
        }
    }

    override fun play(container: String, url: String, title: String?): Boolean {
        return writePacket(output, OP_FLATBUF, buildLoad(container, url, title))
    }

    override fun close() {
        running = false
        runCatching { socket?.close() }
        socket = null
        output = null
        input = null
        reader?.interrupt()
        reader = null
    }

    private fun sendIntroduction() {
        writePacket(output, OP_FLATBUF, buildSenderIntroduction("FScreen", APP_VERSION))
    }

    /**
     * Waits for the receiver's introduction and checks that it can play an
     * HTTP MPEG-TS stream. Returns false when the receiver cannot.
     */
    private fun awaitReceiverIntroduction(input: DataInputStream): Boolean {
        while (running) {
            val packet = readPacket(input) ?: return false
            when (packet.first) {
                OP_PING -> writePacket(output, OP_PONG, null)
                OP_PONG -> Unit
                OP_FLATBUF -> {
                    val message = Packet.getRootAsPacket(ByteBuffer.wrap(packet.second))
                    when (message.payloadType()) {
                        Message.ReceiverIntroduction -> {
                            val intro = message.payload(ReceiverIntroduction()) as? ReceiverIntroduction
                                ?: return false
                            val media = intro.capabilities()?.media() ?: return false
                            val protocols = (0 until media.protocolsLength()).mapNotNull { media.protocols(it) }
                            val containers = (0 until media.containersLength()).mapNotNull { media.containers(it) }
                            Log.i(TAG, "Receiver capabilities: protocols=$protocols containers=$containers mirroring=${media.mirroring()}")
                            return protocols.contains("http") && containers.contains("mpegts")
                        }
                        Message.Error -> return false
                        else -> Unit
                    }
                }
            }
        }
        return false
    }

    private fun readLoop(input: DataInputStream) {
        var reason: String? = null
        try {
            while (running) {
                val packet = readPacket(input) ?: break
                when (packet.first) {
                    OP_PING -> writePacket(output, OP_PONG, null)
                    OP_PONG -> Unit
                    OP_FLATBUF -> handleFlatbuf(packet.second)
                    else -> Unit
                }
            }
        } catch (e: Exception) {
            if (running) reason = e.message ?: e.javaClass.simpleName
        } finally {
            close()
            if (closed.compareAndSet(false, true)) listener.onClosed(reason)
        }
    }

    private fun handleFlatbuf(body: ByteArray) {
        val message = Packet.getRootAsPacket(ByteBuffer.wrap(body))
        when (message.payloadType()) {
            Message.StopPlayback -> listener.onRemoteStop()
            Message.PlaybackStateChanged -> {
                val changed = message.payload(org.fscreen.fcast.v4.flat.PlaybackStateChanged())
                    as? org.fscreen.fcast.v4.flat.PlaybackStateChanged
                when (changed?.state()) {
                    org.fscreen.fcast.v4.flat.PlaybackState.Paused -> listener.onRemotePause()
                    org.fscreen.fcast.v4.flat.PlaybackState.Playing -> listener.onRemoteResume()
                    else -> Unit
                }
            }
            Message.Error -> Log.w(TAG, "Receiver reported an error")
            else -> Unit
        }
    }

    internal class PinnedTrustManager(private val expected: String) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val cert = chain?.firstOrNull() ?: throw CertificateException("Receiver sent no certificate")
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
            val actual = Base64.getEncoder().encodeToString(digest)
            if (!MessageDigest.isEqual(actual.toByteArray(), expected.toByteArray())) {
                throw CertificateException("Receiver certificate does not match the pinned fingerprint")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        private const val TAG = "FcastV4Client"
        private const val VERSION = 4
        private const val APP_VERSION = "0.1.0"
        private const val MAX_PACKET = 512 * 1024

        private const val OP_VERSION = 11
        private const val OP_PING = 12
        private const val OP_PONG = 13
        private const val OP_FLATBUF = 20

        internal fun buildLoad(container: String, url: String, title: String?): ByteArray {
            val builder = FlatBufferBuilder(1024)
            val containerOffset = builder.createString(container)
            val urlOffset = builder.createString(url)
            val titleOffset = title?.let { builder.createString(it) } ?: 0

            MediaItem.startMediaItem(builder)
            MediaItem.addContainer(builder, containerOffset)
            MediaItem.addSourceUrl(builder, urlOffset)
            if (titleOffset != 0) MediaItem.addTitle(builder, titleOffset)
            val item = MediaItem.endMediaItem(builder)

            val load = Load.createLoad(builder, MediaSource.Single, item)
            val packet = Packet.createPacket(builder, Message.Load, load)
            builder.finish(packet)
            return builder.sizedByteArray()
        }

        internal fun buildSenderIntroduction(displayName: String, appVersion: String): ByteArray {            val builder = FlatBufferBuilder(256)
            val displayNameOffset = builder.createString(displayName)
            val appNameOffset = builder.createString(displayName)
            val appVersionOffset = builder.createString(appVersion)
            val deviceInfo = DeviceInfo.createDeviceInfo(
                builder,
                displayNameOffset,
                appNameOffset,
                appVersionOffset,
            )
            val introduction = SenderIntroduction.createSenderIntroduction(builder, deviceInfo)
            val packet = Packet.createPacket(builder, Message.SenderIntroduction, introduction)
            builder.finish(packet)
            return builder.sizedByteArray()
        }

        internal fun upgradeToTls(raw: Socket, host: String, port: Int, fingerprint: String): SSLSocket {
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(PinnedTrustManager(fingerprint)), SecureRandom())
            val sslSocket = sslContext.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            val tls13 = sslSocket.supportedProtocols.filter { it == "TLSv1.3" }
            require(tls13.isNotEmpty()) { "TLS 1.3 is not supported on this device" }
            sslSocket.enabledProtocols = tls13.toTypedArray()
            sslSocket.startHandshake()
            return sslSocket
        }

        private fun writePacket(output: OutputStream?, opcode: Int, body: ByteArray?): Boolean {            if (output == null) return false
            val bytes = body ?: ByteArray(0)
            return try {
                synchronized(output) {
                    val size = bytes.size + 1
                    output.write(size and 0xFF)
                    output.write((size ushr 8) and 0xFF)
                    output.write((size ushr 16) and 0xFF)
                    output.write((size ushr 24) and 0xFF)
                    output.write(opcode)
                    if (bytes.isNotEmpty()) output.write(bytes)
                    output.flush()
                }
                true
            } catch (e: Exception) {
                Log.w(TAG, "send failed", e)
                false
            }
        }

        private fun readPacket(input: DataInputStream): Pair<Int, ByteArray>? {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            val b2 = input.read()
            val b3 = input.read()
            if (b1 < 0 || b2 < 0 || b3 < 0) return null
            val size = b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
            if (size <= 0 || size > MAX_PACKET) return null
            val opcode = input.read()
            if (opcode < 0) return null
            val body = ByteArray(size - 1)
            input.readFully(body)
            return opcode to body
        }
    }
}
