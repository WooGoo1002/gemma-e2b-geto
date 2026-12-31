package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AlternativeSwipeCodec
import com.example.ui.theme.MonoMetricSmall

/**
 * Collapsible Material 3 panel that streams Gemma 4 E2B's live thinking channel tokens,
 * auto-collapses smoothly once the final answer starts arriving, and stays expandable anytime.
 */
@Composable
fun ThinkingDisclosureCard(
    thinkingText: String,
    isActivelyThinking: Boolean,
    fontSizeSp: Int = 14,
    modifier: Modifier = Modifier
) {
    val cleanThought = thinkingText.trim()
    if (cleanThought.isEmpty() && !isActivelyThinking) return

    val colorScheme = MaterialTheme.colorScheme
    var userPinnedState by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var expanded by rememberSaveable { mutableStateOf(isActivelyThinking) }

    // Auto-expand while thinking begins, auto-collapse once the answer arrives (unless user toggled it)
    LaunchedEffect(isActivelyThinking) {
        if (userPinnedState == null) {
            expanded = isActivelyThinking
        }
    }

    val estTokens = AlternativeSwipeCodec.estimateTokens(cleanThought).coerceAtLeast(1)
    val label = if (isActivelyThinking) {
        "Thinking… • ~$estTokens tok"
    } else {
        "Thought • ~$estTokens tok"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val next = !expanded
                        expanded = next
                        userPinnedState = next
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp) // >= 48dp touch height
                    .testTag("thinking_disclosure_toggle")
            ) {
                if (isActivelyThinking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = "Model reasoning",
                        modifier = Modifier.size(18.dp),
                        tint = colorScheme.primary
                    )
                }
                Text(
                    text = label,
                    style = MonoMetricSmall,
                    color = if (isActivelyThinking) colorScheme.primary else colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Hide thought process" else "Show thought process",
                    modifier = Modifier.size(18.dp),
                    tint = colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = expanded && cleanThought.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Text(
                        text = cleanThought,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = (fontSizeSp - 2).coerceIn(11, 16).sp,
                            lineHeight = ((fontSizeSp - 2).coerceIn(11, 16) * 1.44f).sp,
                            fontStyle = FontStyle.Italic
                        ),
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("thinking_disclosure_body")
                    )
                }
            }
        }
    }
}
