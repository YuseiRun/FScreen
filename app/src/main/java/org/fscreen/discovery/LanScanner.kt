package org.fscreen.discovery

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fscreen.cast.LanAddress
import org.fscreen.data.Receiver
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Finds FCast receivers that do not advertise over mDNS (or when multicast is
 * blocked) by probing port 46899 on the local /24 and asking for the FCast
 * version with a normal v3 handshake.
 */
class LanScanner(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val _results = MutableStateFlow<List<Receiver>>(emptyList())
    val results: StateFlow<List<Receiver>> = _results.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun scan() {
        if (_scanning.value) return
        val local = LanAddress.find(appContext)
        if (local == null) {
            _message.value = "No Wi-Fi/LAN address available"
            return
        }
        val prefix = local.substringBeforeLast('.', "")
        if (prefix.isEmpty()) return
        scope.launch {
            _scanning.value = true
            _message.value = "Scanning $prefix.0/24…"
            try {
                val found = withContext(Dispatchers.IO.limitedParallelism(PARALLELISM)) {
                    (1..254).map { host ->
                        async { probe("$prefix.$host") }
                    }.awaitAll().filterNotNull()
                }
                _results.value = (found + _results.value)
                    .distinctBy { it.id }
                    .sortedBy { it.label.lowercase() }
                _message.value = if (found.isEmpty()) {
                    "No FCast receivers on $prefix.0/24"
                } else {
                    "Found ${found.size} receiver(s)"
                }
                Log.i(TAG, "Scan finished: ${found.size} receiver(s)")
            } finally {
                _scanning.value = false
            }
        }
    }

    private fun probe(host: String): Receiver? {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, PORT), CONNECT_TIMEOUT_MS)
                socket.soTimeout = READ_TIMEOUT_MS
                val output = socket.getOutputStream()
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                writePacket(output, OP_VERSION, """{"version":3}""".toByteArray())

                var version = 0
                var name: String? = null
                val versionPacket = readPacket(input) ?: return null
                if (versionPacket.first == OP_VERSION) {
                    version = runCatching {
                        JSONObject(String(versionPacket.second)).optInt("version", 0)
                    }.getOrDefault(0)
                }
                // The v3 receiver follows up with an Initial message carrying its name.
                val initial = runCatching { readPacket(input) }.getOrNull()
                if (initial?.first == OP_INITIAL) {
                    val json = runCatching { JSONObject(String(initial.second)) }.getOrNull()
                    name = json?.optString("displayName")?.takeIf { it.isNotBlank() }
                        ?: json?.optString("appName")?.takeIf { it.isNotBlank() }
                }
                if (version <= 0) return null
                val label = name ?: host
                Receiver(
                    id = Receiver.idFor(label, host, null),
                    name = label,
                    address = host,
                    port = PORT,
                    protocol = version,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val TAG = "LanScanner"
        private const val PORT = 46899
        private const val PARALLELISM = 32
        private const val CONNECT_TIMEOUT_MS = 300
        private const val READ_TIMEOUT_MS = 600
        private const val OP_VERSION = 11
        private const val OP_INITIAL = 14

        private fun writePacket(output: OutputStream, opcode: Int, body: ByteArray) {
            val size = body.size + 1
            output.write(size and 0xFF)
            output.write((size ushr 8) and 0xFF)
            output.write((size ushr 16) and 0xFF)
            output.write((size ushr 24) and 0xFF)
            output.write(opcode)
            output.write(body)
            output.flush()
        }

        private fun readPacket(input: DataInputStream): Pair<Int, ByteArray>? {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            val b2 = input.read()
            val b3 = input.read()
            if (b1 < 0 || b2 < 0 || b3 < 0) return null
            val size = b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
            if (size <= 0 || size > 1 shl 20) return null
            val opcode = input.read()
            if (opcode < 0) return null
            val body = ByteArray(size - 1)
            input.readFully(body)
            return opcode to body
        }
    }
}
