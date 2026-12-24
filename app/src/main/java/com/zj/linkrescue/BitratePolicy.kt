package com.zj.linkrescue

/** One sample per second. Never infer congestion from a quiet scene. */
internal class BitratePolicy(private val ceiling: Int) {
    private val minimum = ceiling / 2
    private var busy = 0
    private var clear = 0
    private var lastDrops = 0L

    fun sample(current: Int, usedPercent: Int, totalDrops: Long): Int {
        val dropped = totalDrops > lastDrops
        lastDrops = totalDrops
        busy = if (usedPercent >= 20 || dropped) busy + 1 else 0
        clear = if (usedPercent <= 5 && !dropped) clear + 1 else 0
        return when {
            dropped || busy >= 2 -> {
                busy = 0
                (current * 3 / 4).coerceAtLeast(minimum)
            }
            clear >= 8 -> {
                clear = 0
                (current + ceiling / 10).coerceAtMost(ceiling)
            }
            else -> current
        }
    }
}
