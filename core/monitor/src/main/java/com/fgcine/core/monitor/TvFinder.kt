package com.fgcine.core.monitor

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.concurrent.thread

/** Uma TV que respondeu na rede. */
data class FoundTv(val peer: Peer, val host: String, val port: Int)

/**
 * Procura TVs com o FG Launcher na rede da casa, de dois jeitos ao mesmo tempo: pelo serviço de descoberta do Android e por
 * um chamado curto a todos. Há roteadores que barram um, e celulares que atrasam o outro.
 */
@Suppress("DEPRECATION")
class TvFinder(context: Context, private val onFound: (FoundTv) -> Unit) {
    private val app = context.applicationContext
    private val services = app.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.DiscoveryListener? = null
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var multicast: WifiManager.MulticastLock? = null

    @Synchronized
    fun start() {
        if (listener != null) return
        multicast = runCatching { app.getSystemService(WifiManager::class.java).createMulticastLock("fg-tv").apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val created = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.i(LOG_TAG, "descoberta recusada: $code") }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onServiceFound(info: NsdServiceInfo) = enqueue(info)
        }
        listener = created
        runCatching { services.discoverServices(TvLink.SERVICE, NsdManager.PROTOCOL_DNS_SD, created) }.onFailure { listener = null }
        call()
    }

    @Synchronized
    fun stop() {
        listener?.let { runCatching { services.stopServiceDiscovery(it) } }
        listener = null
        waiting.clear()
        runCatching { multicast?.release() }
        multicast = null
    }

    @Synchronized
    private fun enqueue(info: NsdServiceInfo) {
        waiting.addLast(info)
        resolveNext()
    }

    /** O Android só resolve um endereço por vez. */
    @Synchronized
    private fun resolveNext() {
        if (resolving) return
        val info = waiting.removeFirstOrNull() ?: return
        resolving = true
        val answer = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) = done()
            override fun onServiceResolved(info: NsdServiceInfo) {
                val id = info.attributes["id"]?.let { String(it) }
                val name = info.attributes["name"]?.let { String(it) } ?: info.serviceName
                val host = info.host?.hostAddress
                if (id != null && host != null) onFound(FoundTv(Peer(id, name), host, info.port))
                done()
            }
        }
        runCatching { services.resolveService(info, answer) }.onFailure { done() }
    }

    @Synchronized
    private fun done() {
        resolving = false
        resolveNext()
    }

    /** Um chamado a todos na rede; cada TV responde só a quem chamou. Dura um segundo e meio. */
    fun call() {
        thread(name = "fg-tv-chamado", isDaemon = true) {
            runCatching {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 500
                    val question = TvLink.CALL.toByteArray()
                    val buffer = ByteArray(512)
                    repeat(3) {
                        for (target in broadcasts()) runCatching { socket.send(DatagramPacket(question, question.size, target, TvLink.PORT)) }
                        while (true) {
                            val packet = DatagramPacket(buffer, buffer.size)
                            if (runCatching { socket.receive(packet) }.isFailure) break
                            val (peer, port) = TvLink.readAnswer(String(packet.data, 0, packet.length)) ?: continue
                            onFound(FoundTv(peer, packet.address.hostAddress ?: continue, port))
                        }
                    }
                }
            }
        }
    }

    /** O celular está numa rede com vizinhos: Wi-Fi, cabo ou o ponto de acesso dele. Nos dados móveis não há a quem chamar. */
    fun hasNeighbours(): Boolean = near().isNotEmpty()

    private fun broadcasts(): List<InetAddress> = (near() + InetAddress.getByName("255.255.255.255")).distinct()

    private fun near(): List<InetAddress> =
        runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address }.mapNotNull { it.broadcast }

    private companion object {
        const val LOG_TAG = "FGCineTV"
    }
}
