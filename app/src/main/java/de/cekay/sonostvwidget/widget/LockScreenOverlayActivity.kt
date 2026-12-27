package de.cekay.sonostvwidget.widget

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.cekay.sonostvwidget.MainActivity
import de.cekay.sonostvwidget.sonos.SonosController
import de.cekay.sonostvwidget.sonos.SonosPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Floating Lock Screen Volume & TV Soundbar Controller.
 * Appears directly over the Android Lock Screen without requiring PIN/biometric unlock
 * (`android:showWhenLocked="true"` + `setShowWhenLocked(true)`).
 */
class LockScreenOverlayActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableOverLockScreen()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFF59E0B),
                    secondary = Color(0xFF38BDF8),
                    surface = Color(0xFF131926),
                    background = Color.Transparent
                )
            ) {
                LockOverlaySheet(
                    onDismiss = { finish() },
                    onOpenFullApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                        )
                        finish()
                    }
                )
            }
        }
    }

    private fun enableOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
    }
}

@Composable
private fun LockOverlaySheet(
    onDismiss: () -> Unit,
    onOpenFullApp: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val config by SonosPreferences.configFlow.collectAsState()
    val state by SonosPreferences.liveStateFlow.collectAsState()

    var isDraggingSlider by remember { mutableStateOf(false) }
    var sliderValue by remember { mutableFloatStateOf(state.volume.toFloat()) }
    var throttleJob by remember { mutableStateOf<Job?>(null) }
    var lastDispatchedMs by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        if (config.isConfigured) {
            SonosController.refreshState(context)
        }
    }

    LaunchedEffect(state.volume, isDraggingSlider) {
        if (!isDraggingSlider) {
            sliderValue = state.volume.toFloat()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp)
                .navigationBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xF2121826)),
            elevation = CardDefaults.cardElevation(defaultElevation = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "📺 ${config.displayTitle}",
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (!config.isConfigured) {
                                "Noch keine Sonos-Box verbunden"
                            } else if (state.isMuted) {
                                "🔇 Ton stummgeschaltet"
                            } else if (state.reachable) {
                                state.transportLabel
                            } else {
                                state.lastError ?: "Prüfe WLAN-Verbindung..."
                            },
                            color = Color(0xFFB8C4D9),
                            fontSize = 12.sp
                        )
                    }

                    Text(
                        text = if (state.isMuted) "MUTE" else "${sliderValue.roundToInt()}%",
                        color = if (state.isMuted) Color(0xFFEF4444) else Color(0xFFF59E0B),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                if (!config.isConfigured) {
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onOpenFullApp,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B))
                    ) {
                        Text("Sonos TV im WLAN auswählen", color = Color(0xFF111622), fontWeight = FontWeight.Bold)
                    }
                } else {
                    Spacer(Modifier.height(12.dp))

                    val maxCap = config.maxVolumeLimit.coerceIn(10, 100)
                    Slider(
                        value = sliderValue.coerceIn(0f, maxCap.toFloat()),
                        onValueChange = { newVal ->
                            isDraggingSlider = true
                            sliderValue = newVal
                            val now = System.currentTimeMillis()
                            if (now - lastDispatchedMs >= 140L) {
                                lastDispatchedMs = now
                                val target = newVal.roundToInt()
                                throttleJob?.cancel()
                                throttleJob = scope.launch {
                                    SonosController.setExactVolume(context, target, triggerHaptic = false)
                                }
                            }
                        },
                        onValueChangeFinished = {
                            val finalVol = sliderValue.roundToInt()
                            isDraggingSlider = false
                            throttleJob?.cancel()
                            scope.launch {
                                SonosController.setExactVolume(context, finalVol, triggerHaptic = true)
                            }
                        },
                        valueRange = 0f..maxCap.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFF59E0B),
                            activeTrackColor = Color(0xFFF59E0B),
                            inactiveTrackColor = Color(0x33FFFFFF)
                        )
                    )

                    if (maxCap < 100) {
                        Text(
                            text = "Schutzlimit aktiv: max. $maxCap%",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    // Big tactile step buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { scope.launch { SonosController.toggleMute(context) } },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (state.isMuted) Color(0xFF991B1B) else Color(0xFF1E293B),
                                contentColor = Color.White
                            )
                        ) {
                            Text(if (state.isMuted) "🔊" else "🔇", fontSize = 18.sp)
                        }

                        FilledTonalButton(
                            onClick = {
                                scope.launch { SonosController.adjustVolumeByDelta(context, -config.stepLarge) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF1E293B),
                                contentColor = Color.White
                            )
                        ) {
                            Text("−${config.stepLarge}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }

                        FilledTonalButton(
                            onClick = {
                                scope.launch { SonosController.adjustVolumeByDelta(context, -config.stepSmall) }
                            },
                            modifier = Modifier
                                .weight(1.2f)
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF283548),
                                contentColor = Color.White
                            )
                        ) {
                            Text("−", fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                        }

                        Button(
                            onClick = {
                                scope.launch { SonosController.adjustVolumeByDelta(context, +config.stepSmall) }
                            },
                            modifier = Modifier
                                .weight(1.2f)
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFF59E0B),
                                contentColor = Color(0xFF111622)
                            )
                        ) {
                            Text("+", fontWeight = FontWeight.ExtraBold, fontSize = 23.sp)
                        }

                        FilledTonalButton(
                            onClick = {
                                scope.launch { SonosController.adjustVolumeByDelta(context, +config.stepLarge) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF1E293B),
                                contentColor = Color.White
                            )
                        ) {
                            Text("+${config.stepLarge}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }

                    Spacer(Modifier.height(12.dp))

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
                            val active = !state.isMuted && state.volume == vol
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        scope.launch {
                                            SonosController.setExactVolume(context, vol, triggerHaptic = true)
                                        }
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) Color(0x38F59E0B) else Color(0xFF1B2333)
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "$vol%",
                                        color = if (active) Color(0xFFF59E0B) else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = label,
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }

                    // TV Soundbar Special Controls (Night Mode, Speech Enhancement, Switch to TV)
                    if (config.isTvSoundbar) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { scope.launch { SonosController.toggleNightMode(context) } },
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
                                onClick = { scope.launch { SonosController.toggleSpeechEnhancement(context) } },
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
                                onClick = { scope.launch { SonosController.switchToTvAudio(context) } },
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

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onOpenFullApp) {
                        Text("App & Einstellungen", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onDismiss) {
                        Text("Schließen", color = Color(0xFFF59E0B), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
