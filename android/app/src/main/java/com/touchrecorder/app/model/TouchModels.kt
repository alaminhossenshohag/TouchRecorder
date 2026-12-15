package com.touchrecorder.app.model

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Serializable
enum class GestureType {
    TAP,
    LONG_PRESS,
    SWIPE,
    BACK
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

data class GestureDetail(
    val title: String,
    val detail: String,
    val waitLabel: String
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

    fun describeGesture(gesture: RecordedGesture): GestureDetail {
        val waitLabel = "Wait ${formatDuration(gesture.delayBeforeMs)}"
        if (gesture.type == GestureType.BACK) {
            return GestureDetail(
                title = "Back Button Press",
                detail = "System Back navigation",
                waitLabel = waitLabel
            )
        }

        val start = gesture.points.firstOrNull()
        val end = gesture.points.lastOrNull()

        if (start == null || end == null) {
            return GestureDetail(
                title = gesture.type.name,
                detail = "Duration ${formatDuration(gesture.durationMs)}",
                waitLabel = waitLabel
            )
        }

        val sx = start.x.roundToInt()
        val sy = start.y.roundToInt()
        val ex = end.x.roundToInt()
        val ey = end.y.roundToInt()

        return when (gesture.type) {
            GestureType.TAP -> GestureDetail(
                title = "Click at ($sx, $sy)",
                detail = "Pressed ${formatDuration(gesture.durationMs)}",
                waitLabel = waitLabel
            )
            GestureType.LONG_PRESS -> GestureDetail(
                title = "Long Press at ($sx, $sy)",
                detail = "Held ${formatDuration(gesture.durationMs)}",
                waitLabel = waitLabel
            )
            GestureType.SWIPE -> {
                val dx = ex - sx
                val dy = ey - sy
                val distancePx = hypot(dx.toFloat(), dy.toFloat()).roundToInt()
                val direction = if (abs(dy) >= abs(dx)) {
                    if (dy < 0) "Scroll Down / Swipe Up (${abs(dy)} px)"
                    else "Scroll Up / Swipe Down (${abs(dy)} px)"
                } else {
                    if (dx < 0) "Swipe Left (${abs(dx)} px)"
                    else "Swipe Right (${abs(dx)} px)"
                }
                GestureDetail(
                    title = direction,
                    detail = "From ($sx, $sy) to ($ex, $ey) · ${distancePx} px · ${formatDuration(gesture.durationMs)}",
                    waitLabel = waitLabel
                )
            }
            GestureType.BACK -> GestureDetail(
                title = "Back Button Press",
                detail = "System Back navigation",
                waitLabel = waitLabel
            )
        }
    }

    fun formatDuration(ms: Long): String {
        return if (ms >= 1000L) {
            val sec = ms / 1000.0
            String.format("%.2fs (%d ms)", sec, ms)
        } else {
            "${ms} ms"
        }
    }
}
