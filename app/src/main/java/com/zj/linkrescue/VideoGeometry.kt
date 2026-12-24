package com.zj.linkrescue

import android.content.res.Configuration

internal fun captureRotation(orientation: Int): Int =
    if (orientation == Configuration.ORIENTATION_PORTRAIT) 90 else 0

internal data class VideoDimensions(val width: Int, val height: Int) {
    val ratio: Float get() = width.toFloat() / height
}

internal fun Quality.displaySize(rotation: Int): VideoDimensions =
    if (rotation == 90 || rotation == 270) VideoDimensions(height, width)
    else VideoDimensions(width, height)

// Media3 reports display-oriented dimensions, independent of the receiving phone's orientation.
internal fun playbackRatio(width: Int, height: Int, pixelRatio: Float): Float? {
    if (width <= 0 || height <= 0 || !pixelRatio.isFinite() || pixelRatio <= 0f) return null
    return (width.toFloat() / height * pixelRatio).takeIf { it.isFinite() && it > 0f }
}
