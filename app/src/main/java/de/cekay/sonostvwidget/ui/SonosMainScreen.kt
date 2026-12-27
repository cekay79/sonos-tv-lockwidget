package de.cekay.sonostvwidget.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.cekay.sonostvwidget.BuildConfig
import de.cekay.sonostvwidget.auth.GoogleAuthHelper
import de.cekay.sonostvwidget.logging.LogLevel
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import de.cekay.sonostvwidget.ota.InstallAttemptResult
import de.cekay.sonostvwidget.ota.OtaReleaseInfo
import de.cekay.sonostvwidget.ota.OtaUpdateManager
import de.cekay.sonostvwidget.sonos.SonosConfig
import de.cekay.sonostvwidget.sonos.SonosController
import de.cekay.sonostvwidget.sonos.SonosDiscovery
import de.cekay.sonostvwidget.sonos.SonosPreferences
import de.cekay.sonostvwidget.sonos.SonosSpeaker
import de.cekay.sonostvwidget.widget.LockScreenOverlayActivity
import de.cekay.sonostvwidget.widget.SonosCompactLockWidgetProvider
import de.cekay.sonostvwidget.widget.SonosLockNotificationManager
import de.cekay.sonostvwidget.widget.SonosSurfaceUpdater
import de.cekay.sonostvwidget.widget.SonosVolumeWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SonosMainScreen(activity: Activity) {
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val config by SonosPreferences.configFlow.collectAsState()
    val liveState by SonosPreferences.liveStateFlow.collectAsState()
    val currentUser by RemoteDebugLogger.currentUser.collectAsState()
    val cloudStatus by RemoteDebugLogger.cloudStatus.collectAsState()
    val cloudSyncedCount by RemoteDebugLogger.cloudSyncedCount.collectAsState()
    val debugLogs by RemoteDebugLogger.logs.collectAsState()

    // Discovery state
    var isScanning by remember { mutableStateOf(false) }
    var discoveredSpeakers by remember { mutableStateOf<List<SonosSpeaker>>(emptyList()) }
    var scanStatusText by remember { mutableStateOf<String?>(null) }
    var showManualIp by remember { mutableStateOf(false) }
    var manualIpInput by remember { mutableStateOf(config.speakerIp) }
    var isProbingManualIp by remember { mutableStateOf(false) }

    // Slider scrubbing state
    var isDraggingVolume by remember { mutableStateOf(false) }
    var volumeSlider by remember { mutableFloatStateOf(liveState.volume.toFloat()) }
    var sliderJob by remember { mutableStateOf<Job?>(null) }
    var lastSliderSentMs by remember { mutableStateOf(0L) }

    // Permission queue for Lock Screen toggles on Android 13+
    var pendingEnableLockCard by remember { mutableStateOf(false) }
    var pendingEnableMediaRocker by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val current = SonosPreferences.getConfig(context)
            val next = current.copy(
                lockNotificationEnabled = if (pendingEnableLockCard) true else current.lockNotificationEnabled,
                hardwareVolumeServiceEnabled = if (pendingEnableMediaRocker) true else current.hardwareVolumeServiceEnabled
            )
            SonosPreferences.saveConfig(context, next)
            SonosSurfaceUpdater.refreshAllSurfaces(context)
        } else {
            Toast.makeText(
                activity,
                "Benachrichtigungs-Berechtigung wird für die Sperrbildschirm-Anzeige benötigt.",
                Toast.LENGTH_LONG
            ).show()
        }
        pendingEnableLockCard = false
        pendingEnableMediaRocker = false
    }

    // OTA state
    var isCheckingOta by remember { mutableStateOf(false) }
    var otaInfo by remember { mutableStateOf<OtaReleaseInfo?>(null) }
    var otaError by remember { mutableStateOf<String?>(null) }
    var isDownloadingOta by remember { mutableStateOf(false) }
    var otaDownloadPct by remember { mutableIntStateOf(0) }
    var pendingApkToInstall by remember { mutableStateOf<File?>(null) }

    // Diagnostics & guides expand state
    var showLockGuide by remember { mutableStateOf(false) }
    var showDebugConsole by remember { mutableStateOf(false) }
    var isSigningIn by remember { mutableStateOf(false) }

    LaunchedEffect(liveState.volume, isDraggingVolume) {
        if (!isDraggingVolume) {
            volumeSlider = liveState.volume.toFloat()
        }
    }

    // Auto-resume APK installation after returning from Android Unknown Sources permission screen
    // & refresh live Sonos TV volume whenever the user returns to the app
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val apk = pendingApkToInstall
                if (apk != null && OtaUpdateManager.canInstallPackages(context)) {
                    pendingApkToInstall = null
                    OtaUpdateManager.triggerApkInstall(activity, apk)
                }
                if (SonosPreferences.getConfig(context).isConfigured) {
                    scope.launch { SonosController.refreshState(context) }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // First-launch automatic Sonos discovery (auto-connects if a TV Soundbar is detected!)
    LaunchedEffect(Unit) {
        val currentCfg = SonosPreferences.getConfig(context)
        if (currentCfg.isConfigured) {
            SonosController.refreshState(context)
        } else {
            isScanning = true
            scanStatusText = "Suche Sonos TV-Soundbar im Heim-WLAN..."
            val found = SonosDiscovery.discoverSpeakers(context)
            discoveredSpeakers = found
            isScanning = false
            val autoTarget = found.firstOrNull { it.isTvSoundbar } ?: found.singleOrNull()
            if (autoTarget != null) {
                SonosController.selectSpeaker(context, autoTarget)
                manualIpInput = autoTarget.ip
                scanStatusText = "Automatisch verbunden mit ${autoTarget.roomName} (${autoTarget.modelName})"
                SonosController.refreshState(context)
            } else if (found.isNotEmpty()) {
                scanStatusText = "${found.size} Sonos-Räume gefunden — tippe deine TV-Box an:"
            } else {
                scanStatusText = "Keine Sonos-Box per Auto-Scan gefunden. WLAN prüfen oder IP direkt eingeben."
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // App Title Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Sonos TV LockWidget",
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "Sperrbildschirm-Lautstärke für deine TV-Soundbar",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1E293B)
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})",
                        color = Color(0xFFF59E0B),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // 1. HERO CARD: Live Sonos TV Volume & Soundbar Controls
            HeroSonosVolumeCard(
                config = config,
                state = liveState,
                sliderValue = volumeSlider,
                onSliderDrag = { newVal ->
                    isDraggingVolume = true
                    volumeSlider = newVal
                    val now = System.currentTimeMillis()
                    if (now - lastSliderSentMs >= 140L) {
                        lastSliderSentMs = now
                        val target = newVal.roundToInt()
                        sliderJob?.cancel()
                        sliderJob = scope.launch {
                            SonosController.setExactVolume(context, target, triggerHaptic = false)
                        }
                    }
                },
                onSliderFinish = {
                    val target = volumeSlider.roundToInt()
                    isDraggingVolume = false
                    sliderJob?.cancel()
                    scope.launch {
                        SonosController.setExactVolume(context, target, triggerHaptic = true)
                    }
                },
                onStepDelta = { delta ->
                    scope.launch { SonosController.adjustVolumeByDelta(context, delta) }
                },
                onSetPreset = { vol ->
                    scope.launch { SonosController.setExactVolume(context, vol, triggerHaptic = true) }
                },
                onToggleMute = {
                    scope.launch { SonosController.toggleMute(context) }
                },
                onToggleNight = {
                    scope.launch { SonosController.toggleNightMode(context) }
                },
                onToggleSpeech = {
                    scope.launch { SonosController.toggleSpeechEnhancement(context) }
                },
                onSwitchTvInput = {
                    scope.launch { SonosController.switchToTvAudio(context) }
                },
                onRefresh = {
                    scope.launch { SonosController.refreshState(context) }
                }
            )

            // 2. LOCK SCREEN SURFACES CARD (Widgets + Live Lock Card + Hardware Buttons + Overlay Preview)
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "🔒 Sperrbildschirm-Steuerung",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Kombiniere das echte Android-Widget (Android 16 / Samsung One UI / Startbildschirm) mit der universellen Sperrbildschirm-Leiste oder den Handy-Lautstärketasten.",
                        color = Color(0xFFB0BCD0),
                        fontSize = 12.sp
                    )

                    // 1-Tap Pin Widget Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val ok = SonosVolumeWidgetProvider.requestPinWidget(activity)
                                if (!ok) {
                                    Toast.makeText(
                                        activity,
                                        "Halte den Sperr- oder Startbildschirm gedrückt → Widgets → Sonos TV",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B))
                        ) {
                            Text(
                                "📌 4×2 Widget",
                                color = Color(0xFF111622),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }

                        FilledTonalButton(
                            onClick = {
                                val ok = SonosCompactLockWidgetProvider.requestPinWidget(activity)
                                if (!ok) {
                                    Toast.makeText(
                                        activity,
                                        "Über Sperrbildschirm / Widgets → Sonos TV Kompakt hinzufügen",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("📌 2×1 Kompakt", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }

                    HorizontalDivider(color = Color(0x22FFFFFF))

                    // Toggle 1: Universal Lock Screen Control Card
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Sperrbildschirm-Steuerleiste (Alle Androids)",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = "Zeigt lautlos [Stumm / −5 / − / + / +5 / Nacht / Slider] direkt auf dem Sperrbildschirm — ganz ohne Entsperren.",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = config.lockNotificationEnabled,
                            onCheckedChange = { enable ->
                                if (!config.isConfigured && enable) {
                                    Toast.makeText(activity, "Bitte zuerst unten deine Sonos-Box auswählen.", Toast.LENGTH_SHORT).show()
                                    return@Switch
                                }
                                if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !SonosLockNotificationManager.hasNotificationPermission(context)
                                ) {
                                    pendingEnableLockCard = true
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    SonosPreferences.saveConfig(context, config.copy(lockNotificationEnabled = enable))
                                    SonosSurfaceUpdater.refreshAllSurfaces(context)
                                }
                            }
                        )
                    }

                    // Toggle 2: Lock Screen Media / Now Bar & Physical Volume Rocker
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Handy-Lautstärketasten & Media / Now Bar",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = "Bindet die physischen Lautstärketasten am Handy + Android Lock-Screen Media-Player / Samsung Now Bar direkt an die Sonos-Box.",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = config.hardwareVolumeServiceEnabled,
                            onCheckedChange = { enable ->
                                if (!config.isConfigured && enable) {
                                    Toast.makeText(activity, "Bitte zuerst unten deine Sonos-Box auswählen.", Toast.LENGTH_SHORT).show()
                                    return@Switch
                                }
                                if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !SonosLockNotificationManager.hasNotificationPermission(context)
                                ) {
                                    pendingEnableMediaRocker = true
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    SonosPreferences.saveConfig(context, config.copy(hardwareVolumeServiceEnabled = enable))
                                    SonosSurfaceUpdater.refreshAllSurfaces(context)
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                activity.startActivity(Intent(activity, LockScreenOverlayActivity::class.java))
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("🎛️ Lock-Overlay testen", fontSize = 12.sp)
                        }

                        TextButton(
                            onClick = { showLockGuide = !showLockGuide }
                        ) {
                            Text(
                                if (showLockGuide) "Hilfe ausblenden" else "Anleitung (Pixel / Samsung)",
                                color = Color(0xFF38BDF8),
                                fontSize = 12.sp
                            )
                        }
                    }

                    AnimatedVisibility(visible = showLockGuide) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF0E1420),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "• Pixel / Android 16: Einstellungen → Display & Touch → Sperrbildschirm → „Widgets auf dem Sperrbildschirm“ aktivieren → auf Sperrbildschirm nach links wischen → „Sonos TV“ hinzufügen.",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp
                                )
                                Text(
                                    "• Samsung One UI 7 / 8: Sperrbildschirm gedrückt halten → „Widgets“ unter der Uhr → „Sonos TV Kompakt“ wählen, ODER oben den Schalter „Media / Now Bar“ für die Samsung Now Bar am unteren Rand aktivieren.",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp
                                )
                                Text(
                                    "• Jedes Android (8–16): Schalter „Sperrbildschirm-Steuerleiste“ aktivieren oder die Schnelleinstellungen-Kachel „Sonos TV“ oben ins Quick-Settings-Menü ziehen.",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }

            // 3. SONOS SPEAKER DISCOVERY & MANUAL IP CARD
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "📡 Sonos TV-Box im WLAN",
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (config.isConfigured) {
                                    "Aktiv: ${config.displayTitle} (${config.modelName.ifBlank { "Sonos" }} · ${config.speakerIp})"
                                } else {
                                    "Noch kein Lautsprecher ausgewählt"
                                },
                                color = if (config.isConfigured) Color(0xFF34D399) else Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                        }

                        Button(
                            onClick = {
                                scope.launch {
                                    isScanning = true
                                    scanStatusText = "Scanne WLAN (SSDP + Port 1400)..."
                                    val found = SonosDiscovery.discoverSpeakers(context)
                                    discoveredSpeakers = found
                                    isScanning = false
                                    scanStatusText = if (found.isEmpty()) {
                                        "Keine Sonos-Box gefunden. Ist das Handy im Heim-WLAN?"
                                    } else {
                                        "${found.size} Sonos-Raum/Räume im WLAN gefunden:"
                                    }
                                    if (!SonosPreferences.getConfig(context).isConfigured) {
                                        val autoTv = found.firstOrNull { it.isTvSoundbar } ?: found.singleOrNull()
                                        if (autoTv != null) {
                                            SonosController.selectSpeaker(context, autoTv)
                                            manualIpInput = autoTv.ip
                                            SonosController.refreshState(context)
                                        }
                                    }
                                }
                            },
                            enabled = !isScanning,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                        ) {
                            if (isScanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("WLAN Scan", color = Color.White, fontSize = 13.sp)
                        }
                    }

                    if (!scanStatusText.isNullOrBlank()) {
                        Text(
                            text = scanStatusText.orEmpty(),
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp
                        )
                    }

                    for (speaker in discoveredSpeakers) {
                        val isSelected = config.speakerIp == speaker.ip ||
                            (config.speakerUuid.isNotBlank() && config.speakerUuid == speaker.uuid)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) Color(0xFFF59E0B) else Color(0x22FFFFFF),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    SonosController.selectSpeaker(context, speaker)
                                    manualIpInput = speaker.ip
                                    scope.launch { SonosController.refreshState(context) }
                                },
                            color = if (isSelected) Color(0x26F59E0B) else Color(0xFF0E1420)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = speaker.roomName,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        if (speaker.isTvSoundbar) {
                                            Spacer(Modifier.width(8.dp))
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = Color(0x33F59E0B)
                                            ) {
                                                Text(
                                                    text = "📺 TV-Soundbar",
                                                    color = Color(0xFFFCD34D),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "${speaker.modelName} · ${speaker.ip}" +
                                            if (speaker.groupMemberCount > 1) " · Gruppe (${speaker.groupMemberCount})" else "",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }

                                Text(
                                    text = if (isSelected) "Aktiv ✓" else "Wählen",
                                    color = if (isSelected) Color(0xFFF59E0B) else Color(0xFF38BDF8),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }

                    TextButton(
                        onClick = { showManualIp = !showManualIp },
                        modifier = Modifier.align(Alignment.Start)
                    ) {
                        Text(
                            text = if (showManualIp) "Manuelle IP-Eingabe ausblenden" else "IP-Adresse manuell eingeben (z.B. 192.168.178.45)",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp
                        )
                    }

                    AnimatedVisibility(visible = showManualIp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = manualIpInput,
                                onValueChange = { manualIpInput = it },
                                label = { Text("Sonos IPv4-Adresse") },
                                placeholder = { Text("192.168.178.45") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        isProbingManualIp = true
                                        val probed = SonosDiscovery.probeSingleIp(manualIpInput)
                                        isProbingManualIp = false
                                        if (probed != null) {
                                            SonosController.selectSpeaker(context, probed)
                                            SonosController.refreshState(context)
                                            Toast.makeText(
                                                activity,
                                                "Verbunden mit ${probed.roomName} (${probed.modelName})",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            val clean = SonosDiscovery.sanitizeIpInput(manualIpInput)
                                            if (clean.length >= 7) {
                                                // Save anyway in case speaker is temporarily asleep or user enters IP ahead of joining Wi-Fi
                                                SonosPreferences.saveConfig(
                                                    context,
                                                    config.copy(
                                                        speakerIp = clean,
                                                        coordinatorIp = clean,
                                                        roomName = config.roomName.ifBlank { "Sonos TV" }
                                                    )
                                                )
                                                SonosSurfaceUpdater.refreshAllSurfaces(context)
                                                Toast.makeText(
                                                    activity,
                                                    "IP $clean gespeichert (Box antwortete aktuell nicht auf Port 1400).",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                },
                                enabled = !isProbingManualIp && manualIpInput.isNotBlank(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isProbingManualIp) "..." else "Verbinden")
                            }
                        }
                    }
                }
            }

            // 4. VOLUME STEP, SAFETY LIMIT & GROUP SETTINGS CARD
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "⚙️ Regler-Verhalten & Schutzlimit",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )

                    // Safety Max Volume Limit
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Maximales Lautstärke-Schutzlimit",
                                color = Color(0xFFE2E8F0),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.mediumWeight()
                            )
                            Text(
                                text = "${config.maxVolumeLimit}%",
                                color = Color(0xFFF59E0B),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        Slider(
                            value = config.maxVolumeLimit.toFloat(),
                            onValueChange = { v ->
                                SonosPreferences.saveConfig(
                                    context,
                                    config.copy(maxVolumeLimit = v.roundToInt().coerceIn(25, 100)),
                                    syncToCloud = false
                                )
                            },
                            onValueChangeFinished = {
                                SonosPreferences.saveConfig(context, SonosPreferences.getConfig(context))
                                SonosSurfaceUpdater.refreshAllSurfaces(context)
                            },
                            valueRange = 25f..100f
                        )
                    }

                    // Small Step Size Chips
                    Text(
                        text = "Feinschritt für [ − / + ] auf dem Sperrbildschirm:",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (step in listOf(1, 2, 3, 5)) {
                            FilterChip(
                                selected = config.stepSmall == step,
                                onClick = {
                                    SonosPreferences.saveConfig(context, config.copy(stepSmall = step))
                                    SonosSurfaceUpdater.refreshAllSurfaces(context)
                                },
                                label = { Text("±$step%") }
                            )
                        }
                    }

                    // Large Step Size Chips
                    Text(
                        text = "Schnellschritt für [ −${config.stepLarge} / +${config.stepLarge} ]:",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (step in listOf(4, 5, 8, 10)) {
                            FilterChip(
                                selected = config.stepLarge == step,
                                onClick = {
                                    SonosPreferences.saveConfig(context, config.copy(stepLarge = step))
                                    SonosSurfaceUpdater.refreshAllSurfaces(context)
                                },
                                label = { Text("±$step%") }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Ganze Sonos-Gruppe mitregeln",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Regelt proportional alle mit dem TV gruppierten Räume (Surrounds & Sub werden ohnehin automatisch mitgeregelt).",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = config.useGroupVolume,
                            onCheckedChange = { useGroup ->
                                SonosPreferences.saveConfig(context, config.copy(useGroupVolume = useGroup))
                                SonosSurfaceUpdater.refreshAllSurfaces(context)
                                scope.launch { SonosController.refreshState(context) }
                            }
                        )
                    }
                }
            }

            // 5. 1-TAP IN-APP OTA UPDATER & CLOUD DIAGNOSTICS CARD
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "🚀 1-Tap OTA-Update & Cloud-Backup",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    isCheckingOta = true
                                    otaError = null
                                    try {
                                        val info = OtaUpdateManager.fetchReleaseInfo(
                                            githubRepo = BuildConfig.GITHUB_REPO,
                                            releaseTag = BuildConfig.OTA_RELEASE_TAG,
                                            currentVersionCode = BuildConfig.VERSION_CODE
                                        )
                                        otaInfo = info
                                    } catch (t: Throwable) {
                                        otaError = t.message
                                    } finally {
                                        isCheckingOta = false
                                    }
                                }
                            },
                            enabled = !isCheckingOta && !isDownloadingOta,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (isCheckingOta) "Prüfe GitHub..." else "🔄 Auf neues Build prüfen", fontSize = 12.sp)
                        }

                        if (currentUser == null) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isSigningIn = true
                                        val res = GoogleAuthHelper.signInWithGoogle(activity)
                                        isSigningIn = false
                                        res.onFailure { err ->
                                            Toast.makeText(activity, err.message ?: "Login fehlgeschlagen", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                enabled = !isSigningIn,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isSigningIn) "..." else "☁️ Google-Sync", fontSize = 12.sp)
                            }
                        } else {
                            TextButton(onClick = { GoogleAuthHelper.signOut() }) {
                                Text("Logout", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            }
                        }
                    }

                    otaInfo?.let { info ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF0E1420),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (info.isUpdateAvailable) {
                                        "✨ Neues Build verfügbar: ${info.releaseTitle}"
                                    } else {
                                        "✓ Aktuellstes Build installiert (${info.releaseTitle})"
                                    },
                                    color = if (info.isUpdateAvailable) Color(0xFF34D399) else Color(0xFFCBD5E1),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                if (info.releaseNotes.isNotBlank()) {
                                    Text(text = info.releaseNotes, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                                if (isDownloadingOta) {
                                    LinearProgressIndicator(
                                        progress = { otaDownloadPct / 100f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (info.isUpdateAvailable) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                isDownloadingOta = true
                                                otaDownloadPct = 0
                                                try {
                                                    val file = OtaUpdateManager.downloadApk(
                                                        context = context,
                                                        downloadUrl = info.apkDownloadUrl,
                                                        onProgressPercent = { otaDownloadPct = it }
                                                    )
                                                    when (val installRes = OtaUpdateManager.triggerApkInstall(activity, file)) {
                                                        is InstallAttemptResult.NeedsInstallPermission -> {
                                                            pendingApkToInstall = file
                                                            Toast.makeText(
                                                                activity,
                                                                "Bitte Quelle einmalig erlauben — Installation startet danach automatisch.",
                                                                Toast.LENGTH_LONG
                                                            ).show()
                                                        }
                                                        is InstallAttemptResult.Failed -> {
                                                            otaError = installRes.reason
                                                        }
                                                        InstallAttemptResult.InstallerLaunched -> Unit
                                                    }
                                                } catch (t: Throwable) {
                                                    otaError = t.message
                                                } finally {
                                                    isDownloadingOta = false
                                                }
                                            }
                                        },
                                        enabled = !isDownloadingOta,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
                                    ) {
                                        Text("🚀 Neues Build jetzt installieren", color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    if (!otaError.isNullOrBlank()) {
                        Text(text = "OTA-Hinweis: $otaError", color = Color(0xFFF87171), fontSize = 11.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$cloudStatus (${if (currentUser != null) "$cloudSyncedCount Logs" else "Offline-Modus"})",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showDebugConsole = !showDebugConsole }) {
                            Text(
                                if (showDebugConsole) "Logs schließen" else "Diagnose (${debugLogs.size})",
                                fontSize = 11.sp,
                                color = Color(0xFF38BDF8)
                            )
                        }
                    }

                    AnimatedVisibility(visible = showDebugConsole) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(
                                            ClipData.newPlainText("SonosLogs", RemoteDebugLogger.formatLogsForClipboard())
                                        )
                                        Toast.makeText(activity, "Logs kopiert", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("📋 Kopieren", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { RemoteDebugLogger.sendTelemetryPing("Sonos TV Test") }
                                ) {
                                    Text("📡 Cloud-Ping", fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = { scope.launch { RemoteDebugLogger.clearCloudAndLocalLogs() } }
                                ) {
                                    Text("Leeren", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF090D16),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    for (entry in debugLogs.take(15)) {
                                        Text(
                                            text = "[${entry.timestampLabel}] ${entry.tag}: ${entry.message}",
                                            color = when (entry.level) {
                                                LogLevel.ERROR, LogLevel.CRASH -> Color(0xFFF87171)
                                                LogLevel.WARN -> Color(0xFFFBBF24)
                                                LogLevel.INFO -> Color(0xFF94A3B8)
                                            },
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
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

private fun FontWeight.Companion.mediumWeight(): FontWeight = FontWeight.Medium

@Composable
private fun HeroSonosVolumeCard(
    config: SonosConfig,
    state: de.cekay.sonostvwidget.sonos.SonosLiveState,
    sliderValue: Float,
    onSliderDrag: (Float) -> Unit,
    onSliderFinish: () -> Unit,
    onStepDelta: (Int) -> Unit,
    onSetPreset: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleNight: () -> Unit,
    onToggleSpeech: () -> Unit,
    onSwitchTvInput: () -> Unit,
    onRefresh: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF1A2338), Color(0xFF111726))
                ),
                shape = RoundedCornerShape(26.dp)
            )
            .border(1.dp, Color(0x33F59E0B), RoundedCornerShape(26.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !config.isConfigured -> Color(0xFF64748B)
                                        state.reachable -> Color(0xFF34D399)
                                        else -> Color(0xFFF59E0B)
                                    }
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = config.displayTitle,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = when {
                            !config.isConfigured -> "Wähle unten deine Sonos TV-Box im WLAN"
                            state.isMuted -> "🔇 Stummgeschaltet · ${config.modelName.ifBlank { config.speakerIp }}"
                            state.reachable -> "${state.transportLabel} · ${config.modelName.ifBlank { config.speakerIp }}"
                            else -> state.lastError ?: "Verbinde mit ${config.speakerIp}..."
                        },
                        color = Color(0xFFB8C4D9),
                        fontSize = 12.sp
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = if (!config.isConfigured) "--%" else if (state.isMuted) "MUTE" else "${sliderValue.roundToInt()}%",
                        color = if (state.isMuted) Color(0xFFEF4444) else Color(0xFFF59E0B),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    TextButton(onClick = onRefresh) {
                        Text("↻ Sync", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                }
            }

            val maxCap = config.maxVolumeLimit.coerceIn(10, 100)
            Slider(
                value = sliderValue.coerceIn(0f, maxCap.toFloat()),
                onValueChange = onSliderDrag,
                onValueChangeFinished = onSliderFinish,
                enabled = config.isConfigured,
                valueRange = 0f..maxCap.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFF59E0B),
                    activeTrackColor = Color(0xFFF59E0B),
                    inactiveTrackColor = Color(0x33FFFFFF)
                )
            )

            // 5 Volume Step Controls matching the Lock Screen Widget 1:1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onToggleMute,
                    enabled = config.isConfigured,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (state.isMuted) Color(0xFF991B1B) else Color(0xFF233047),
                        contentColor = Color.White
                    )
                ) {
                    Text(if (state.isMuted) "🔊" else "🔇", fontSize = 18.sp)
                }

                FilledTonalButton(
                    onClick = { onStepDelta(-config.stepLarge) },
                    enabled = config.isConfigured,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF233047),
                        contentColor = Color.White
                    )
                ) {
                    Text("−${config.stepLarge}", fontWeight = FontWeight.Bold)
                }

                FilledTonalButton(
                    onClick = { onStepDelta(-config.stepSmall) },
                    enabled = config.isConfigured,
                    modifier = Modifier.weight(1.25f).height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF2D3C59),
                        contentColor = Color.White
                    )
                ) {
                    Text("−", fontWeight = FontWeight.ExtraBold, fontSize = 23.sp)
                }

                Button(
                    onClick = { onStepDelta(+config.stepSmall) },
                    enabled = config.isConfigured,
                    modifier = Modifier.weight(1.25f).height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF59E0B),
                        contentColor = Color(0xFF111622)
                    )
                ) {
                    Text("+", fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                }

                FilledTonalButton(
                    onClick = { onStepDelta(+config.stepLarge) },
                    enabled = config.isConfigured,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF233047),
                        contentColor = Color.White
                    )
                ) {
                    Text("+${config.stepLarge}", fontWeight = FontWeight.Bold)
                }
            }

            // 4 Quick Presets
            val presets = listOf(
                "Flüstern" to config.preset1,
                "Abend" to config.preset2,
                "Normal" to config.preset3,
                "Kino" to config.preset4
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for ((label, vol) in presets) {
                    val isSelected = config.isConfigured && !state.isMuted && state.volume == vol
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = config.isConfigured) { onSetPreset(vol) },
                        color = if (isSelected) Color(0x3AF59E0B) else Color(0xFF182235)
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "$vol%",
                                color = if (isSelected) Color(0xFFF59E0B) else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(text = label, color = Color(0xFF94A3B8), fontSize = 10.sp)
                        }
                    }
                }
            }

            // TV Soundbar Specials
            if (config.isTvSoundbar) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onToggleNight,
                        enabled = config.isConfigured,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (state.nightMode == true) Color(0x3338BDF8) else Color.Transparent,
                            contentColor = if (state.nightMode == true) Color(0xFF7DD3FC) else Color(0xFFCBD5E1)
                        )
                    ) {
                        Text("🌙 Nacht", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onToggleSpeech,
                        enabled = config.isConfigured,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (state.speechEnhance == true) Color(0x3334D399) else Color.Transparent,
                            contentColor = if (state.speechEnhance == true) Color(0xFF6EE7B7) else Color(0xFFCBD5E1)
                        )
                    ) {
                        Text("🗣️ Sprache", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onSwitchTvInput,
                        enabled = config.isConfigured,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (state.isTvInputActive) Color(0x33F59E0B) else Color.Transparent,
                            contentColor = if (state.isTvInputActive) Color(0xFFFCD34D) else Color(0xFFCBD5E1)
                        )
                    ) {
                        Text("📺 TV-Ton", fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
