package com.zj.linkrescue

import android.content.res.Configuration
import org.junit.Assert.*
import org.junit.Test

class VideoGeometryTest {
    @Test fun previewTracksEncoderRotation() {
        for (mode in Quality.entries) {
            assertEquals(VideoDimensions(mode.height, mode.width),
                mode.displaySize(captureRotation(Configuration.ORIENTATION_PORTRAIT)))
            assertEquals(VideoDimensions(mode.width, mode.height),
                mode.displaySize(captureRotation(Configuration.ORIENTATION_LANDSCAPE)))
        }
        assertEquals(0.75f, Quality.LOW.displaySize(90).ratio, 0.0001f)
        assertEquals(480f / 854, Quality.STANDARD.displaySize(90).ratio, 0.0001f)
    }

    @Test fun receiverUsesDisplayPixels() {
        assertEquals(9f / 16, playbackRatio(720, 1280, 1f)!!, 0.0001f)
        assertEquals(4f / 3, playbackRatio(720, 576, 16f / 15)!!, 0.0001f)
        assertNull(playbackRatio(0, 720, 1f))
        assertNull(playbackRatio(720, 0, 1f))
        assertNull(playbackRatio(720, 1280, Float.NaN))
    }
}
