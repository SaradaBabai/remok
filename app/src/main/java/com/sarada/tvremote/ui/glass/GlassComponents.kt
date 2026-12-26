package com.sarada.tvremote.ui.glass

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sarada.tvremote.ui.theme.ExpressiveColors
import kotlinx.coroutines.launch

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Tactile M3E spring-press modifier for buttons and tiles.
 */
fun Modifier.springPress(
    pressedScale: Float = 0.95f,
    withRipple: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val reduceMotion = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) pressedScale else 1f,
        animationSpec = if (reduceMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "springPress",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = if (withRipple) LocalIndication.current else null,
            onClick = onClick,
        )
}

/**
 * Ambient state-reactive glow behind GlassScope so refractive glass edges catch rich color
 * and TV power state is legible at a glance.
 */
@Composable
fun AmbientBackdropGlow(
    isOn: Boolean?,
    isConnected: Boolean,
    demoMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val targetTop = when {
        demoMode && !isConnected -> Color(0x2EFF9B63)
        isOn == true && isConnected -> Color(0x30A9F05D)
        isOn == false && isConnected -> Color(0x26FF9B63)
        isConnected -> Color(0x2669E5C2)
        else -> Color(0x1646534A)
    }
    val targetBottom = when {
        isOn == true && isConnected -> Color(0x2269E5C2)
        demoMode && !isConnected -> Color(0x1C69E5C2)
        else -> Color(0x1421433A)
    }
    val topGlow by animateColorAsState(targetTop, label = "topGlow")
    val bottomGlow by animateColorAsState(targetBottom, label = "bottomGlow")

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(color = ExpressiveColors.Bg)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(topGlow, Color.Transparent),
                center = Offset(size.width * 0.22f, size.height * 0.14f),
                radius = size.width * 0.85f,
            ),
            radius = size.width * 0.85f,
            center = Offset(size.width * 0.22f, size.height * 0.14f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(bottomGlow, Color.Transparent),
                center = Offset(size.width * 0.82f, size.height * 0.84f),
                radius = size.width * 0.78f,
            ),
            radius = size.width * 0.78f,
            center = Offset(size.width * 0.82f, size.height * 0.84f),
        )
    }
}

data class GlassNavDestination(
    val id: String,
    val label: String,
    val icon: ImageVector,
)

/**
 * Floating Liquid Glass navigation bar with stretchy dual-spring sliding selection pill
 * and an accompanying Glass Live-Mirror FAB in the same GlassGroup.
 */
