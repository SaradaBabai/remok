package com.sarada.tvremote

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognizerIntent
import android.util.Rational
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.Image
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sarada.tvremote.data.*
import com.sarada.tvremote.direct.DirectAdbClient
import com.sarada.tvremote.direct.DirectTvClient
import com.sarada.tvremote.direct.DirectTvState
import com.sarada.tvremote.direct.LocalChatEngine
import com.sarada.tvremote.direct.LocalMediaCastServer
import com.sarada.tvremote.direct.MirrorQuality
import com.sarada.tvremote.direct.MirrorStreamStats
import com.sarada.tvremote.direct.RemokPrefs
import com.sarada.tvremote.direct.RemokRuntime
import com.sarada.tvremote.direct.TailscaleHelper
import com.sarada.tvremote.direct.TvMirrorEngine
import com.sarada.tvremote.direct.WakeOnLan
import com.sarada.tvremote.system.TvMediaNotifier
import com.sarada.tvremote.ui.glass.AmbientBackdropGlow
import com.sarada.tvremote.ui.glass.GlassFloatingNavBar
import com.sarada.tvremote.ui.glass.GlassMediaStrip
import com.sarada.tvremote.ui.glass.GlassNavDestination
import com.sarada.tvremote.ui.glass.GlassScope
import com.sarada.tvremote.ui.glass.GlassSubModeSwitcher
import com.sarada.tvremote.ui.glass.rememberReduceMotion
import com.sarada.tvremote.ui.glass.springPress
import com.sarada.tvremote.ui.magic.MagicRemoteDialog
import com.sarada.tvremote.ui.settings.CleanSettingsScreen
import com.sarada.tvremote.ui.theme.ExpressiveColors
import com.sarada.tvremote.ui.theme.TVRemoteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private lateinit var directTv: DirectTvClient
    private lateinit var directAdb: DirectAdbClient
    private lateinit var localCastServer: LocalMediaCastServer
    private val inPipState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val api = RemoteApi(applicationContext)
        directTv = RemokRuntime.directTv(applicationContext)
        directAdb = RemokRuntime.directAdb(applicationContext)
        localCastServer = RemokRuntime.castServer(applicationContext)
        setContent {
            TVRemoteTheme {
                val inPip by inPipState
                TvRemoteApp(
                    api = api,
                    directTv = directTv,
                    directAdb = directAdb,
                    localCastServer = localCastServer,
                    inPipMode = inPip,
                    onEnterPip = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            runCatching {
                                enterPictureInPictureMode(
                                    PictureInPictureParams.Builder()
                                        .setAspectRatio(Rational(16, 9))
                                        .build()
                                )
                            }
                        }
                    },
                )
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipState.value = isInPictureInPictureMode
    }

    override fun onDestroy() {
        super.onDestroy()
        localCastServer.stop()
        directTv.stopDiscovery()
    }
}

private enum class NavTab(val label: String, val icon: ImageVector) {
    Remote("Remote", Icons.Rounded.Tv),
    Chat("Remok AI", Icons.Rounded.AutoAwesome),
    Apps("Apps", Icons.Rounded.Apps),
    Settings("Settings", Icons.Rounded.Settings),
}

private enum class ControlMode { AUTO, DIRECT }

private enum class RemoteSubTab(val label: String) {
    Dpad("Remote"),
    Numpad("Keypad"),
    Touchpad("Touch"),
    More("More"),
}

private data class PinnedApp(val name: String, val target: String)

private fun loadPinnedApps(context: Context): List<PinnedApp> {
    val prefs = context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
    val raw = prefs.getString("pinned_apps_v1", "[]") ?: "[]"
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val target = o.optString("target").trim()
            if (target.isEmpty()) null else PinnedApp(o.optString("name", target), target)
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun savePinnedApps(context: Context, list: List<PinnedApp>) {
    val arr = JSONArray()
    list.forEach { app ->
        arr.put(JSONObject().put("name", app.name).put("target", app.target))
    }
    context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("pinned_apps_v1", arr.toString())
        .apply()
}

private fun resolveFileMeta(context: Context, uri: Uri): Pair<String, String> {
    var name = "media_${System.currentTimeMillis()}"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val col = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (col >= 0 && !c.getString(col).isNullOrBlank()) {
                name = c.getString(col)
            }
        }
    }
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    return name to mime
}

