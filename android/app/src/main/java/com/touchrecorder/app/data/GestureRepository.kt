package com.touchrecorder.app.data

import android.content.Context
import com.touchrecorder.app.model.RecordedGesture
import com.touchrecorder.app.model.RecorderState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

object GestureRepository {
    private const val FILE_NAME = "recorded_gestures.json"
    private const val PREFS_NAME = "touch_recorder_prefs"
    private const val KEY_REPEAT_COUNT = "repeat_count"
    private const val KEY_WAIT_SECONDS = "wait_between_runs_sec"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    private val _gestures = MutableStateFlow<List<RecordedGesture>>(emptyList())
    val gestures: StateFlow<List<RecordedGesture>> = _gestures.asStateFlow()

    private val _recorderState = MutableStateFlow(RecorderState.IDLE)
    val recorderState: StateFlow<RecorderState> = _recorderState.asStateFlow()

    private val _replayIndex = MutableStateFlow<Int?>(null)
    val replayIndex: StateFlow<Int?> = _replayIndex.asStateFlow()

    private val _replayRun = MutableStateFlow(1)
    val replayRun: StateFlow<Int> = _replayRun.asStateFlow()

    private val _replayTotalRuns = MutableStateFlow(1)
    val replayTotalRuns: StateFlow<Int> = _replayTotalRuns.asStateFlow()

    private val _replayWaitRemainingSec = MutableStateFlow<Int?>(null)
    val replayWaitRemainingSec: StateFlow<Int?> = _replayWaitRemainingSec.asStateFlow()

    private val _repeatCount = MutableStateFlow(4)
    val repeatCount: StateFlow<Int> = _repeatCount.asStateFlow()

    private val _waitBetweenRunsSec = MutableStateFlow(7)
    val waitBetweenRunsSec: StateFlow<Int> = _waitBetweenRunsSec.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _repeatCount.value = prefs.getInt(KEY_REPEAT_COUNT, 4).coerceIn(1, 999)
            _waitBetweenRunsSec.value = prefs.getInt(KEY_WAIT_SECONDS, 7).coerceIn(0, 120)

            val file = File(appCtx.filesDir, FILE_NAME)
            if (file.exists()) {
                runCatching {
                    val content = file.readText()
                    if (content.isNotBlank()) {
                        _gestures.value = json.decodeFromString<List<RecordedGesture>>(content)
                    }
                }
            }
            initialized = true
        }
    }

    fun setRecorderState(state: RecorderState) {
        _recorderState.value = state
        if (state != RecorderState.REPLAYING) {
            _replayIndex.value = null
            _replayWaitRemainingSec.value = null
        }
    }

    fun setLiveGestures(items: List<RecordedGesture>) {
        _gestures.value = items
    }

    fun setReplayIndex(index: Int?) {
        _replayIndex.value = index
    }

    fun setReplayRun(currentRun: Int, totalRuns: Int) {
        _replayRun.value = currentRun
        _replayTotalRuns.value = totalRuns
    }

    fun setReplayWaitRemaining(seconds: Int?) {
        _replayWaitRemainingSec.value = seconds
    }

    fun saveReplaySettings(context: Context, repeat: Int, waitSec: Int) {
        val safeRepeat = repeat.coerceIn(1, 999)
        val safeWait = waitSec.coerceIn(0, 120)
        _repeatCount.value = safeRepeat
        _waitBetweenRunsSec.value = safeWait
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_REPEAT_COUNT, safeRepeat)
            .putInt(KEY_WAIT_SECONDS, safeWait)
            .apply()
    }

    fun setError(message: String?) {
        _lastError.value = message
    }

    fun saveGestures(context: Context, items: List<RecordedGesture>) {
        _gestures.value = items
        runCatching {
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            file.writeText(json.encodeToString(items))
        }
    }

    fun clearGestures(context: Context) {
        _gestures.value = emptyList()
        runCatching {
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            if (file.exists()) {
                file.delete()
            }
        }
    }
}
