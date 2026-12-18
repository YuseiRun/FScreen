package org.fscreen.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.fscreen.data.Receiver
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds FCast receivers on the LAN via mDNS.
 *
 * FCast v4 receivers advertise `v=4` and `fp=<certificate fingerprint>`; the
 * Kodi receiver advertises `version=3`. Both are discovered here; the protocol
 * version decides which cast transport is used.
 */
class ReceiverDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val nsd: NsdManager = appContext.getSystemService(NsdManager::class.java)
    private val _receivers = MutableStateFlow<List<Receiver>>(emptyList())
    val receivers: StateFlow<List<Receiver>> = _receivers.asStateFlow()

    private val byService = ConcurrentHashMap<String, Receiver>()
    private val resolveQueue = LinkedBlockingQueue<NsdServiceInfo>()
    private val running = AtomicBoolean(false)
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var resolverThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        acquireMulticastLock()
        startResolver()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.i(TAG, "Discovery started for $serviceType")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains(SERVICE_TYPE)) resolveQueue.offer(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                byService.remove(service.serviceName)?.let { removed ->
                    if (byService.values.none { it.id == removed.id }) {
                        publish()
                    }
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.i(TAG, "Discovery stopped for $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery failed to start: $errorCode")
                running.set(false)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery failed to stop: $errorCode")
            }
        }
        discoveryListener = listener
        runCatching {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            Log.w(TAG, "Could not start mDNS discovery", it)
            running.set(false)
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        discoveryListener?.let { listener ->
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        resolverThread?.interrupt()
        resolverThread = null
        multicastLock?.let { if (it.isHeld) it.release() }
        multicastLock = null
    }

    private fun startResolver() {
        resolverThread = Thread({
            while (running.get()) {
                val service = try {
                    resolveQueue.poll(500, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    null
                } ?: continue
                resolve(service)
            }
        }, "fcast-mdns-resolver").apply { isDaemon = true; start() }
    }

    @Suppress("DEPRECATION")
    private fun resolve(service: NsdServiceInfo) {
        val latch = CountDownLatch(1)
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Resolve failed for ${serviceInfo.serviceName}: $errorCode")
                latch.countDown()
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                onResolved(serviceInfo)
                latch.countDown()
            }
        }
        runCatching { nsd.resolveService(service, listener) }
            .onFailure { latch.countDown() }
        latch.await(5, TimeUnit.SECONDS)
    }

    private fun onResolved(info: NsdServiceInfo) {
        val host = info.host?.hostAddress ?: return
        val txt = info.attributes.orEmpty().mapValues { (_, value) ->
            value?.toString(Charsets.UTF_8) ?: ""
        }
        val protocol = (txt["v"] ?: txt["version"])?.toIntOrNull() ?: 1
        val fingerprint = txt["fp"]?.takeIf { it.isNotBlank() }
        val name = info.serviceName
            .takeIf { it.isNotBlank() }
            ?: txt["appName"]?.takeIf { it.isNotBlank() }
            ?: host
        val receiver = Receiver(
            id = Receiver.idFor(name, host, fingerprint),
            name = name,
            address = host,
            port = info.port.takeIf { it > 0 } ?: 46899,
            protocol = protocol,
            fingerprint = fingerprint,
        )
        byService[info.serviceName] = receiver
        publish()
    }

    private fun publish() {
        val unique = byService.values
            .distinctBy { it.id }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        _receivers.value = unique
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifi = appContext.getSystemService(WifiManager::class.java)
            multicastLock = wifi.createMulticastLock("fscreen-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    companion object {
        private const val TAG = "ReceiverDiscovery"
        const val SERVICE_TYPE = "_fcast._tcp"
    }
}
