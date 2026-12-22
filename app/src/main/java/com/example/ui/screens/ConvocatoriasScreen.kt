package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PersonAddAlt1
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PachangasFcRepository
import com.example.model.AttendanceStatus
import com.example.model.Convocatoria
import com.example.model.ConvocatoriaStatus
import com.example.model.FootballClub
import com.example.model.MatchAttendee
import com.example.model.MvpRankingEntry
import com.example.model.PlayerPosition
import com.example.model.PlayerProfile
import com.example.notifications.NotificationHelper
import com.example.ui.components.AttendanceProgressBar
import com.example.ui.components.DualPositionSelector
import com.example.ui.components.MvpMatchCard
import com.example.ui.components.MvpSeasonRankingCard
import com.example.ui.components.MvpVotingDialog
import com.example.ui.components.OverallBadge
import com.example.ui.components.PlayerAvatar
import com.example.ui.components.PositionBadge
import com.example.ui.components.formatMatchDate
import com.example.ui.components.nextMondayEpochMs
import com.example.ui.theme.MatchRed
import com.example.ui.theme.PitchDeep
import com.example.ui.theme.PitchEmerald
import com.example.ui.theme.TurfLimeBright
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Composable
fun ConvocatoriasScreen(
    currentUserId: String,
    profile: PlayerProfile,
    clubs: List<FootballClub>,
    convocatorias: List<Convocatoria>,
    selectedConvocatoria: Convocatoria?,
    attendees: List<MatchAttendee>,
    attendeesLoaded: Boolean,
    isAdmin: Boolean,
    mvpRanking: List<MvpRankingEntry>,
    openMvpDialogSignal: Boolean,
    isBusy: Boolean,
    contentPadding: PaddingValues,
    onConsumeOpenMvpSignal: () -> Unit,
    onSelectConvocatoria: (String) -> Unit,
    onCreateConvocatoria: (FootballClub, String, String, Long, Int) -> Unit,
    onConfirmAttendance: (Convocatoria, Boolean) -> Unit,
    onAddSubstitute: (Convocatoria, String, PlayerPosition, PlayerPosition?, Int) -> Unit,
    onRemoveAttendee: (String, String) -> Unit,
    onGenerateTeams: (Convocatoria, List<MatchAttendee>, Boolean) -> Unit,
    onVoteMvp: (Convocatoria, List<MatchAttendee>, String) -> Unit,
    onFinalizeMvp: (Convocatoria, List<MatchAttendee>, Boolean) -> Unit,
    onTriggerNotification: (Convocatoria) -> Unit,
) {
    val context = LocalContext.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showSubstituteDialog by remember { mutableStateOf(false) }
    var showMvpVoteDialog by remember { mutableStateOf(false) }
    var balanceByRating by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            selectedConvocatoria?.let { onTriggerNotification(it) }
        }
    }

    val activeClub = clubs.firstOrNull()
    val confirmedAttendees = remember(attendees) {
        attendees.filter { AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED }
    }
    val eligibleMvpPlayers = remember(confirmedAttendees) {
        confirmedAttendees.filter { !it.guest && it.userId.isNotBlank() }
    }
    val declinedAttendees = remember(attendees) {
        attendees.filter { AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.DECLINED }
    }
    val myAttendee = remember(attendees, currentUserId) {
        attendees.firstOrNull { !it.guest && it.userId == currentUserId }
    }

    LaunchedEffect(openMvpDialogSignal, selectedConvocatoria, attendeesLoaded, eligibleMvpPlayers) {
        if (openMvpDialogSignal && selectedConvocatoria != null && attendeesLoaded) {
            val isOpen = !selectedConvocatoria.mvpVotingClosed &&
                System.currentTimeMillis() >= selectedConvocatoria.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_OPEN_DELAY_MS
            val amEligible = eligibleMvpPlayers.any { it.userId == currentUserId }
            if (isOpen && amEligible) {
                showMvpVoteDialog = true
            }
            onConsumeOpenMvpSignal()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                if (activeClub != null) {
                    ClubBannerCard(
                        club = activeClub,
                        onShareCode = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "¡Apúntate al partido del lunes en Pachangas FC! Peña '${activeClub.name}' · Código: ${activeClub.inviteCode}"
                                )
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Compartir código"))
                        },
                        onCreateConvocatoria = { showCreateDialog = true }
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !NotificationHelper.hasNotificationPermission(context)
            ) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Activa las notificaciones",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    "Para recibir el aviso del partido de los lunes, votar al MVP y conocer al ganador.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )
                            }
                            TextButton(
                                onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                modifier = Modifier.testTag("enable_notifications_button")
                            ) {
                                Text("Activar")
                            }
                        }
                    }
                }
            }

            if (convocatorias.size > 1) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(convocatorias, key = { it.id }) { conv ->
                            val selected = conv.id == selectedConvocatoria?.id
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectConvocatoria(conv.id) },
                                label = { Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.height(48.dp)
                            )
                        }
                    }
                }
            }

            if (selectedConvocatoria == null) {
                item {
                    EmptyConvocatoriaCard(onCreateClick = { showCreateDialog = true })
                }
            } else {
                val convStatus = ConvocatoriaStatus.fromRaw(selectedConvocatoria.status)
                val isCompleted = convStatus == ConvocatoriaStatus.COMPLETED
                val minRequired = selectedConvocatoria.minPlayers.toInt().coerceAtLeast(2)
                val canGenerateTeams = confirmedAttendees.size >= minRequired && !isCompleted
                val canForceCloseMvp = isAdmin || selectedConvocatoria.ownerId == currentUserId

                item {
                    ConvocatoriaHeroCard(
                        convocatoria = selectedConvocatoria,
                        confirmedCount = confirmedAttendees.size,
                        minRequired = minRequired,
                        myStatus = myAttendee?.let { AttendanceStatus.fromRaw(it.attendanceStatus) },
                        isBusy = isBusy,
                        isCompleted = isCompleted,
                        onConfirm = { confirming -> onConfirmAttendance(selectedConvocatoria, confirming) },
                        onNotifyClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !NotificationHelper.hasNotificationPermission(context)
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                onTriggerNotification(selectedConvocatoria)
                            }
                        }
                    )
                }

                item {
                    MvpMatchCard(
                        convocatoria = selectedConvocatoria,
                        attendees = attendees,
                        currentUserId = currentUserId,
                        canForceClose = canForceCloseMvp,
                        isBusy = isBusy,
                        onOpenVoteDialog = { showMvpVoteDialog = true },
                        onForceCloseVoting = { onFinalizeMvp(selectedConvocatoria, attendees, true) }
                    )
                }

                item {
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (canGenerateTeams) {
                                    "¡Ya sois ${confirmedAttendees.size}! Listos para sortear equipos"
                                } else if (isCompleted) {
                                    "Partido finalizado"
                                } else {
                                    "Faltan ${minRequired - confirmedAttendees.size} para llegar a $minRequired"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (canGenerateTeams) {
                                    "Se priorizará la posición principal y se usará la secundaria como comodín."
                                } else {
                                    "Si algún colega viene sin descargar la app, añádelo manualmente con sus posiciones y media estimada."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Equilibrar por media", style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = if (balanceByRating) "Nivela las notas medias de ambos equipos."
                                        else "Solo aleatorio por posición principal y secundaria.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = balanceByRating,
                                    onCheckedChange = { balanceByRating = it },
                                    enabled = !isCompleted && !isBusy
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { showSubstituteDialog = true },
                                    enabled = !isCompleted && !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("add_substitute_button"),
                                        contentPadding = PaddingValues(horizontal = 8.dp)OutlinedButton(
                                    onClick = { showSubstituteDialog = true },
                                    enabled = !isCompleted && !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("add_substitute_button")
                                ) {
                                    Icon(Icons.Rounded.PersonAddAlt1, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Suplente", maxLines = 1)
                                }
                                Button(
                                    onClick = { onGenerateTeams(selectedConvocatoria, attendees, balanceByRating) },
                                    enabled = canGenerateTeams && !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PitchEmerald,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .weight(1.15f)
                                        .height(50.dp)
                                        .testTag("generate_teams_button")
                                ) {
                                    Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (convStatus == ConvocatoriaStatus.TEAMS_READY) "Re-sortear" else "Sortear equipos",
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Confirmados (${confirmedAttendees.size})",
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (!isCompleted) {
                            TextButton(
                                onClick = { showSubstituteDialog = true },
                                modifier = Modifier.testTag("header_add_substitute_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Añadir sin app")
                            }
                        }
                    }
                }

                if (confirmedAttendees.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Aún no hay jugadores confirmados. Pulsa '¡Voy a jugar!' para abrir la lista.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                    }
                } else {
                    items(confirmedAttendees, key = { it.id }) { attendee ->
                        AttendeeRowCard(
                            attendee = attendee,
                            isMe = !attendee.guest && attendee.userId == currentUserId,
                            canRemove = !isCompleted && (attendee.guest || attendee.userId == currentUserId),
                            onRemove = { onRemoveAttendee(selectedConvocatoria.id, attendee.id) }
                        )
                    }
                }

                if (declinedAttendees.isNotEmpty()) {
                    item {
                        Text(
                            text = "No asisten (${declinedAttendees.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    items(declinedAttendees, key = { "dec_${it.id}" }) { attendee ->
                        AttendeeRowCard(
                            attendee = attendee,
                            isMe = !attendee.guest && attendee.userId == currentUserId,
                            canRemove = false,
                            onRemove = {}
                        )
                    }
                }
            }

            // Ranking acumulado de MVPs de la temporada
            item {
                MvpSeasonRankingCard(
                    ranking = mvpRanking,
                    currentUserId = currentUserId,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                )
            }
        }
    }

    if (showCreateDialog && activeClub != null) {
        CreateConvocatoriaDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { title, location, dateEpoch, minPlayers ->
                onCreateConvocatoria(activeClub, title, location, dateEpoch, minPlayers)
                showCreateDialog = false
            }
        )
    }

    if (showSubstituteDialog && selectedConvocatoria != null) {
        AddSubstituteDialog(
            onDismiss = { showSubstituteDialog = false },
            onAdd = { name, primaryPos, secondaryPos, estimatedOverall ->
                onAddSubstitute(selectedConvocatoria, name, primaryPos, secondaryPos, estimatedOverall)
                showSubstituteDialog = false
            }
        )
    }

    if (showMvpVoteDialog && selectedConvocatoria != null) {
        MvpVotingDialog(
            convocatoria = selectedConvocatoria,
            eligiblePlayers = eligibleMvpPlayers,
            currentUserId = currentUserId,
            isBusy = isBusy,
            onDismiss = { showMvpVoteDialog = false },
            onConfirmVote = { candidateUid ->
                onVoteMvp(selectedConvocatoria, attendees, candidateUid)
                showMvpVoteDialog = false
            }
        )
    }
}

