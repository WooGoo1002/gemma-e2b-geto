package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionDisabled
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.CallPhase
import com.example.engine.CallTarget
import com.example.engine.VoiceCallUiState
import com.example.model.ChatAttachment
import com.example.ui.theme.MonoMetricSmall
import com.example.util.AmbientColorExtractor
import java.io.File

/**
 * Full-screen Character.AI-style Call Mode overlay.
 * - Uses ambient color extracted dynamically from the character portrait (fallback: darkest M3 surface).
 * - Displays the character's portrait as caller image, or the Agnite RT logo for Temporary/AI Chat calls.
 * - Reactive audio rings, low-latency TTFA/CAP telemetry, live captions toggle, and >=48dp call deck.
 */
@Composable
fun CallModeScreen(
    state: VoiceCallUiState,
    showCaptions: Boolean,
    onToggleCaptions: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onOpenVoiceTuning: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onEndCall)

    val colorScheme = MaterialTheme.colorScheme
    val charTarget = state.target as? CallTarget.Character
    val avatarPath = charTarget?.avatarPath

    val ambient = remember(avatarPath) {
        AmbientColorExtractor.extractFromAvatarPath(avatarPath)
    }

    val avatarBitmap = remember(avatarPath) {
        if (!avatarPath.isNullOrBlank() && File(avatarPath).exists()) {
            runCatching { BitmapFactory.decodeFile(avatarPath)?.asImageBitmap() }.getOrNull()
        } else {
            null
        }
    }

    // Fallback to darkest Material UI theme color when character has no portrait (or in Temp Chat)
    val fallbackDarkest = colorScheme.surfaceContainerLowest
    val topColor = ambient?.topBackdrop ?: fallbackDarkest
    val midColor = ambient?.midBackdrop ?: fallbackDarkest
    val bottomColor = ambient?.bottomBackdrop ?: fallbackDarkest
    val accentColor = ambient?.accent ?: colorScheme.primary
    val ringGlowColor = ambient?.ringGlow ?: colorScheme.primary.copy(alpha = 0.65f)
    val onBackdrop = if (ambient != null) Color.White else colorScheme.onSurface
    val onBackdropMuted = if (ambient != null) Color.White.copy(alpha = 0.72f) else colorScheme.onSurfaceVariant

    val isPreparing = state.phase == CallPhase.PREPARING
    val energy = when (state.phase) {
        CallPhase.SPEAKING -> state.ttsSpeakingLevel
        CallPhase.LISTENING -> state.micLevel
        CallPhase.THINKING -> 0.42f
        CallPhase.PREPARING -> 0.24f
        else -> 0.08f
    }
    val smoothEnergy by animateFloatAsState(
        targetValue = energy,
        animationSpec = spring(stiffness = 220f, dampingRatio = 0.72f),
        label = "call_energy"
    )
    val infinite = rememberInfiniteTransition(label = "call_pulse")
    val breath by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state.phase == CallPhase.THINKING) 850 else 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "call_breath"
    )

    val callerTitle = when (val t = state.target) {
        is CallTarget.Character -> t.name
        CallTarget.TempChat -> "Agnite RT"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(topColor, midColor, bottomColor)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("call_mode_screen")
    ) {
        // Subtle ambient radial halo behind avatar
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.40f)
            val baseRadius = size.minDimension * 0.48f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringGlowColor.copy(alpha = (0.20f + smoothEnergy * 0.25f).coerceIn(0f, 0.55f)),
                        Color.Transparent
                    ),
                    center = center,
                    radius = baseRadius * (1.0f + smoothEnergy * 0.28f)
                ),
                center = center,
                radius = baseRadius * (1.0f + smoothEnergy * 0.28f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.Center)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Header: Mode Badge, Call Timer, Voice Telemetry
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = onBackdrop.copy(alpha = 0.12f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when (state.phase) {
                                        CallPhase.SPEAKING, CallPhase.LISTENING -> accentColor
                                        CallPhase.ERROR -> colorScheme.error
                                        else -> onBackdropMuted
                                    }
                                )
                        )
                        Text(
                            text = if (state.target is CallTarget.Character) "Voice Call" else "AI Call",
                            style = MaterialTheme.typography.labelMedium,
                            color = onBackdrop
                        )
                    }
                }

                Text(
                    text = if (isPreparing) "Loading" else ChatAttachment.formatDuration(state.elapsedMs),
                    style = MonoMetricSmall.copy(fontSize = 13.sp),
                    color = onBackdropMuted,
                    modifier = Modifier.testTag("call_timer_text")
                )

                IconButton(
                    onClick = onToggleCaptions,
                    modifier = Modifier.testTag("call_captions_toggle")
                ) {
                    Icon(
                        imageVector = if (showCaptions) Icons.Rounded.ClosedCaption else Icons.Rounded.ClosedCaptionDisabled,
                        contentDescription = if (showCaptions) "Hide captions" else "Show captions",
                        tint = onBackdrop
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Low-latency telemetry pill (TTFA / Cap / TPS)
            Surface(
                shape = CircleShape,
                color = onBackdrop.copy(alpha = 0.08f)
            ) {
                val ttfaText = state.lastTtfaMs?.let { "TTFA ${it}ms" }
                    ?: state.lastTtftMs?.let { "TTFT ${it}ms" }
                    ?: "Low-latency local"
                val capText = if (state.activeTokenCap > 0) " • Cap ${state.activeTokenCap}" else ""
                val tpsText = state.lastDecodeTps?.let { " • ${"%.1f".format(it)} t/s" }.orEmpty()
                Text(
                    text = "$ttfaText$capText$tpsText",
                    style = MonoMetricSmall,
                    color = onBackdropMuted,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Reactive Caller Avatar / Agnite RT Logo with Animated Rings
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(240.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val rOuter = size.minDimension * (0.40f + smoothEnergy * 0.09f) * breath
                    val rMid = size.minDimension * (0.35f + smoothEnergy * 0.05f)
                    drawCircle(
                        color = accentColor.copy(alpha = 0.18f + smoothEnergy * 0.20f),
                        radius = rOuter,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = accentColor.copy(alpha = 0.30f + smoothEnergy * 0.32f),
                        radius = rMid,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                if (isPreparing) {
                    CircularProgressIndicator(
                        color = accentColor,
                        trackColor = onBackdrop.copy(alpha = 0.14f),
                        strokeWidth = 3.5.dp,
                        modifier = Modifier
                            .size(182.dp)
                            .testTag("call_preparing_indicator")
                    )
                }

                val avatarScale = 1f + smoothEnergy * 0.045f
                Surface(
                    shape = CircleShape,
                    color = if (charTarget == null) Color(0xFF0E1418) else onBackdrop.copy(alpha = 0.12f),
                    border = BorderStroke(
                        width = 2.5.dp,
                        color = if (state.phase == CallPhase.SPEAKING || state.phase == CallPhase.LISTENING) {
                            accentColor
                        } else {
                            onBackdrop.copy(alpha = 0.22f)
                        }
                    ),
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .size(156.dp)
                        .scale(avatarScale)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        when {
                            charTarget == null -> {
                                // Temporary / AI Chat shows the Agnite RT logo as caller image
                                Image(
                                    painter = painterResource(R.drawable.ic_launcher_agnite_fg),
                                    contentDescription = "Agnite RT logo",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .size(134.dp)
                                        .testTag("call_agnite_logo")
                                )
                            }
                            avatarBitmap != null -> {
                                Image(
                                    bitmap = avatarBitmap,
                                    contentDescription = "$callerTitle portrait",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .testTag("call_character_avatar")
                                )
                            }
                            else -> {
                                val initials = charTarget.name.trim()
                                    .split(Regex("\\s+"))
                                    .filter { it.isNotEmpty() }
                                    .take(2)
                                    .joinToString("") { it.first().uppercaseChar().toString() }
                                    .ifEmpty { "C" }
                                Text(
                                    text = initials,
                                    style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = onBackdrop,
                                    modifier = Modifier.testTag("call_character_initials")
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Caller Name & Live Phase Indicator
            Text(
                text = callerTitle,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                color = onBackdrop,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("call_caller_name")
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isPreparing) {
                    CircularProgressIndicator(
                        color = accentColor,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (state.phase == CallPhase.ERROR) colorScheme.error else accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = state.errorMessage
                        ?: if (isPreparing) (state.preparingStatus ?: state.phase.label) else state.phase.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.phase == CallPhase.ERROR) colorScheme.error else onBackdropMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("call_preparing_status")
                )
            }
            if (isPreparing) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Warming engine & memory before opening the mic",
                    style = MaterialTheme.typography.labelSmall,
                    color = onBackdropMuted.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (state.isUsingNeuralVoice) {
                    "✦ ${state.activeEngineLabel} • ${"%.2f".format(state.voiceSettings.safeRate)}x"
                } else {
                    "${state.activeEngineLabel} • ${"%.2f".format(state.voiceSettings.safeRate)}x"
                },
                style = MonoMetricSmall,
                color = if (state.isUsingNeuralVoice) accentColor.copy(alpha = 0.92f) else onBackdropMuted.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("call_engine_badge")
            )

            // Optional Live Captions Panel
            AnimatedVisibility(visible = showCaptions) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(onBackdrop.copy(alpha = 0.08f))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (state.userCaption.isNotBlank()) {
                        Text(
                            text = "You: ${state.userCaption}",
                            style = MaterialTheme.typography.bodySmall,
                            color = onBackdropMuted,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val aiLine = state.assistantCaption.ifBlank {
                        when (state.phase) {
                            CallPhase.LISTENING -> "Speak naturally — I'll respond live."
                            CallPhase.THINKING -> "Thinking…"
                            CallPhase.MUTED -> "Microphone muted."
                            else -> "Ready."
                        }
                    }
                    Text(
                        text = aiLine,
                        style = MaterialTheme.typography.bodyLarge,
                        color = onBackdrop,
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("call_caption_text")
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Bottom Call Control Deck (all touch targets >= 56dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallControlCircle(
                    icon = if (state.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    label = if (state.isMuted) "Unmute" else "Mute",
                    contentDescription = if (state.isMuted) "Unmute microphone" else "Mute microphone",
                    containerColor = if (state.isMuted) onBackdrop else onBackdrop.copy(alpha = if (isPreparing) 0.08f else 0.14f),
                    contentColor = if (state.isMuted) Color.Black else onBackdrop.copy(alpha = if (isPreparing) 0.40f else 1f),
                    labelColor = onBackdropMuted.copy(alpha = if (isPreparing) 0.45f else 1f),
                    enabled = !isPreparing,
                    onClick = onToggleMute,
                    tag = "call_mute_button"
                )

                CallControlCircle(
                    icon = Icons.Rounded.Stop,
                    label = "Interrupt",
                    contentDescription = "Interrupt response and listen",
                    containerColor = if (state.phase == CallPhase.SPEAKING || state.phase == CallPhase.THINKING) {
                        accentColor.copy(alpha = 0.28f)
                    } else {
                        onBackdrop.copy(alpha = if (isPreparing) 0.06f else 0.10f)
                    },
                    contentColor = onBackdrop.copy(alpha = if (isPreparing) 0.40f else 1f),
                    labelColor = onBackdropMuted.copy(alpha = if (isPreparing) 0.45f else 1f),
                    enabled = !isPreparing,
                    onClick = onInterrupt,
                    tag = "call_interrupt_button"
                )

                CallControlCircle(
                    icon = Icons.Rounded.Tune,
                    label = "Voice",
                    contentDescription = "Tune call voice",
                    containerColor = onBackdrop.copy(alpha = if (isPreparing) 0.08f else 0.14f),
                    contentColor = onBackdrop.copy(alpha = if (isPreparing) 0.55f else 1f),
                    labelColor = onBackdropMuted.copy(alpha = if (isPreparing) 0.55f else 1f),
                    enabled = !isPreparing,
                    onClick = onOpenVoiceTuning,
                    tag = "call_voice_button"
                )

                CallControlCircle(
                    icon = Icons.Rounded.CallEnd,
                    label = "End",
                    contentDescription = stringResource(R.string.cd_end_call),
                    containerColor = Color(0xFFD93025),
                    contentColor = Color.White,
                    labelColor = onBackdropMuted,
                    onClick = onEndCall,
                    tag = "call_end_button"
                )
            }
        }
    }
}

@Composable
private fun CallControlCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    containerColor: Color,
    contentColor: Color,
    labelColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
    tag: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = containerColor,
            modifier = Modifier
                .size(62.dp)
                .testTag(tag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = labelColor
        )
    }
}