@Composable
fun GlassScope.GlassFloatingNavBar(
    destinations: List<GlassNavDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onMirrorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val haptics = LocalHapticFeedback.current
    val group = remember { GlassGroup(mergeRadius = 0.dp) }
    val barAppearance = remember { GlassAppearance().sizedFor(58.dp) }

    val fabInteraction = remember { MutableInteractionSource() }
    val fabPressed by fabInteraction.collectIsPressedAsState()
    val fabScale by animateFloatAsState(
        targetValue = if (fabPressed && !reduceMotion) 0.93f else 1f,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "fabScale",
    )

    // Track each item's horizontal bounds for stretchy sliding selection pill
    val itemBounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val pillLeft = remember { Animatable(0f) }
    val pillRight = remember { Animatable(0f) }
    val activeBounds = itemBounds[selectedIndex]

    LaunchedEffect(selectedIndex, activeBounds) {
        val target = activeBounds ?: return@LaunchedEffect
        val (tLeft, tRight) = target
        if (pillRight.value == 0f && pillLeft.value == 0f || reduceMotion) {
            pillLeft.snapTo(tLeft)
            pillRight.snapTo(tRight)
        } else {
            val movingRight = tLeft >= pillLeft.value
            val leadSpec = spring<Float>(dampingRatio = 0.72f, stiffness = 680f)
            val trailSpec = spring<Float>(dampingRatio = 0.82f, stiffness = 310f)
            launch { pillLeft.animateTo(tLeft, if (movingRight) trailSpec else leadSpec) }
            launch { pillRight.animateTo(tRight, if (movingRight) leadSpec else trailSpec) }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
    ) {
        // Main Floating Glass Nav Pill
        Box(
            modifier = Modifier
                .weight(1f)
                .height(62.dp)
                .glass(
                    cornerRadius = 31.dp,
                    tint = Color(0xBF171D1B),
                    group = group,
                    appearance = barAppearance,
                )
                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                .padding(4.dp),
        ) {
            // Stretchy sliding active pill behind icons
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val l = pillLeft.value
                        val r = pillRight.value
                        if (r > l) {
                            drawRoundRect(
                                brush = Brush.linearGradient(
                                    listOf(
                                        ExpressiveColors.Teal.copy(alpha = 0.24f),
                                        ExpressiveColors.Cyan.copy(alpha = 0.16f),
                                    )
                                ),
                                topLeft = Offset(l, 0f),
                                size = Size(r - l, size.height),
                                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                            )
                        }
                    },
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize(),
            ) {
                destinations.forEachIndexed { idx, dest ->
                    val selected = idx == selectedIndex
                    val itemInteraction = remember { MutableInteractionSource() }
                    val itemPressed by itemInteraction.collectIsPressedAsState()
                    val iconScale by animateFloatAsState(
                        targetValue = when {
                            itemPressed && !reduceMotion -> 0.88f
                            selected && !reduceMotion -> 1.06f
                            else -> 1f
                        },
                        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.7f, stiffness = 500f),
                        label = "navIconScale",
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) ExpressiveColors.Teal else ExpressiveColors.Muted,
                        label = "navColor",
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(if (selected) 1.28f else 1f)
                            .height(54.dp)
                            .clip(CircleShape)
                            .onPlaced { coords ->
                                val x = coords.positionInParent().x
                                itemBounds[idx] = x to (x + coords.size.width.toFloat())
                            }
                            .clickable(
                                interactionSource = itemInteraction,
                                indication = null,
                                role = Role.Tab,
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            },
                        ) {
                            Icon(
                                dest.icon,
                                contentDescription = dest.label,
                                tint = contentColor,
                                modifier = Modifier.size(20.dp),
                            )
                            if (selected) {
                                Text(
                                    dest.label,
                                    color = contentColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Companion Floating Liquid Glass Live-Mirror FAB
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(58.dp)
                .glass(
                    cornerRadius = 29.dp,
                    tint = Color(0xC8253A2E),
                    group = group,
                    scale = fabScale,
                    appearance = barAppearance,
                )
                .border(1.dp, ExpressiveColors.Teal.copy(alpha = 0.45f), CircleShape)
                .clickable(
                    interactionSource = fabInteraction,
                    indication = null,
                    role = Role.Button,
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onMirrorClick()
                }
                .semantics { contentDescription = "Live TV Mirror" },
        ) {
            Icon(
                Icons.Rounded.Visibility,
                contentDescription = "Live TV Mirror",
                tint = ExpressiveColors.Teal,
                modifier = Modifier.size(23.dp),
            )
        }
    }
}

/**
 * Stretchy sliding-pill segmented mode bar for Remote / Keypad / Touch / More.
 */
@Composable
fun GlassSubModeSwitcher(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val pillL = remember { Animatable(0f) }
    val pillR = remember { Animatable(0f) }
    val target = bounds[selectedIndex]

    LaunchedEffect(selectedIndex, target) {
        val (tl, tr) = target ?: return@LaunchedEffect
        if ((pillR.value == 0f && pillL.value == 0f) || reduceMotion) {
            pillL.snapTo(tl)
            pillR.snapTo(tr)
        } else {
            val right = tl >= pillL.value
            val fast = spring<Float>(dampingRatio = 0.72f, stiffness = 700f)
            val slow = spring<Float>(dampingRatio = 0.82f, stiffness = 320f)
            launch { pillL.animateTo(tl, if (right) slow else fast) }
            launch { pillR.animateTo(tr, if (right) fast else slow) }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF141917))
            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(14.dp))
            .padding(3.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val l = pillL.value
                    val r = pillR.value
                    if (r > l) {
                        drawRoundRect(
                            brush = Brush.linearGradient(listOf(ExpressiveColors.TealLight, ExpressiveColors.TealDeep)),
                            topLeft = Offset(l, 0f),
                            size = Size(r - l, size.height),
                            cornerRadius = CornerRadius(11.dp.toPx(), 11.dp.toPx()),
                        )
                    }
                },
        )
        Row(modifier = Modifier.fillMaxSize()) {
            labels.forEachIndexed { idx, label ->
                val active = idx == selectedIndex
                val txtColor by animateColorAsState(
                    if (active) ExpressiveColors.TealTextOn else ExpressiveColors.Muted,
                    label = "subTabTxt",
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(11.dp))
                        .onPlaced { coords ->
                            val x = coords.positionInParent().x
                            bounds[idx] = x to (x + coords.size.width.toFloat())
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(idx) },
                ) {
                    Text(
                        label,
                        color = txtColor,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * MaterialGlass-inspired morphing media transport strip:
 * Play/Pause morphs shape (capsule <-> squircle) and color with state, while flanking controls
 * respond with spring-press physics.
 */
@Composable
fun GlassMediaStrip(
    isPlaying: Boolean,
    isMuted: Boolean,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onNext: () -> Unit,
    onMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val playCorner: Dp by animateDpAsState(
        targetValue = if (isPlaying) 14.dp else 24.dp,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.7f, stiffness = 420f),
        label = "playCorner",
    )
    val playBg by animateColorAsState(
        targetValue = if (isPlaying) ExpressiveColors.Teal else ExpressiveColors.PlayBg,
        label = "playBg",
    )
    val playFg by animateColorAsState(
        targetValue = if (isPlaying) ExpressiveColors.TealTextOn else ExpressiveColors.Teal,
        label = "playFg",
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        MediaChipButton(
            icon = Icons.Rounded.SkipPrevious,
            label = "Previous",
            tint = Color(0xFFD4DDD5),
            bg = Color(0xFF232A27),
            border = ExpressiveColors.Stroke,
            modifier = Modifier.weight(1f),
            onClick = onPrev,
        )

        // Hero Play/Pause Pill (wider, state-morphing)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1.45f)
                .height(48.dp)
                .clip(RoundedCornerShape(playCorner))
                .background(playBg)
                .border(1.dp, if (isPlaying) ExpressiveColors.TealLight.copy(alpha = 0.6f) else ExpressiveColors.PlayStroke, RoundedCornerShape(playCorner))
                .springPress(pressedScale = 0.93f, onClick = onPlayPause),
        ) {
            Icon(
                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = playFg,
                modifier = Modifier.size(24.dp),
            )
        }

        MediaChipButton(
            icon = Icons.Rounded.Stop,
            label = "Stop",
            tint = Color(0xFFD4DDD5),
            bg = Color(0xFF232A27),
            border = ExpressiveColors.Stroke,
            modifier = Modifier.weight(1f),
            onClick = onStop,
        )
        MediaChipButton(
            icon = Icons.Rounded.SkipNext,
            label = "Next",
            tint = Color(0xFFD4DDD5),
            bg = Color(0xFF232A27),
            border = ExpressiveColors.Stroke,
            modifier = Modifier.weight(1f),
            onClick = onNext,
        )
        MediaChipButton(
            icon = Icons.AutoMirrored.Rounded.VolumeOff,
            label = "Mute",
            tint = if (isMuted) ExpressiveColors.Orange else Color(0xFFD4DDD5),
            bg = if (isMuted) ExpressiveColors.PowerBg else Color(0xFF232A27),
            border = if (isMuted) ExpressiveColors.PowerStroke else ExpressiveColors.Stroke,
            modifier = Modifier.weight(1f),
            onClick = onMute,
        )
    }
}

@Composable
private fun MediaChipButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    bg: Color,
    border: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(15.dp))
            .springPress(pressedScale = 0.93f, onClick = onClick),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
    }
}
