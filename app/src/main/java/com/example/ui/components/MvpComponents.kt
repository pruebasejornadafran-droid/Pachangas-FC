package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.HowToVote
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.PachangasFcRepository
import com.example.model.AttendanceStatus
import com.example.model.Convocatoria
import com.example.model.MatchAttendee
import com.example.model.MvpRankingEntry
import com.example.ui.theme.PitchDeep
import com.example.ui.theme.PitchEmerald
import kotlinx.coroutines.delay

private val MvpGold = Color(0xFFF5C542)
private val MvpGoldDark = Color(0xFF3A2A00)

@Composable
fun MvpMatchCard(
    convocatoria: Convocatoria,
    attendees: List<MatchAttendee>,
    currentUserId: String,
    canForceClose: Boolean,
    isBusy: Boolean,
    onOpenVoteDialog: () -> Unit,
    onForceCloseVoting: () -> Unit,
) {
    var nowMs by remember(convocatoria.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(convocatoria.id, convocatoria.mvpVotingClosed) {
        while (!convocatoria.mvpVotingClosed) {
            nowMs = System.currentTimeMillis()
            delay(30_000L)
        }
    }

    val openAtMs = convocatoria.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_OPEN_DELAY_MS
    val closeAtMs = convocatoria.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_CLOSE_DELAY_MS

    val eligiblePlayers = remember(attendees) {
        attendees.filter {
            !it.guest &&
                it.userId.isNotBlank() &&
                AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED
        }
    }

    if (!convocatoria.mvpVotingClosed && nowMs < convocatoria.matchDateEpochMs) {
        return
    }

    val isEligibleVoter = eligiblePlayers.any { it.userId == currentUserId }
    val myVoteUid = convocatoria.mvpVotes[currentUserId]
    val myVoteName = remember(myVoteUid, eligiblePlayers, convocatoria.teamA, convocatoria.teamB) {
        if (myVoteUid.isNullOrBlank()) null
        else eligiblePlayers.firstOrNull { it.userId == myVoteUid }?.displayName
            ?: (convocatoria.teamA + convocatoria.teamB).firstOrNull { it.playerId == myVoteUid }?.displayName
            ?: "Jugador"
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MvpGold.copy(alpha = 0.55f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MvpGold.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EmojiEvents,
                        contentDescription = null,
                        tint = MvpGold,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (convocatoria.mvpVotingClosed) "MVP del partido" else "Votación MVP del día",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            convocatoria.mvpVotingClosed -> "Recuento cerrado · " + convocatoria.mvpVotes.size + " voto(s)"
                            nowMs < openAtMs -> {
                                val minsLeft = ((openAtMs - nowMs) / 60_000L).coerceAtLeast(1L)
                                "Se abre en " + minsLeft + " min (1 h tras el inicio del partido)"
                            }
                            nowMs < closeAtMs -> {
                                val minsLeft = ((closeAtMs - nowMs) / 60_000L).coerceAtLeast(1L)
                                "Abierta · " + convocatoria.mvpVotes.size + "/" + eligiblePlayers.size + " votos · cierra en " + minsLeft + " min"
                            }
                            else -> "Tiempo cumplido · cerrando recuento..."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            when {
                convocatoria.mvpVotingClosed -> {
                    if (convocatoria.mvpWinnerNames.isNotEmpty()) {
                        Surface(
                            color = MvpGold.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.EmojiEvents,
                                    contentDescription = null,
                                    tint = MvpGoldDark,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column {
                                    Text(
                                        text = if (convocatoria.mvpWinnerNames.size == 1) {
                                            "Ganador: " + convocatoria.mvpWinnerNames.first()
                                        } else {
                                            "Empate: " + convocatoria.mvpWinnerNames.joinToString(" y ")
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Sumado al ranking de MVPs de la temporada.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "La votación terminó sin votos registrados.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                nowMs < openAtMs -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Timer,
                            contentDescription = null,
                            tint = PitchEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Recibirás una notificación en cuanto se abra para votar entre los asistentes (sin suplentes).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> {
                    if (isEligibleVoter) {
                        if (myVoteUid == null) {
                            Button(
                                onClick = onOpenVoteDialog,
                                enabled = !isBusy && eligiblePlayers.isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MvpGold,
                                    contentColor = PitchDeep
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Rounded.HowToVote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Elegir MVP del partido", fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = PitchEmerald,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Tu voto: \$myVoteName",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenVoteDialog,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Cambiar")
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Solo los jugadores con cuenta confirmados en este partido pueden votar.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (canForceClose && convocatoria.mvpVotes.isNotEmpty()) {
                        TextButton(
                            onClick = onForceCloseVoting,
                            enabled = !isBusy,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Cerrar votación ahora")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MvpVotingDialog(
    convocatoria: Convocatoria,
    eligiblePlayers: List<MatchAttendee>,
    currentUserId: String,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirmVote: (String) -> Unit,
) {
    val candidates = remember(eligiblePlayers, currentUserId) {
        if (eligiblePlayers.size > 1) {
            eligiblePlayers.filter { it.userId != currentUserId }
        } else {
            eligiblePlayers
        }
    }
    var selectedUid by remember(convocatoria.id, convocatoria.mvpVotes[currentUserId]) {
        mutableStateOf(convocatoria.mvpVotes[currentUserId])
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.EmojiEvents, contentDescription = null, tint = MvpGold)
                Text("Votar MVP del día")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (eligiblePlayers.size > 1) {
                        "Elige al mejor del partido (solo jugadores con cuenta, sin suplentes ni autovoto)."
                    } else {
                        "Modo prueba: eres el único jugador confirmado con cuenta."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (candidates.isEmpty()) {
                    Text(
                        text = "No hay candidatos disponibles para votar.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        candidates.forEach { player ->
                            val isSelected = selectedUid == player.userId
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) {
                                    MvpGold.copy(alpha = 0.2f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { selectedUid = player.userId }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = { selectedUid = player.userId }
                                    )
                                    PlayerAvatar(
                                        displayName = player.displayName,
                                        avatarBase64 = player.avatarBase64,
                                        photoUrl = player.photoUrl,
                                        size = 36.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = player.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        player.preferredPositions.firstOrNull()?.let { pos ->
                                            PositionBadge(code = pos)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { selectedUid?.let(onConfirmVote) },
                enabled = !selectedUid.isNullOrBlank() && !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White)
            ) {
                Text("Enviar voto")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}

@Composable
fun MvpSeasonRankingCard(
    ranking: List<MvpRankingEntry>,
    currentUserId: String,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.EmojiEvents,
                    contentDescription = null,
                    tint = MvpGold,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Ranking de MVPs · Temporada",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (ranking.isEmpty()) {
                Text(
                    text = "Todavía no hay MVPs esta temporada. Una hora después de cada partido se abre la votación para empezar el pique.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                ranking.forEachIndexed { index, entry ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                    val medal = when (index) {
                        0 -> "🥇"
                        1 -> "🥈"
                        2 -> "🥉"
                        else -> "#\${index + 1}"
                    }
                    val isMe = entry.userId == currentUserId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = medal,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isMe) "\${entry.displayName} (Tú)" else entry.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (index == 0 || isMe) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = if (index == 0) MvpGold.copy(alpha = 0.25f) else MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = if (entry.mvpCount == 1) "1 MVP" else "\${entry.mvpCount} MVPs",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}