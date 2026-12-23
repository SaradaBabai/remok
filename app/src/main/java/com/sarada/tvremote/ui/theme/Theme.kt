package com.sarada.tvremote.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object ExpressiveColors {
    // Exact NOX template colors from tv-remote-ui-template.html (DO NOT ALTER)
    val Bg = Color(0xFF101313)
    val Panel = Color(0xFF191E1D)
    val PanelDark = Color(0xFF171C1B)
    val Panel2 = Color(0xFF202725)
    val Stroke = Color(0xFF303A36)
    val Text = Color(0xFFF3F5EF)
    val Muted = Color(0xFF9CA9A1)
    val Teal = Color(0xFFA9F05D)
    val TealLight = Color(0xFFC5FF79)
    val TealDeep = Color(0xFF8CE24A)
    val TealTextOn = Color(0xFF172017)
    val Cyan = Color(0xFF69E5C2)
    val Orange = Color(0xFFFF9B63)
    val PowerBg = Color(0xFF392721)
    val PowerStroke = Color(0xFF523329)
    val PlayBg = Color(0xFF34432D)
    val PlayStroke = Color(0xFF46583B)
    val DialTop = Color(0xFF35423B)
    val DialBottom = Color(0xFF202724)
    val DialStroke = Color(0xFF46534A)
    val WatchStart = Color(0xFF21433A)
    val WatchMid = Color(0xFF304E3D)
    val WatchEnd = Color(0xFF72543B)

    // Semantic aliases preserved so shared calls resolve to NOX colors
    val Indigo = DialTop
    val Mint = Cyan
    val Coral = Orange
    val Amber = Orange
    val Violet = Cyan
}

private val NoxDarkScheme = darkColorScheme(
    primary = ExpressiveColors.Teal,
    onPrimary = ExpressiveColors.TealTextOn,
    primaryContainer = ExpressiveColors.PlayBg,
    onPrimaryContainer = ExpressiveColors.Teal,
    secondary = ExpressiveColors.Cyan,
    onSecondary = Color(0xFF0E211D),
    secondaryContainer = Color(0xFF25332E),
    onSecondaryContainer = ExpressiveColors.Cyan,
    tertiary = ExpressiveColors.Orange,
    onTertiary = Color(0xFF261207),
    tertiaryContainer = ExpressiveColors.PowerBg,
    onTertiaryContainer = ExpressiveColors.Orange,
    background = ExpressiveColors.Bg,
    onBackground = ExpressiveColors.Text,
    surface = ExpressiveColors.Panel,
    onSurface = ExpressiveColors.Text,
    surfaceVariant = ExpressiveColors.Panel2,
    onSurfaceVariant = ExpressiveColors.Muted,
    outline = ExpressiveColors.Stroke,
)

private val ExpressiveShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun TVRemoteTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = NoxDarkScheme,
        shapes = ExpressiveShapes,
        content = content,
    )
}
