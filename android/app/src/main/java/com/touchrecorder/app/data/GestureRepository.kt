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

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val file = File(context.applicationContext.filesDir, FILE_NAME)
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
        }
    }

    fun setReplayIndex(index: Int?) {
        _replayIndex.value = index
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
