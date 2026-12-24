package com.zj.linkrescue

import org.junit.Assert.assertEquals
import org.junit.Test

class BitratePolicyTest {
    @Test fun ignoresSpikesAndRequiresSustainedRecovery() {
        val policy = BitratePolicy(700)
        assertEquals(700, policy.sample(700, 25, 0))
        assertEquals(700, policy.sample(700, 12, 0))
        assertEquals(700, policy.sample(700, 20, 0))
        assertEquals(525, policy.sample(700, 20, 0))
        repeat(7) { assertEquals(525, policy.sample(525, 0, 0)) }
        assertEquals(595, policy.sample(525, 5, 0))
    }

    @Test fun respondsToNewDropsOnceAndClampsBothEnds() {
        val policy = BitratePolicy(180)
        var target = policy.sample(180, 0, 1)
        assertEquals(135, target)
        assertEquals(target, policy.sample(target, 0, 1))
        repeat(20) { target = policy.sample(target, 90, 2L + it) }
        assertEquals(90, target)
        repeat(60) { target = policy.sample(target, 0, 21) }
        assertEquals(180, target)
    }
}
