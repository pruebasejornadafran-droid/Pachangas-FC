package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.PlayerPosition
import com.example.model.TeamSlot
import com.example.ui.theme.FloodlightAmber
import com.example.ui.theme.MatchRed
import com.example.ui.theme.PitchEmerald
import com.example.ui.theme.PitchForest
import com.example.ui.theme.TeamBlue
import com.example.ui.theme.TeamCoral
import com.example.ui.theme.TurfLime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun positionColor(code: String): Color = when (PlayerPosition.fromCode(code)) {
    PlayerPosition.POR -> FloodlightAmber
    PlayerPosition.DEF -> TeamBlue
    PlayerPosition.MED -> PitchEmerald
    PlayerPosition.DEL -> MatchRed
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PositionSelectorChips(
    selected: Set<PlayerPosition>,
    onToggle: (PlayerPosition) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PlayerPosition.entries.forEach { pos ->
            val isSelected = pos in selected
            val accent = positionColor(pos.code)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isSelected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(14.dp))
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onToggle(pos) }
                    .testTag("position_chip_${pos.code.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                    )
                    Text(
                        text = "${pos.code} · ${pos.label}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun PositionBadge(
    code: String,
    natural: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val accent = positionColor(code)
    Surface(
        color = accent.copy(alpha = 0.16f),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = if (natural) code else "$code*",
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun AttendanceProgressBar(
    confirmedCount: Int,
    minRequired: Int,
    modifier: Modifier = Modifier,
) {
    val target = minRequired.coerceAtLeast(1)
    val progress by animateFloatAsState(
        targetValue = (confirmedCount.toFloat() / target.toFloat()).coerceIn(0f, 1f),
        label = "attendance_progress"
    )
    val ready = confirmedCount >= minRequired
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$confirmedCount / $minRequired confirmados",
                style = MaterialTheme.typography.titleSmall,
                color = if (ready) PitchEmerald else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (ready) "¡Mínimo alcanzado!" else "Faltan ${minRequired - confirmedCount}",
                style = MaterialTheme.typography.labelMedium,
                color = if (ready) PitchEmerald else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress },
            color = if (ready) TurfLime else PitchEmerald,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(50))
        )
    }
}

@Composable
fun TacticalPitchCanvas(
    teamA: List<TeamSlot>,
    teamB: List<TeamSlot>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(370.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(PitchForest)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stripeCount = 8
            val stripeHeight = size.height / stripeCount
            for (i in 0 until stripeCount) {
                drawRect(
                    color = if (i % 2 == 0) Color(0xFF104930) else Color(0xFF0D3D28),
                    topLeft = Offset(0f, i * stripeHeight),
                    size = Size(size.width, stripeHeight)
                )
            }
            val lineColor = Color.White.copy(alpha = 0.35f)
            val stroke = Stroke(width = 3f)
            val margin = 20f
            drawRect(
                color = lineColor,
                topLeft = Offset(margin, margin),
                size = Size(size.width - margin * 2, size.height - margin * 2),
                style = stroke
            )
            // Halfway line & center circle
            drawLine(
                color = lineColor,
                start = Offset(margin, size.height / 2f),
                end = Offset(size.width - margin, size.height / 2f),
                strokeWidth = 3f
            )
            drawCircle(
                color = lineColor,
                radius = size.minDimension * 0.13f,
                center = Offset(size.width / 2f, size.height / 2f),
                style = stroke
            )
            // Top & bottom penalty boxes
            val boxW = size.width * 0.48f
            val boxH = size.height * 0.14f
            drawRect(
                color = lineColor,
                topLeft = Offset((size.width - boxW) / 2f, margin),
                size = Size(boxW, boxH),
                style = stroke
            )
            drawRect(
                color = lineColor,
                topLeft = Offset((size.width - boxW) / 2f, size.height - margin - boxH),
                size = Size(boxW, boxH),
                style = stroke
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Team A (Top half)
            PitchTeamHalf(
                slots = teamA,
                teamColor = TeamBlue,
                reverseOrder = false
            )
            // Team B (Bottom half)
            PitchTeamHalf(
                slots = teamB,
                teamColor = TeamCoral,
                reverseOrder = true
            )
        }
    }
}

@Composable
private fun PitchTeamHalf(
    slots: List<TeamSlot>,
    teamColor: Color,
    reverseOrder: Boolean,
) {
    val lines = listOf("POR", "DEF", "MED", "DEL").let { if (reverseOrder) it.reversed() else it }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        lines.forEach { pos ->
            val linePlayers = slots.filter { it.assignedPosition == pos }
            if (linePlayers.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    linePlayers.forEach { player ->
                        PitchPlayerMarker(player = player, teamColor = teamColor)
                    }
                }
            }
        }
    }
}

@Composable
private fun PitchPlayerMarker(
    player: TeamSlot,
    teamColor: Color,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(68.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(teamColor)
                .border(1.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = player.assignedPosition.take(1),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Surface(
            color = Color.Black.copy(alpha = 0.65f),
            shape = RoundedCornerShape(6.dp)
        ) {
            Text(
                text = player.displayName.split(" ").first(),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
    }
}

fun nextMondayEpochMs(hour: Int = 20, minute: Int = 0): Long {
    val cal = Calendar.getInstance()
    val today = cal.get(Calendar.DAY_OF_WEEK)
    val daysUntilMonday = if (today == Calendar.MONDAY) 0 else ((Calendar.MONDAY - today + 7) % 7)
    cal.add(Calendar.DAY_OF_YEAR, daysUntilMonday)
    cal.set(Calendar.HOUR_OF_DAY, hour)
    cal.set(Calendar.MINUTE, minute)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    if (cal.timeInMillis < System.currentTimeMillis()) {
        cal.add(Calendar.WEEK_OF_YEAR, 1)
    }
    return cal.timeInMillis
}

fun formatMatchDate(epochMs: Long): String {
    if (epochMs <= 0L) return "Pachangas por definir"
    val formatter = SimpleDateFormat("EEEE d MMM · HH:mm", Locale("es", "ES"))
    val formatted = formatter.format(Date(epochMs))
    return formatted.replaceFirstChar { it.titlecase(Locale("es", "ES")) }
}