private fun loadLocalHistory(context: Context): List<AppHistoryEntry> {
    val raw = context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
        .getString("local_app_history_v1", "[]") ?: "[]"
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            AppHistoryEntry(
                appId = o.optString("appId"),
                label = o.optString("label"),
                lastSeen = o.optLong("lastSeen", 0L),
                count = o.optInt("count", 1),
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun recordLocalHistory(context: Context, target: String) {
    val clean = target.trim()
    if (clean.isEmpty()) return
    val label = if ("://" in clean) {
        clean.removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
    } else DirectAdbClient.friendlyName(clean)
    val now = System.currentTimeMillis() / 1000L
    val current = loadLocalHistory(context).toMutableList()
    val idx = current.indexOfFirst { it.appId == clean }
    val nextCount = if (idx >= 0) current[idx].count + 1 else 1
    if (idx >= 0) current.removeAt(idx)
    current.add(0, AppHistoryEntry(clean, label, now, nextCount))
    val arr = JSONArray()
    current.take(25).forEach {
        arr.put(JSONObject().put("appId", it.appId).put("label", it.label).put("lastSeen", it.lastSeen).put("count", it.count))
    }
    context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
        .edit().putString("local_app_history_v1", arr.toString()).apply()
}

private data class ChatBubble(
    val isUser: Boolean,
    val text: String,
    val pendingPcAction: String? = null,
    val pendingPcLabel: String? = null,
    val steps: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
)

@Composable
private fun TvRemoteApp(
    api: RemoteApi,
    directTv: DirectTvClient,
    directAdb: DirectAdbClient,
    localCastServer: LocalMediaCastServer,
    inPipMode: Boolean = false,
    onEnterPip: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val rawHaptics = LocalHapticFeedback.current
    val haptics = rawHaptics
    val context = LocalContext.current

    var currentTab by remember { mutableStateOf(NavTab.Remote) }
    var remoteSubTab by remember { mutableStateOf(RemoteSubTab.Dpad) }
    var controlMode by remember { mutableStateOf(ControlMode.AUTO) }
    var demoMode by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var netSnap by remember { mutableStateOf(TailscaleHelper.inspect(context)) }
    var pcStatus by remember { mutableStateOf<RemoteStatus?>(null) }
    var pcOnline by remember { mutableStateOf(false) }
    val directState by directTv.state.collectAsState()
    val directAdbState by directAdb.state.collectAsState()

    var autoTailscaleConnect by remember { mutableStateOf(RemokPrefs.isAutoTailscaleEnabled(context)) }
    var autoTailscaleDisconnect by remember { mutableStateOf(RemokPrefs.isAutoTailscaleDisconnectEnabled(context)) }
    var lockScreenControls by remember { mutableStateOf(RemokPrefs.isLockScreenControlsEnabled(context)) }
    var hapticsEnabled by remember { mutableStateOf(RemokPrefs.isHapticsEnabled(context)) }
    var movieSceneTarget by remember { mutableStateOf(RemokPrefs.getMovieSceneTarget(context)) }
    var bedtimeMinutes by remember { mutableIntStateOf(RemokPrefs.getBedtimeSleepMinutes(context)) }
    var lastAutoTsMs by remember { mutableLongStateOf(0L) }

    val privateAudioEngine = remember { TvMirrorEngine(context.applicationContext, directAdb) }
    val privateAudioStats by privateAudioEngine.stats.collectAsState()
    var privateListeningActive by remember { mutableStateOf(false) }
    var pipActiveSession by remember { mutableStateOf(false) }
    var wasInPip by remember { mutableStateOf(false) }

    val performHaptic = {
        if (hapticsEnabled) rawHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            lockScreenControls = false
            RemokPrefs.setLockScreenControlsEnabled(context, false)
        }
    }

    var tvDetails by remember { mutableStateOf<TvDetails?>(null) }
    var installedApps by remember { mutableStateOf<List<InstalledTvApp>>(emptyList()) }
    var installedAppsAdbConnected by remember { mutableStateOf(false) }
    var installedAppsLoading by remember { mutableStateOf(false) }
    var installedAppsError by remember { mutableStateOf<String?>(null) }
    var pinnedApps by remember { mutableStateOf(loadPinnedApps(context)) }
    var castBusy by remember { mutableStateOf(false) }
    var errorBanner by remember { mutableStateOf<String?>(null) }
    var infoBanner by remember { mutableStateOf<String?>(null) }

    var showConnectDialog by remember { mutableStateOf(false) }
    var showHdmiDialog by remember { mutableStateOf(false) }
    var showNumpadDialog by remember { mutableStateOf(false) }
    var showSmartKbdDialog by remember { mutableStateOf(false) }
    var showPinLoginDialog by remember { mutableStateOf(false) }
    var showMirrorDialog by rememberSaveable { mutableStateOf(false) }
    var showMagicDialog by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    var showServerDialog by remember { mutableStateOf(false) }
    var pendingPcConfirm by remember { mutableStateOf<Pair<String, String>?>(null) }

    var otaInfo by remember { mutableStateOf<OtaReleaseInfo?>(null) }
    var otaDownloading by remember { mutableStateOf(false) }
    var otaProgress by remember { mutableStateOf(0f) }
    var showOtaDialog by remember { mutableStateOf(false) }
    var otaDismissed by remember { mutableStateOf(false) }
    var lastOtaCheckMs by remember { mutableLongStateOf(0L) }
    var lastAutoPromptedOtaTag by rememberSaveable { mutableStateOf("") }
    var wolMacInput by remember { mutableStateOf(WakeOnLan.savedMac(context)) }
    var geminiKeyState by remember { mutableStateOf(api.geminiApiKey) }
    var sleepRemainingSec by rememberSaveable { mutableIntStateOf(0) }
    var sleepTimerArmed by rememberSaveable { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }

    fun applySleepTimerMinutes(mins: Int) {
        if (mins <= 0) {
            sleepTimerArmed = false
            sleepRemainingSec = 0
            infoBanner = "TV Sleep Timer cancelled."
        } else {
            sleepTimerArmed = true
            sleepRemainingSec = mins * 60
            infoBanner = "TV Sleep Timer set for $mins minute(s)."
        }
    }

    fun checkOtaSilently(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastOtaCheckMs < 5_000L) return
        lastOtaCheckMs = now
        scope.launch {
            runCatching { OtaUpdater.checkLatestRelease(context) }
                .onSuccess { rel ->
                    if (rel.versionTag != otaInfo?.versionTag) otaDismissed = false
                    otaInfo = rel
                    if (rel.updateAvailable && rel.versionTag != lastAutoPromptedOtaTag && !otaDownloading) {
                        lastAutoPromptedOtaTag = rel.versionTag
                        showOtaDialog = true
                    }
                }
        }
    }

    fun startQuickOtaInstall() {
        val rel = otaInfo ?: return
        if (rel.apkDownloadUrl == null) {
            uriHandler.openUri(rel.htmlUrl)
            showOtaDialog = false
            return
        }
        if (otaDownloading) return
        scope.launch {
            otaDownloading = true
            otaProgress = 0f
            try {
                when (val result = OtaUpdater.downloadAndInstallApk(context, rel) { p -> otaProgress = p }) {
                    OtaInstallResult.LaunchedInstaller -> {
                        showOtaDialog = false
                        infoBanner = "Update installer opened — confirm Update on your screen."
                    }
                    OtaInstallResult.NeedsUnknownSourcePermission -> {
                        infoBanner = "Enable 'Allow from this source' in Settings, then tap Install again."
                    }
                    is OtaInstallResult.SignatureMismatch -> {
                        showOtaDialog = false
                        otaDismissed = true
                        errorBanner = "Installed build uses an older debug key. Uninstall Remok once and install ${rel.versionTag} from the release page — all future updates will install automatically!"
                        uriHandler.openUri(result.releasePageUrl)
                    }
                }
            } catch (e: Exception) {
                errorBanner = "Update download failed: ${e.message}"
            } finally {
                otaDownloading = false
            }
        }
    }

    val chatMessages = remember {
        mutableStateListOf(
            ChatBubble(
                isUser = false,
                text = "Hi! I'm Remok AI. Check TV ON/Standby status, boost RAM, set a Sleep Timer, or control & search apps in Tenglish or English.",
            )
        )
    }

    val useDirect = (controlMode == ControlMode.DIRECT) || !pcOnline

    // Effective unified TV display state
    val effectiveTvState = if (useDirect) directState.state else (pcStatus?.state ?: "disconnected")
    val effectiveTvName = if (useDirect) {
        directState.tvName ?: pcStatus?.tvName ?: "Remok TV"
    } else {
        pcStatus?.tvName ?: directState.tvName ?: "Remok TV"
    }
    val effectiveHost = if (useDirect) directState.host else pcStatus?.host
    val effectiveIsOn: Boolean? = when {
        demoMode && effectiveTvState != "connected" -> true
        useDirect -> directState.isOn ?: tvDetails?.isScreenOn
        else -> pcStatus?.isOn ?: tvDetails?.isScreenOn
    }
    val effectiveAppName = if (useDirect) {
        directState.currentApp?.substringAfterLast('.')?.replaceFirstChar { it.uppercase() }
    } else {
        pcStatus?.currentAppName
    }
    val effectiveVol = if (useDirect) directState.volumeLevel else pcStatus?.volumeLevel
    val effectiveMuted = if (useDirect) directState.muted else pcStatus?.muted
    val effectiveDiscovered = remember(pcStatus?.discovered, directState.discovered) {
        val map = linkedMapOf<String, DiscoveredTv>()
        directState.discovered.forEach { map[it.host] = it }
        pcStatus?.discovered?.forEach { map[it.host] = it }
        map.values.toList()
    }

    suspend fun refreshStatus() {
        netSnap = TailscaleHelper.inspect(context)

        suspend fun applyStatus(st: RemoteStatus) {
            pcStatus = st
            pcOnline = true
            if (!st.tunnelUrl.isNullOrBlank()) {
                api.anywhereUrl = st.tunnelUrl
            }
            if (!st.host.isNullOrBlank()) {
                directTv.savedHost = st.host
                if (!st.tvName.isNullOrBlank()) directTv.savedName = st.tvName
            }
            if (errorBanner?.startsWith("Cannot reach PC") == true) {
                errorBanner = null
            }
        }

        val hasServer = api.serverUrl.isNotBlank() || !api.anywhereUrl.isNullOrBlank()
        if (hasServer && controlMode != ControlMode.DIRECT) {
            if (api.serverUrl.isNotBlank()) {
                try {
                    applyStatus(api.getStatus())
                    return
                } catch (_: UnauthorizedException) {
                    pcOnline = true
                    showPinLoginDialog = true
                    return
                } catch (_: Exception) {}
            }
            val fallback = api.anywhereUrl
            if (!fallback.isNullOrBlank() && fallback != api.serverUrl) {
                val prev = api.serverUrl
                api.serverUrl = fallback
                try {
                    applyStatus(api.getStatus())
                    infoBanner = "Switched to Anywhere Tunnel automatically."
                    return
                } catch (_: UnauthorizedException) {
                    pcOnline = true
                    showPinLoginDialog = true
                    return
                } catch (_: Exception) {
                    api.serverUrl = prev
                }
            }
        }

        pcOnline = false
        // Direct Phone -> TV mode: smart auto-select between Home Wi-Fi TV & Tailscale TV!
        if (directTv.state.value.state == "disconnected") {
            val savedTs = api.tailscaleTvIp
            if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank() && !savedTs.isNullOrBlank()) {
                try { directTv.connectOrPair(savedTs, "TV (Tailscale)") } catch (_: Exception) {}
            } else if (directTv.savedHost != null) {
                directTv.connectIfSaved()
            }
        }
    }

    suspend fun refreshDetails() {
        if (!useDirect && pcOnline) {
            try {
                tvDetails = api.getTvDetails()
                return
            } catch (_: UnauthorizedException) {
                showPinLoginDialog = true
                return
            } catch (_: Exception) {}
        }
        val adbHost = directState.host
            ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
            ?: directTv.savedHost
            ?: effectiveHost
        if (!directAdbState.connected && !adbHost.isNullOrBlank()) {
            directAdb.connect(adbHost)
        }
        val curAdb = directAdb.state.value
        val localHist = loadLocalHistory(context)
        if (curAdb.connected) {
            if (api.tailscaleTvIp.isNullOrBlank()) {
                directAdb.detectRemoteTailscaleIp()?.let { api.tailscaleTvIp = it }
            }
            if (WakeOnLan.savedMac(context).isBlank()) {
                directAdb.detectTvMacAddress()?.let { mac ->
                    val saved = WakeOnLan.saveMac(context, mac)
                    if (saved.isNotBlank()) wolMacInput = saved
                }
            }
            try {
                val det = directAdb.getTvDetails(directState.currentApp)
                tvDetails = det.copy(appHistory = localHist)
            } catch (e: Exception) {
                tvDetails = TvDetails(
                    foregroundName = effectiveAppName,
                    nowPlayingState = null,
                    nowPlayingTitle = null,
                    nowPlayingApp = null,
                    ramUsedMb = null,
                    ramTotalMb = null,
                    ramFreeMb = null,
                    ramPercent = null,
                    adbConnected = false,
                    adbError = e.message,
                    backgroundApps = emptyList(),
                    appHistory = localHist,
                )
            }
        } else {
            tvDetails = TvDetails(
                foregroundName = effectiveAppName,
                nowPlayingState = null,
                nowPlayingTitle = null,
                nowPlayingApp = null,
                ramUsedMb = null,
                ramTotalMb = null,
                ramFreeMb = null,
                ramPercent = null,
                adbConnected = false,
                adbError = curAdb.error ?: "Tap Connect TV ADB (works directly without PC on Wi-Fi or Tailscale).",
                backgroundApps = emptyList(),
                appHistory = localHist,
            )
        }
    }

    suspend fun refreshInstalledApps() {
        installedAppsLoading = true
        try {
            if (!useDirect && pcOnline) {
                try {
                    val res = api.getInstalledApps()
                    installedAppsAdbConnected = res.adbConnected
                    installedApps = res.apps
                    installedAppsError = res.error
                    return
                } catch (_: UnauthorizedException) {
                    showPinLoginDialog = true
                    return
                } catch (_: Exception) {}
            }
            val adbHost = directState.host ?: directTv.savedHost ?: effectiveHost
            if (!directAdbState.connected && !adbHost.isNullOrBlank()) {
                directAdb.connect(adbHost)
            }
            if (directAdb.state.value.connected) {
                val apps = directAdb.listInstalledApps()
                installedAppsAdbConnected = true
                installedApps = apps
                installedAppsError = null
            } else {
                installedAppsAdbConnected = false
                installedAppsError = directAdb.state.value.error ?: "Connect Direct TV or tap Connect TV ADB in Settings."
            }
        } catch (e: Exception) {
            installedAppsError = e.message
        } finally {
            installedAppsLoading = false
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            castBusy = true
            try {
                val (fileName, mimeType) = resolveFileMeta(context, uri)
                if (!useDirect && pcOnline) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw Exception("Could not read selected file")
                    val res = api.castFile(bytes, fileName, mimeType)
                    infoBanner = if (res.adbConnected) "Casting $fileName to TV!" else "Uploaded $fileName (${res.url})"
                    return@launch
                }
                // Direct Phone -> TV Local Media Cast (No PC!)
                val adbHost = directState.host ?: directTv.savedHost ?: effectiveHost
                    ?: throw Exception("Connect to your TV first to cast media.")
                if (!directAdb.state.value.connected) {
                    val st = directAdb.connect(adbHost)
                    if (!st.connected) throw Exception(st.error ?: "Connect TV ADB in Settings first to cast local files.")
                }
                val snap = TailscaleHelper.inspect(context)
                val bindIp = if (TailscaleHelper.isTailscaleCgnatIp(adbHost)) {
                    snap.tailscaleIp ?: throw Exception("Turn ON Tailscale on phone to cast to Tailscale TV IP.")
                } else {
                    snap.lanIp ?: snap.tailscaleIp ?: throw Exception("Connect to Wi-Fi to cast local media.")
                }
                val url = localCastServer.startForUri(uri, mimeType, bindIp)
                directAdb.castMediaUrl(url, mimeType)
                infoBanner = "Casting $fileName directly from your phone to TV!"
            } catch (_: UnauthorizedException) {
                showPinLoginDialog = true
            } catch (e: Exception) {
                errorBanner = e.message
            } finally {
                castBusy = false
            }
        }
    }

    fun triggerAutoTailscaleIfNeeded(manual: Boolean = false) {
        val snap = TailscaleHelper.inspect(context)
        netSnap = snap
        val hasSavedTsIp = !api.tailscaleTvIp.isNullOrBlank()
        val needsVpn = (snap.lanIp == null && snap.tailscaleIp == null && snap.tailscaleInstalled && (manual || (autoTailscaleConnect && hasSavedTsIp)))
        if (!needsVpn) return
        val now = System.currentTimeMillis()
        if (!manual && now - lastAutoTsMs < 15_000L) return
        lastAutoTsMs = now
        val sent = TailscaleHelper.connectVpn(context)
        if (sent) {
            infoBanner = "Auto-enabling Tailscale VPN for 5G TV control..."
            scope.launch {
                repeat(8) {
                    delay(800)
                    val refreshed = TailscaleHelper.inspect(context)
                    netSnap = refreshed
                    if (!refreshed.tailscaleIp.isNullOrBlank()) {
                        val tsHost = api.tailscaleTvIp
                        if (!tsHost.isNullOrBlank()) {
                            runCatching { directTv.connectOrPair(tsHost, "TV (Tailscale)") }
                            runCatching { directAdb.connect(tsHost) }
                        }
                        infoBanner = "Tailscale VPN connected (${refreshed.tailscaleIp})!"
                        return@launch
                    }
                }
            }
        } else if (manual) {
            TailscaleHelper.openTailscaleApp(context)
        }
    }

    fun toggleTailscaleVpn() {
        performHaptic()
        val snap = TailscaleHelper.inspect(context)
        netSnap = snap
        if (!snap.tailscaleInstalled) {
            errorBanner = "Install Tailscale from Google Play Store for 5G remote control."
            return
        }
        if (!snap.tailscaleIp.isNullOrBlank()) {
            TailscaleHelper.disconnectVpn(context)
            infoBanner = "Turning OFF Tailscale VPN..."
            scope.launch {
                delay(1200)
                netSnap = TailscaleHelper.inspect(context)
            }
        } else {
            triggerAutoTailscaleIfNeeded(manual = true)
        }
    }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    checkOtaSilently(force = true)
                    triggerAutoTailscaleIfNeeded(manual = false)
                }
                Lifecycle.Event.ON_STOP -> {
                    if (autoTailscaleDisconnect && !inPipMode && !pipActiveSession) {
                        val snap = TailscaleHelper.inspect(context)
                        if (!snap.tailscaleIp.isNullOrBlank()) {
                            TailscaleHelper.disconnectVpn(context)
                        }
                    }
                }
                else -> {}
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose {
            owner?.lifecycle?.removeObserver(obs)
            privateAudioEngine.stop()
        }
    }

    LaunchedEffect(Unit) {
        directTv.startDiscovery()
        triggerAutoTailscaleIfNeeded(manual = false)
        refreshStatus()
        if (pcOnline || !directTv.savedHost.isNullOrBlank()) {
            refreshInstalledApps()
        }
        checkOtaSilently(force = true)
        var ticks = 0
        while (true) {
            delay(3500)
            refreshStatus()
            if (currentTab == NavTab.Settings) {
                refreshDetails()
            } else if (currentTab == NavTab.Remote && ticks % 4 == 0 && (directAdb.state.value.connected || pcOnline)) {
                refreshDetails()
            }
            ticks++
            if (ticks % 6 == 0) {
                checkOtaSilently(force = true)
            }
        }
    }

    fun submitAiPrompt(prompt: String) {
        chatMessages.add(ChatBubble(isUser = true, text = prompt))
        scope.launch {
            if ((!useDirect || demoMode) && pcOnline) {
                try {
                    val res = api.sendChat(prompt, demoMode = demoMode)
                    chatMessages.add(
                        ChatBubble(
                            isUser = false,
                            text = res.reply,
                            pendingPcAction = res.pendingPcAction,
                            pendingPcLabel = res.pendingPcLabel,
                            steps = res.steps,
                            suggestions = res.suggestions,
                        )
                    )
                    if (!demoMode) refreshStatus()
                    return@launch
                } catch (_: UnauthorizedException) {
                    showPinLoginDialog = true
                    return@launch
                } catch (_: Exception) {
                    pcOnline = false
                }
            }
            try {
                val res = LocalChatEngine.handle(
                    message = prompt,
                    directTv = directTv,
                    installedApps = installedApps,
                    demoMode = demoMode,
                    directAdb = directAdb,
                    geminiApiKey = geminiKeyState,
                )
                res.sleepTimerMinutes?.let { applySleepTimerMinutes(it) }
                chatMessages.add(
                    ChatBubble(
                        isUser = false,
                        text = res.reply,
                        steps = res.steps,
                        suggestions = res.suggestions,
                    )
                )
            } catch (e: Exception) {
                chatMessages.add(ChatBubble(isUser = false, text = "Error: ${e.message}"))
                if (!demoMode && directTv.state.value.state == "disconnected") showConnectDialog = true
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrBlank()) {
                currentTab = NavTab.Chat
                submitAiPrompt(spoken)
            }
        }
    }

    fun launchVoiceCommand() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a Remok TV command...")
            }
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            currentTab = NavTab.Chat
            infoBanner = "Voice recognizer unavailable on this device — type in Remok AI instead."
        }
    }

    fun runTvAction(pcBlock: suspend () -> Unit, directBlock: suspend () -> Unit) {
        performHaptic()
        if (demoMode && effectiveTvState != "connected") {
            errorBanner = null
            return
        }
        scope.launch {
            try {
                if (useDirect) {
                    directBlock()
                } else {
                    pcBlock()
                }
                errorBanner = null
            } catch (_: UnauthorizedException) {
                showPinLoginDialog = true
            } catch (e: Exception) {
                // If PC command failed because PC went offline, automatically fall back to Direct TV!
                if (!useDirect) {
                    try {
                        pcOnline = false
                        directBlock()
                        errorBanner = null
                        return@launch
                    } catch (directErr: Exception) {
                        errorBanner = directErr.message
                        if (directTv.state.value.state != "connected") showConnectDialog = true
                        return@launch
                    }
                }
                errorBanner = e.message
                if (directTv.state.value.state == "disconnected") showConnectDialog = true
            }
        }
    }

    LaunchedEffect(sleepRemainingSec, sleepTimerArmed) {
        if (sleepTimerArmed && sleepRemainingSec > 0) {
            delay(1000)
            sleepRemainingSec -= 1
        } else if (sleepTimerArmed && sleepRemainingSec <= 0) {
            sleepTimerArmed = false
            if (effectiveIsOn != false && !demoMode) {
                runTvAction({ api.sendKey("KEYCODE_POWER") }, { directTv.sendKey("KEYCODE_POWER") })
            }
            infoBanner = "TV Sleep Timer finished — turned off TV."
        }
    }

    fun boostTvRam() {
        performHaptic()
        if (demoMode && effectiveTvState != "connected") {
            infoBanner = "Demo: Stopped 4 background apps & boosted TV RAM."
            return
        }
        scope.launch {
            try {
                if (!useDirect && pcOnline) {
                    val count = api.clearBackgroundApps()
                    infoBanner = "Boosted TV: stopped $count background app(s)."
                    refreshDetails()
                } else {
                    val h = directState.host
                        ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
                        ?: directTv.savedHost
                        ?: effectiveHost
                    if (!directAdb.state.value.connected && !h.isNullOrBlank()) {
                        directAdb.connect(h)
                    }
                    if (!directAdb.state.value.connected) {
                        infoBanner = "Connect TV ADB in Settings first to boost TV RAM."
                        return@launch
                    }
                    val count = directAdb.clearBackgroundApps(directState.currentApp)
                    refreshDetails()
                    val freeTxt = tvDetails?.ramFreeMb?.let { " (${it} MB free)" } ?: ""
                    infoBanner = "Boosted TV: stopped $count background app(s)$freeTxt."
                }
            } catch (e: Exception) {
                errorBanner = e.message
            }
        }
    }

    fun togglePrivateListening() {
        performHaptic()
        if (privateListeningActive) {
            privateAudioEngine.stop()
            privateListeningActive = false
            if (!demoMode && effectiveMuted == true) {
                runTvAction({ api.sendKey("KEYCODE_MUTE") }, { directTv.sendKey("KEYCODE_MUTE") })
            }
            infoBanner = "Private Listening stopped."
            return
        }
        if (demoMode && effectiveTvState != "connected") {
            privateListeningActive = true
            infoBanner = "Demo: Private Listening active (TV muted, audio on phone)."
            return
        }
        scope.launch {
            try {
                val h = directState.host
                    ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
                    ?: directTv.savedHost
                    ?: effectiveHost
                if (h.isNullOrBlank()) {
                    errorBanner = "Connect to your TV first."
                    return@launch
                }
                if (!directAdb.state.value.connected) {
                    val st = directAdb.connect(h)
                    if (!st.connected) {
                        errorBanner = st.error ?: "Connect TV ADB in Settings first for Private Listening."
                        return@launch
                    }
                }
                if (effectiveMuted != true) {
                    runCatching { directTv.sendKey("KEYCODE_MUTE") }
                }
                privateAudioEngine.startAudioOnly(h, 5555)
                privateListeningActive = true
                infoBanner = "Private Listening ON — TV muted, streaming audio to your phone."
            } catch (e: Exception) {
                privateListeningActive = false
                errorBanner = e.message
            }
        }
    }

    fun runScene(sceneId: String) {
        performHaptic()
        if (demoMode && effectiveTvState != "connected") {
            infoBanner = "Demo: Activated ${sceneId.replaceFirstChar { it.uppercase() }} scene."
            return
        }
        scope.launch {
            try {
                when (sceneId) {
                    "movie" -> {
                        if (directAdb.state.value.connected) {
                            runCatching { directAdb.clearBackgroundApps(directState.currentApp) }
                        }
                        if (effectiveMuted == true) {
                            runCatching { directTv.sendKey("KEYCODE_MUTE") }
                        }
                        val tgt = movieSceneTarget
                        if ("://" !in tgt && directAdb.state.value.connected) {
                            if (!directAdb.launchPackage(tgt)) directTv.launchApp(tgt)
                        } else {
                            directTv.launchApp(tgt)
                        }
                        infoBanner = "Movie Night activated!"
                    }
                    "bedtime" -> {
                        repeat(4) {
                            runCatching { directTv.sendKey("KEYCODE_VOLUME_DOWN") }
                            delay(70)
                        }
                        applySleepTimerMinutes(bedtimeMinutes)
                    }
                    "clean" -> {
                        val h = directState.host ?: directTv.savedHost ?: effectiveHost
                        if (!directAdb.state.value.connected && !h.isNullOrBlank()) {
                            runCatching { directAdb.connect(h) }
                        }
                        val count = if (directAdb.state.value.connected) {
                            directAdb.clearBackgroundApps(directState.currentApp)
                        } else 0
                        val favTarget = pinnedApps.firstOrNull()?.target ?: movieSceneTarget
                        if ("://" !in favTarget && directAdb.state.value.connected) {
                            if (!directAdb.launchPackage(favTarget)) directTv.launchApp(favTarget)
                        } else {
                            directTv.launchApp(favTarget)
                        }
                        infoBanner = "Clean & Watch: freed $count background app(s) & launched app!"
                    }
                    "sports" -> {
                        if (directAdb.state.value.connected) {
                            runCatching { directAdb.clearBackgroundApps(directState.currentApp) }
                        }
                        runCatching { directTv.launchApp("https://www.hotstar.com") }
                        infoBanner = "Sports Mode activated — JioHotstar launched!"
                    }
                }
            } catch (e: Exception) {
                errorBanner = e.message
            }
        }
    }

    LaunchedEffect(
        lockScreenControls,
        effectiveTvName,
        effectiveTvState,
        effectiveIsOn,
        tvDetails?.nowPlayingTitle,
        tvDetails?.nowPlayingState,
        effectiveAppName,
        demoMode,
    ) {
        val isPlaying = (tvDetails?.nowPlayingState?.equals("PLAYING", ignoreCase = true) == true) ||
            (demoMode && effectiveTvState != "connected")
        val connectedOrDemo = (effectiveTvState == "connected") || directAdbState.connected || demoMode
        TvMediaNotifier.update(
            context = context,
            enabled = lockScreenControls,
            tvName = if (demoMode && effectiveTvState != "connected") "Remok Demo TV" else effectiveTvName,
            isConnectedOrDemo = connectedOrDemo,
            isOn = if (demoMode && effectiveTvState != "connected") true else effectiveIsOn,
            isPlaying = isPlaying,
            mediaTitle = if (demoMode && effectiveTvState != "connected") "Demo Video" else tvDetails?.nowPlayingTitle,
            appName = if (demoMode && effectiveTvState != "connected") "YouTube" else (tvDetails?.foregroundName ?: effectiveAppName),
        )
    }

    LaunchedEffect(inPipMode) {
        if (inPipMode) {
            wasInPip = true
        } else if (wasInPip) {
            wasInPip = false
            if (pipActiveSession) {
                pipActiveSession = false
                showMirrorDialog = true
            }
        }
    }

    if (inPipMode && pipActiveSession) {
        val pipEngine = remember { TvMirrorEngine(context.applicationContext, directAdb) }
        val pipStats by pipEngine.stats.collectAsState()
        val pipBmp by pipEngine.fallbackBitmap.collectAsState()
        val pipHost = directState.host
            ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
            ?: directTv.savedHost
            ?: effectiveHost
        DisposableEffect(pipHost, demoMode) {
            if (!demoMode && !pipHost.isNullOrBlank()) {
                pipEngine.start(pipHost, 5555, MirrorQuality.SAFE)
            }
            onDispose { pipEngine.stop() }
        }
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            MirrorVideoViewport(
                demoMode = demoMode,
                stats = pipStats,
                fallbackBmp = pipBmp,
                engine = pipEngine,
                touchControlEnabled = false,
                onTouchTap = { _, _ -> },
                onTouchSwipe = { _, _, _, _ -> },
                onSingleTapWhenLocked = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    val reduceMotion = rememberReduceMotion()
    val navDestinations = remember {
        NavTab.entries.map { GlassNavDestination(id = it.name, label = it.label, icon = it.icon) }
    }

    GlassScope(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {
        AmbientBackdropGlow(
            isOn = effectiveIsOn,
            isConnected = (effectiveTvState == "connected") || directAdbState.connected,
            demoMode = demoMode,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            HeroStatusCard(
                tvName = if (demoMode && effectiveTvState != "connected") "Remok Demo TV" else effectiveTvName,
                tvState = if (isSearching) "searching" else effectiveTvState,
                tvHost = effectiveHost,
                isOn = if (demoMode && effectiveTvState != "connected") true else effectiveIsOn,
                appName = if (demoMode && effectiveTvState != "connected") "YouTube (Demo)" else (tvDetails?.foregroundName ?: effectiveAppName),
                nowPlayingTitle = if (demoMode && effectiveTvState != "connected") "Demo Video" else tvDetails?.nowPlayingTitle,
                volLevel = effectiveVol,
                muted = effectiveMuted,
                adbConnected = directAdbState.connected || (tvDetails?.adbConnected == true),
                sleepRemainingSec = sleepRemainingSec,
                tailscaleInstalled = netSnap.tailscaleInstalled,
                tailscaleActive = !netSnap.tailscaleIp.isNullOrBlank(),
                demoMode = demoMode,
                onDemoToggle = { demoMode = !demoMode },
                onConnectClick = { showConnectDialog = true },
                onTailscaleToggle = { toggleTailscaleVpn() },
                onSleepClick = { showSleepDialog = true },
                onMirrorClick = { showMirrorDialog = true },
            )

            AnimatedVisibility(visible = errorBanner != null) {
                errorBanner?.let { msg ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                msg,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { errorBanner = null }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = infoBanner != null) {
                infoBanner?.let { msg ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                msg,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { infoBanner = null }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = otaInfo?.updateAvailable == true && !otaDismissed) {
                otaInfo?.let { rel ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = ExpressiveColors.Panel2),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .border(1.dp, ExpressiveColors.Teal.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
                            .clickable { if (!otaDownloading) showOtaDialog = true },
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = ExpressiveColors.Teal, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Update Ready: ${rel.versionTag}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ExpressiveColors.Text)
                                    Text(
                                        if (otaDownloading) "Downloading update... ${(otaProgress * 100).toInt()}%"
                                        else "Tap Install for 1-tap instant update",
                                        fontSize = 11.sp,
                                        color = ExpressiveColors.Muted,
                                    )
                                }
                                Button(
                                    onClick = { startQuickOtaInstall() },
                                    enabled = !otaDownloading,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) { Text(if (otaDownloading) "${(otaProgress * 100).toInt()}%" else "Install", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                if (!otaDownloading) {
                                    IconButton(onClick = { otaDismissed = true }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            if (otaDownloading) {
                                LinearProgressIndicator(
                                    progress = { otaProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            AnimatedContent(
                targetState = currentTab,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        val forward = targetState.ordinal >= initialState.ordinal
                        val slideDir = if (forward) 1 else -1
                        (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { slideDir * 44 })
                            .togetherWith(fadeOut(tween(140)) + slideOutHorizontally(tween(180)) { -slideDir * 28 })
                    }
                },
                label = "mainTabTransition",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { activeTab ->
                when (activeTab) {
                NavTab.Remote -> RemoteScreen(
                    subTab = remoteSubTab,
                    onSubTabChange = { newSub ->
                        performHaptic()
                        remoteSubTab = newSub
                    },
                    tvState = if (isSearching) "searching" else effectiveTvState,
                    isTvOn = effectiveIsOn,
                    volLevel = effectiveVol,
                    muted = effectiveMuted,
                    adbConnected = directAdbState.connected || (tvDetails?.adbConnected == true),
                    sleepRemainingSec = sleepRemainingSec,
                    privateListeningActive = privateListeningActive,
                    privateAudioStatus = privateAudioStats.audioState,
                    demoMode = demoMode,
                    currentAppName = if (demoMode && effectiveTvState != "connected") "YouTube" else (tvDetails?.foregroundName ?: effectiveAppName),
                    nowPlayingTitle = if (demoMode && effectiveTvState != "connected") "Live Preview (Demo)" else tvDetails?.nowPlayingTitle,
                    nowPlayingState = if (demoMode && effectiveTvState != "connected") "PLAYING" else tvDetails?.nowPlayingState,
                    pinnedApps = pinnedApps,
                    onTogglePin = { name, target ->
                        performHaptic()
                        val exists = pinnedApps.any { it.target == target }
                        val updated = if (exists) {
                            pinnedApps.filterNot { it.target == target }
                        } else {
                            pinnedApps + PinnedApp(name, target)
                        }
                        pinnedApps = updated
                        savePinnedApps(context, updated)
                    },
                    onOpenAppsTab = { currentTab = NavTab.Apps },
                    onOpenChatTab = { currentTab = NavTab.Chat },
                    onOpenKeyboard = { showSmartKbdDialog = true },
                    onOpenMirror = { showMirrorDialog = true },
                    onOpenMagic = {
                        performHaptic()
                        showMagicDialog = true
                    },
                    onTogglePrivateListening = { togglePrivateListening() },
                    onBoostRam = { boostTvRam() },
                    onOpenSleepDialog = { showSleepDialog = true },
                    onRunScene = { sceneId -> runScene(sceneId) },
                    onPickCastFile = { mediaPicker.launch("*/*") },
                    onKey = { code ->
                        if (code == "KEYCODE_POWER" && effectiveTvState != "connected" && !demoMode) {
                            val mac = WakeOnLan.savedMac(context)
                            if (mac.isNotBlank()) {
                                scope.launch {
                                    try {
                                        WakeOnLan.sendMagicPacket(mac, directTv.savedHost ?: effectiveHost)
                                        infoBanner = "Sent Wake-on-LAN packet to TV ($mac)!"
                                        delay(2000)
                                        directTv.connectIfSaved()
                                    } catch (e: Exception) {
                                        errorBanner = e.message
                                    }
                                }
                            } else {
                                runTvAction({ api.sendKey(code) }, { directTv.sendKey(code) })
                            }
                        } else {
                            runTvAction({ api.sendKey(code) }, { directTv.sendKey(code) })
                        }
                    },
                    onLaunch = { tgt ->
                        recordLocalHistory(context, tgt)
                        runTvAction(
                            { api.launchApp(tgt) },
                            {
                                if ("://" !in tgt && directAdb.state.value.connected) {
                                    if (!directAdb.launchPackage(tgt)) directTv.launchApp(tgt)
                                } else {
                                    directTv.launchApp(tgt)
                                }
                            },
                        )
                    },
                    onOpenHdmi = { showHdmiDialog = true },
                )

                NavTab.Apps -> AppsAndCastScreen(
                    pinnedApps = pinnedApps,
                    onTogglePin = { name, target ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val exists = pinnedApps.any { it.target == target }
                        val updated = if (exists) pinnedApps.filterNot { it.target == target } else pinnedApps + PinnedApp(name, target)
                        pinnedApps = updated
                        savePinnedApps(context, updated)
                    },
                    installedApps = installedApps,
                    installedAppsAdbConnected = installedAppsAdbConnected,
                    installedAppsLoading = installedAppsLoading,
                    installedAppsError = installedAppsError,
                    castBusy = castBusy,
                    onRefreshInstalledApps = { scope.launch { refreshInstalledApps() } },
                    onPickCastFile = { mediaPicker.launch("*/*") },
                    onLaunch = { tgt ->
                        recordLocalHistory(context, tgt)
                        runTvAction(
                            { api.launchApp(tgt) },
                            {
                                if ("://" !in tgt && directAdb.state.value.connected) {
                                    if (!directAdb.launchPackage(tgt)) directTv.launchApp(tgt)
                                } else {
                                    directTv.launchApp(tgt)
                                }
                            },
                        )
                    },
                )

                NavTab.Chat -> ChatScreen(
                    messages = chatMessages,
                    geminiConfigured = geminiKeyState.isNotBlank(),
                    onClearChat = {
                        chatMessages.clear()
                        chatMessages.add(
                            ChatBubble(
                                isUser = false,
                                text = "Chat cleared. Ask Remok AI to check TV ON/Standby, boost RAM, set Sleep Timer, or launch apps.",
                            )
                        )
                    },
                    onSend = { prompt -> submitAiPrompt(prompt) },
                    onVoiceCommand = { launchVoiceCommand() },
                    onConfirmPcAction = { action ->
                        scope.launch {
                            try {
                                val msg = api.pcPower(action, 30)
                                chatMessages.add(ChatBubble(isUser = false, text = msg))
                                refreshStatus()
                            } catch (e: Exception) {
                                chatMessages.add(ChatBubble(isUser = false, text = "Error: ${e.message}"))
                            }
                        }
                    },
                )

                NavTab.Settings -> CleanSettingsScreen(
                    appVersion = OtaUpdater.currentVersionName(context),
                    directState = directState,
                    directAdbConnected = directAdbState.connected,
                    isTvOn = effectiveIsOn,
                    details = tvDetails,
                    netSnap = netSnap,
                    savedTailscaleTvIp = api.tailscaleTvIp.orEmpty(),
                    autoTailscaleConnect = autoTailscaleConnect,
                    autoTailscaleDisconnect = autoTailscaleDisconnect,
                    lockScreenControls = lockScreenControls,
                    hapticsEnabled = hapticsEnabled,
                    movieSceneTarget = movieSceneTarget,
                    bedtimeMinutes = bedtimeMinutes,
                    wolMacInput = wolMacInput,
                    geminiKey = geminiKeyState,
                    onRefreshTv = { scope.launch { refreshDetails() } },
                    onToggleAdb = {
                        scope.launch {
                            try {
                                if (directAdb.state.value.connected) {
                                    directAdb.disconnect()
                                } else {
                                    val h = directState.host
                                        ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
                                        ?: directTv.savedHost
                                        ?: effectiveHost
                                    if (h.isNullOrBlank()) {
                                        errorBanner = "Connect to your TV first (tap the TV bar at top)."
                                    } else {
                                        val st = directAdb.connect(h)
                                        if (!st.connected && st.error != null) errorBanner = st.error
                                        else infoBanner = "Direct ADB connected to $h:5555!"
                                    }
                                }
                                refreshDetails()
                            } catch (e: Exception) {
                                errorBanner = e.message
                            }
                        }
                    },
                    onWolMacChange = { wolMacInput = it },
                    onSaveWolMac = {
                        val saved = WakeOnLan.saveMac(context, wolMacInput)
                        wolMacInput = saved
                        infoBanner = if (saved.isBlank()) "Cleared TV MAC address." else "Saved TV MAC for Wake-on-LAN: $saved"
                    },
                    onWakeTv = {
                        scope.launch {
                            try {
                                val saved = WakeOnLan.saveMac(context, wolMacInput)
                                if (saved.isBlank()) {
                                    errorBanner = "Enter TV MAC address (AA:BB:CC:DD:EE:FF) or connect TV ADB once to auto-detect."
                                } else {
                                    WakeOnLan.sendMagicPacket(saved, directTv.savedHost ?: effectiveHost)
                                    infoBanner = "Wake-on-LAN magic packet sent to $saved!"
                                }
                            } catch (e: Exception) {
                                errorBanner = "Wake-on-LAN failed: ${e.message}"
                            }
                        }
                    },
                    onAutoTailscaleChange = { enabled ->
                        autoTailscaleConnect = enabled
                        RemokPrefs.setAutoTailscaleEnabled(context, enabled)
                        if (enabled) triggerAutoTailscaleIfNeeded(manual = false)
                    },
                    onAutoTailscaleDisconnectChange = { enabled ->
                        autoTailscaleDisconnect = enabled
                        RemokPrefs.setAutoTailscaleDisconnectEnabled(context, enabled)
                    },
                    onSaveTailscaleTvIp = { ip ->
                        api.tailscaleTvIp = ip
                        infoBanner = if (ip.isBlank()) "Cleared Tailscale TV IP." else "Saved TV Tailscale IP: $ip"
                    },
                    onToggleTailscaleVpn = { toggleTailscaleVpn() },
                    onConnectTailscaleTv = { ip ->
                        scope.launch {
                            try {
                                api.tailscaleTvIp = ip
                                directTv.connectOrPair(ip, "TV (Tailscale)")
                                val st = directAdb.connect(ip)
                                if (st.connected) infoBanner = "Connected via Tailscale to $ip!"
                                refreshDetails()
                            } catch (e: Exception) {
                                errorBanner = e.message
                            }
                        }
                    },
                    onLockScreenControlsChange = { enabled ->
                        lockScreenControls = enabled
                        RemokPrefs.setLockScreenControlsEnabled(context, enabled)
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !TvMediaNotifier.canPost(context)
                        ) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else if (!enabled) {
                            TvMediaNotifier.dismiss(context)
                        }
                    },
                    onHapticsChange = { enabled ->
                        hapticsEnabled = enabled
                        RemokPrefs.setHapticsEnabled(context, enabled)
                    },
                    onMovieSceneTargetChange = { tgt ->
                        movieSceneTarget = tgt
                        RemokPrefs.setMovieSceneTarget(context, tgt)
                    },
                    onBedtimeMinutesChange = { mins ->
                        bedtimeMinutes = mins
                        RemokPrefs.setBedtimeSleepMinutes(context, mins)
                    },
                    onSaveGeminiKey = { key ->
                        api.geminiApiKey = key
                        geminiKeyState = api.geminiApiKey
                        infoBanner = if (geminiKeyState.isBlank()) "Gemini key cleared — using offline Tenglish AI." else "Saved Gemini API key for Remok AI!"
                    },
                    onClearRam = { boostTvRam() },
                    onStopApp = { pkg ->
                        scope.launch {
                            try {
                                directAdb.forceStop(pkg)
                                refreshDetails()
                            } catch (e: Exception) {
                                errorBanner = e.message
                            }
                        }
                    },
                    onLaunchApp = { tgt ->
                        recordLocalHistory(context, tgt)
                        runTvAction({ api.launchApp(tgt) }, { directTv.launchApp(tgt) })
                    },
                    onCheckUpdates = {
                        infoBanner = "Checking GitHub for latest Remok release..."
                        checkOtaSilently(force = true)
                    },
                )
            }
            }
        }

        // Floating Liquid Glass Navigation Pill + Live Mirror Glass FAB
        GlassFloatingNavBar(
            destinations = navDestinations,
            selectedIndex = currentTab.ordinal,
            onSelect = { idx ->
                val tab = NavTab.entries[idx]
                currentTab = tab
                if (tab == NavTab.Settings) scope.launch { refreshDetails() }
                if (tab == NavTab.Apps && installedApps.isEmpty() && pcOnline) {
                    scope.launch { refreshInstalledApps() }
                }
            },
            onMirrorClick = { showMirrorDialog = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 10.dp),
        )
        }
    }

    // Connect / Pair Dialog (works in BOTH Direct TV mode & PC Mode)
    if (showConnectDialog) {
        ConnectTvDialog(
            useDirect = useDirect,
            tvState = effectiveTvState,
            discovered = effectiveDiscovered,
            savedHost = directTv.savedHost,
            savedName = directTv.savedName,
            savedTailscaleIp = api.tailscaleTvIp,
            lastError = if (useDirect) directState.lastError else pcStatus?.lastError,
            onDismiss = { showConnectDialog = false },
            onScan = {
                isSearching = true
                directTv.startDiscovery()
                scope.launch {
                    try {
                        if (pcOnline) pcStatus = api.discover()
                    } catch (_: Exception) {} finally {
                        delay(1500)
                        isSearching = false
                    }
                }
            },
            onConnect = { host, name ->
                scope.launch {
                    try {
                        if (useDirect) {
                            directTv.connectOrPair(host, name)
                            if (directTv.state.value.state == "connected") showConnectDialog = false
                        } else {
                            pcStatus = api.connectTv(host, name)
                            if (pcStatus?.state == "connected") showConnectDialog = false
                        }
                    } catch (e: Exception) {
                        errorBanner = e.message
                    }
                }
            },
            onPair = { pin ->
                scope.launch {
                    try {
                        if (useDirect) {
                            directTv.finishPairing(pin)
                            if (directTv.state.value.state == "connected") showConnectDialog = false
                        } else {
                            pcStatus = api.pairTv(pin)
                            if (pcStatus?.state == "connected") showConnectDialog = false
                        }
                    } catch (e: Exception) {
                        errorBanner = e.message
                    }
                }
            },
            onDisconnect = {
                if (useDirect) directTv.disconnect()
                else scope.launch { pcStatus = api.disconnectTv() }
            },
        )
    }

    if (showHdmiDialog) {
        AlertDialog(
            onDismissRequest = { showHdmiDialog = false },
            title = { Text("Switch TV Input") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Input Menu" to "KEYCODE_TV_INPUT",
                        "HDMI 1" to "KEYCODE_TV_INPUT_HDMI_1",
                        "HDMI 2" to "KEYCODE_TV_INPUT_HDMI_2",
                        "HDMI 3" to "KEYCODE_TV_INPUT_HDMI_3",
                        "HDMI 4" to "KEYCODE_TV_INPUT_HDMI_4",
                        "Live TV" to "KEYCODE_TV",
                    ).forEach { (label, code) ->
                        FilledTonalButton(
                            onClick = {
                                runTvAction({ api.sendKey(code) }, { directTv.sendKey(code) })
                                showHdmiDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                        ) { Text(label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHdmiDialog = false }) { Text("Close") } },
        )
    }

    if (showMirrorDialog) {
        val targetMirrorHost = directState.host
            ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
            ?: directTv.savedHost
            ?: effectiveHost
        TvMirrorDialog(
            demoMode = demoMode,
            tvName = effectiveTvName,
            tvHost = targetMirrorHost,
            isTvOn = effectiveIsOn,
            directAdb = directAdb,
            installedApps = installedApps,
            remoteConnected = (effectiveTvState == "connected") || (!useDirect && pcOnline),
            onKey = { code -> runTvAction({ api.sendKey(code) }, { directTv.sendKey(code) }) },
            onSendText = { txt -> runTvAction({ api.sendText(txt) }, { directTv.sendText(txt) }) },
            onLaunchApp = { tgt ->
                recordLocalHistory(context, tgt)
                runTvAction(
                    { api.launchApp(tgt) },
                    {
                        if ("://" !in tgt && directAdb.state.value.connected) {
                            if (!directAdb.launchPackage(tgt)) directTv.launchApp(tgt)
                        } else {
                            directTv.launchApp(tgt)
                        }
                    },
                )
            },
            onEnterPip = {
                showMirrorDialog = false
                pipActiveSession = true
                onEnterPip()
            },
            onDismiss = { showMirrorDialog = false },
        )
    }

    if (showMagicDialog) {
        val targetMagicHost = directState.host
            ?: (if (!netSnap.tailscaleIp.isNullOrBlank() && netSnap.lanIp.isNullOrBlank()) api.tailscaleTvIp else null)
            ?: directTv.savedHost
            ?: effectiveHost
        MagicRemoteDialog(
            tvName = effectiveTvName,
            tvHost = targetMagicHost,
            demoMode = demoMode,
            directAdb = directAdb,
            onKey = { code -> runTvAction({ api.sendKey(code) }, { directTv.sendKey(code) }) },
            onDismiss = { showMagicDialog = false },
        )
    }

    if (showNumpadDialog) {
        AlertDialog(
            onDismissRequest = { showNumpadDialog = false },
            title = { Text("Number Pad") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        listOf("1" to "KEYCODE_1", "2" to "KEYCODE_2", "3" to "KEYCODE_3"),
                        listOf("4" to "KEYCODE_4", "5" to "KEYCODE_5", "6" to "KEYCODE_6"),
                        listOf("7" to "KEYCODE_7", "8" to "KEYCODE_8", "9" to "KEYCODE_9"),
                        listOf("LAST" to "KEYCODE_LAST_CHANNEL", "0" to "KEYCODE_0", "GUIDE" to "KEYCODE_GUIDE"),
                    ).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { (label, code) ->
                                FilledTonalButton(
                                    onClick = { runTvAction({ api.sendKey(code) }, { directTv.sendKey(code) }) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) { Text(label, maxLines = 1) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showNumpadDialog = false }) { Text("Done") } },
        )
    }

    if (showSmartKbdDialog) {
        var modalTxt by remember { mutableStateOf("") }
        val sendAndSubmitSmartKbd: (Boolean) -> Unit = { submitSearch ->
            val t = modalTxt.trim()
            if (t.isNotEmpty()) {
                modalTxt = ""
                runTvAction(
                    {
                        api.sendText(t)
                        if (submitSearch) {
                            delay(140)
                            api.sendKey("KEYCODE_ENTER")
                        }
                    },
                    {
                        directTv.sendText(t)
                        if (submitSearch) {
                            delay(140)
                            directTv.sendKey("KEYCODE_ENTER")
                        }
                    },
                )
            } else if (submitSearch) {
                runTvAction({ api.sendKey("KEYCODE_ENTER") }, { directTv.sendKey("KEYCODE_ENTER") })
            }
        }
        AlertDialog(
            onDismissRequest = { showSmartKbdDialog = false },
            title = { Text("Smart Keyboard") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = modalTxt,
                        onValueChange = { modalTxt = it },
                        placeholder = { Text("Type text or search for TV...") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { sendAndSubmitSmartKbd(true) }),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = { runTvAction({ api.sendKey("KEYCODE_DEL") }, { directTv.sendKey("KEYCODE_DEL") }) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("⌫ Del", fontSize = 12.sp) }
                        FilledTonalButton(
                            onClick = { sendAndSubmitSmartKbd(true) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("🔍 Search", fontSize = 12.sp) }
                        FilledTonalButton(
                            onClick = { runTvAction({ api.sendKey("KEYCODE_ENTER") }, { directTv.sendKey("KEYCODE_ENTER") }) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("↵ Enter", fontSize = 12.sp) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    sendAndSubmitSmartKbd(false)
                    showSmartKbdDialog = false
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { showSmartKbdDialog = false }) { Text("Close") } },
        )
    }

    if (showOtaDialog && otaInfo != null) {
        OtaUpdateDialog(
            currentVersion = OtaUpdater.currentVersionName(context),
            release = otaInfo!!,
            downloading = otaDownloading,
            progress = otaProgress,
            onDismiss = { if (!otaDownloading) showOtaDialog = false },
            onDownloadAndInstall = { startQuickOtaInstall() },
            onOpenBrowser = {
                otaInfo?.htmlUrl?.let { uriHandler.openUri(it) }
            },
        )
    }

    if (showServerDialog) {
        var urlInput by remember { mutableStateOf(api.serverUrl) }
        AlertDialog(
            onDismissRequest = { showServerDialog = false },
            title = { Text("Optional PC Bridge URL") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Leave empty for Android-Only Direct TV mode (no PC required). Only needed if you want to shut down your PC remotely.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        placeholder = { Text("http://<PC-IP>:8765 or https://...") },
                        label = { Text("Server URL") },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilledTonalButton(
                        onClick = { urlInput = "" },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Clear (Android-Only Direct Mode)") }
                    api.anywhereUrl?.let { tun ->
                        FilledTonalButton(
                            onClick = { urlInput = tun },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Use Anywhere Tunnel ($tun)", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    api.serverUrl = urlInput
                    showServerDialog = false
                    scope.launch { refreshStatus() }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showServerDialog = false }) { Text("Cancel") } },
        )
    }

    if (showPinLoginDialog) {
        var pinInput by remember { mutableStateOf("") }
        var pinErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Unlock PC Remote") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter your Access PIN to unlock PC & remote controls.")
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        label = { Text("Access PIN") },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    pinErr?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        try {
                            if (api.login(pinInput)) {
                                showPinLoginDialog = false
                                pinErr = null
                                refreshStatus()
                            } else {
                                pinErr = "Invalid PIN"
                            }
                        } catch (e: Exception) {
                            pinErr = e.message
                        }
                    }
                }) { Text("Unlock") }
            },
        )
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("TV Sleep Timer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (sleepRemainingSec > 0) {
                            val m = sleepRemainingSec / 60
                            val s = sleepRemainingSec % 60
                            "Active countdown: %02d:%02d — TV will automatically turn off when done.".format(m, s)
                        } else {
                            "Automatically put your TV in Standby after a set time:"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(15, 30, 45, 60).forEach { mins ->
                            FilledTonalButton(
                                onClick = {
                                    applySleepTimerMinutes(mins)
                                    showSleepDialog = false
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("${mins}m", fontSize = 12.sp, maxLines = 1) }
                        }
                    }
                    if (sleepRemainingSec > 0) {
                        Button(
                            onClick = {
                                applySleepTimerMinutes(0)
                                showSleepDialog = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Coral, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Cancel Sleep Timer") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSleepDialog = false }) { Text("Close") } },
        )
    }

    pendingPcConfirm?.let { (action, title) ->
        AlertDialog(
            onDismissRequest = { pendingPcConfirm = null },
            title = { Text(title) },
            text = { Text("Are you sure you want to send '$action' to your PC?") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Coral),
                    onClick = {
                        pendingPcConfirm = null
                        scope.launch {
                            try {
                                infoBanner = api.pcPower(action, 30)
                                refreshStatus()
                            } catch (e: Exception) {
                                errorBanner = e.message
                            }
                        }
                    },
                ) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { pendingPcConfirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HeroStatusCard(
    tvName: String,
    tvState: String,
    tvHost: String?,
    isOn: Boolean?,
    appName: String?,
    nowPlayingTitle: String?,
    volLevel: Int?,
    muted: Boolean?,
    adbConnected: Boolean,
    sleepRemainingSec: Int,
    tailscaleInstalled: Boolean,
    tailscaleActive: Boolean,
    demoMode: Boolean,
    onDemoToggle: () -> Unit,
    onConnectClick: () -> Unit,
    onTailscaleToggle: () -> Unit,
    onSleepClick: () -> Unit,
    onMirrorClick: () -> Unit,
) {
    val isConnected = tvState == "connected"
    val hr = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when {
        hr < 12 -> "Good morning"
        hr < 17 -> "Good afternoon"
        else -> "Good evening"
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        // Compact Remok Header Row: [◉ Remok] ... [Demo] [Direct/PC] [Wifi]
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF141D1A))
                        .border(1.dp, ExpressiveColors.Teal.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(4.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_r),
                        contentDescription = "Remok",
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Column {
                    Text("Remok", color = ExpressiveColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 1.sp)
                    Text(greeting, color = ExpressiveColors.Muted, fontSize = 11.sp)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (sleepRemainingSec > 0) {
                    val m = sleepRemainingSec / 60
                    val s = sleepRemainingSec % 60
                    Text(
                        text = "⏲ %02d:%02d".format(m, s),
                        color = ExpressiveColors.TealTextOn,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ExpressiveColors.Teal)
                            .clickable { onSleepClick() }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
                Text(
                    text = if (demoMode) "Demo: ON" else "Demo",
                    color = if (demoMode) ExpressiveColors.Orange else ExpressiveColors.Text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (demoMode) ExpressiveColors.PowerBg else Color(0x14FFFFFF))
                        .border(1.dp, if (demoMode) ExpressiveColors.Orange else ExpressiveColors.Stroke, CircleShape)
                        .clickable { onDemoToggle() }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
                if (tailscaleInstalled || tailscaleActive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (tailscaleActive) Color(0xFF1F382C) else Color(0x14FFFFFF))
                            .border(1.dp, if (tailscaleActive) ExpressiveColors.Teal else ExpressiveColors.Stroke, CircleShape)
                            .clickable { onTailscaleToggle() }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Icon(
                            Icons.Rounded.VpnLock,
                            contentDescription = "Toggle Tailscale",
                            tint = if (tailscaleActive) ExpressiveColors.Teal else ExpressiveColors.Muted,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = if (tailscaleActive) "VPN ON" else "VPN",
                            color = if (tailscaleActive) ExpressiveColors.Teal else ExpressiveColors.Text,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // Pro Device Connection & Live Power Telemetry Card
        Column(
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x16FFFFFF))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                .springPress(pressedScale = 0.985f, onClick = onConnectClick)
                .padding(horizontal = 11.dp, vertical = 7.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFF25332E)),
                ) {
                    Icon(Icons.Rounded.Tv, contentDescription = null, tint = ExpressiveColors.Teal, modifier = Modifier.size(17.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tvName,
                        color = ExpressiveColors.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val statusText = when {
                        demoMode && !isConnected -> "● Demo Preview Mode"
                        isConnected || adbConnected -> "● Connected${if (!tvHost.isNullOrBlank()) " • $tvHost" else ""}"
                        tvState == "searching" -> "● Searching Wi-Fi..."
                        tvState == "pairing" -> "● Enter PIN shown on TV"
                        tvState == "connecting" -> "● Connecting..."
                        else -> "● Offline • Tap to connect"
                    }
                    val statusColor = when {
                        isConnected || adbConnected -> ExpressiveColors.Cyan
                        demoMode || tvState == "searching" || tvState == "connecting" || tvState == "pairing" -> ExpressiveColors.Orange
                        else -> Color(0xFFFF6B6B)
                    }
                    Text(statusText, color = statusColor, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }

                // Clear 3-State Live Power Pill
                val (pwrLabel, pwrBg, pwrText) = when {
                    demoMode && !isConnected -> Triple("● DEMO", ExpressiveColors.PowerBg, ExpressiveColors.Orange)
                    isOn == true && (isConnected || adbConnected) -> Triple("● TV ON", Color(0xFF1A3A2C), ExpressiveColors.Teal)
                    isOn == false && (isConnected || adbConnected) -> Triple("◐ STANDBY", Color(0xFF3A2D18), ExpressiveColors.Orange)
                    isConnected || adbConnected -> Triple("● READY", Color(0xFF25332E), ExpressiveColors.Cyan)
                    else -> Triple("○ OFFLINE", Color(0xFF382022), Color(0xFFFF6B6B))
                }
                Text(
                    text = pwrLabel,
                    color = pwrText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(pwrBg)
                        .border(1.dp, pwrText.copy(alpha = 0.4f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }

            // Live Context Telemetry Chips (only shown when connected or demo)
            if (isConnected || adbConnected || demoMode) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val activeTxt = nowPlayingTitle?.takeIf { it.isNotBlank() }
                        ?: appName?.takeIf { it.isNotBlank() }
                        ?: if (isOn == false) "Screen OFF" else "Home"
                    Text(
                        text = if (isOn == false) "🌙 $activeTxt" else "▶ $activeTxt",
                        color = ExpressiveColors.Text,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(CircleShape)
                            .background(Color(0xFF232B27))
                            .clickable { onMirrorClick() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    if (volLevel != null || muted == true) {
                        val vTxt = if (muted == true) "🔇 Muted" else "🔊 Vol $volLevel"
                        Text(
                            text = vTxt,
                            color = if (muted == true) ExpressiveColors.Orange else ExpressiveColors.Cyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF232B27))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    if (adbConnected) {
                        Text(
                            text = "ADB",
                            color = ExpressiveColors.Teal,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF1F312A))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun ExpressiveIconButton(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color = Color.White,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val reduceMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.96f else 1f,
        animationSpec = if (reduceMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "btnScale",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .scale(scale)
            .height(64.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(containerColor)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = contentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun RemoteScreen(
    subTab: RemoteSubTab,
    onSubTabChange: (RemoteSubTab) -> Unit,
    tvState: String,
    isTvOn: Boolean?,
    volLevel: Int?,
    muted: Boolean?,
    adbConnected: Boolean,
    sleepRemainingSec: Int,
    privateListeningActive: Boolean,
    privateAudioStatus: String,
    demoMode: Boolean,
    currentAppName: String?,
    nowPlayingTitle: String?,
    nowPlayingState: String?,
    pinnedApps: List<PinnedApp>,
    onTogglePin: (String, String) -> Unit,
    onOpenAppsTab: () -> Unit,
    onOpenChatTab: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenMirror: () -> Unit,
    onOpenMagic: () -> Unit,
    onTogglePrivateListening: () -> Unit,
    onBoostRam: () -> Unit,
    onOpenSleepDialog: () -> Unit,
    onRunScene: (String) -> Unit,
    onPickCastFile: () -> Unit,
    onKey: (String) -> Unit,
    onLaunch: (String) -> Unit,
    onOpenHdmi: () -> Unit,
) {
    val isLiveOrDemo = (tvState == "connected") || adbConnected || demoMode

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // SYMMETRICAL PRO QUICK DOCK: Live TV | Listen (Private Audio) | Boost TV | Sleep
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                Triple(Icons.Rounded.Visibility, "Live TV", false to onOpenMirror),
                Triple(
                    Icons.Rounded.Headphones,
                    if (privateListeningActive) "Listening" else "Listen",
                    privateListeningActive to onTogglePrivateListening,
                ),
                Triple(Icons.Rounded.CleaningServices, "Boost TV", false to onBoostRam),
                Triple(
                    Icons.Rounded.Schedule,
                    if (sleepRemainingSec > 0) "${sleepRemainingSec / 60}m" else "Sleep",
                    (sleepRemainingSec > 0) to onOpenSleepDialog,
                ),
            ).forEach { (icon, lbl, stateAction) ->
                val (active, act) = stateAction
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) Color(0xFF1F382C) else ExpressiveColors.Panel2.copy(alpha = 0.88f))
                        .border(1.dp, if (active) ExpressiveColors.Teal else Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                        .springPress(pressedScale = 0.94f, onClick = act)
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                ) {
                    Icon(
                        icon,
                        contentDescription = lbl,
                        tint = if (active) ExpressiveColors.TealLight else ExpressiveColors.Teal,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        lbl,
                        color = if (active) ExpressiveColors.Teal else ExpressiveColors.Text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }

        if (privateListeningActive) {
            Text(
                "Private Listening • $privateAudioStatus",
                color = ExpressiveColors.Cyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        // PANEL 1: REMOTE CONTROL CARD
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xEE1B2220), Color(0xEC141A18))))
                .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(22.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Remote control", color = ExpressiveColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                val (readyText, readyColor) = when {
                    demoMode && tvState != "connected" -> "Demo ON" to ExpressiveColors.Orange
                    isTvOn == true && (tvState == "connected" || adbConnected) -> "TV ON" to ExpressiveColors.Teal
                    isTvOn == false && (tvState == "connected" || adbConnected) -> "Standby (OFF)" to ExpressiveColors.Orange
                    tvState == "connected" || adbConnected -> "Connected" to ExpressiveColors.Cyan
                    else -> "Offline" to Color(0xFFFF6B6B)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(readyColor))
                    Text(readyText, color = readyColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Top Bar: [⊞ Input] [⚙ Setup] ... [Smart Power Button]
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NoxTopPill(Icons.Rounded.Tv, "Input") { onOpenHdmi() }
                    NoxTopPill(Icons.Rounded.Mouse, "Magic") { onOpenMagic() }
                    NoxTopPill(Icons.Rounded.Keyboard, "Keys") { onOpenKeyboard() }
                }
                val isStandby = (isTvOn == false) && (tvState == "connected" || adbConnected)
                val isOffline = (tvState != "connected" && !adbConnected && !demoMode)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            when {
                                isStandby -> Color(0xFF1F382C)
                                else -> ExpressiveColors.PowerBg
                            }
                        )
                        .border(
                            1.dp,
                            when {
                                isStandby -> ExpressiveColors.Teal
                                else -> ExpressiveColors.PowerStroke
                            },
                            RoundedCornerShape(13.dp),
                        )
                        .clickable { onKey("KEYCODE_POWER") }
                        .padding(horizontal = 12.dp),
                ) {
                    Icon(
                        Icons.Rounded.PowerSettingsNew,
                        contentDescription = "Power",
                        tint = if (isStandby) ExpressiveColors.Teal else ExpressiveColors.Orange,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            isStandby -> "Wake"
                            isOffline -> "WOL"
                            else -> "Off"
                        },
                        color = if (isStandby) ExpressiveColors.Teal else ExpressiveColors.Orange,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // BIGGER NOX Pad Row: [VOLUME +/-]   [RESPONSIVE MAX-WIDTH DIAL]   [CHANNEL +/-]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                NoxAxisColumn(
                    label = if (muted == true) "MUTED" else if (volLevel != null) "VOL $volLevel" else "VOLUME",
                    accent = if (muted == true) ExpressiveColors.Orange else ExpressiveColors.Teal,
                    onUp = { onKey("KEYCODE_VOLUME_UP") },
                    onDown = { onKey("KEYCODE_VOLUME_DOWN") },
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 212.dp)
                        .aspectRatio(1f)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(ExpressiveColors.DialTop, ExpressiveColors.DialBottom)))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                ) {
                    AnimatedContent(
                        targetState = subTab,
                        transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                        },
                        label = "remoteDialMode",
                    ) { activeSubTab ->
                    Box(modifier = Modifier.fillMaxSize()) {
                    when (activeSubTab) {
                        RemoteSubTab.Dpad -> {
                            IconButton(
                                onClick = { onKey("KEYCODE_DPAD_UP") },
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp).size(56.dp),
                            ) { Icon(Icons.Rounded.KeyboardArrowUp, "Up", tint = Color(0xFFDBE4D9), modifier = Modifier.size(32.dp)) }

                            IconButton(
                                onClick = { onKey("KEYCODE_DPAD_DOWN") },
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(56.dp),
                            ) { Icon(Icons.Rounded.KeyboardArrowDown, "Down", tint = Color(0xFFDBE4D9), modifier = Modifier.size(32.dp)) }

                            IconButton(
                                onClick = { onKey("KEYCODE_DPAD_LEFT") },
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(56.dp),
                            ) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Left", tint = Color(0xFFDBE4D9), modifier = Modifier.size(32.dp)) }

                            IconButton(
                                onClick = { onKey("KEYCODE_DPAD_RIGHT") },
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).size(56.dp),
                            ) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Right", tint = Color(0xFFDBE4D9), modifier = Modifier.size(32.dp)) }

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(78.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(ExpressiveColors.TealLight, ExpressiveColors.TealDeep)))
                                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                    .springPress(pressedScale = 0.92f) { onKey("KEYCODE_DPAD_CENTER") },
                            ) {
                                Text("OK", color = ExpressiveColors.TealTextOn, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }

                        RemoteSubTab.Numpad -> {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(24.dp).fillMaxSize(),
                            ) {
                                listOf(
                                    listOf("1" to "KEYCODE_1", "2" to "KEYCODE_2", "3" to "KEYCODE_3"),
                                    listOf("4" to "KEYCODE_4", "5" to "KEYCODE_5", "6" to "KEYCODE_6"),
                                    listOf("7" to "KEYCODE_7", "8" to "KEYCODE_8", "9" to "KEYCODE_9"),
                                    listOf("⌫" to "KEYCODE_DEL", "0" to "KEYCODE_0", "↵" to "KEYCODE_ENTER"),
                                ).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        row.forEach { (lbl, code) ->
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color(0xFF303A34))
                                                    .border(1.dp, Color(0xFF465149), RoundedCornerShape(10.dp))
                                                    .clickable { onKey(code) },
                                            ) {
                                                Text(lbl, color = ExpressiveColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        RemoteSubTab.Touchpad -> {
                            var dragX by remember { mutableFloatStateOf(0f) }
                            var dragY by remember { mutableFloatStateOf(0f) }

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(14.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF202A26))
                                    .border(1.dp, ExpressiveColors.Cyan, CircleShape)
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onTap = { onKey("KEYCODE_DPAD_CENTER") },
                                            onDoubleTap = { onKey("KEYCODE_BACK") },
                                            onLongPress = { onKey("KEYCODE_MENU") },
                                        )
                                    }
                                    .pointerInput(Unit) {
                                        detectDragGestures(
                                            onDragStart = { dragX = 0f; dragY = 0f },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragX += amount.x; dragY += amount.y
                                                if (abs(dragX) > 42f || abs(dragY) > 42f) {
                                                    if (abs(dragX) > abs(dragY)) {
                                                        onKey(if (dragX > 0f) "KEYCODE_DPAD_RIGHT" else "KEYCODE_DPAD_LEFT")
                                                    } else {
                                                        onKey(if (dragY > 0f) "KEYCODE_DPAD_DOWN" else "KEYCODE_DPAD_UP")
                                                    }
                                                    dragX = 0f
                                                    dragY = 0f
                                                }
                                            },
                                        )
                                    },
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Rounded.TouchApp, null, tint = ExpressiveColors.Cyan, modifier = Modifier.size(28.dp))
                                    Spacer(Modifier.height(4.dp))
                                    Text("Magic Touchpad", color = ExpressiveColors.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text("Glide • Tap OK • 2x Back", color = ExpressiveColors.Muted, fontSize = 9.sp)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Air Mouse",
                                        color = ExpressiveColors.TealTextOn,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(ExpressiveColors.Teal)
                                            .clickable { onOpenMagic() }
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }

                        RemoteSubTab.More -> {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(26.dp).fillMaxSize(),
                            ) {
                                listOf(
                                    listOf("Home" to "KEYCODE_HOME", "Back" to "KEYCODE_BACK"),
                                    listOf("Guide" to "KEYCODE_GUIDE", "Info" to "KEYCODE_INFO"),
                                    listOf("Apps" to "KEYCODE_ALL_APPS", "Setup" to "KEYCODE_SETTINGS"),
                                ).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        row.forEach { (lbl, code) ->
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(11.dp))
                                                    .background(Color(0xFF303A34))
                                                    .border(1.dp, Color(0xFF465149), RoundedCornerShape(11.dp))
                                                    .clickable { onKey(code) },
                                            ) {
                                                Text(lbl, color = ExpressiveColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                    }
                }

                NoxAxisColumn(
                    label = "CHANNEL",
                    accent = ExpressiveColors.Orange,
                    onUp = { onKey("KEYCODE_CHANNEL_UP") },
                    onDown = { onKey("KEYCODE_CHANNEL_DOWN") },
                )
            }

            // THUMB-ZONE ERGONOMIC NAVIGATION ROW right below D-Pad
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                NoxThumbNavBtn(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    label = "Back",
                    highlighted = false,
                    modifier = Modifier.weight(1f),
                ) { onKey("KEYCODE_BACK") }
                NoxThumbNavBtn(
                    icon = Icons.Rounded.Home,
                    label = "Home",
                    highlighted = true,
                    modifier = Modifier.weight(1f),
                ) { onKey("KEYCODE_HOME") }
                NoxThumbNavBtn(
                    icon = Icons.Rounded.Menu,
                    label = "Menu",
                    highlighted = false,
                    modifier = Modifier.weight(1f),
                ) { onKey("KEYCODE_MENU") }
            }

            // Morphing MaterialGlass Media Transport Strip
            GlassMediaStrip(
                isPlaying = nowPlayingState?.equals("PLAYING", ignoreCase = true) == true,
                isMuted = muted == true,
                onPrev = { onKey("KEYCODE_MEDIA_PREVIOUS") },
                onPlayPause = { onKey("KEYCODE_MEDIA_PLAY_PAUSE") },
                onStop = { onKey("KEYCODE_MEDIA_STOP") },
                onNext = { onKey("KEYCODE_MEDIA_NEXT") },
                onMute = { onKey("KEYCODE_MUTE") },
            )

            // TV Color Dots Row (visual 12.dp pill inside 48.dp touch target)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    Triple(Color(0xFFEF4444), "KEYCODE_PROG_RED", "Red"),
                    Triple(Color(0xFF22C55E), "KEYCODE_PROG_GREEN", "Green"),
                    Triple(Color(0xFFEAB308), "KEYCODE_PROG_YELLOW", "Yellow"),
                    Triple(Color(0xFF3B82F6), "KEYCODE_PROG_BLUE", "Blue"),
                ).forEach { (bg, code, label) ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .springPress(pressedScale = 0.94f) { onKey(code) },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(bg),
                        )
                    }
                }
            }

            // Stretchy Spring-Animated Mode Switcher
            GlassSubModeSwitcher(
                labels = RemoteSubTab.entries.map { it.label },
                selectedIndex = subTab.ordinal,
                onSelect = { onSubTabChange(RemoteSubTab.entries[it]) },
            )
        }

        // 1-TAP TV SCENES STRIP
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(
                listOf(
                    Triple("movie", "Movie Night", Icons.Rounded.Movie),
                    Triple("bedtime", "Bedtime", Icons.Rounded.Bedtime),
                    Triple("clean", "Clean & Watch", Icons.Rounded.CleaningServices),
                    Triple("sports", "Sports Mode", Icons.Rounded.SportsCricket),
                )
            ) { (sceneId, label, icon) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ExpressiveColors.Panel2.copy(alpha = 0.9f))
                        .border(1.dp, ExpressiveColors.Stroke, CircleShape)
                        .springPress(pressedScale = 0.94f) { onRunScene(sceneId) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = ExpressiveColors.Teal, modifier = Modifier.size(15.dp))
                    Text(label, color = ExpressiveColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // PANEL 2: EXACT NOX "Pick up where you left off" CARD
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1B211F), ExpressiveColors.PanelDark)))
                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Pick up where you left off", color = ExpressiveColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(
                    "✦ Ask Remok AI",
                    color = ExpressiveColors.Teal,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onOpenChatTab() },
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(ExpressiveColors.WatchStart, ExpressiveColors.WatchMid, ExpressiveColors.WatchEnd)))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val npTitle = nowPlayingTitle?.takeIf { it.isNotBlank() }
                val tvStandby = (isTvOn == false) && (tvState == "connected" || adbConnected) && !demoMode
                Text(
                    when {
                        tvStandby -> "TV STANDBY · SCREEN OFF"
                        npTitle != null && !nowPlayingState.isNullOrBlank() -> "${nowPlayingState.uppercase()} · ${(currentAppName ?: "MEDIA").uppercase()}"
                        npTitle != null -> "NOW PLAYING · ${(currentAppName ?: "TV").uppercase()}"
                        !currentAppName.isNullOrBlank() -> "CURRENTLY OPEN · TV"
                        else -> "RECENTLY USED · STREAMING"
                    },
                    color = if (tvStandby) ExpressiveColors.Orange else Color(0xFFD2E7D5),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                )
                Text(
                    if (tvStandby) "TV is in Standby Mode" else (npTitle ?: currentAppName ?: "Ready to watch & control."),
                    color = ExpressiveColors.Text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        tvStandby -> "Tap Wake TV below to turn the TV screen back ON."
                        npTitle != null && !currentAppName.isNullOrBlank() -> "Playing on $currentAppName"
                        !isLiveOrDemo -> "Connect to your Android TV or enable Demo Mode."
                        else -> "Your live mirror, apps & controls are one tap away."
                    },
                    color = Color(0xFFC6D5C8),
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(ExpressiveColors.Teal)
                            .springPress(pressedScale = 0.94f) { if (tvStandby) onKey("KEYCODE_POWER") else onOpenMirror() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        if (tvStandby) {
                            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = ExpressiveColors.TealTextOn, modifier = Modifier.size(13.dp))
                        }
                        Text(if (tvStandby) "WAKE TV" else "WATCH LIVE", color = ExpressiveColors.TealTextOn, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFF232B27))
                            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(9.dp))
                            .clickable { onOpenAppsTab() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("ALL APPS", color = ExpressiveColors.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // PANEL 3: EXACT NOX "Favorite apps" 4-COL GRID
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1B211F), ExpressiveColors.PanelDark)))
                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Favorite apps", color = ExpressiveColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(
                    "Manage",
                    color = ExpressiveColors.Teal,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onOpenAppsTab() },
                )
            }
            val baseFavs = listOf(
                Triple("YouTube", "https://www.youtube.com", Color(0xFFFF5959)),
                Triple("Netflix", "https://www.netflix.com", Color(0xFFFF6D82)),
                Triple("Prime Video", "https://app.primevideo.com", Color(0xFF6AC9FF)),
                Triple("Spotify", "https://open.spotify.com", Color(0xFFD2A2FF)),
            ) + pinnedApps.map { Triple(it.name, it.target, ExpressiveColors.Teal) }
            baseFavs.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { (name, target, glyphColor) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(72.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ExpressiveColors.DialBottom)
                                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(14.dp))
                                .clickable { onLaunch(target) }
                                .padding(horizontal = 4.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(27.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Color(0xFF303934)),
                            ) {
                                Text(name.first().uppercase(), color = glyphColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(name, color = Color(0xFFD1D8CF), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        // PANEL 4: EXACT NOX "Quick tools" 3-COL GRID
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1B211F), ExpressiveColors.PanelDark)))
                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Quick tools", color = ExpressiveColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("For your TV", color = ExpressiveColors.Muted, fontSize = 10.sp)
            }
            listOf(
                Triple(Icons.Rounded.Visibility, "TV Mirror", onOpenMirror),
                Triple(Icons.Rounded.CleaningServices, "Boost RAM", onBoostRam),
                Triple(Icons.Rounded.Keyboard, "Keyboard", onOpenKeyboard),
                Triple(Icons.Rounded.Schedule, "Sleep Timer", onOpenSleepDialog),
                Triple(Icons.Rounded.AutoAwesome, "Remok AI", onOpenChatTab),
                Triple(Icons.Rounded.Cast, "Cast media", onPickCastFile),
            ).chunked(3).forEach { rowTools ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    rowTools.forEach { (icon, label, action) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(13.dp))
                                .background(ExpressiveColors.DialBottom)
                                .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(13.dp))
                                .clickable { action() }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        ) {
                            Icon(icon, contentDescription = label, tint = ExpressiveColors.Cyan, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.height(5.dp))
                            Text(label, color = Color(0xFFD4DCD2), fontSize = 10.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(84.dp).navigationBarsPadding())
    }
}

