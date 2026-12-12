package com.exikun00.tessh.core.sync.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.exikun00.tessh.domain.sync.DiscoveredSyncDevice
import com.exikun00.tessh.domain.sync.SyncDeviceIdentity
import com.exikun00.tessh.domain.sync.SyncDiscoveryService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Non-throwing [Executor] wrapper for Android 14+ [NsdManager.registerServiceInfoCallback].
 * [NsdManager.unregisterServiceInfoCallback] delivers `onServiceInfoCallbackUnregistered()`
 * asynchronously on NsdManager's internal HandlerThread; using a shut-down ThreadPoolExecutor
 * causes an uncaught RejectedExecutionException that crashes the process.
 */
internal class SafeCancellableExecutor(
    private val delegate: Executor
) : Executor {
    private val active = AtomicBoolean(true)

    fun deactivate() {
        active.set(false)
    }

    override fun execute(command: Runnable) {
        if (!active.get()) return
        runCatching {
            delegate.execute {
                if (active.get()) {
                    runCatching { command.run() }
                }
            }
        }
    }
}

@Singleton
class NsdSyncDiscoveryService @Inject constructor(
    @param:ApplicationContext private val context: Context
) : SyncDiscoveryService {

    override fun discoverAndAdvertise(
        identity: SyncDeviceIdentity,
        serverPort: Int
    ): Flow<List<DiscoveredSyncDevice>> = callbackFlow {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val multicastLock = runCatching {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiManager?.createMulticastLock("tessh_sync_mdns_lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val active = AtomicBoolean(true)
        val devices = ConcurrentHashMap<String, DiscoveredSyncDevice>()
        val serviceNameToKey = ConcurrentHashMap<String, String>()
        val callbackExecutor = SafeCancellableExecutor(Dispatchers.IO.asExecutor())
        val callbacksLock = Any()
        val infoCallbacks = HashMap<String, NsdManager.ServiceInfoCallback>()

        // Sequential queue for legacy resolveService on API < 34
        val legacyResolveQueue = LinkedBlockingQueue<NsdServiceInfo>()
        val legacyResolving = AtomicBoolean(false)

        fun emitSnapshot() {
            if (!active.get()) return
            val sorted = devices.values
                .sortedWith(compareBy<DiscoveredSyncDevice> { it.deviceName.lowercase() }.thenBy { it.hostAddress })
            trySend(sorted)
        }

        fun handleResolvedInfo(info: NsdServiceInfo) {
            if (!active.get()) return
            val attrs = info.attributes
            val peerDeviceId = attrs[ATTR_DEVICE_ID]?.let { String(it, StandardCharsets.UTF_8) }
                ?: info.serviceName
            if (peerDeviceId == identity.deviceId) return

            val peerDeviceName = attrs[ATTR_DEVICE_NAME]
                ?.let { String(it, StandardCharsets.UTF_8) }
                ?.takeIf { it.isNotBlank() }
                ?: info.serviceName.removePrefix(SERVICE_NAME_PREFIX).ifBlank { "Dispositivo Tessh" }

            val hostAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val addresses = info.hostAddresses
                addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
                    ?: addresses.firstOrNull { !it.isLoopbackAddress }?.hostAddress
            } else {
                @Suppress("DEPRECATION")
                info.host?.hostAddress
            } ?: return

            if (info.port <= 0) return

            val discovered = DiscoveredSyncDevice(
                deviceId = peerDeviceId,
                deviceName = peerDeviceName,
                hostAddress = hostAddress,
                port = info.port,
                isManual = false
            )
            serviceNameToKey[info.serviceName] = peerDeviceId
            devices[peerDeviceId] = discovered
            emitSnapshot()
        }

        fun drainLegacyResolveQueue() {
            if (!active.get()) return
            if (!legacyResolving.compareAndSet(false, true)) return
            val next = legacyResolveQueue.poll()
            if (next == null) {
                legacyResolving.set(false)
                return
            }
            @Suppress("DEPRECATION")
            runCatching {
                nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        legacyResolving.set(false)
                        drainLegacyResolveQueue()
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        handleResolvedInfo(serviceInfo)
                        legacyResolving.set(false)
                        drainLegacyResolveQueue()
                    }
                })
            }.onFailure {
                legacyResolving.set(false)
            }
        }

        val shortId = identity.deviceId.filter { it.isLetterOrDigit() }.take(8).ifBlank { "node" }
        val localServiceName = "$SERVICE_NAME_PREFIX$shortId"
        var registeredServiceName: String? = null

        val registrationListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = serviceInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = localServiceName
            serviceType = SERVICE_TYPE
            port = serverPort
            setAttribute(ATTR_VERSION, "1")
            setAttribute(ATTR_DEVICE_ID, identity.deviceId)
            setAttribute(ATTR_DEVICE_NAME, identity.deviceName.take(40))
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!active.get()) return
                if (!service.serviceType.startsWith(SERVICE_TYPE_PREFIX)) return
                if (service.serviceName == localServiceName || service.serviceName == registeredServiceName) {
                    return
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val callback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            synchronized(callbacksLock) {
                                infoCallbacks.remove(service.serviceName)
                            }
                        }

                        override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                            handleResolvedInfo(updatedInfo)
                        }

                        override fun onServiceLost() {
                            val key = serviceNameToKey.remove(service.serviceName)
                            if (key != null) {
                                devices.remove(key)
                                emitSnapshot()
                            }
                        }

                        override fun onServiceInfoCallbackUnregistered() {
                            synchronized(callbacksLock) {
                                infoCallbacks.remove(service.serviceName)
                            }
                        }
                    }
                    val shouldRegister = synchronized(callbacksLock) {
                        if (!active.get() || infoCallbacks.containsKey(service.serviceName)) {
                            false
                        } else {
                            infoCallbacks[service.serviceName] = callback
                            true
                        }
                    }
                    if (!shouldRegister) return

                    runCatching {
                        nsdManager.registerServiceInfoCallback(service, callbackExecutor, callback)
                    }.onFailure {
                        synchronized(callbacksLock) {
                            infoCallbacks.remove(service.serviceName)
                        }
                    }
                } else {
                    legacyResolveQueue.offer(service)
                    drainLegacyResolveQueue()
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val key = serviceNameToKey.remove(service.serviceName)
                if (key != null) {
                    devices.remove(key)
                    emitSnapshot()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        val registered = runCatching {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
            true
        }.getOrDefault(false)

        val discovering = runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            true
        }.getOrDefault(false)

        trySend(emptyList())

        awaitClose {
            active.set(false)
            callbackExecutor.deactivate()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val toUnregister = synchronized(callbacksLock) {
                    val copy = infoCallbacks.values.toList()
                    infoCallbacks.clear()
                    copy
                }
                toUnregister.forEach { cb ->
                    runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                }
            }
            if (discovering) {
                runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
            }
            if (registered) {
                runCatching { nsdManager.unregisterService(registrationListener) }
            }
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            }
        }
    }

    companion object {
        const val SERVICE_TYPE = "_tessh-sync._tcp."
        private const val SERVICE_TYPE_PREFIX = "_tessh-sync._tcp"
        private const val SERVICE_NAME_PREFIX = "Tessh-"
        private const val ATTR_VERSION = "ver"
        private const val ATTR_DEVICE_ID = "id"
        private const val ATTR_DEVICE_NAME = "dev"
    }
}
