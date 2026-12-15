package com.touchrecorder.app

import com.touchrecorder.app.model.GestureProcessor
import com.touchrecorder.app.model.GestureType
import com.touchrecorder.app.model.RecordedGesture
import com.touchrecorder.app.model.ScreenRect
import com.touchrecorder.app.model.TouchPoint
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchModelsTest {

    @Test
    fun classifyGesture_distinguishesTapLongPressAndSwipe() {
        val tapPoints = listOf(
            TouchPoint(100f, 200f, 0L),
            TouchPoint(103f, 202f, 65L)
        )
        assertEquals(GestureType.TAP, GestureProcessor.classifyGesture(tapPoints, 65L))
        assertEquals(GestureType.LONG_PRESS, GestureProcessor.classifyGesture(tapPoints, 600L))

        val swipePoints = listOf(
            TouchPoint(100f, 500f, 0L),
            TouchPoint(105f, 350f, 120L),
            TouchPoint(110f, 180f, 250L)
        )
        assertEquals(GestureType.SWIPE, GestureProcessor.classifyGesture(swipePoints, 250L))
    }

    @Test
    fun shouldExcludeEvent_excludesOwnAppAndOverlayRect() {
        val overlayRect = ScreenRect(left = 20, top = 140, right = 320, bottom = 220)

        assertTrue(
            GestureProcessor.shouldExcludeEvent(
                activePackageName = "com.touchrecorder.app",
                ownPackageName = "com.touchrecorder.app",
                rawX = 500f,
                rawY = 700f,
                controlOverlayRect = overlayRect
            )
        )

        assertTrue(
            GestureProcessor.shouldExcludeEvent(
                activePackageName = "com.example.targetapp",
                ownPackageName = "com.touchrecorder.app",
                rawX = 150f,
                rawY = 180f,
                controlOverlayRect = overlayRect
            )
        )

        assertFalse(
            GestureProcessor.shouldExcludeEvent(
                activePackageName = "com.example.targetapp",
                ownPackageName = "com.touchrecorder.app",
                rawX = 540f,
                rawY = 1200f,
                controlOverlayRect = overlayRect
            )
        )
    }

    @Test
    fun describeGesture_reportsScrollDirectionAndDuration() {
        val scrollDownGesture = RecordedGesture(
            id = 1L,
            points = listOf(TouchPoint(540f, 1400f, 0L), TouchPoint(540f, 700f, 280L)),
            durationMs = 280L,
            delayBeforeMs = 1200L,
            type = GestureType.SWIPE
        )
        val desc = GestureProcessor.describeGesture(scrollDownGesture)
        assertTrue(desc.title.contains("Scroll Down / Swipe Up (700 px)"))
        assertTrue(desc.waitLabel.contains("1.20s"))
        assertTrue(desc.detail.contains("280 ms"))

        val backGesture = RecordedGesture(
            id = 2L,
            points = emptyList(),
            durationMs = 50L,
            delayBeforeMs = 500L,
            type = GestureType.BACK
        )
        val backDesc = GestureProcessor.describeGesture(backGesture)
        assertEquals("Back Button Press", backDesc.title)
        assertEquals("Wait 500 ms", backDesc.waitLabel)
    }

    @Test
    fun simplifyPath_preservesStartAndEndPoints() {
        val raw = listOf(
            TouchPoint(10f, 10f, 0L),
            TouchPoint(11f, 11f, 10L),
            TouchPoint(12f, 12f, 20L),
            TouchPoint(50f, 80f, 50L),
            TouchPoint(51f, 81f, 60L),
            TouchPoint(120f, 200f, 120L)
        )
        val simplified = GestureProcessor.simplifyPath(raw, minDistancePx = 8f)
        assertEquals(raw.first(), simplified.first())
        assertEquals(raw.last(), simplified.last())
        assertEquals(3, simplified.size)
    }

    @Test
    fun jsonSerialization_roundTripPreservesTimingAndCoordinates() {
        val original = listOf(
            RecordedGesture(
                id = 1L,
                points = listOf(TouchPoint(240f, 640f, 0L), TouchPoint(242f, 641f, 80L)),
                durationMs = 80L,
                delayBeforeMs = 1250L,
                type = GestureType.TAP
            )
        )
        val encoded = Json.encodeToString(original)
        val decoded = Json.decodeFromString<List<RecordedGesture>>(encoded)
        assertEquals(original, decoded)
    }
}
