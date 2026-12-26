package com.sarada.tvremote.ui.magic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sarada.tvremote.direct.DirectAdbClient
import com.sarada.tvremote.direct.MagicPointerEngine
import com.sarada.tvremote.ui.glass.springPress
import com.sarada.tvremote.ui.theme.ExpressiveColors

@Composable
fun MagicRemoteDialog(
    tvName: String,
    tvHost: String?,
    demoMode: Boolean,
    directAdb: DirectAdbClient,
    onKey: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val engine = remember { MagicPointerEngine(context.applicationContext, directAdb) }
    val state by engine.state.collectAsState()

    DisposableEffect(tvHost, demoMode) {
        if (!demoMode && !tvHost.isNullOrBlank()) {
            engine.start(tvHost, 5555)
        }
        onDispose { engine.stop() }
    }

    Dialog(
        onDismissRequest = {
            engine.stop()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = ExpressiveColors.Panel),
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(26.dp)),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Mouse, contentDescription = null, tint = ExpressiveColors.Teal)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Magic Remote", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = ExpressiveColors.Text)
                        Text(
                            when {
                                demoMode -> "Demo Mode • Aim phone or glide pad"
                                tvHost.isNullOrBlank() -> "No TV connected yet"
                                else -> "$tvName • ${state.statusText}"
                            },
                            fontSize = 11.sp,
                            color = if (state.error != null || (!demoMode && tvHost.isNullOrBlank())) ExpressiveColors.Orange else ExpressiveColors.Cyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!demoMode && !tvHost.isNullOrBlank()) {
                        IconButton(onClick = { engine.start(tvHost, 5555) }) {
                            Icon(Icons.Rounded.Refresh, "Reconnect Pointer", tint = ExpressiveColors.Teal)
                        }
                    }
                    IconButton(onClick = {
                        engine.stop()
                        onDismiss()
                    }) {
                        Icon(Icons.Rounded.Close, "Close", tint = ExpressiveColors.Text)
                    }
                }

                val bannerError = when {
                    demoMode -> null
                    tvHost.isNullOrBlank() -> "Connect to your TV first, then open Magic Remote for a live TV cursor."
                    state.error != null -> state.error
                    else -> null
                }
                if (bannerError != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ExpressiveColors.Orange.copy(alpha = 0.14f))
                            .border(1.dp, ExpressiveColors.Orange.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            bannerError,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = ExpressiveColors.Text,
                            modifier = Modifier.weight(1f),
                        )
                        if (!tvHost.isNullOrBlank()) {
                            FilledTonalButton(
                                onClick = { engine.start(tvHost, 5555) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(if (state.connecting) "..." else "Retry", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Mode Chips: Air Mouse ON/OFF + Recenter + Sensitivity
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    FilterChip(
                        selected = state.airMouseEnabled && state.hasGyroscope,
                        enabled = state.hasGyroscope,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            engine.setAirMouseEnabled(!state.airMouseEnabled)
                        },
                        leadingIcon = {
                            Icon(Icons.Rounded.ScreenRotation, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        label = {
                            Text(
                                if (!state.hasGyroscope) "No Gyro"
                                else if (state.airMouseEnabled) "Air Aim: ON"
                                else "Air Aim: OFF",
                                fontSize = 11.sp,
                            )
                        },
                    )
                    FilledTonalButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            engine.recenter()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Center", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${String.format("%.1f", state.sensitivity)}x",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = ExpressiveColors.Teal,
                    )
                }

                // Main Interactive Magic Pad + Right Scroll Strip
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f),
                ) {
                    // 16:9 Precision Trackpad + Live Cursor Crosshair
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.radialGradient(listOf(Color(0xFF1D2824), Color(0xFF0E1412))))
                            .border(1.dp, ExpressiveColors.Teal.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        engine.clickAtCursor()
                                    },
                                    onDoubleTap = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onKey("KEYCODE_BACK")
                                    },
                                )
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    engine.moveRelative(
                                        (dragAmount.x / w) * 1.35f,
                                        (dragAmount.y / h) * 1.35f,
                                    )
                                }
                            },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // Subtle alignment crosshair lines
                            val cx = state.cursorX * size.width
                            val cy = state.cursorY * size.height
                            drawLine(
                                Color.White.copy(alpha = 0.06f),
                                start = Offset(size.width / 2f, 0f),
                                end = Offset(size.width / 2f, size.height),
                                strokeWidth = 1.dp.toPx(),
                            )
                            drawLine(
                                Color.White.copy(alpha = 0.06f),
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width, size.height / 2f),
                                strokeWidth = 1.dp.toPx(),
                            )
                            // Live Cursor Ring + Dot
                            drawCircle(
                                color = ExpressiveColors.Teal.copy(alpha = 0.25f),
                                radius = 16.dp.toPx(),
                                center = Offset(cx, cy),
                            )
                            drawCircle(
                                color = ExpressiveColors.Teal,
                                radius = 10.dp.toPx(),
                                center = Offset(cx, cy),
                                style = Stroke(width = 2.dp.toPx()),
                            )
                            drawCircle(
                                color = ExpressiveColors.TealLight,
                                radius = 3.5.dp.toPx(),
                                center = Offset(cx, cy),
                            )
                        }
                        Text(
                            "Wave phone or glide • Tap Click • 2x Back",
                            color = ExpressiveColors.Muted.copy(alpha = 0.78f),
                            fontSize = 10.sp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp),
                        )
                    }

                    // Right-Edge Wheel Scroll Strip
                    var scrollAcc by remember { mutableFloatStateOf(0f) }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .width(46.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(16.dp))
                            .background(ExpressiveColors.Panel2)
                            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(16.dp))
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { scrollAcc = 0f },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        scrollAcc += dragAmount.y
                                        if (kotlin.math.abs(scrollAcc) >= 24f) {
                                            val steps = if (scrollAcc < 0f) 1.5f else -1.5f
                                            engine.scrollWheel(steps)
                                            scrollAcc = 0f
                                        }
                                    },
                                )
                            }
                            .padding(vertical = 8.dp),
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, "Scroll Up", tint = ExpressiveColors.Cyan, modifier = Modifier.size(18.dp))
                        Text("SCROLL", fontSize = 8.sp, color = ExpressiveColors.Muted, fontWeight = FontWeight.Bold)
                        Icon(Icons.Rounded.KeyboardArrowDown, "Scroll Down", tint = ExpressiveColors.Cyan, modifier = Modifier.size(18.dp))
                    }
                }

                // Sensitivity Slider
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Speed", fontSize = 11.sp, color = ExpressiveColors.Muted)
                    Slider(
                        value = state.sensitivity,
                        onValueChange = { engine.setSensitivity(it) },
                        valueRange = 0.5f..2.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = ExpressiveColors.Teal,
                            activeTrackColor = ExpressiveColors.Teal,
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                }

                // LG Magic Remote Trigger Row: [Hold Pause Aim] + [BIG CLICK / OK]
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(0.9f)
                            .height(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (state.clutchPaused) ExpressiveColors.PowerBg else ExpressiveColors.Panel2)
                            .border(
                                1.dp,
                                if (state.clutchPaused) ExpressiveColors.Orange else ExpressiveColors.Stroke,
                                RoundedCornerShape(16.dp),
                            )
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        engine.setClutchPaused(true)
                                        tryAwaitRelease()
                                        engine.setClutchPaused(false)
                                    },
                                )
                            },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(
                                Icons.Rounded.PauseCircle,
                                contentDescription = null,
                                tint = if (state.clutchPaused) ExpressiveColors.Orange else ExpressiveColors.Muted,
                                modifier = Modifier.size(17.dp),
                            )
                            Text(
                                if (state.clutchPaused) "Aim Paused" else "Hold Pause",
                                color = if (state.clutchPaused) ExpressiveColors.Orange else ExpressiveColors.Text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            engine.clickAtCursor()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ExpressiveColors.Teal,
                            contentColor = ExpressiveColors.TealTextOn,
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1.35f).height(54.dp),
                    ) {
                        Icon(Icons.Rounded.TouchApp, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("CLICK / OK", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    }
                }

                // Bottom Nav + Volume Row
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        Icons.AutoMirrored.Rounded.ArrowBack to "KEYCODE_BACK",
                        Icons.Rounded.Home to "KEYCODE_HOME",
                        Icons.AutoMirrored.Rounded.VolumeDown to "KEYCODE_VOLUME_DOWN",
                        Icons.AutoMirrored.Rounded.VolumeOff to "KEYCODE_MUTE",
                        Icons.AutoMirrored.Rounded.VolumeUp to "KEYCODE_VOLUME_UP",
                    ).forEach { (icon, code) ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ExpressiveColors.Panel2)
                                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(14.dp))
                                .springPress(pressedScale = 0.93f) { onKey(code) },
                        ) {
                            Icon(icon, contentDescription = code, tint = ExpressiveColors.Text, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }
        }
    }
}