@Composable
private fun NoxTopPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(Color(0xFF232A27))
            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(13.dp))
            .springPress(pressedScale = 0.94f, onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        Icon(icon, contentDescription = label, tint = Color(0xFFD6DDD5), modifier = Modifier.size(16.dp))
        Text(label, color = ExpressiveColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun NoxThumbNavBtn(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(if (highlighted) Color(0xFF25332E) else Color(0xFF232A27))
            .border(1.dp, if (highlighted) Color(0xFF3A5247) else ExpressiveColors.Stroke, RoundedCornerShape(15.dp))
            .springPress(pressedScale = 0.94f, onClick = onClick),
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (highlighted) ExpressiveColors.Teal else ExpressiveColors.Text,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            color = if (highlighted) ExpressiveColors.Teal else ExpressiveColors.Text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun NoxAxisColumn(
    label: String,
    accent: Color,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.width(54.dp),
    ) {
        Text(label, fontSize = 9.sp, letterSpacing = 1.sp, color = Color(0xFF89978E), fontWeight = FontWeight.Bold)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp, 52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF28302C), ExpressiveColors.DialBottom)))
                .border(1.dp, Color(0xFF3A4640), RoundedCornerShape(16.dp))
                .springPress(pressedScale = 0.92f, onClick = onUp),
        ) {
            Text("＋", color = accent, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp, 52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF28302C), ExpressiveColors.DialBottom)))
                .border(1.dp, Color(0xFF3A4640), RoundedCornerShape(16.dp))
                .springPress(pressedScale = 0.92f, onClick = onDown),
        ) {
            Text("−", color = accent, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun AppsAndCastScreen(
    pinnedApps: List<PinnedApp>,
    onTogglePin: (String, String) -> Unit,
    installedApps: List<InstalledTvApp>,
    installedAppsAdbConnected: Boolean,
    installedAppsLoading: Boolean,
    installedAppsError: String?,
    castBusy: Boolean,
    onRefreshInstalledApps: () -> Unit,
    onPickCastFile: () -> Unit,
    onLaunch: (String) -> Unit,
) {
    var customTarget by remember { mutableStateOf("") }
    var appQuery by remember { mutableStateOf("") }
    var showAddPinDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(22.dp))) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Cast Photo / Video to TV", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.Cast, contentDescription = null, tint = ExpressiveColors.Cyan)
                }
                Button(
                    onClick = onPickCastFile,
                    enabled = !castBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CastConnected, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (castBusy) "Uploading & Casting..." else "Pick Photo / Video / Audio to Cast", fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customTarget,
                        onValueChange = { customTarget = it },
                        placeholder = { Text("Open URL or package name...") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            if (customTarget.isNotBlank()) {
                                onLaunch(customTarget.trim())
                                customTarget = ""
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Open") }
                }
            }
        }

        Card(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(22.dp))) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Pinned Favorite Apps", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { showAddPinDialog = true }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pin", fontSize = 12.sp)
                    }
                }
                if (pinnedApps.isEmpty()) {
                    Text("Tap ★ next to any installed TV app below to add it to your Favorite apps grid.", style = MaterialTheme.typography.bodySmall, color = ExpressiveColors.Muted)
                } else {
                    pinnedApps.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { fav ->
                                ElevatedCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onLaunch(fav.target) }
                                            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    ) {
                                        Text(fav.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        IconButton(onClick = { onTogglePin(fav.name, fav.target) }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Unpin ${fav.name}", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(22.dp))) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("All Installed TV Apps", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            if (installedAppsAdbConnected) "${installedApps.size} apps installed on Android TV"
                            else (installedAppsError ?: "Refresh to load apps installed on your TV"),
                            style = MaterialTheme.typography.bodySmall,
                            color = ExpressiveColors.Muted,
                        )
                    }
                    IconButton(onClick = onRefreshInstalledApps) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh TV apps", tint = ExpressiveColors.Teal)
                    }
                }

                OutlinedTextField(
                    value = appQuery,
                    onValueChange = { appQuery = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    placeholder = { Text("Search installed TV apps...") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (installedAppsLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp, color = ExpressiveColors.Teal)
                        Text("Loading apps from Android TV...", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    val filtered = installedApps.filter {
                        appQuery.isBlank() ||
                            it.name.contains(appQuery, ignoreCase = true) ||
                            it.packageName.contains(appQuery, ignoreCase = true)
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            if (installedApps.isEmpty()) "No apps loaded yet. Connect TV ADB in Settings and tap Refresh."
                            else "No installed TV apps match \"$appQuery\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = ExpressiveColors.Muted,
                        )
                    } else {
                        filtered.forEach { app ->
                            val isPinned = pinnedApps.any { it.target == app.packageName }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ExpressiveColors.Panel2)
                                    .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        app.packageName + if (app.isUser) " • User" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ExpressiveColors.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = { onTogglePin(app.name, app.packageName) }) {
                                    Icon(
                                        Icons.Rounded.Star,
                                        contentDescription = "Pin",
                                        tint = if (isPinned) ExpressiveColors.Teal else ExpressiveColors.Muted.copy(alpha = 0.45f),
                                    )
                                }
                                Button(
                                    onClick = { onLaunch(app.packageName) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) { Text("Open", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(84.dp).navigationBarsPadding())
    }

    if (showAddPinDialog) {
        var pkgInput by remember { mutableStateOf("") }
        var labelInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddPinDialog = false },
            title = { Text("Pin Favorite TV App") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pkgInput,
                        onValueChange = { pkgInput = it },
                        label = { Text("Package Name or URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        label = { Text("Button Label (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val t = pkgInput.trim()
                    if (t.isNotEmpty()) {
                        val n = labelInput.trim().ifEmpty { t.substringAfterLast('.') }
                        onTogglePin(n, t)
                    }
                    showAddPinDialog = false
                }) { Text("Pin") }
            },
            dismissButton = { TextButton(onClick = { showAddPinDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RockerPill(
    label: String,
    upIcon: ImageVector,
    downIcon: ImageVector,
    accent: Color,
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .height(160.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.5.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(26.dp)),
    ) {
        IconButton(onClick = onUp, modifier = Modifier.fillMaxWidth().height(54.dp)) {
            Icon(upIcon, contentDescription = "$label Up", tint = accent)
        }
        Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = onDown, modifier = Modifier.fillMaxWidth().height(54.dp)) {
            Icon(downIcon, contentDescription = "$label Down", tint = accent)
        }
    }
}

@Composable
private fun ChatScreen(
    messages: List<ChatBubble>,
    geminiConfigured: Boolean,
    onClearChat: () -> Unit,
    onSend: (String) -> Unit,
    onVoiceCommand: () -> Unit,
    onConfirmPcAction: (String) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = ExpressiveColors.Teal, modifier = Modifier.size(16.dp))
                Text(
                    if (geminiConfigured) "Remok AI • Gemini Flash" else "Remok AI • Local Tenglish",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ExpressiveColors.Text,
                )
            }
            TextButton(
                onClick = onClearChat,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(Icons.Rounded.Delete, null, tint = ExpressiveColors.Muted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear", fontSize = 11.sp, color = ExpressiveColors.Muted)
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val chips = listOf(
                "TV ON or Standby?",
                "What's playing?",
                "Boost TV RAM",
                "Open YouTube",
                "Sleep TV in 30m",
                "Night mode",
                "Mute TV",
            )
            items(chips) { chip ->
                AssistChip(
                    onClick = { onSend(chip) },
                    label = { Text(chip, maxLines = 1, fontSize = 12.sp) },
                    shape = CircleShape,
                )
            }
        }

        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
                .padding(12.dp),
        ) {
            items(messages) { msg ->
                Row(
                    horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (msg.isUser) ExpressiveColors.Teal else ExpressiveColors.Panel2,
                        ),
                        modifier = Modifier.widthIn(max = 315.dp),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                msg.text,
                                color = if (msg.isUser) ExpressiveColors.TealTextOn else ExpressiveColors.Text,
                                fontSize = 14.sp,
                                fontWeight = if (msg.isUser) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            if (msg.steps.isNotEmpty()) {
                                msg.steps.chunked(2).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { step ->
                                            Text(
                                                "✓ $step",
                                                color = ExpressiveColors.Cyan,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF25332E))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            if (msg.pendingPcAction != null && msg.pendingPcLabel != null) {
                                Button(
                                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Orange, contentColor = ExpressiveColors.TealTextOn),
                                    onClick = { onConfirmPcAction(msg.pendingPcAction) },
                                ) { Text(msg.pendingPcLabel, fontWeight = FontWeight.Bold) }
                            }
                            if (msg.suggestions.isNotEmpty()) {
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    msg.suggestions.forEach { sug ->
                                        Text(
                                            sug,
                                            color = ExpressiveColors.Orange,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(ExpressiveColors.PowerBg)
                                                .border(1.dp, ExpressiveColors.PowerStroke, CircleShape)
                                                .clickable { onSend(sug) }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 82.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Ask Remok AI to control any app or task...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (input.isNotBlank()) {
                        onSend(input.trim())
                        input = ""
                    }
                }),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.weight(1f),
            )
            FilledTonalIconButton(
                onClick = onVoiceCommand,
                shape = CircleShape,
            ) { Icon(Icons.Rounded.Mic, "Speak command", tint = ExpressiveColors.Teal) }
            FloatingActionButton(
                onClick = {
                    if (input.isNotBlank()) {
                        onSend(input.trim())
                        input = ""
                    }
                },
                containerColor = ExpressiveColors.Orange,
                contentColor = Color.White,
                shape = CircleShape,
            ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
        }
    }
}

@Composable
private fun TvDetailsSection(
    pcOnline: Boolean,
    useDirect: Boolean,
    directState: DirectTvState,
    directAdbConnected: Boolean,
    isTvOn: Boolean?,
    details: TvDetails?,
    geminiKey: String,
    onSaveGeminiKey: (String) -> Unit,
    onRefresh: () -> Unit,
    onToggleAdb: () -> Unit,
    onStopApp: (String) -> Unit,
    onClearRam: () -> Unit,
    onLaunch: (String) -> Unit,
) {
    val adbReady = (details?.adbConnected == true) || (useDirect && directAdbConnected)
    val canTryAdb = pcOnline || !directState.host.isNullOrBlank() || true
    var showGeminiEditor by remember { mutableStateOf(false) }
    var geminiDraft by remember(geminiKey) { mutableStateOf(geminiKey) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!pcOnline) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Direct Android Mode (${directState.state}) • Direct TV ADB (${if (directAdbConnected) "Connected" else "Ready to connect"}) — runs directly on your phone with zero PC.",
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Live TV State & Foreground", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, "Refresh") }
                }
                val screenTxt = when (isTvOn) {
                    true -> "TV Screen: ON (Awake)"
                    false -> "TV Screen: Standby (OFF)"
                    null -> "TV Screen: Unknown (Connect TV)"
                }
                Text(
                    screenTxt,
                    fontWeight = FontWeight.Bold,
                    color = when (isTvOn) {
                        true -> ExpressiveColors.Teal
                        false -> ExpressiveColors.Orange
                        null -> ExpressiveColors.Muted
                    },
                )
                Text("App: ${details?.foregroundName ?: directState.currentApp ?: "—"}", fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (details?.nowPlayingTitle != null) {
                        "${details.nowPlayingState ?: "ACTIVE"}: ${details.nowPlayingTitle} (${details.nowPlayingApp})"
                    } else if (adbReady) {
                        "No active media session right now."
                    } else {
                        "Tap Connect TV ADB below to see exact song/video titles and clear RAM directly from your phone (no PC needed)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onToggleAdb,
                    enabled = canTryAdb,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (adbReady) ExpressiveColors.Coral else ExpressiveColors.Teal,
                        contentColor = if (adbReady) Color.White else ExpressiveColors.TealTextOn,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (adbReady) "Disconnect TV ADB" else "Connect TV ADB (No PC)", fontWeight = FontWeight.Bold) }
                details?.adbError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("TV Background RAM", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = onClearRam, enabled = adbReady, shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Rounded.CleaningServices, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear All")
                    }
                }
                if (details?.ramTotalMb != null) {
                    val pct = details.ramPercent ?: 0
                    Text("${details.ramUsedMb} MB / ${details.ramTotalMb} MB (${details.ramFreeMb} MB free • $pct%)")
                    LinearProgressIndicator(
                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
                    )
                }
                val bg = details?.backgroundApps.orEmpty()
                if (bg.isEmpty()) {
                    Text(
                        if (details?.adbConnected == true) "No extra background apps in RAM."
                        else "Connect TV ADB to list and remove background apps.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    bg.forEach { app ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.name, fontWeight = FontWeight.SemiBold)
                                Text("${app.packageName} • ${app.ramMb} MB", fontSize = 11.sp)
                            }
                            TextButton(onClick = { onStopApp(app.packageName) }) {
                                Text("Stop", color = ExpressiveColors.Coral, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App History", fontWeight = FontWeight.Bold)
                val hist = details?.appHistory.orEmpty()
                if (hist.isEmpty()) {
                    Text("No app history loaded yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    hist.take(15).forEach { item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.label, fontWeight = FontWeight.SemiBold)
                                Text("${item.appId} • ${item.count}x", fontSize = 11.sp)
                            }
                            TextButton(onClick = { onLaunch(item.appId) }) { Text("Open") }
                        }
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!showGeminiEditor) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { showGeminiEditor = true }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = ExpressiveColors.Teal, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Remok AI • Gemini Brain (Optional)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                if (geminiKey.isBlank()) "Offline Tenglish mode active • Tap to add API key"
                                else "Gemini Flash active (key hidden) • Tap to update",
                                fontSize = 11.sp,
                                color = ExpressiveColors.Muted,
                            )
                        }
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(12.dp),
                    ) {
                        Text("Optional Gemini API Key (Hidden)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
                            TextButton(onClick = { showGeminiEditor = false }) { Text("Hide") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PcAndLinkSection(
    pcOnline: Boolean,
    status: RemoteStatus?,
    serverUrl: String,
    onPcPower: (String, String) -> Unit,
    onSavePin: (String, Boolean) -> Unit,
    onToggleTunnel: () -> Unit,
    onUseAnywhereUrl: (String) -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var pinInput by remember { mutableStateOf("") }
    var reqPinLan by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!pcOnline) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Your PC ($serverUrl) is offline right now. That's okay — Direct TV mode is controlling your TV without the PC!",
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("PC Power (${status?.pc?.hostname ?: "PC"})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                status?.pc?.let { pc ->
                    val h = pc.uptimeSeconds / 3600
                    val m = (pc.uptimeSeconds % 3600) / 60
                    Text("Uptime: ${h}h ${m}m • RAM: ${pc.ramUsedGb}/${pc.ramTotalGb} GB (${pc.ramPercent}%)")
                    if (pc.scheduledAction != null) {
                        Text(
                            "Scheduled PC ${pc.scheduledAction} active!",
                            color = ExpressiveColors.Coral,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onPcPower("shutdown", "Turn Off PC?") },
                        enabled = pcOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Coral),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Turn Off PC") }
                    FilledTonalButton(
                        onClick = { onPcPower("restart", "Restart PC?") },
                        enabled = pcOnline,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Restart PC") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = { onPcPower("sleep", "Sleep PC?") },
                        enabled = pcOnline,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Sleep PC") }
                    Button(
                        onClick = { onPcPower("cancel", "Cancel") },
                        enabled = pcOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Cyan),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Cancel Shutdown") }
                }
            }
        }

        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Cloud, null, tint = ExpressiveColors.Cyan)
                    Spacer(Modifier.width(8.dp))
                    Text("Anywhere Access & Security", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                }
                Text("PC Server URL: $serverUrl", style = MaterialTheme.typography.bodySmall)
                FilledTonalButton(
                    onClick = onOpenServerSettings,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Change Server URL (Home Wi-Fi / Anywhere)") }

                HorizontalDivider()

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Lock, null, tint = ExpressiveColors.Mint)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (status?.pinConfigured == true) "Access PIN is Set" else "Set Access PIN (Required for Online)",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it },
                        placeholder = { Text("4+ digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = pcOnline,
                        onClick = {
                            if (pinInput.length >= 4) {
                                onSavePin(pinInput, reqPinLan)
                                pinInput = ""
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                    ) { Text("Save") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = reqPinLan, onCheckedChange = { reqPinLan = it })
                    Text("Also require PIN on Home Wi-Fi", style = MaterialTheme.typography.bodySmall)
                }

                Button(
                    enabled = pcOnline,
                    onClick = onToggleTunnel,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (status?.tunnelStatus == "running") ExpressiveColors.Coral else ExpressiveColors.Mint,
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (status?.tunnelStatus == "running") "Stop Online Tunnel" else "Go Online (Anywhere Tunnel)",
                        fontWeight = FontWeight.Bold,
                    )
                }

                status?.tunnelUrl?.let { url ->
                    Text("Online URL (TV + RAM + PC): $url", color = ExpressiveColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = { clipboard.setText(AnnotatedString(url)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Copy URL", fontSize = 12.sp) }
                        Button(
                            onClick = { onUseAnywhereUrl(url) },
                            colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Use Anywhere", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TailscaleCard(
    netSnap: com.sarada.tvremote.direct.NetworkSnapshot,
    savedTailscaleTvIp: String,
    onSaveTailscaleTvIp: (String) -> Unit,
    onConnectTailscaleTv: (String) -> Unit,
    onOpenTailscale: () -> Unit,
) {
    var tsIpInput by remember(savedTailscaleTvIp) { mutableStateOf(savedTailscaleTvIp) }
    val isTsOn = !netSnap.tailscaleIp.isNullOrBlank()

    Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Wifi, null, tint = if (isTsOn) ExpressiveColors.Teal else ExpressiveColors.Muted)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Tailscale Remote Access (Optional, No PC)", fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            isTsOn -> "Active on phone (${netSnap.tailscaleIp}) — Auto-switch ready on 5G!"
                            netSnap.tailscaleInstalled -> "Installed on phone (currently OFF) — tap Open to toggle ON."
                            else -> "Optional: install Tailscale on phone & TV to control your TV from 5G anywhere."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isTsOn) ExpressiveColors.Cyan else ExpressiveColors.Muted,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = tsIpInput,
                    onValueChange = { tsIpInput = it },
                    placeholder = { Text("Your TV Tailscale IP (100.x.x.x)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { onSaveTailscaleTvIp(tsIpInput.trim()) },
                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("Save", fontWeight = FontWeight.Bold) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = onOpenTailscale,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(if (isTsOn) "Tailscale App" else "Turn ON Tailscale", fontSize = 12.sp) }
                if (tsIpInput.isNotBlank()) {
                    Button(
                        onClick = { onConnectTailscaleTv(tsIpInput.trim()) },
                        colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Orange, contentColor = ExpressiveColors.TealTextOn),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Connect TV via Tailscale", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun WakeOnLanCard(
    macInput: String,
    onMacChange: (String) -> Unit,
    onSaveMac: () -> Unit,
    onWakeTv: () -> Unit,
) {
    Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.PowerSettingsNew, null, tint = ExpressiveColors.Orange)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wake-on-LAN (Deep Sleep Power ON)", fontWeight = FontWeight.Bold)
                    Text(
                        "Wakes your TV over Wi-Fi even when remote sockets sleep. Auto-detected when TV ADB connects.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ExpressiveColors.Muted,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = macInput,
                    onValueChange = onMacChange,
                    placeholder = { Text("TV MAC (e.g. AA:BB:CC:DD:EE:FF)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = onSaveMac, shape = RoundedCornerShape(14.dp)) {
                    Text("Save")
                }
            }
            Button(
                onClick = onWakeTv,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Orange, contentColor = ExpressiveColors.TealTextOn),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.PowerSettingsNew, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Wake TV Now (WoL)", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ConnectTvDialog(
    useDirect: Boolean,
    tvState: String,
    discovered: List<DiscoveredTv>,
    savedHost: String?,
    savedName: String?,
    savedTailscaleIp: String?,
    lastError: String?,
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onConnect: (String, String?) -> Unit,
    onPair: (String) -> Unit,
    onDisconnect: () -> Unit,
) {
    var manualIp by remember { mutableStateOf("") }
    var pinCode by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect to Android TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("TVs on Wi-Fi", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onScan) { Text("Scan") }
                }
                if (discovered.isEmpty()) {
                    Text("Tap Scan on the same Wi-Fi, or enter your TV IP below.", style = MaterialTheme.typography.bodySmall)
                } else {
                    discovered.forEach { d ->
                        FilledTonalButton(
                            onClick = { onConnect(d.host, d.name) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("${d.name} (${d.host})") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = { manualIp = it },
                        placeholder = { Text("TV IP (e.g. 192.168.1.50 or 100.x)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { if (manualIp.isNotBlank()) onConnect(manualIp.trim(), null) }) { Text("Go") }
                }
                if (!savedHost.isNullOrBlank() || !savedTailscaleIp.isNullOrBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        savedHost?.let { sh ->
                            FilledTonalButton(
                                onClick = { onConnect(sh, savedName) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("Saved TV ($sh)", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        savedTailscaleIp?.let { ts ->
                            FilledTonalButton(
                                onClick = { onConnect(ts, "TV (Tailscale)") },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("Tailscale ($ts)", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                lastError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (tvState == "pairing") {
                    Text("Enter 6-character code shown on your TV:", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = pinCode,
                            onValueChange = { pinCode = it },
                            placeholder = { Text("Code") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { if (pinCode.isNotBlank()) onPair(pinCode.trim()) }) { Text("Pair") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (tvState == "connected") {
                TextButton(onClick = onDisconnect) { Text("Disconnect", color = ExpressiveColors.Coral) }
            }
        },
    )
}

@Composable
private fun OtaUpdateDialog(
    currentVersion: String,
    release: OtaReleaseInfo,
    downloading: Boolean,
    progress: Float,
    onDismiss: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update Ready: ${release.versionTag}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Current: v$currentVersion -> Latest: ${release.versionTag}",
                    style = MaterialTheme.typography.labelLarge,
                    color = ExpressiveColors.Teal,
                )
                Card(
                    colors = CardDefaults.cardColors(containerColor = ExpressiveColors.Panel2),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        release.changelog.take(600),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                if (downloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            if (progress > 0f) "Downloading APK... ${(progress * 100).toInt()}%" else "Connecting to release asset...",
                            style = MaterialTheme.typography.bodySmall,
                            color = ExpressiveColors.Muted,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !downloading,
                onClick = onDownloadAndInstall,
            ) {
                Text(if (release.apkDownloadUrl != null) "Download & Install" else "Open Release Page")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = !downloading, onClick = onOpenBrowser) { Text("Browser") }
                TextButton(enabled = !downloading, onClick = onDismiss) { Text("Later") }
            }
        },
    )
}

@Composable
private fun TvMirrorDialog(
    demoMode: Boolean,
    tvName: String,
    tvHost: String?,
    isTvOn: Boolean?,
    directAdb: DirectAdbClient,
    installedApps: List<InstalledTvApp>,
    remoteConnected: Boolean,
    onKey: (String) -> Unit,
    onSendText: (String) -> Unit,
    onLaunchApp: (String) -> Unit,
    onEnterPip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val dialogScope = rememberCoroutineScope()
    val activity = context as? Activity
    val view = LocalView.current

    val engine = remember { TvMirrorEngine(context.applicationContext, directAdb) }
    val stats by engine.stats.collectAsState()
    val fallbackBmp by engine.fallbackBitmap.collectAsState()

    var qualityPref by remember { mutableStateOf(MirrorQuality.SAFE) }
    var isPaused by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var isFullscreen by rememberSaveable { mutableStateOf(false) }
    var showFsOverlay by remember { mutableStateOf(true) }
    var touchControlEnabled by rememberSaveable { mutableStateOf(true) }
    var showTypeBar by rememberSaveable { mutableStateOf(false) }
    var showAppsBar by rememberSaveable { mutableStateOf(false) }
    var liveText by rememberSaveable { mutableStateOf("") }

    val sendLiveText: (String, Boolean) -> Unit = { txt, pressEnter ->
        val clean = txt.trim()
        if (clean.isNotEmpty()) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            dialogScope.launch {
                if (remoteConnected && !demoMode) {
                    onSendText(clean)
                } else if (!demoMode) {
                    engine.sendInputTextAdb(clean)
                }
                if (pressEnter) {
                    delay(160)
                    onKey("KEYCODE_ENTER")
                }
            }
        }
    }

    val quickApps = remember(installedApps) {
        if (installedApps.isNotEmpty()) {
            installedApps.take(14).map { it.name to it.packageName }
        } else {
            listOf(
                "YouTube" to "com.google.android.youtube.tv",
                "Netflix" to "com.netflix.ninja",
                "Prime Video" to "com.amazon.amazonvideo.livingroom",
                "Hotstar" to "in.startv.hotstar",
                "Settings" to "com.android.tv.settings",
            )
        }
    }

    // Ensure clean start & teardown of dedicated ADB H.264 + Audio streams
    DisposableEffect(tvHost, demoMode) {
        if (!demoMode && !tvHost.isNullOrBlank()) {
            engine.start(tvHost, 5555, qualityPref)
        }
        onDispose {
            engine.stop()
        }
    }

    // Immersive landscape orientation management (restores cleanly when dialog closes)
    DisposableEffect(Unit) {
        onDispose {
            if (activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                WindowCompat.getInsetsController(activity.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(isFullscreen) {
        if (activity != null) {
            val win = activity.window
            val ctrl = WindowCompat.getInsetsController(win, view)
            if (isFullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctrl.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                ctrl.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(isFullscreen, showFsOverlay, showTypeBar, showAppsBar) {
        if (isFullscreen && showFsOverlay && !showTypeBar && !showAppsBar) {
            delay(4500)
            showFsOverlay = false
        }
    }

    val closeSafely = {
        isFullscreen = false
        engine.stop()
        onDismiss()
    }

    Dialog(
        onDismissRequest = {
            if (isFullscreen) {
                isFullscreen = false
            } else {
                closeSafely()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = !isFullscreen,
        ),
    ) {
        BackHandler(enabled = isFullscreen) {
            isFullscreen = false
        }

        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        LaunchedEffect(isFullscreen, dialogWindow) {
            dialogWindow?.let { w ->
                WindowCompat.setDecorFitsSystemWindows(w, !isFullscreen)
                if (isFullscreen) {
                    w.setLayout(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
                val ctrl = WindowCompat.getInsetsController(w, dialogView)
                if (isFullscreen) {
                    ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    ctrl.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    ctrl.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        if (isFullscreen) {
            // ==================== FULL-SCREEN LANDSCAPE IMMERSIVE PLAYER ====================
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showFsOverlay = !showFsOverlay },
            ) {
                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 16f / 9f
                    val videoMod = if (containerAspect > 16f / 9f) {
                        Modifier.fillMaxHeight().aspectRatio(16f / 9f)
                    } else {
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    }
                    MirrorVideoViewport(
                        demoMode = demoMode,
                        stats = stats,
                        fallbackBmp = fallbackBmp,
                        engine = engine,
                        touchControlEnabled = touchControlEnabled,
                        onTouchTap = { nx, ny ->
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (!demoMode) engine.sendTapNormalized(nx, ny)
                        },
                        onTouchSwipe = { x1, y1, x2, y2 ->
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (!demoMode) engine.sendSwipeNormalized(x1, y1, x2, y2)
                        },
                        onSingleTapWhenLocked = { showFsOverlay = !showFsOverlay },
                        modifier = videoMod,
                    )
                }

                // Persistent subtle HUD pill when Touch Mode is active & overlay is hidden
                if (!showFsOverlay) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp),
                    ) {
                        Surface(
                            color = Color(0x99070B10),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.clickable { showFsOverlay = true },
                        ) {
                            Text(
                                "⚙ Controls",
                                fontSize = 11.sp,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showFsOverlay,
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xCC070B10))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tvName, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White, maxLines = 1)
                                Text(
                                    "${stats.modeLabel} • ${stats.fps}fps • ${stats.kbps}kbps • ${stats.latencyMs}ms",
                                    fontSize = 10.sp,
                                    color = ExpressiveColors.Teal,
                                    maxLines = 1,
                                )
                            }
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(end = 4.dp),
                            ) {
                                items(MirrorQuality.entries) { q ->
                                    FilterChip(
                                        selected = qualityPref == q,
                                        onClick = {
                                            qualityPref = q
                                            engine.setQualityPreference(q)
                                        },
                                        label = { Text(q.label, fontSize = 10.sp) },
                                    )
                                }
                            }
                            IconButton(onClick = { engine.forceResync() }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Refresh, "Resync Live", tint = ExpressiveColors.Teal, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = {
                                showTypeBar = !showTypeBar
                                if (showTypeBar) showAppsBar = false
                            }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Rounded.Keyboard,
                                    "Type on TV",
                                    tint = if (showTypeBar) ExpressiveColors.Teal else Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(onClick = {
                                showAppsBar = !showAppsBar
                                if (showAppsBar) showTypeBar = false
                            }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Rounded.Apps,
                                    "TV Apps",
                                    tint = if (showAppsBar) ExpressiveColors.Teal else Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(onClick = { touchControlEnabled = !touchControlEnabled }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Rounded.TouchApp,
                                    "Touch Control",
                                    tint = if (touchControlEnabled) ExpressiveColors.Teal else ExpressiveColors.Muted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(onClick = {
                                isMuted = !isMuted
                                engine.setAudioMuted(isMuted)
                            }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    "Audio",
                                    tint = if (isMuted || !stats.audioSupported) ExpressiveColors.Orange else ExpressiveColors.Teal,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(onClick = { isFullscreen = false }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.FullscreenExit, "Exit Fullscreen", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = closeSafely, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }

                        if (showTypeBar) {
                            LiveMirrorTypingBar(
                                value = liveText,
                                onValueChange = { liveText = it },
                                onSend = { enter ->
                                    val t = liveText
                                    liveText = ""
                                    sendLiveText(t, enter)
                                },
                                onKey = onKey,
                            )
                        }

                        if (showAppsBar) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                items(quickApps) { (name, pkg) ->
                                    FilledTonalButton(
                                        onClick = {
                                            onLaunchApp(pkg)
                                            showAppsBar = false
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text(name, fontSize = 11.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showFsOverlay,
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xCC070B10))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        listOf(
                            "Back" to "KEYCODE_BACK",
                            "◀" to "KEYCODE_DPAD_LEFT",
                            "▲" to "KEYCODE_DPAD_UP",
                            "OK" to "KEYCODE_DPAD_CENTER",
                            "▼" to "KEYCODE_DPAD_DOWN",
                            "▶" to "KEYCODE_DPAD_RIGHT",
                            "⏪" to "KEYCODE_MEDIA_REWIND",
                            "⏯" to "KEYCODE_MEDIA_PLAY_PAUSE",
                            "⏩" to "KEYCODE_MEDIA_FAST_FORWARD",
                            "Home" to "KEYCODE_HOME",
                            "Vol-" to "KEYCODE_VOLUME_DOWN",
                            "Vol+" to "KEYCODE_VOLUME_UP",
                            "⏻" to "KEYCODE_POWER",
                        ).forEach { (lbl, code) ->
                            FilledTonalButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onKey(code)
                                },
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(lbl, fontSize = 10.sp, maxLines = 1) }
                        }
                    }
                }
            }
        } else {
            // ==================== COMPACT DIALOG PLAYER ====================
            Card(
                colors = CardDefaults.cardColors(containerColor = ExpressiveColors.Panel),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(24.dp)),
            ) {
                Column(
                    modifier = Modifier
                        .padding(14.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Visibility, null, tint = ExpressiveColors.Teal)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Live TV Mirror", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                if (demoMode) "Demo Preview • Connect TV ADB for H.264"
                                else "$tvName • ${stats.modeLabel} • ${stats.fps}fps • ${stats.kbps}kbps • ${stats.latencyMs}ms",
                                fontSize = 11.sp,
                                color = ExpressiveColors.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { engine.forceResync() }) {
                            Icon(Icons.Rounded.Refresh, "Resync", tint = ExpressiveColors.Teal, modifier = Modifier.size(20.dp))
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            IconButton(onClick = {
                                engine.stop()
                                onEnterPip()
                            }) {
                                Icon(Icons.Rounded.PictureInPictureAlt, "Picture in Picture", tint = ExpressiveColors.Cyan)
                            }
                        }
                        IconButton(onClick = { isFullscreen = true }) {
                            Icon(Icons.Rounded.Fullscreen, "Full Screen", tint = ExpressiveColors.Teal)
                        }
                        IconButton(onClick = closeSafely) {
                            Icon(Icons.Rounded.Close, "Close")
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF0A0E0D))
                            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(16.dp)),
                    ) {
                        MirrorVideoViewport(
                            demoMode = demoMode,
                            stats = stats,
                            fallbackBmp = fallbackBmp,
                            engine = engine,
                            touchControlEnabled = touchControlEnabled,
                            onTouchTap = { nx, ny ->
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (!demoMode) engine.sendTapNormalized(nx, ny)
                            },
                            onTouchSwipe = { x1, y1, x2, y2 ->
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (!demoMode) engine.sendSwipeNormalized(x1, y1, x2, y2)
                            },
                            onSingleTapWhenLocked = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (stats.buffering && isTvOn != false) {
                            // Keep normal buffering indicator
                        }
                        if (isTvOn == false && !demoMode) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xD90A0E0D))
                                    .border(1.dp, ExpressiveColors.Orange, RoundedCornerShape(16.dp))
                                    .padding(14.dp),
                            ) {
                                Text("TV Screen is OFF (Standby)", color = ExpressiveColors.Orange, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Button(
                                    onClick = { onKey("KEYCODE_POWER") },
                                    colors = ButtonDefaults.buttonColors(containerColor = ExpressiveColors.Teal, contentColor = ExpressiveColors.TealTextOn),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Turn ON TV", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                        // Quick Touch, Audio & Fullscreen corner pills
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(7.dp),
                        ) {
                            Surface(
                                color = Color(0xBB0A0E0D),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { touchControlEnabled = !touchControlEnabled },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.TouchApp,
                                        contentDescription = null,
                                        tint = if (touchControlEnabled) ExpressiveColors.Teal else ExpressiveColors.Muted,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        if (touchControlEnabled) "Tap ON" else "Tap OFF",
                                        fontSize = 10.sp,
                                        color = if (touchControlEnabled) ExpressiveColors.Teal else ExpressiveColors.Muted,
                                    )
                                }
                            }
                            Surface(
                                color = Color(0xBB0A0E0D),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable {
                                    isMuted = !isMuted
                                    engine.setAudioMuted(isMuted)
                                },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                ) {
                                    Icon(
                                        if (isMuted || !stats.audioSupported) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = null,
                                        tint = if (isMuted || !stats.audioSupported) ExpressiveColors.Orange else ExpressiveColors.Teal,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        if (!stats.audioSupported) stats.audioState
                                        else if (isMuted) "Muted"
                                        else stats.audioState,
                                        fontSize = 10.sp,
                                        color = if (isMuted || !stats.audioSupported) ExpressiveColors.Orange else ExpressiveColors.Teal,
                                    )
                                }
                            }
                            Surface(
                                color = Color(0xBB0A0E0D),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { isFullscreen = true },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Fullscreen,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        "Full Screen",
                                        fontSize = 10.sp,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    // Adaptive Quality Selector Row (Auto / 1080p / 720p / 480p / 360p)
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(MirrorQuality.entries) { q ->
                            val selected = qualityPref == q
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    qualityPref = q
                                    engine.setQualityPreference(q)
                                },
                                label = { Text(q.label, fontSize = 11.sp, maxLines = 1) },
                            )
                        }
                    }

                    if (stats.error != null) {
                        Text(stats.error!!, color = ExpressiveColors.Orange, fontSize = 11.sp)
                    } else if (!demoMode) {
                        Text(
                            if (qualityPref.isJpegSafe) "TV Safe mode active — zero TV stutter/lag for audience; tap/swipe or type directly."
                            else "H.264 mode active (uses higher TV CPU) — switch to 'TV Safe' if TV playback stutters.",
                            color = if (qualityPref.isJpegSafe) ExpressiveColors.Teal else ExpressiveColors.Muted,
                            fontSize = 11.sp,
                        )
                    }

                    // Quick Action Toggles: Type, Apps, Pause, TV Mute, Power
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = {
                                showTypeBar = !showTypeBar
                                if (showTypeBar) showAppsBar = false
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (showTypeBar) ExpressiveColors.Teal else ExpressiveColors.Panel2,
                                contentColor = if (showTypeBar) ExpressiveColors.TealTextOn else ExpressiveColors.Text,
                            ),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Keyboard, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Type", fontSize = 11.sp, maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = {
                                showAppsBar = !showAppsBar
                                if (showAppsBar) showTypeBar = false
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (showAppsBar) ExpressiveColors.Teal else ExpressiveColors.Panel2,
                                contentColor = if (showAppsBar) ExpressiveColors.TealTextOn else ExpressiveColors.Text,
                            ),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Apps", fontSize = 11.sp, maxLines = 1)
                        }

                        Button(
                            onClick = {
                                isPaused = !isPaused
                                engine.setPaused(isPaused)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (!isPaused) ExpressiveColors.Coral else ExpressiveColors.Teal,
                                contentColor = if (!isPaused) Color.White else ExpressiveColors.TealTextOn,
                            ),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                if (!isPaused) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (!isPaused) "Pause" else "Play", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = { onKey("KEYCODE_VOLUME_MUTE") },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("TV", fontSize = 11.sp, maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = { onKey("KEYCODE_POWER") },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(0.75f),
                        ) {
                            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Power", modifier = Modifier.size(16.dp))
                        }
                    }

                    if (showTypeBar) {
                        LiveMirrorTypingBar(
                            value = liveText,
                            onValueChange = { liveText = it },
                            onSend = { enter ->
                                val t = liveText
                                liveText = ""
                                sendLiveText(t, enter)
                            },
                            onKey = onKey,
                        )
                    }

                    if (showAppsBar) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(quickApps) { (name, pkg) ->
                                FilledTonalButton(
                                    onClick = {
                                        onLaunchApp(pkg)
                                        showAppsBar = false
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(name, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }

                    // Media + Volume + HDMI Row
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            "⏪" to "KEYCODE_MEDIA_REWIND",
                            "⏯" to "KEYCODE_MEDIA_PLAY_PAUSE",
                            "⏩" to "KEYCODE_MEDIA_FAST_FORWARD",
                            "Vol-" to "KEYCODE_VOLUME_DOWN",
                            "Vol+" to "KEYCODE_VOLUME_UP",
                            "HDMI" to "KEYCODE_TV_INPUT",
                        ).forEach { (lbl, code) ->
                            FilledTonalButton(
                                onClick = { onKey(code) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(lbl, fontSize = 11.sp, maxLines = 1) }
                        }
                    }

                    // Navigation D-Pad + Back/Home/Ch+/Ch-
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            "Back" to "KEYCODE_BACK",
                            "◀" to "KEYCODE_DPAD_LEFT",
                            "OK" to "KEYCODE_DPAD_CENTER",
                            "▶" to "KEYCODE_DPAD_RIGHT",
                            "Home" to "KEYCODE_HOME",
                        ).forEach { (lbl, code) ->
                            FilledTonalButton(
                                onClick = { onKey(code) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(lbl, fontSize = 11.sp, maxLines = 1) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            "▲" to "KEYCODE_DPAD_UP",
                            "▼" to "KEYCODE_DPAD_DOWN",
                            "Menu" to "KEYCODE_MENU",
                            "Ch-" to "KEYCODE_CHANNEL_DOWN",
                            "Ch+" to "KEYCODE_CHANNEL_UP",
                        ).forEach { (lbl, code) ->
                            FilledTonalButton(
                                onClick = { onKey(code) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(lbl, fontSize = 11.sp, maxLines = 1) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveMirrorTypingBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: (pressEnter: Boolean) -> Unit,
    onKey: (String) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ExpressiveColors.Panel2)
            .border(1.dp, ExpressiveColors.Stroke, RoundedCornerShape(14.dp))
            .padding(8.dp),
    ) {
        val sendAndSubmit: (Boolean) -> Unit = { submitSearch ->
            val clean = value.trim()
            if (clean.isNotEmpty()) {
                onSend(submitSearch)
            } else if (submitSearch) {
                onKey("KEYCODE_ENTER")
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = { Text("Type text / search on TV...", fontSize = 12.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { sendAndSubmit(true) }),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { if (value.isNotBlank()) onSend(false) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ExpressiveColors.Teal,
                    contentColor = ExpressiveColors.TealTextOn,
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, "Send", modifier = Modifier.size(16.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            FilledTonalButton(
                onClick = { onKey("KEYCODE_DEL") },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            ) { Text("⌫ Del", fontSize = 10.sp, maxLines = 1) }
            FilledTonalButton(
                onClick = { onKey("KEYCODE_SPACE") },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            ) { Text("Space", fontSize = 10.sp, maxLines = 1) }
            FilledTonalButton(
                onClick = { sendAndSubmit(true) },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            ) { Text("🔍 Search", fontSize = 10.sp, maxLines = 1) }
            FilledTonalButton(
                onClick = { onKey("KEYCODE_ENTER") },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            ) { Text("↵ Enter", fontSize = 10.sp, maxLines = 1) }
        }
    }
}

@Composable
private fun MirrorVideoViewport(
    demoMode: Boolean,
    stats: MirrorStreamStats,
    fallbackBmp: ImageBitmap?,
    engine: TvMirrorEngine,
    touchControlEnabled: Boolean,
    onTouchTap: (Float, Float) -> Unit,
    onTouchSwipe: (Float, Float, Float, Float) -> Unit,
    onSingleTapWhenLocked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tapMarkerNorm by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    LaunchedEffect(tapMarkerNorm) {
        if (tapMarkerNorm != null) {
            delay(380)
            tapMarkerNorm = null
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .pointerInput(touchControlEnabled) {
                detectTapGestures(
                    onTap = { pos ->
                        if (touchControlEnabled && size.width > 0 && size.height > 0) {
                            val nx = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (pos.y / size.height.toFloat()).coerceIn(0f, 1f)
                            tapMarkerNorm = nx to ny
                            onTouchTap(nx, ny)
                        } else {
                            onSingleTapWhenLocked()
                        }
                    },
                )
            }
            .pointerInput(touchControlEnabled) {
                if (!touchControlEnabled) return@pointerInput
                var dragStartX = 0f
                var dragStartY = 0f
                var dragEndX = 0f
                var dragEndY = 0f
                detectDragGestures(
                    onDragStart = { offset ->
                        dragStartX = offset.x
                        dragStartY = offset.y
                        dragEndX = offset.x
                        dragEndY = offset.y
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragEndX += dragAmount.x
                        dragEndY += dragAmount.y
                    },
                    onDragEnd = {
                        if (size.width > 0 && size.height > 0) {
                            val dx = dragEndX - dragStartX
                            val dy = dragEndY - dragStartY
                            if (abs(dx) > 22f || abs(dy) > 22f) {
                                onTouchSwipe(
                                    (dragStartX / size.width).coerceIn(0f, 1f),
                                    (dragStartY / size.height).coerceIn(0f, 1f),
                                    (dragEndX / size.width).coerceIn(0f, 1f),
                                    (dragEndY / size.height).coerceIn(0f, 1f),
                                )
                            }
                        }
                    },
                )
            },
    ) {
        if (demoMode) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(Icons.Rounded.Tv, null, tint = ExpressiveColors.Teal, modifier = Modifier.size(36.dp))
                Text("YouTube • Naatu Naatu (Demo)", fontWeight = FontWeight.Bold, color = ExpressiveColors.Text)
                Text(
                    "Live H.264 + Audio Mirror adapts quality to Wi-Fi / 5G Tailscale speed.",
                    fontSize = 11.sp,
                    color = ExpressiveColors.Muted,
                )
            }
        } else if (fallbackBmp != null) {
            Image(
                bitmap = fallbackBmp,
                contentDescription = "TV Live Screen",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                engine.attachSurface(holder.surface)
                            }
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                                engine.attachSurface(holder.surface)
                            }
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                engine.attachSurface(null)
                            }
                        })
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (stats.buffering) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(color = ExpressiveColors.Teal, modifier = Modifier.size(28.dp))
                    Text(stats.modeLabel, fontSize = 12.sp, color = Color.White)
                }
            }
        }

        tapMarkerNorm?.let { (nx, ny) ->
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                val pt = androidx.compose.ui.geometry.Offset(nx * size.width, ny * size.height)
                drawCircle(
                    color = ExpressiveColors.Teal.copy(alpha = 0.38f),
                    radius = 22.dp.toPx(),
                    center = pt,
                )
                drawCircle(
                    color = ExpressiveColors.Teal,
                    radius = 8.dp.toPx(),
                    center = pt,
                )
            }
        }
    }
}