@Composable
private fun ClubBannerCard(
    club: FootballClub,
    onShareCode: () -> Unit,
    onCreateConvocatoria: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = club.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Código: ${club.inviteCode} · ${club.memberUids.size} miembros",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onShareCode,
                    modifier = Modifier.testTag("club_share_icon_button")
                ) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = "Compartir código de la peña",
                        modifier = Modifier.size(20.dp)
                    )
                }
                Button(
                    onClick = onCreateConvocatoria,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("new_convocatoria_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Convocar")
                }
            }
        }
    }
}

@Composable
private fun EmptyConvocatoriaCard(
    onCreateClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.SportsSoccer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(32.dp)
                )
            }
            Text(
                text = "Sin convocatoria esta semana",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Crea la convocatoria del próximo lunes para que tus colegas reciban el aviso y confirmen asistencia.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onCreateClick,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("empty_create_convocatoria_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Crear convocatoria del lunes")
            }
        }
    }
}

@Composable
private fun ConvocatoriaHeroCard(
    convocatoria: Convocatoria,
    confirmedCount: Int,
    minRequired: Int,
    myStatus: AttendanceStatus?,
    isBusy: Boolean,
    isCompleted: Boolean,
    onConfirm: (Boolean) -> Unit,
    onNotifyClick: () -> Unit,
) {
    val statusLabel = when (ConvocatoriaStatus.fromRaw(convocatoria.status)) {
        ConvocatoriaStatus.OPEN -> "CONVOCATORIA ABIERTA"
        ConvocatoriaStatus.TEAMS_READY -> "EQUIPOS SORTEADOS"
        ConvocatoriaStatus.COMPLETED -> "PARTIDO FINALIZADO"
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(145.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_pitch_banner),
                    contentDescription = "Cancha de fútbol de los lunes",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.25f), PitchDeep.copy(alpha = 0.92f))
                            )
                        )
                )
                IconButton(
                    onClick = onNotifyClick,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .testTag("send_local_notification_button")
                ) {
                    Icon(
                        Icons.Rounded.NotificationsActive,
                        contentDescription = "Enviar notificación al teléfono",
                        tint = TurfLimeBright,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp)
                ) {
                    Surface(color = TurfLimeBright, shape = RoundedCornerShape(50)) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = PitchDeep,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = convocatoria.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            tint = PitchEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = formatMatchDate(convocatoria.matchDateEpochMs),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (convocatoria.location.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = PitchEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = convocatoria.location,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                AttendanceProgressBar(
                    confirmedCount = confirmedCount,
                    minRequired = minRequired
                )

                if (!isCompleted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val isConfirmed = myStatus == AttendanceStatus.CONFIRMED
                        val isDeclined = myStatus == AttendanceStatus.DECLINED
                        Button(
                            onClick = { onConfirm(true) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isConfirmed) PitchEmerald else MaterialTheme.colorScheme.primaryContainer,
                                contentColor = if (isConfirmed) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier
                                .weight(1.3f)
                                .height(52.dp)
                                .testTag("confirm_attendance_button")
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isConfirmed) "Confirmado" else "¡Voy a jugar!")
                        }
                        OutlinedButton(
                            onClick = { onConfirm(false) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isDeclined) MatchRed.copy(alpha = 0.12f) else Color.Transparent,
                                contentColor = if (isDeclined) MatchRed else MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("decline_attendance_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("No voy")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttendeeRowCard(
    attendee: MatchAttendee,
    isMe: Boolean,
    canRemove: Boolean,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PlayerAvatar(
                displayName = attendee.displayName,
                avatarBase64 = attendee.avatarBase64,
                photoUrl = attendee.photoUrl,
                size = 42.dp,
                containerColor = if (attendee.guest) MaterialTheme.colorScheme.tertiaryContainer
                else MaterialTheme.colorScheme.primaryContainer,
                contentColor = if (attendee.guest) MaterialTheme.colorScheme.onTertiaryContainer
                else MaterialTheme.colorScheme.onPrimaryContainer
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isMe) "${attendee.displayName} (Tú)" else attendee.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    OverallBadge(overall = attendee.stats.calculateOverall())
                    if (attendee.guest) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Suplente",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    attendee.preferredPositions.forEachIndexed { index, pos ->
                        if (index == 0) {
                            PositionBadge(code = pos)
                        } else {
                            Text(
                                text = "2ª: $pos",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (canRemove) {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("remove_attendee_${attendee.id}")
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Quitar jugador",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateConvocatoriaDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, Long, Int) -> Unit,
) {
    val baseMonday = remember { nextMondayEpochMs(20, 0) }
    var weekOffset by remember { mutableIntStateOf(0) }
    val selectedDateMs = baseMonday + TimeUnit.DAYS.toMillis(weekOffset * 7L)
    var title by remember { mutableStateOf("Partido del Pachangas") }
    var location by remember { mutableStateOf("Polideportivo Municipal") }
    var minPlayers by remember { mutableIntStateOf(14) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nueva convocatoria") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 80) title = it },
                    label = { Text("Título del partido") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_convocatoria_title")
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { if (it.length <= 80) location = it },
                    label = { Text("Campo / Lugar") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_convocatoria_location")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = weekOffset == 0,
                        onClick = { weekOffset = 0 },
                        label = { Text("Este lunes") },
                        modifier = Modifier.height(48.dp)
                    )
                    FilterChip(
                        selected = weekOffset == 1,
                        onClick = { weekOffset = 1 },
                        label = { Text("Siguiente lunes") },
                        modifier = Modifier.height(48.dp)
                    )
                }
                Text(
                    text = formatMatchDate(selectedDateMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = PitchEmerald,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Mínimo para sortear:", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { if (minPlayers > 4) minPlayers -= 2 },
                            modifier = Modifier.height(48.dp)
                        ) { Text("-2") }
                        Text("$minPlayers", style = MaterialTheme.typography.titleMedium)
                        TextButton(
                            onClick = { if (minPlayers < 24) minPlayers += 2 },
                            modifier = Modifier.height(48.dp)
                        ) { Text("+2") }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(title, location, selectedDateMs, minPlayers) },
                enabled = title.trim().length >= 3,
                modifier = Modifier.testTag("dialog_create_convocatoria_confirm")
            ) {
                Text("Crear y avisar")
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
private fun AddSubstituteDialog(
    onDismiss: () -> Unit,
    onAdd: (String, PlayerPosition, PlayerPosition?, Int) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var primaryPos by remember { mutableStateOf(PlayerPosition.MED) }
    var secondaryPos by remember { mutableStateOf<PlayerPosition?>(null) }
    var estimatedOverall by remember { mutableIntStateOf(60) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir suplente sin app") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Añade su nombre, posiciones y una media orientativa para incluirlo en el sorteo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    label = { Text("Nombre del suplente") },
                    placeholder = { Text("Ej. Javi (amigo de Fran)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_substitute_name")
                )
                DualPositionSelector(
                    primary = primaryPos,
                    secondary = secondaryPos,
                    onPrimarySelected = { primaryPos = it },
                    onSecondarySelected = { secondaryPos = it }
                )
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Media estimada", style = MaterialTheme.typography.titleSmall)
                        OverallBadge(overall = estimatedOverall)
                    }
                    Slider(
                        value = estimatedOverall.toFloat(),
                        onValueChange = { estimatedOverall = it.roundToInt().coerceIn(1, 99) },
                        valueRange = 1f..99f
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(name, primaryPos, secondaryPos, estimatedOverall) },
                enabled = name.trim().length >= 2,
                modifier = Modifier.testTag("dialog_substitute_confirm")
            ) {
                Text("Sumar al equipo")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}