package com.touchrecorder.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.touchrecorder.app.data.GestureRepository
import com.touchrecorder.app.model.GestureType
import com.touchrecorder.app.model.RecordedGesture
import com.touchrecorder.app.model.RecorderState
import com.touchrecorder.app.service.TouchAccessibilityService
import com.touchrecorder.app.ui.theme.TouchRecorderTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        GestureRepository.init(this)

        setContent {
            TouchRecorderTheme {
                TouchRecorderScreen(
                    onMinimizeApp = { moveTaskToBack(true) }
                )
            }
        }
    }
}

@Composable
fun TouchRecorderScreen(onMinimizeApp: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val gestures by GestureRepository.gestures.collectAsState()
    val recorderState by GestureRepository.recorderState.collectAsState()
    val replayIndex by GestureRepository.replayIndex.collectAsState()
    val replayRun by GestureRepository.replayRun.collectAsState()
    val replayTotalRuns by GestureRepository.replayTotalRuns.collectAsState()
    val replayWaitSec by GestureRepository.replayWaitRemainingSec.collectAsState()
    val savedRepeatCount by GestureRepository.repeatCount.collectAsState()
    val savedWaitSec by GestureRepository.waitBetweenRunsSec.collectAsState()
    val lastError by GestureRepository.lastError.collectAsState()
    val isServiceConnected by TouchAccessibilityService.isConnected.collectAsState()

    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var showReplayDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    hasOverlayPermission = Settings.canDrawOverlays(context)
                    TouchAccessibilityService.getInstance()?.setOwnAppForeground(true)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    TouchAccessibilityService.getInstance()?.setOwnAppForeground(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isReady = isServiceConnected && hasOverlayPermission

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.app_logo),
                    contentDescription = "Touch Recorder Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
                Column {
                    Text(
                        text = "Touch Recorder",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when (recorderState) {
                            RecorderState.IDLE -> "Ready · App & overlay clicks excluded"
                            RecorderState.RECORDING -> "Recording active via floating overlay"
                            RecorderState.REPLAYING -> if (replayWaitSec != null) {
                                "Run $replayRun/$replayTotalRuns done · Next in ${replayWaitSec}s"
                            } else {
                                "Run $replayRun/$replayTotalRuns · Step ${replayIndex ?: 1}/${gestures.size}"
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!isReady) {
                PermissionSetupCard(
                    hasOverlayPermission = hasOverlayPermission,
                    isServiceConnected = isServiceConnected,
                    onRequestOverlay = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    },
                    onOpenAccessibility = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenAppInfo = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    }
                )
            }

            if (lastError != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = lastError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Core 3-Button Interface
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Controls",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Limit: ${savedRepeatCount}x · Wait: ${savedWaitSec}s",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    RecorderActionButton(
                        label = "Start Record",
                        icon = Icons.Rounded.FiberManualRecord,
                        accentColor = Color(0xFFEF4444),
                        enabled = isReady && recorderState == RecorderState.IDLE,
                        onClick = {
                            TouchAccessibilityService.getInstance()?.let { service ->
                                service.startRecording()
                                onMinimizeApp()
                            }
                        }
                    )

                    RecorderActionButton(
                        label = "Finished Record",
                        icon = Icons.Rounded.Stop,
                        accentColor = MaterialTheme.colorScheme.primary,
                        enabled = recorderState == RecorderState.RECORDING,
                        onClick = {
                            TouchAccessibilityService.getInstance()?.finishRecording(
                                bringAppToFront = false
                            )
                        }
                    )

                    RecorderActionButton(
                        label = if (recorderState == RecorderState.REPLAYING) {
                            "Stop Replay"
                        } else {
                            "Start Replay"
                        },
                        icon = if (recorderState == RecorderState.REPLAYING) {
                            Icons.Rounded.Stop
                        } else {
                            Icons.Rounded.PlayArrow
                        },
                        accentColor = Color(0xFF16A34A),
                        enabled = isReady && (
                            (recorderState == RecorderState.IDLE && gestures.isNotEmpty()) ||
                                recorderState == RecorderState.REPLAYING
                            ),
                        onClick = {
                            val service = TouchAccessibilityService.getInstance() ?: return@RecorderActionButton
                            if (recorderState == RecorderState.REPLAYING) {
                                service.stopReplay()
                            } else {
                                showReplayDialog = true
                            }
                        }
                    )
                }
            }

            RecordedSummaryCard(
                gestures = gestures,
                canClear = recorderState == RecorderState.IDLE && gestures.isNotEmpty(),
                onClear = { GestureRepository.clearGestures(context) }
            )
        }
    }

    if (showReplayDialog) {
        ReplayLimitDialog(
            initialRepeatCount = savedRepeatCount,
            initialWaitSec = savedWaitSec,
            onDismiss = { showReplayDialog = false },
            onStartReplay = { repeatCount, waitSec ->
                showReplayDialog = false
                GestureRepository.saveReplaySettings(context, repeatCount, waitSec)
                TouchAccessibilityService.getInstance()?.let { service ->
                    service.startReplay(repeatCount = repeatCount, waitBetweenRunsSec = waitSec)
                    onMinimizeApp()
                }
            }
        )
    }
}

