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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.example.ui.components.PositionBadge
import com.example.ui.components.TacticalPitchCanvas
import com.example.ui.theme.PitchEmerald
import com.example.ui.theme.TeamBlue
import com.example.ui.theme.TeamCoral

@Composable
fun TeamsScreen(
    convocatoria: Convocatoria?,
    attendees: List<MatchAttendee>,
    isBusy: Boolean,
    contentPadding: PaddingValues,
    onGenerateTeams: (Convocatoria, List<MatchAttendee>) -> Unit,
    onMarkCompleted: (String) -> Unit,
    onGoToConvocatoria: () -> Unit,
) {
    val context = LocalContext.current
    val confirmedCount = remember(attendees) {
        attendees.count { AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED }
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
                    Button(
                        onClick = { onGenerateTeams(convocatoria, attendees) },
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!isCompleted && confirmedCount >= minRequired) {
                            OutlinedButton(
                                onClick = { onGenerateTeams(convocatoria, attendees) },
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

                item {
                    TeamRosterCard(
                        title = "Equipo Azul (${convocatoria.teamA.size})",
                        teamColor = TeamBlue,
                        slots = convocatoria.teamA
                    )
                }

                item {
                    TeamRosterCard(
                        title = "Equipo Naranja (${convocatoria.teamB.size})",
                        teamColor = TeamCoral,
                        slots = convocatoria.teamB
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
) {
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
            slots.forEach { slot ->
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
                        PositionBadge(code = slot.assignedPosition, natural = slot.naturalPosition)
                        Text(
                            text = slot.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (slot.guest) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Suplente",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildShareText(convocatoria: Convocatoria): String {
    val teamAText = convocatoria.teamA.joinToString("\n") {
        "• [${it.assignedPosition}] ${it.displayName}${if (it.guest) " (Suplente)" else ""}"
    }
    val teamBText = convocatoria.teamB.joinToString("\n") {
        "• [${it.assignedPosition}] ${it.displayName}${if (it.guest) " (Suplente)" else ""}"
    }
    return """
        ⚽ ${convocatoria.title}
        
        🔵 EQUIPO AZUL:
        $teamAText
        
        🟠 EQUIPO NARANJA:
        $teamBText
    """.trimIndent()
}
