package com.zj.linkrescue

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.UUID

internal object ServerDiscovery {
    private const val PORT = 38554

    internal fun parse(response: String, nonce: String, source: InetAddress, base: Config): Config? {
        if (source !is Inet4Address || !(source.isSiteLocalAddress || source.isLoopbackAddress)) return null
        val parts = response.split(' ')
        if (parts.size != 5 || parts[0] != "LINKRESCUE/1" || parts[1] != "HERE" || parts[2] != nonce) return null
        val api = parts[3].toIntOrNull() ?: return null
        val media = parts[4].toIntOrNull() ?: return null
        if (api !in 1..65535 || media !in 1..65535 || api == media) return null
        return base.copy(host = source.hostAddress ?: return null, port = api.toString(), media = media.toString())
    }

    suspend fun find(base: Config): List<Config> = withContext(Dispatchers.IO) {
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val query = "LINKRESCUE/1 FIND $nonce".toByteArray()
        val targets = mutableSetOf(InetAddress.getByName("127.0.0.1"))
        val local = mutableSetOf<InetAddress>()
        val found = mutableSetOf<Config>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { network ->
                network.interfaceAddresses.forEach { link ->
                    if (link.address.isSiteLocalAddress) {
                        local.add(link.address)
                        link.broadcast?.let { targets.add(it) }
                    }
                }
            }
        } catch (_: IOException) {
            // Some Android builds hide interface details. Limited broadcast still works on Wi-Fi.
        }
        targets.add(InetAddress.getByName("255.255.255.255"))
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val bytes = ByteArray(128)
            repeat(3) {
                for (target in targets) {
                    try {
                        socket.send(DatagramPacket(query, query.size, target, PORT))
                    } catch (_: IOException) {
                        // An unreachable interface must not prevent the other transports.
                    }
                }
                val deadline = System.nanoTime() + 500_000_000L
                while (found.size < 8) {
                    currentCoroutineContext().ensureActive()
                    val remaining = (deadline - System.nanoTime()) / 1_000_000
                    if (remaining <= 0) break
                    socket.soTimeout = remaining.toInt()
                    val packet = DatagramPacket(bytes, bytes.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    if (packet.port != PORT) continue
                    val reply = String(bytes, 0, packet.length, Charsets.US_ASCII)
                    parse(reply, nonce, packet.address, base)?.let { found.add(it) }
                }
            }
        }
        // A phone hosting Termux can receive both its loopback and its Wi-Fi reply.
        found.filterNot { candidate ->
            InetAddress.getByName(candidate.host) in local && candidate.copy(host = "127.0.0.1") in found
        }
    }
}
