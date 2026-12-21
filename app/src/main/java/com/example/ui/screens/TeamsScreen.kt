package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AttendanceStatus
import com.example.model.Convocatoria
import com.example.model.ConvocatoriaStatus
import com.example.model.MatchAttendee
import com.example.model.TeamSlot
import com.example.ui.components.OverallBadge
import com.example.ui.components.PlayerAvatar
import com.example.ui.components.PositionBadge
import com.example.ui.components.TacticalPitchCanvas
import com.example.ui.theme.PitchEmerald
import com.example.ui.theme.TeamBlue
import com.example.ui.theme.TeamCoral
import kotlin.math.roundToInt

@Composable
fun TeamsScreen(
    convocatoria: Convocatoria?,
    attendees: List<MatchAttendee>,
    isBusy: Boolean,
    contentPadding: PaddingValues,
    onGenerateTeams: (Convocatoria, List<MatchAttendee>, Boolean) -> Unit,
    onMarkCompleted: (String) -> Unit,
    onGoToConvocatoria: () -> Unit,
) {
    val context = LocalContext.current
    var balanceByRating by remember { mutableStateOf(false) }

    val confirmedCount = remember(attendees) {
        attendees.count { AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED }
    }
    val attendeeMap = remember(attendees) {
        attendees.associateBy { it.id }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter
    ) {
        if (convocatoria == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Crea o selecciona una convocatoria primero para ver los equipos.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Box
        }

        val hasTeams = convocatoria.teamA.isNotEmpty() || convocatoria.teamB.isNotEmpty()
        val isCompleted = ConvocatoriaStatus.fromRaw(convocatoria.status) == ConvocatoriaStatus.COMPLETED
        val minRequired = convocatoria.minPlayers.toInt().coerceAtLeast(2)

        if (!hasTeams) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 580.dp)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.SportsSoccer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Todavía no hay equipos sorteados",
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Confirmados actuales: $confirmedCount / $minRequired. Cuando lleguéis a $minRequired (sumando suplentes manuales si faltan), sorteamos los dos equipos.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(20.dp))
                if (confirmedCount >= minRequired && !isCompleted) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Equilibrar por media", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = balanceByRating,
                            onCheckedChange = { balanceByRating = it },
                            enabled = !isBusy
                        )
                    }
                    Button(
                        onClick = { onGenerateTeams(convocatoria, attendees, balanceByRating) },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("teams_tab_generate_button")
                    ) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Sortear equipos ahora")
                    }
                } else {
                    OutlinedButton(
                        onClick = onGoToConvocatoria,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Text("Ir a la convocatoria")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Alineación · ${convocatoria.title}",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "${convocatoria.teamA.size} vs ${convocatoria.teamB.size} · * posición comodín",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    TacticalPitchCanvas(
                        teamA = convocatoria.teamA,
                        teamB = convocatoria.teamB
                    )
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!isCompleted && confirmedCount >= minRequired) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Equilibrar por media al re-sortear", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = balanceByRating,
                                    onCheckedChange = { balanceByRating = it },
                                    enabled = !isBusy
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!isCompleted && confirmedCount >= minRequired) {
                                OutlinedButton(
                                    onClick = { onGenerateTeams(convocatoria, attendees, balanceByRating) },
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("reroll_teams_button")
                                ) {
                                    Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Re-sortear")
                                }
                            }
                            Button(
                                onClick = {
                                    val text = buildShareText(convocatoria)
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Compartir equipos"))
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("share_teams_button")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Compartir")
                            }
                        }
                    }
                }

                item {
                    TeamRosterCard(
                        title = "Equipo Azul (${convocatoria.teamA.size})",
                        teamColor = TeamBlue,
                        slots = convocatoria.teamA,
                        attendeeMap = attendeeMap
                    )
                }

                item {
                    TeamRosterCard(
                        title = "Equipo Naranja (${convocatoria.teamB.size})",
                        teamColor = TeamCoral,
                        slots = convocatoria.teamB,
                        attendeeMap = attendeeMap
                    )
                }

                if (!isCompleted) {
                    item {
                        OutlinedButton(
                            onClick = { onMarkCompleted(convocatoria.id) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("complete_match_button")
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Cerrar partido como jugado")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamRosterCard(
    title: String,
    teamColor: Color,
    slots: List<TeamSlot>,
    attendeeMap: Map<String, MatchAttendee>,
) {
    val avgOverall = if (slots.isNotEmpty()) slots.map { it.overall }.average().roundToInt() else 0

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(teamColor)
                    )
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Media", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OverallBadge(overall = avgOverall)
                }
            }
            slots.forEach { slot ->
                val att = attendeeMap[slot.playerId]
                val isSecondaryMatch = slot.naturalPosition &&
                    slot.preferredPositions.getOrNull(1).equals(slot.assignedPosition, ignoreCase = true)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        PlayerAvatar(
                            displayName = slot.displayName,
                            avatarBase64 = att?.avatarBase64.orEmpty(),
                            photoUrl = att?.photoUrl.orEmpty(),
                            size = 32.dp,
                            containerColor = teamColor.copy(alpha = 0.2f),
                            contentColor = teamColor
                        )
                        PositionBadge(code = slot.assignedPosition, natural = slot.naturalPosition)
                        Text(
                            text = if (isSecondaryMatch) "${slot.displayName} (2ª)" else slot.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OverallBadge(overall = slot.overall)
                        if (slot.guest) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "Sup.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun buildShareText(convocatoria: Convocatoria): String {
    val avgA = if (convocatoria.teamA.isNotEmpty()) convocatoria.teamA.map { it.overall }.average().roundToInt() else 0
    val avgB = if (convocatoria.teamB.isNotEmpty()) convocatoria.teamB.map { it.overall }.average().roundToInt() else 0
    val teamAText = convocatoria.teamA.joinToString("\n") {
        "• [${it.assignedPosition}] ${it.displayName} (${it.overall})${if (it.guest) " · Suplente" else ""}"
    }
    val teamBText = convocatoria.teamB.joinToString("\n") {
        "• [${it.assignedPosition}] ${it.displayName} (${it.overall})${if (it.guest) " · Suplente" else ""}"
    }
    return """
        ⚽ ${convocatoria.title}
        
        🔵 EQUIPO AZUL (Media $avgA):
        $teamAText
        
        🟠 EQUIPO ROJO (Media $avgB):
        $teamBText
    """.trimIndent()
}