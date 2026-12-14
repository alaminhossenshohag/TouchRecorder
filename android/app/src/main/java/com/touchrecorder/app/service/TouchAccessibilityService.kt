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

    private var replayOverlayView: View? = null

    private val recordedBuffer = mutableListOf<RecordedGesture>()
    private var activeStrokePoints = mutableListOf<TouchPoint>()
    private var activeStrokeDownTimeMs = 0L
    private var lastGestureEndTimeMs = 0L
    private var isForwardingGesture = false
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
        // Window state events keep rootInActiveWindow fresh for self-app exclusion checks.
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

    fun startRecording() {
        if (GestureRepository.recorderState.value != RecorderState.IDLE) return
        GestureRepository.setError(null)
        recordedBuffer.clear()
        activeStrokePoints.clear()
        nextGestureId = 1L
        lastGestureEndTimeMs = SystemClock.uptimeMillis()
        isForwardingGesture = false
        ignoreCurrentTouch = false

        GestureRepository.setRecorderState(RecorderState.RECORDING)
        showRecordingOverlays()
    }

    fun finishRecording(bringAppToFront: Boolean = true) {
        if (GestureRepository.recorderState.value != RecorderState.RECORDING) return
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

    fun startReplay() {
        if (GestureRepository.recorderState.value != RecorderState.IDLE) return
        val gestures = GestureRepository.gestures.value
        if (gestures.isEmpty()) {
            GestureRepository.setError("No recorded touches to replay yet.")
            return
        }
        GestureRepository.setError(null)
        GestureRepository.setRecorderState(RecorderState.REPLAYING)
        showReplayOverlay(gestures.size)

        replayJob = serviceScope.launch {
            try {
                // Brief settle delay after minimizing the Touch Recorder app
                delay(350L)
                for ((index, gesture) in gestures.withIndex()) {
                    GestureRepository.setReplayIndex(index + 1)
                    if (gesture.delayBeforeMs > 0L) {
                        delay(gesture.delayBeforeMs)
                    }
                    val description = buildGestureDescription(gesture)
                    if (description != null) {
                        dispatchGestureSuspend(description)
                    }
                }
                Toast.makeText(
                    this@TouchAccessibilityService,
                    "Replay finished (${gestures.size} steps)",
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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        val captureView = object : View(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                return handleCapturedTouch(event)
            }
        }.apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        captureOverlayView = captureView
        captureLayoutParams = captureLp
        wm.addView(captureView, captureLp)

        // Separate higher-z window for the "Finished Record" control overlay.
        // Touches on this window never hit captureOverlayView and are never recorded.
        val controlLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(20)
            y = dp(140)
        }

        val controlView = buildControlOverlayView(wm, controlLp)
        controlOverlayView = controlView
        controlLayoutParams = controlLp
        wm.addView(controlView, controlLp)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControlOverlayView(
        wm: WindowManager,
        lp: WindowManager.LayoutParams
    ): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0F172A"))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor("#475569"))
            }
            elevation = dp(8).toFloat()
        }

        val dragHandle = TextView(this).apply {
            text = "⋮⋮"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(4), dp(6), dp(8), dp(6))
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
            setPadding(0, 0, dp(10), 0)
        }
        controlCountLabel = countLabel

        val finishBtn = Button(this).apply {
            text = "Finished Record"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(36)
            minimumHeight = dp(36)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DC2626"))
                cornerRadius = dp(20).toFloat()
            }
            setOnClickListener {
                finishRecording(bringAppToFront = true)
            }
        }

        container.addView(dragHandle)
        container.addView(countLabel)
        container.addView(finishBtn)
        return container
    }

    private fun handleCapturedTouch(event: MotionEvent): Boolean {
        if (GestureRepository.recorderState.value != RecorderState.RECORDING || isForwardingGesture) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val activePkg = rootInActiveWindow?.packageName?.toString()
                val excluded = GestureProcessor.shouldExcludeEvent(
                    activePackageName = activePkg,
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
                for (h in 0 until event.historySize) {
                    val hx = event.getHistoricalX(h)
                    val hy = event.getHistoricalY(h)
                    val ht = event.getHistoricalEventTime(h)
                    activeStrokePoints.add(
                        TouchPoint(hx, hy, max(0L, ht - activeStrokeDownTimeMs))
                    )
                }
                activeStrokePoints.add(
                    TouchPoint(
                        event.rawX,
                        event.rawY,
                        max(0L, event.eventTime - activeStrokeDownTimeMs)
                    )
                )
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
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
                val simplified = GestureProcessor.simplifyPath(activeStrokePoints)
                val gesture = RecordedGesture(
                    id = nextGestureId++,
                    points = simplified,
                    durationMs = durationMs,
                    delayBeforeMs = delayBeforeMs,
                    type = GestureProcessor.classifyGesture(simplified, durationMs)
                )

                recordedBuffer.add(gesture)
                controlCountLabel?.text = "REC · ${recordedBuffer.size}"
                lastGestureEndTimeMs = upTimeMs

                forwardGestureThroughCaptureLayer(gesture)
                return true
            }
        }
        return false
    }

    private fun forwardGestureThroughCaptureLayer(gesture: RecordedGesture) {
        val wm = windowManager ?: return
        val captureView = captureOverlayView ?: return
        val lp = captureLayoutParams ?: return
        val desc = buildGestureDescription(gesture) ?: return

        isForwardingGesture = true
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(captureView, lp) }

        val restoreRunnable = Runnable {
            if (isForwardingGesture) {
                isForwardingGesture = false
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { wm.updateViewLayout(captureView, lp) }
            }
        }
        // Safety restore in case callback is delayed
        mainHandler.postDelayed(restoreRunnable, gesture.durationMs + 250L)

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
    }

    private fun buildGestureDescription(gesture: RecordedGesture): GestureDescription? {
        if (gesture.points.isEmpty()) return null
        val path = Path()
        val first = gesture.points.first()
        path.moveTo(first.x.coerceAtLeast(0f), first.y.coerceAtLeast(0f))
        for (i in 1 until gesture.points.size) {
            val pt = gesture.points[i]
            path.lineTo(pt.x.coerceAtLeast(0f), pt.y.coerceAtLeast(0f))
        }
        val clampedDuration = gesture.durationMs.coerceIn(25L, 59_000L)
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

    private fun showReplayOverlay(totalSteps: Int) {
        val wm = windowManager ?: return
        removeReplayOverlay()

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0F172A"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
        }

        val label = TextView(this).apply {
            text = "Replaying ($totalSteps)…"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, dp(10), 0)
        }

        val stopBtn = Button(this).apply {
            text = "Stop"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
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

    private fun removeRecordingOverlays() {
        val wm = windowManager ?: return
        controlOverlayView?.let { runCatching { wm.removeView(it) } }
        captureOverlayView?.let { runCatching { wm.removeView(it) } }
        controlOverlayView = null
        controlLayoutParams = null
        controlCountLabel = null
        captureOverlayView = null
        captureLayoutParams = null
    }

    private fun removeReplayOverlay() {
        val wm = windowManager ?: return
        replayOverlayView?.let { runCatching { wm.removeView(it) } }
        replayOverlayView = null
    }

    private fun stopAllOverlaysAndJobs() {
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
