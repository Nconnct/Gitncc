package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.SyncStatus
import com.example.ui.theme.MonoTextStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SyncStatusBadge(
    statusName: String,
    modifier: Modifier = Modifier,
) {
    val status = runCatching { SyncStatus.valueOf(statusName) }.getOrDefault(SyncStatus.IDLE)
    val (bg, fg, icon, label) = when (status) {
        SyncStatus.SUCCESS -> Quad(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Rounded.CheckCircle,
            "Synced",
        )
        SyncStatus.SYNCING -> Quad(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Rounded.Sync,
            "Syncing",
        )
        SyncStatus.CONFLICT -> Quad(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            Icons.Rounded.WarningAmber,
            "Conflict",
        )
        SyncStatus.ERROR -> Quad(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Rounded.ErrorOutline,
            "Error",
        )
        SyncStatus.IDLE -> Quad(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Rounded.Schedule,
            "Idle",
        )
    }

    val animatedBg by animateColorAsState(
        targetValue = bg,
        animationSpec = tween(220),
        label = "syncBadgeBg",
    )
    val animatedFg by animateColorAsState(
        targetValue = fg,
        animationSpec = tween(220),
        label = "syncBadgeFg",
    )
    val syncRotation = if (status == SyncStatus.SYNCING) {
        val transition = rememberInfiniteTransition(label = "syncSpin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "syncSpinAngle",
        ).value
    } else {
        0f
    }

    Surface(
        modifier = modifier.animateContentSize(
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        ),
        color = animatedBg,
        shape = RoundedCornerShape(999.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = animatedFg,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = syncRotation },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = animatedFg,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun BranchPill(
    branchName: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary),
            )
            Text(
                text = branchName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun UnifiedDiffViewer(
    diffText: String,
    modifier: Modifier = Modifier,
) {
    val lines = diffText.lines()
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            lines.take(300).forEach { line ->
                val (bgColor, textColor) = when {
                    line.startsWith("+") && !line.startsWith("+++") ->
                        Color(0xFF10B981).copy(alpha = 0.16f) to Color(0xFF34D399)
                    line.startsWith("-") && !line.startsWith("---") ->
                        Color(0xFFEF4444).copy(alpha = 0.16f) to Color(0xFFF87171)
                    line.startsWith("@@") ->
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f) to MaterialTheme.colorScheme.secondary
                    line.startsWith("diff ") || line.startsWith("+++") || line.startsWith("---") ->
                        Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
                    else ->
                        Color.Transparent to MaterialTheme.colorScheme.onSurface
                }
                Text(
                    text = line.ifEmpty { " " },
                    style = MonoTextStyle,
                    color = textColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bgColor)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            if (lines.size > 300) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "... (${lines.size - 300} more lines truncated for preview)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

fun formatRelativeTimestamp(timestampMs: Long): String {
    if (timestampMs <= 0L) return "Never"
    val diff = System.currentTimeMillis() - timestampMs
    return when {
        diff < 60_000L -> "Just now"
        diff < 3_600_000L -> "${diff / 60_000L}m ago"
        diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
        else -> SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
