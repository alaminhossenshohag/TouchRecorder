package com.touchrecorder.app.model

import kotlinx.serialization.Serializable
import kotlin.math.hypot

@Serializable
enum class GestureType {
    TAP,
    LONG_PRESS,
    SWIPE
}

enum class RecorderState {
    IDLE,
    RECORDING,
    REPLAYING
}

@Serializable
data class TouchPoint(
    val x: Float,
    val y: Float,
    val tOffsetMs: Long
)

@Serializable
data class RecordedGesture(
    val id: Long,
    val points: List<TouchPoint>,
    val durationMs: Long,
    val delayBeforeMs: Long,
    val type: GestureType
)

data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun contains(x: Float, y: Float): Boolean {
        return x >= left && x <= right && y >= top && y <= bottom
    }
}

object GestureProcessor {
    private const val SWIPE_DISTANCE_THRESHOLD_PX = 22f
    private const val LONG_PRESS_DURATION_MS = 450L

    fun classifyGesture(points: List<TouchPoint>, durationMs: Long): GestureType {
        if (points.size < 2) {
            return if (durationMs >= LONG_PRESS_DURATION_MS) GestureType.LONG_PRESS else GestureType.TAP
        }
        val start = points.first()
        var maxDisplacement = 0f
        for (pt in points) {
            val dist = hypot(pt.x - start.x, pt.y - start.y)
            if (dist > maxDisplacement) {
                maxDisplacement = dist
            }
        }
        return when {
            maxDisplacement >= SWIPE_DISTANCE_THRESHOLD_PX -> GestureType.SWIPE
            durationMs >= LONG_PRESS_DURATION_MS -> GestureType.LONG_PRESS
            else -> GestureType.TAP
        }
    }

    fun simplifyPath(points: List<TouchPoint>, minDistancePx: Float = 6f): List<TouchPoint> {
        if (points.size <= 2) return points
        val result = ArrayList<TouchPoint>(points.size)
        var lastKept = points.first()
        result.add(lastKept)

        for (i in 1 until points.lastIndex) {
            val current = points[i]
            val dist = hypot(current.x - lastKept.x, current.y - lastKept.y)
            if (dist >= minDistancePx) {
                result.add(current)
                lastKept = current
            }
        }

        val last = points.last()
        if (result.last() != last) {
            result.add(last)
        }
        return result
    }

    fun shouldExcludeEvent(
        activePackageName: String?,
        ownPackageName: String,
        rawX: Float,
        rawY: Float,
        controlOverlayRect: ScreenRect?
    ): Boolean {
        if (activePackageName != null && activePackageName == ownPackageName) {
            return true
        }
        if (controlOverlayRect != null && controlOverlayRect.contains(rawX, rawY)) {
            return true
        }
        return false
    }
}
