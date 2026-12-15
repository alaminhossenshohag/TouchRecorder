package com.touchrecorder.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.touchrecorder.app.MainActivity
import com.touchrecorder.app.data.GestureRepository
import com.touchrecorder.app.model.GestureProcessor
import com.touchrecorder.app.model.GestureType
import com.touchrecorder.app.model.RecordedGesture
import com.touchrecorder.app.model.RecorderState
import com.touchrecorder.app.model.ScreenRect
import com.touchrecorder.app.model.TouchPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

class TouchAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null

    private var captureOverlayView: View? = null
    private var captureLayoutParams: WindowManager.LayoutParams? = null

    private var controlOverlayView: View? = null
    private var controlLayoutParams: WindowManager.LayoutParams? = null
    private var controlCountLabel: TextView? = null
    private var pauseButton: Button? = null

    private var replayOverlayView: View? = null
    private var replayStatusLabel: TextView? = null

    private val recordedBuffer = mutableListOf<RecordedGesture>()
    private var activeStrokePoints = mutableListOf<TouchPoint>()
    private var activeStrokeDownTimeMs = 0L
    private var lastGestureEndTimeMs = 0L
    private var isForwardingGesture = false
    private var isCapturePausedByUser = false
    private var isOwnAppInForeground = false
    private var ignoreCurrentTouch = false
    private var nextGestureId = 1L

    private var replayJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        GestureRepository.init(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        instanceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (GestureRepository.recorderState.value == RecorderState.RECORDING) {
            val ownAppActive = pkg == packageName
            if (ownAppActive != isOwnAppInForeground) {
                isOwnAppInForeground = ownAppActive
                syncCaptureTouchability()
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (
            GestureRepository.recorderState.value == RecorderState.RECORDING &&
            !isCapturePausedByUser &&
            !isOwnAppInForeground &&
            event.keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_UP
        ) {
            val now = SystemClock.uptimeMillis()
            val delayBeforeMs = max(0L, now - lastGestureEndTimeMs)
            val backGesture = RecordedGesture(
                id = nextGestureId++,
                points = emptyList(),
                durationMs = 50L,
                delayBeforeMs = delayBeforeMs,
                type = GestureType.BACK
            )
            recordedBuffer.add(backGesture)
            GestureRepository.setLiveGestures(recordedBuffer.toList())
            controlCountLabel?.text = "REC · ${recordedBuffer.size}"
            lastGestureEndTimeMs = now
        }
        // Never block system key events; let Android handle Back normally.
        return false
    }

    override fun onInterrupt() {
        stopAllOverlaysAndJobs()
    }

    override fun onDestroy() {
        stopAllOverlaysAndJobs()
        serviceScope.cancel()
        _isConnected.value = false
        instanceRef = null
        super.onDestroy()
    }

    fun setOwnAppForeground(inForeground: Boolean) {
        isOwnAppInForeground = inForeground
        if (GestureRepository.recorderState.value == RecorderState.RECORDING) {
            syncCaptureTouchability()
        }
    }

    fun startRecording() {
        if (GestureRepository.recorderState.value != RecorderState.IDLE) return
        GestureRepository.setError(null)
        recordedBuffer.clear()
        GestureRepository.setLiveGestures(emptyList())
        activeStrokePoints.clear()
        nextGestureId = 1L
        lastGestureEndTimeMs = SystemClock.uptimeMillis() + 250L
        isForwardingGesture = false
        isCapturePausedByUser = false
        isOwnAppInForeground = false
        ignoreCurrentTouch = false

        GestureRepository.setRecorderState(RecorderState.RECORDING)
        showRecordingOverlays()
    }

    fun finishRecording(bringAppToFront: Boolean = true) {
        if (GestureRepository.recorderState.value != RecorderState.RECORDING) return
        mainHandler.removeCallbacksAndMessages(null)
        removeRecordingOverlays()
        val snapshot = recordedBuffer.toList()
        GestureRepository.saveGestures(this, snapshot)
        GestureRepository.setRecorderState(RecorderState.IDLE)

        Toast.makeText(
            this,
            "Saved ${snapshot.size} recorded gesture(s)",
            Toast.LENGTH_SHORT
        ).show()

        if (bringAppToFront) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
        }
    }

    fun startReplay(repeatCount: Int = 1, waitBetweenRunsSec: Int = 7) {
        if (GestureRepository.recorderState.value != RecorderState.IDLE) return
        val gestures = GestureRepository.gestures.value
        if (gestures.isEmpty()) {
            GestureRepository.setError("No recorded touches to replay yet.")
            return
        }

        val safeRepeatCount = repeatCount.coerceIn(1, 999)
        val safeWaitSec = waitBetweenRunsSec.coerceIn(0, 120)

        GestureRepository.setError(null)
        GestureRepository.setReplayRun(1, safeRepeatCount)
        GestureRepository.setReplayWaitRemaining(null)
        GestureRepository.setRecorderState(RecorderState.REPLAYING)
        showReplayOverlay(safeRepeatCount)

        replayJob = serviceScope.launch {
            try {
                delay(450L)

                for (run in 1..safeRepeatCount) {
                    GestureRepository.setReplayRun(run, safeRepeatCount)
                    GestureRepository.setReplayWaitRemaining(null)

                    for ((index, gesture) in gestures.withIndex()) {
                        GestureRepository.setReplayIndex(index + 1)
                        updateReplayLabel("Run $run/$safeRepeatCount · Step ${index + 1}/${gestures.size}")

                        if (gesture.delayBeforeMs > 0L) {
                            delay(gesture.delayBeforeMs)
                        }

                        if (gesture.type == GestureType.BACK) {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                            delay(150L)
                        } else {
                            val description = buildGestureDescription(gesture, gesture.durationMs)
                            if (description != null) {
                                dispatchGestureSuspend(description)
                            }
                        }
                    }

                    if (run < safeRepeatCount && safeWaitSec > 0) {
                        for (sec in safeWaitSec downTo 1) {
                            GestureRepository.setReplayWaitRemaining(sec)
                            updateReplayLabel("Run $run/$safeRepeatCount done · Next in ${sec}s")
                            delay(1000L)
                        }
                        GestureRepository.setReplayWaitRemaining(null)
                    }
                }

                Toast.makeText(
                    this@TouchAccessibilityService,
                    "Completed $safeRepeatCount replay run(s)",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (_: CancellationException) {
                Toast.makeText(
                    this@TouchAccessibilityService,
                    "Replay stopped",
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                removeReplayOverlay()
                GestureRepository.setRecorderState(RecorderState.IDLE)
            }
        }
    }

    fun stopReplay() {
        replayJob?.cancel()
        replayJob = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showRecordingOverlays() {
        val wm = windowManager ?: return
        removeRecordingOverlays()

        val captureLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSPARENT
        )

        val captureView = object : View(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                return handleCapturedTouch(event)
            }
        }.apply {
            setWillNotDraw(true)
            setLayerType(View.LAYER_TYPE_NONE, null)
            setBackgroundColor(Color.TRANSPARENT)
        }

        captureOverlayView = captureView
        captureLayoutParams = captureLp
        wm.addView(captureView, captureLp)
        syncCaptureTouchability()

        val controlLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }

        val controlView = buildControlOverlayView(wm, controlLp)
        controlOverlayView = controlView
        controlLayoutParams = controlLp
        wm.addView(controlView, controlLp)
    }

    private fun syncCaptureTouchability() {
        val wm = windowManager ?: return
        val captureView = captureOverlayView ?: return
        val lp = captureLayoutParams ?: return

        val shouldPassThrough = isForwardingGesture || isCapturePausedByUser || isOwnAppInForeground
        val currentlyNotTouchable =
            (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0

        if (shouldPassThrough && !currentlyNotTouchable) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(captureView, lp) }
        } else if (!shouldPassThrough && currentlyNotTouchable) {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            runCatching { wm.updateViewLayout(captureView, lp) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControlOverlayView(
        wm: WindowManager,
        lp: WindowManager.LayoutParams
    ): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0F172A"))
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.parseColor("#475569"))
            }
            elevation = dp(8).toFloat()
        }

        val dragHandle = TextView(this).apply {
            text = "⋮⋮"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(4), dp(6), dp(6), dp(6))
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = initialX + (event.rawX - initialTouchX).roundToInt()
                    lp.y = initialY + (event.rawY - initialTouchY).roundToInt()
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                else -> true
            }
        }

        val countLabel = TextView(this).apply {
            text = "REC · 0"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            minWidth = dp(56)
            setPadding(0, 0, dp(6), 0)
        }
        controlCountLabel = countLabel

        val pauseBtn = Button(this).apply {
            text = "Pause"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minHeight = dp(34)
            minimumHeight = dp(34)
            minWidth = dp(56)
            minimumWidth = dp(56)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#334155"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                isCapturePausedByUser = !isCapturePausedByUser
                text = if (isCapturePausedByUser) "Resume" else "Pause"
                background = GradientDrawable().apply {
                    setColor(
                        Color.parseColor(
                            if (isCapturePausedByUser) "#0284C7" else "#334155"
                        )
                    )
                    cornerRadius = dp(18).toFloat()
                }
                if (!isCapturePausedByUser) {
                    lastGestureEndTimeMs = SystemClock.uptimeMillis()
                }
                syncCaptureTouchability()
            }
        }
        pauseButton = pauseBtn

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(1))
        }

        val finishBtn = Button(this).apply {
            text = "Finished Record"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minHeight = dp(34)
            minimumHeight = dp(34)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DC2626"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                finishRecording(bringAppToFront = true)
            }
        }

        container.addView(dragHandle)
        container.addView(countLabel)
        container.addView(pauseBtn)
        container.addView(spacer)
        container.addView(finishBtn)
        return container
    }

    private fun handleCapturedTouch(event: MotionEvent): Boolean {
        if (
            GestureRepository.recorderState.value != RecorderState.RECORDING ||
            isForwardingGesture ||
            isCapturePausedByUser ||
            isOwnAppInForeground
        ) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val excluded = GestureProcessor.shouldExcludeEvent(
                    activePackageName = if (isOwnAppInForeground) packageName else null,
                    ownPackageName = packageName,
                    rawX = event.rawX,
                    rawY = event.rawY,
                    controlOverlayRect = getControlOverlayRect()
                )
                if (excluded) {
                    ignoreCurrentTouch = true
                    return false
                }
                ignoreCurrentTouch = false
                activeStrokeDownTimeMs = event.eventTime
                activeStrokePoints = mutableListOf(
                    TouchPoint(event.rawX, event.rawY, 0L)
                )
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (ignoreCurrentTouch) return false
                if (activeStrokePoints.size < 48) {
                    activeStrokePoints.add(
                        TouchPoint(
                            event.rawX,
                            event.rawY,
                            max(0L, event.eventTime - activeStrokeDownTimeMs)
                        )
                    )
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                ignoreCurrentTouch = false
                activeStrokePoints.clear()
                return false
            }

            MotionEvent.ACTION_UP -> {
                if (ignoreCurrentTouch) {
                    ignoreCurrentTouch = false
                    return false
                }
                activeStrokePoints.add(
                    TouchPoint(
                        event.rawX,
                        event.rawY,
                        max(0L, event.eventTime - activeStrokeDownTimeMs)
                    )
                )
                val upTimeMs = event.eventTime
                val durationMs = max(35L, upTimeMs - activeStrokeDownTimeMs)
                val delayBeforeMs = max(0L, activeStrokeDownTimeMs - lastGestureEndTimeMs)
                val simplified = GestureProcessor.simplifyPath(activeStrokePoints, minDistancePx = 20f)
                    .let { limitPathPoints(it, maxPoints = 12) }
                val gesture = RecordedGesture(
                    id = nextGestureId++,
                    points = simplified,
                    durationMs = durationMs,
                    delayBeforeMs = delayBeforeMs,
                    type = GestureProcessor.classifyGesture(simplified, durationMs)
                )

                recordedBuffer.add(gesture)
                GestureRepository.setLiveGestures(recordedBuffer.toList())
                controlCountLabel?.text = "REC · ${recordedBuffer.size}"
                lastGestureEndTimeMs = upTimeMs

                forwardGestureThroughCaptureLayer(gesture)
                return true
            }
        }
        return false
    }

    private fun limitPathPoints(points: List<TouchPoint>, maxPoints: Int): List<TouchPoint> {
        if (points.size <= maxPoints) return points
        val out = ArrayList<TouchPoint>(maxPoints)
        val step = (points.size - 1).toFloat() / (maxPoints - 1)
        for (i in 0 until maxPoints - 1) {
            out.add(points[(i * step).roundToInt()])
        }
        out.add(points.last())
        return out
    }

    /**
     * Uses FLAG_NOT_TOUCHABLE (without View.GONE layout churn) + 32ms (~2 frames) settle
     * so rapid tapping (10-20 touches) is captured reliably while taps/swipes reach the app below.
     * Updates lastGestureEndTimeMs upon completion so recorded wait durations match user timing.
     */
    private fun forwardGestureThroughCaptureLayer(gesture: RecordedGesture) {
        val forwardDurationMs = when (gesture.type) {
            GestureType.TAP -> 40L
            GestureType.LONG_PRESS -> gesture.durationMs.coerceIn(280L, 600L)
            GestureType.SWIPE -> gesture.durationMs.coerceIn(110L, 320L)
            GestureType.BACK -> return
        }
        val desc = buildGestureDescription(gesture, forwardDurationMs) ?: return

        isForwardingGesture = true
        syncCaptureTouchability()

        val restoreRunnable = Runnable {
            if (isForwardingGesture) {
                isForwardingGesture = false
                lastGestureEndTimeMs = SystemClock.uptimeMillis()
                syncCaptureTouchability()
            }
        }

        mainHandler.postDelayed({
            if (GestureRepository.recorderState.value != RecorderState.RECORDING) {
                restoreRunnable.run()
                return@postDelayed
            }
            mainHandler.postDelayed(restoreRunnable, forwardDurationMs + 100L)
            val dispatched = dispatchGesture(
                desc,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        mainHandler.removeCallbacks(restoreRunnable)
                        restoreRunnable.run()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        mainHandler.removeCallbacks(restoreRunnable)
                        restoreRunnable.run()
                    }
                },
                mainHandler
            )
            if (!dispatched) {
                mainHandler.removeCallbacks(restoreRunnable)
                restoreRunnable.run()
            }
        }, 32L)
    }

    private fun buildGestureDescription(
        gesture: RecordedGesture,
        strokeDurationMs: Long
    ): GestureDescription? {
        if (gesture.points.isEmpty()) return null
        val path = Path()
        val first = gesture.points.first()
        path.moveTo(first.x.coerceAtLeast(1f), first.y.coerceAtLeast(1f))
        for (i in 1 until gesture.points.size) {
            val pt = gesture.points[i]
            path.lineTo(pt.x.coerceAtLeast(1f), pt.y.coerceAtLeast(1f))
        }
        val clampedDuration = strokeDurationMs.coerceIn(25L, 59_000L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, clampedDuration)
        return GestureDescription.Builder().addStroke(stroke).build()
    }

    private suspend fun dispatchGestureSuspend(description: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(
                description,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                mainHandler
            )
            if (!ok && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    private fun showReplayOverlay(totalRuns: Int) {
        val wm = windowManager ?: return
        removeReplayOverlay()

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0F172A"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
        }

        val label = TextView(this).apply {
            text = "Run 1/$totalRuns"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            minWidth = dp(130)
            setPadding(0, 0, dp(8), 0)
        }
        replayStatusLabel = label

        val stopBtn = Button(this).apply {
            text = "Stop"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minHeight = dp(32)
            minimumHeight = dp(32)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DC2626"))
                cornerRadius = dp(16).toFloat()
            }
            setOnClickListener { stopReplay() }
        }

        container.addView(label)
        container.addView(stopBtn)
        replayOverlayView = container
        wm.addView(container, lp)
    }

    private fun updateReplayLabel(text: String) {
        replayStatusLabel?.post {
            replayStatusLabel?.text = text
        }
    }

    private fun removeRecordingOverlays() {
        val wm = windowManager ?: return
        controlOverlayView?.let { runCatching { wm.removeView(it) } }
        captureOverlayView?.let { runCatching { wm.removeView(it) } }
        controlOverlayView = null
        controlLayoutParams = null
        controlCountLabel = null
        pauseButton = null
        captureOverlayView = null
        captureLayoutParams = null
    }

    private fun removeReplayOverlay() {
        val wm = windowManager ?: return
        replayOverlayView?.let { runCatching { wm.removeView(it) } }
        replayOverlayView = null
        replayStatusLabel = null
    }

    private fun stopAllOverlaysAndJobs() {
        mainHandler.removeCallbacksAndMessages(null)
        replayJob?.cancel()
        replayJob = null
        removeRecordingOverlays()
        removeReplayOverlay()
        GestureRepository.setRecorderState(RecorderState.IDLE)
    }

    private fun getControlOverlayRect(): ScreenRect? {
        val view = controlOverlayView ?: return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return ScreenRect(
            left = loc[0],
            top = loc[1],
            right = loc[0] + view.width,
            bottom = loc[1] + view.height
        )
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).roundToInt()
    }

    companion object {
        private var instanceRef: WeakReference<TouchAccessibilityService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun getInstance(): TouchAccessibilityService? = instanceRef?.get()
    }
}
