package com.zj.linkrescue

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveHeadersTest {
    @Test fun ignoresEstimatedStartButPreservesPayload() {
        val body = "RTP-Info: inside SDP\r\n"
        val prefix = "RTSP/1.0 200 OK\r\nContent-Length: ${body.length}\r\n\r\n$body" +
            "RTSP/1.0 200 OK\r\nCSeq: 5\r\n"
        val suffix = "tp-Info: url=rtsp://localhost/live/A01;rtptime=1234\r\n\r\n"
        val media = byteArrayOf(36, 0, 0, 12, -1, 0) + "RTP-Info:\r\n".toByteArray()
        val bytes = (prefix + "r" + suffix).toByteArray() + media
        assertArrayEquals((prefix + "X" + suffix).toByteArray() + media,
            LiveHeaders(bytes.inputStream()).readBytes())
    }

    @Test fun unchangedWhenHeaderMissing() {
        val wire = "RTSP/1.0 200 OK\r\nCSeq: 5\r\n\r\n"
        val source = LiveHeaders(wire.byteInputStream())
        assertEquals(wire, generateSequence { source.read().takeIf { it >= 0 } }
            .map { it.toChar() }.joinToString(""))
    }
}
