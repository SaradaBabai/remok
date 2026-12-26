package com.sarada.tvremote.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sarada.tvremote.data.TvDetails
import com.sarada.tvremote.direct.DirectTvState
import com.sarada.tvremote.direct.NetworkSnapshot
import com.sarada.tvremote.ui.theme.ExpressiveColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CleanSettingsScreen(
    appVersion: String,
    directState: DirectTvState,
    directAdbConnected: Boolean,
    isTvOn: Boolean?,
    details: TvDetails?,
    netSnap: NetworkSnapshot,
    savedTailscaleTvIp: String,
    lockScreenControls: Boolean,
    hapticsEnabled: Boolean,
    movieSceneTarget: String,
    bedtimeMinutes: Int,
    wolMacInput: String,
    geminiKey: String,
    onRefreshTv: () -> Unit,
    onToggleAdb: () -> Unit,
    onWolMacChange: (String) -> Unit,
    onSaveWolMac: () -> Unit,
    onWakeTv: () -> Unit,
    onSaveTailscaleTvIp: (String) -> Unit,
    onToggleTailscale: () -> Unit,
    onOpenTailscale: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    onConnectTailscaleTv: (String) -> Unit,
    onLockScreenControlsChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onMovieSceneTargetChange: (String) -> Unit,
    onBedtimeMinutesChange: (Int) -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onClearRam: () -> Unit,
    onStopApp: (String) -> Unit,
    onLaunchApp: (String) -> Unit,
    onCheckUpdates: () -> Unit,
) {
    val adbReady = (details?.adbConnected == true) || directAdbConnected
    val isTsOn = !netSnap.tailscaleIp.isNullOrBlank()
    var tsIpDraft by remember(savedTailscaleTvIp) { mutableStateOf(savedTailscaleTvIp) }
    var showWolEditor by remember { mutableStateOf(false) }
    var showGeminiEditor by remember { mutableStateOf(false) }
    var geminiDraft by remember(geminiKey) { mutableStateOf(geminiKey) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. TV CONNECTION, ADB & WAKE-ON-LAN
        SettingsSectionCard(
            icon = Icons.Rounded.Tv,
            iconTint = ExpressiveColors.Teal,
            title = "TV Connection & Power",
            trailing = {
                IconButton(onClick = onRefreshTv) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh TV", tint = ExpressiveColors.Teal)
                }
            },
        ) {
            val screenTxt = when (isTvOn) {
                true -> "TV Screen: ON (Awake)"
                false -> "TV Screen: Standby (OFF)"
                null -> "TV Screen: Offline / Unknown"
            }
            Text(
                screenTxt,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = when (isTvOn) {
                    true -> ExpressiveColors.Teal
                    false -> ExpressiveColors.Orange
                    null -> ExpressiveColors.Muted
                },
            )
            Text(
                details?.nowPlayingTitle?.let { "${details.nowPlayingState ?: "PLAYING"}: $it" }
                    ?: "Foreground: ${details?.foregroundName ?: directState.currentApp ?: "—"}",
                fontSize = 12.sp,
                color = ExpressiveColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onToggleAdb,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (adbReady) ExpressiveColors.PowerBg else ExpressiveColors.Teal,
                        contentColor = if (adbReady) ExpressiveColors.Orange else ExpressiveColors.TealTextOn,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (adbReady) "Disconnect ADB" else "Connect TV ADB",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                    )
                }
                FilledTonalButton(
                    onClick = onWakeTv,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(0.7f),
                ) {
                    Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Wake", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ExpressiveColors.Panel2)
                    .clickable { showWolEditor = !showWolEditor }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    if (wolMacInput.isBlank()) "Wake-on-LAN MAC: Not set" else "Wake-on-LAN MAC: $wolMacInput",
                    fontSize = 12.sp,
                    color = ExpressiveColors.Text,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    if (showWolEditor) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Edit MAC",
                    tint = ExpressiveColors.Muted,
                )
            }
            AnimatedVisibility(visible = showWolEditor) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = wolMacInput,
                        onValueChange = onWolMacChange,
                        placeholder = { Text("AA:BB:CC:DD:EE:FF", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            onSaveWolMac()
                            showWolEditor = false
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Save") }
                }
            }
        }

        // 2. TAILSCALE REMOTE ACCESS (USES YOUR EXISTING TAILSCALE APP)
        SettingsSectionCard(
            icon = Icons.Rounded.VpnLock,
            iconTint = if (isTsOn) ExpressiveColors.Teal else ExpressiveColors.Cyan,
            title = "Tailscale Remote Access",
        ) {
            Text(
                when {
                    isTsOn -> "Tailscale Active (${netSnap.tailscaleIp}) — TV remote works outside Wi-Fi."
                    netSnap.tailscaleInstalled -> "Tailscale is installed on this phone. Tip: enable Android 'Always-on VPN' for Tailscale once so you never have to switch apps."
                    else -> "Optional: install the official Tailscale app on phone & TV to control from anywhere."
                },
                fontSize = 12.sp,
                color = if (isTsOn) ExpressiveColors.Cyan else ExpressiveColors.Muted,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = tsIpDraft,
                    onValueChange = { tsIpDraft = it },
                    placeholder = { Text("TV Tailscale IP (100.x.x.x)", fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = { onSaveTailscaleTvIp(tsIpDraft.trim()) },
                    shape = RoundedCornerShape(12.dp),
                ) { Text("Save") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onToggleTailscale,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isTsOn) ExpressiveColors.Orange.copy(alpha = 0.22f) else ExpressiveColors.Teal,
                        contentColor = if (isTsOn) ExpressiveColors.Text else ExpressiveColors.TealTextOn,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (isTsOn) "Turn OFF" else "Turn ON", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                FilledTonalButton(
                    onClick = onOpenTailscale,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Tailscale App", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                FilledTonalButton(
                    onClick = onOpenVpnSettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("VPN Settings", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (tsIpDraft.isNotBlank()) {
                Button(
                    onClick = { onConnectTailscaleTv(tsIpDraft.trim()) },
                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Connect TV via Tailscale", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
            }
        }

        // 3. CONTROLS, NOTIFICATIONS & SCENES
        SettingsSectionCard(
            icon = Icons.Rounded.NotificationsActive,
            iconTint = ExpressiveColors.Orange,
            title = "Controls, Notifications & Scenes",
        ) {
            SettingsSwitchRow(
                title = "Lock-Screen Media Controls",
                subtitle = "Show TV Play/Pause, Next, Mute & Power in notification shade",
                checked = lockScreenControls,
                onCheckedChange = onLockScreenControlsChange,
            )
            SettingsSwitchRow(
                title = "Tactile Haptic Feedback",
                subtitle = "Vibrate gently on D-Pad, volume, and mode taps",
                checked = hapticsEnabled,
                onCheckedChange = onHapticsChange,
            )

            HorizontalDivider(color = ExpressiveColors.Stroke)
            Text("Movie Night Launch App", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ExpressiveColors.Text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "YouTube" to "https://www.youtube.com",
                    "Netflix" to "https://www.netflix.com",
                    "Prime" to "https://app.primevideo.com",
                    "Hotstar" to "https://www.hotstar.com",
                ).forEach { (label, target) ->
                    FilterChip(
                        selected = movieSceneTarget == target,
                        onClick = { onMovieSceneTargetChange(target) },
                        label = { Text(label, fontSize = 11.sp) },
                    )
                }
            }

            Text("Bedtime Scene Sleep Timer", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ExpressiveColors.Text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(15, 30, 45, 60).forEach { mins ->
                    FilterChip(
                        selected = bedtimeMinutes == mins,
                        onClick = { onBedtimeMinutesChange(mins) },
                        label = { Text("${mins}m", fontSize = 11.sp) },
                    )
                }
            }
        }

        // 4. REMOK AI, TV RAM DIAGNOSTICS & UPDATES
        SettingsSectionCard(
            icon = Icons.Rounded.Settings,
            iconTint = ExpressiveColors.Cyan,
            title = "AI, TV RAM & App Updates",
        ) {
            if (details?.ramTotalMb != null) {
                val pct = details.ramPercent ?: 0
                Text(
                    "TV RAM: ${details.ramUsedMb} / ${details.ramTotalMb} MB (${details.ramFreeMb} MB free • $pct%)",
                    fontSize = 12.sp,
                    color = ExpressiveColors.Text,
                )
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                )
            } else {
                Text(
                    if (adbReady) "Tap Refresh above to inspect TV RAM." else "Connect TV ADB to monitor RAM & background apps.",
                    fontSize = 12.sp,
                    color = ExpressiveColors.Muted,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = onClearRam,
                    enabled = adbReady,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.CleaningServices, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Boost RAM", fontSize = 12.sp)
                }
                FilledTonalButton(
                    onClick = { showDiagnosticsDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.History, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("RAM & History", fontSize = 12.sp)
                }
            }

            HorizontalDivider(color = ExpressiveColors.Stroke)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ExpressiveColors.Panel2)
                    .clickable { showGeminiEditor = !showGeminiEditor }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = ExpressiveColors.Teal, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Remok AI • Gemini Key (Optional)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (geminiKey.isBlank()) "Offline Tenglish AI active" else "Gemini Flash active (key hidden)",
                        fontSize = 11.sp,
                        color = ExpressiveColors.Muted,
                    )
                }
                Icon(
                    if (showGeminiEditor) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Edit Gemini Key",
                    tint = ExpressiveColors.Muted,
                )
            }
            AnimatedVisibility(visible = showGeminiEditor) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = geminiDraft,
                        onValueChange = { geminiDraft = it },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        placeholder = { Text("Paste AIza... key") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onSaveGeminiKey(geminiDraft)
                                showGeminiEditor = false
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Save") }
                        FilledTonalButton(
                            onClick = {
                                geminiDraft = ""
                                onSaveGeminiKey("")
                                showGeminiEditor = false
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Clear") }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    Text("Remok v$appVersion", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ExpressiveColors.Text)
                    Text("Tip: Add Home Widget & Quick Settings Tile", fontSize = 11.sp, color = ExpressiveColors.Muted)
                }
                FilledTonalButton(
                    onClick = onCheckUpdates,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.SystemUpdate, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Check OTA", fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(84.dp).navigationBarsPadding())
    }

    if (showDiagnosticsDialog) {
        AlertDialog(
            onDismissRequest = { showDiagnosticsDialog = false },
            title = { Text("TV Background RAM & History") },
            text = {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                ) {
                    val bg = details?.backgroundApps.orEmpty()
                    item {
                        Text("Background Apps (${bg.size})", fontWeight = FontWeight.Bold, color = ExpressiveColors.Teal, fontSize = 13.sp)
                    }
                    if (bg.isEmpty()) {
                        item {
                            Text(
                                if (adbReady) "No extra background bloat apps running." else "Connect TV ADB to list background apps.",
                                fontSize = 12.sp,
                                color = ExpressiveColors.Muted,
                            )
                        }
                    } else {
                        items(bg) { app ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ExpressiveColors.Panel2)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    Text("${app.ramMb} MB", fontSize = 10.sp, color = ExpressiveColors.Muted)
                                }
                                TextButton(onClick = { onStopApp(app.packageName) }) {
                                    Text("Stop", color = ExpressiveColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    val hist = details?.appHistory.orEmpty()
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text("Recent App History (${hist.size})", fontWeight = FontWeight.Bold, color = ExpressiveColors.Cyan, fontSize = 13.sp)
                    }
                    if (hist.isEmpty()) {
                        item {
                            Text("No app history recorded yet.", fontSize = 12.sp, color = ExpressiveColors.Muted)
                        }
                    } else {
                        items(hist.take(15)) { item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ExpressiveColors.Panel2)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    Text("${item.count}x launched", fontSize = 10.sp, color = ExpressiveColors.Muted)
                                }
                                TextButton(onClick = {
                                    onLaunchApp(item.appId)
                                    showDiagnosticsDialog = false
                                }) {
                                    Text("Open", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDiagnosticsDialog = false }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ExpressiveColors.Panel),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(20.dp)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ExpressiveColors.Text, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ExpressiveColors.Panel2)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ExpressiveColors.Text)
            Text(subtitle, fontSize = 11.sp, color = ExpressiveColors.Muted, lineHeight = 14.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ExpressiveColors.TealTextOn,
                checkedTrackColor = ExpressiveColors.Teal,
            ),
        )
    }
}
