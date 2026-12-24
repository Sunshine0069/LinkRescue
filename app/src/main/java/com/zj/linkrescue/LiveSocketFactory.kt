package com.zj.linkrescue

import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

/** Live RTSP only. Media3 uses each track's first received packet when RTP-Info is absent.
 * A packet slightly earlier than the server's estimate otherwise looks like a full
 * unsigned timestamp wrap (about 27 hours for 44.1 kHz AAC).
 */
internal object LiveSocketFactory : SocketFactory() {
    private class LiveSocket(host: InetAddress, port: Int, local: InetAddress?, localPort: Int) :
        Socket(host, port, local, localPort) {
        private val input by lazy { LiveHeaders(super.getInputStream()) }
        override fun getInputStream(): InputStream = input
    }

    override fun createSocket(host: String, port: Int) = createSocket(InetAddress.getByName(host), port)
    override fun createSocket(host: InetAddress, port: Int): Socket = LiveSocket(host, port, null, 0)
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
        createSocket(InetAddress.getByName(host), port, local, localPort)
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
        LiveSocket(host, port, local, localPort)
}

internal class LiveHeaders(source: InputStream) : InputStream() {
    private val input = BufferedInputStream(source)
    private var passthrough = false
    private var body = 0L
    private var contentLength = 0L
    private var line = ByteArray(0)
    private var index = 0

    override fun read(): Int {
        if (passthrough) return input.read()
        if (index == line.size && body > 0) {
            body--
            return input.read()
        }
        if (index == line.size) {
            val first = input.read()
            // Interleaved RTP/RTCP starts with '$'. Never parse media bytes as headers.
            if (first == -1 || first == '$'.code) {
                passthrough = true
                return first
            }
            val buffer = java.io.ByteArrayOutputStream()
            var next = first
            while (next != -1) {
                buffer.write(next)
                if (next == '\n'.code) break
                if (buffer.size() >= 16384) throw java.io.IOException("RTSP header too long")
                next = input.read()
            }
            line = buffer.toByteArray()
            index = 0
            val header = line.toString(Charsets.ISO_8859_1).trim()
            when {
                header.isEmpty() -> {
                    body = contentLength
                    contentLength = 0
                }
                header.startsWith("Content-Length:", true) ->
                    contentLength = header.substringAfter(':').trim().toLongOrNull() ?: 0
                // Rename only this optional header, preserving byte count and line endings.
                header.startsWith("RTP-Info:", true) -> line[0] = 'X'.code.toByte()
            }
        }
        return line[index++].toInt() and 255
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (passthrough) return input.read(bytes, offset, length)
        if (length == 0) return 0
        if (index == line.size && body > 0) {
            val count = input.read(bytes, offset, minOf(body, length.toLong()).toInt())
            if (count > 0) body -= count
            return count
        }
        // Return promptly at header boundaries, even if the peer is waiting for a reply.
        val value = read()
        if (value < 0) return -1
        bytes[offset] = value.toByte()
        return 1
    }

    override fun close() = input.close()
}