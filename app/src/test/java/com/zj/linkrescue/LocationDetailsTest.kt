package com.zj.linkrescue

import org.junit.Assert.assertEquals
import org.junit.Test

class LocationDetailsTest {
    @Test fun placeUsesOnlyAvailableFields() {
        assertEquals("", placeLabel(" ", ""))
        assertEquals("附近地标 · 北门", placeLabel("", "北门"))
        assertEquals("公园北门", placeLabel("公园北门", "北门"))
        assertEquals("公园路（附近地标：北门）", placeLabel("公园路", "北门"))
    }

    @Test fun coordinatesAndLegacySources() {
        assertEquals("-123.456789°", degrees(-123.456789, 180.0))
        assertEquals("未知", degrees(123.0, 90.0))
        assertEquals("未知", degrees(Double.NaN, 180.0))
        assertEquals("高德 · Wi-Fi", sourceLabel("高德 5"))
        assertEquals("未知", sourceLabel(null))
    }
}