@Composable
private fun ReplayLimitDialog(
    initialRepeatCount: Int,
    initialWaitSec: Int,
    onDismiss: () -> Unit,
    onStartReplay: (repeatCount: Int, waitSec: Int) -> Unit
) {
    var repeatText by remember { mutableStateOf(initialRepeatCount.toString()) }
    var waitSec by remember { mutableIntStateOf(initialWaitSec.coerceIn(0, 120)) }

    val parsedRepeat = (repeatText.toIntOrNull() ?: 1).coerceIn(1, 999)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Repeat,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Replay Limit & Delay",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "How many times do you want to run this recording?",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            val next = (parsedRepeat - 1).coerceAtLeast(1)
                            repeatText = next.toString()
                        }
                    ) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease")
                    }

                    OutlinedTextField(
                        value = repeatText,
                        onValueChange = { input ->
                            repeatText = input.filter { it.isDigit() }.take(3)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("Repeat Limit") },
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = {
                            val next = (parsedRepeat + 1).coerceAtMost(999)
                            repeatText = next.toString()
                        }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(1, 2, 4, 5, 10).forEach { preset ->
                        OutlinedButton(
                            onClick = { repeatText = preset.toString() },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            border = BorderStroke(
                                1.dp,
                                if (parsedRepeat == preset) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                }
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = "${preset}x", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                Text(
                    text = "Wait before next run (seconds): ${waitSec}s",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5, 7, 10).forEach { sec ->
                        OutlinedButton(
                            onClick = { waitSec = sec },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            border = BorderStroke(
                                1.dp,
                                if (waitSec == sec) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                }
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = "${sec}s", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Text(
                    text = if (parsedRepeat == 1) {
                        "Will run 1 time and stop automatically."
                    } else {
                        "Will run $parsedRepeat times automatically, waiting ${waitSec}s after each run, then stop."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            OutlinedButton(
                onClick = { onStartReplay(parsedRepeat, waitSec) },
                border = BorderStroke(1.5.dp, Color(0xFF16A34A)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF16A34A))
            ) {
                Text("Start (${parsedRepeat}x)")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun RecorderActionButton(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (isPressed) 0.97f else 1f, label = "btnScale")

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.5.dp,
            color = if (enabled) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (enabled) accentColor.copy(alpha = 0.08f) else Color.Transparent,
            contentColor = if (enabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .scale(scale)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun PermissionSetupCard(
    hasOverlayPermission: Boolean,
    isServiceConnected: Boolean,
    onRequestOverlay: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Required Permissions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (!hasOverlayPermission) {
                OutlinedButton(
                    onClick = onRequestOverlay,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("1. Allow Display Over Other Apps")
                }
            }

            if (!isServiceConnected) {
                OutlinedButton(
                    onClick = onOpenAccessibility,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("2. Enable Touch Recorder Accessibility Service")
                }

                TextButton(
                    onClick = onOpenAppInfo,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Greyed out? Open App Info -> Allow restricted settings")
                }
            }
        }
    }
}

@Composable
private fun RecordedSummaryCard(
    gestures: List<RecordedGesture>,
    canClear: Boolean,
    onClear: () -> Unit
) {
    val totalTimeMs = gestures.sumOf { it.delayBeforeMs + it.durationMs }
    val tapCount = gestures.count { it.type == GestureType.TAP || it.type == GestureType.LONG_PRESS }
    val swipeCount = gestures.count { it.type == GestureType.SWIPE }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recorded Sequence",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (canClear) {
                    TextButton(onClick = onClear) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Clear recording",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }

            if (gestures.isEmpty()) {
                Text(
                    text = "No touches recorded yet. Tap Start Record to launch the floating overlay, perform taps/swipes/waits on your phone, then tap Finished Record.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = "${gestures.size} steps · $tapCount taps · $swipeCount swipes · ${totalTimeMs}ms total",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                gestures.take(8).forEachIndexed { idx, item ->
                    val start = item.points.firstOrNull()
                    val end = item.points.lastOrNull()
                    val coords = if (start != null && end != null && item.type == GestureType.SWIPE) {
                        "(${start.x.toInt()},${start.y.toInt()}) -> (${end.x.toInt()},${end.y.toInt()})"
                    } else if (start != null) {
                        "(${start.x.toInt()},${start.y.toInt()})"
                    } else {
                        ""
                    }
                    Text(
                        text = "#${idx + 1} · Wait ${item.delayBeforeMs}ms · ${item.type.name} $coords · ${item.durationMs}ms",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (gestures.size > 8) {
                    Text(
                        text = "+ ${gestures.size - 8} more steps saved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
