package com.zj.linkrescue

import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class ServerDiscoveryTest {
    private val base = Config("B02", true)
    private val nonce = "a".repeat(32)
    private fun parse(line: String, host: String = "10.0.0.4") =
        ServerDiscovery.parse(line, nonce, InetAddress.getByName(host), base)

    @Test fun fillsOnlyNetworkFields() {
        assertEquals(base.copy(host = "10.0.0.4", port = "18009", media = "18555"),
            parse("LINKRESCUE/1 HERE $nonce 18009 18555"))
        assertEquals(base, parse("LINKRESCUE/1 HERE $nonce 8000 8554", "127.0.0.1"))
    }

    @Test fun rejectsUnrelatedAndInvalidPackets() {
        val prefix = "LINKRESCUE/1 HERE $nonce"
        assertNull(parse("LINKRESCUE/1 HERE stale 8000 8554"))
        assertNull(parse("$prefix 8000 8554", "203.0.113.5"))
        for (ports in listOf("0 8554", "8000 65536", "8000 8000", "abc 8554", "8000 8554 extra")) {
            assertNull(parse("$prefix $ports"))
        }
    }
}
