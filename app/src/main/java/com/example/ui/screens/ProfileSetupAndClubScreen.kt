package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.FootballClub
import com.example.model.PlayerPosition
import com.example.model.PlayerProfile
import com.example.model.PlayerStats
import com.example.notifications.NotificationHelper
import com.example.ui.components.DualPositionSelector
import com.example.ui.components.OverallBadge
import com.example.ui.components.PlayerAvatar
import com.example.ui.components.PlayerStatsEditor
import com.example.ui.components.buildPositionList
import com.example.ui.components.encodeUriToAvatarBase64
import com.example.ui.theme.PitchDeep
import com.example.ui.theme.PitchEmerald
import com.example.ui.theme.TurfLimeBright
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OnboardingProfileScreen(
    initialName: String,
    initialPhotoUrl: String = "",
    isBusy: Boolean,
    onSaveProfile: (String, List<PlayerPosition>, Boolean, PlayerStats, String, String) -> Unit,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf(initialName) }
    var primaryPosition by remember { mutableStateOf(PlayerPosition.MED) }
    var secondaryPosition by remember { mutableStateOf<PlayerPosition?>(null) }
    var stats by remember { mutableStateOf(PlayerStats()) }
    var photoUrl by remember { mutableStateOf(initialPhotoUrl) }
    var avatarBase64 by remember { mutableStateOf("") }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var notificationsEnabled by remember { mutableStateOf(true) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isProcessingPhoto = true
                photoError = null
                val encoded = withContext(Dispatchers.IO) { encodeUriToAvatarBase64(context, uri) }
                isProcessingPhoto = false
                if (encoded != null) {
                    avatarBase64 = encoded
                } else {
                    photoError = "No se pudo procesar la imagen. Prueba con otra."
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            NotificationHelper.scheduleWeeklyMondayReminder(context)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = TurfLimeBright, shape = RoundedCornerShape(50)) {
                    Text(
                        text = "PASO 1 DE 2 · TU FICHA",
                        style = MaterialTheme.typography.labelMedium,
                        color = PitchDeep,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                TextButton(
                    onClick = onSignOut,
                    modifier = Modifier.testTag("onboarding_sign_out_button")
                ) {
                    Text("Cambiar cuenta")
                }
            }

            Text(
                text = "Crea tu perfil de jugador",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Elige tu foto, posición principal, secundaria y tus notas para armar equipos equilibrados.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    PhotoEditorRow(
                        displayName = name,
                        avatarBase64 = avatarBase64,
                        photoUrl = photoUrl,
                        googlePhotoUrl = initialPhotoUrl,
                        isProcessing = isProcessingPhoto,
                        errorText = photoError,
                        onPickFromGallery = { imagePickerLauncher.launch("image/*") },
                        onUseGooglePhoto = {
                            avatarBase64 = ""
                            photoUrl = initialPhotoUrl
                            photoError = null
                        },
                        onClearPhoto = {
                            avatarBase64 = ""
                            photoUrl = ""
                            photoError = null
                        }
                    )

                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 40) name = it },
                        label = { Text("Nombre o apodo") },
                        placeholder = { Text("Ej. Fran, Carlos M.") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_name_input")
                    )

                    DualPositionSelector(
                        primary = primaryPosition,
                        secondary = secondaryPosition,
                        onPrimarySelected = { primaryPosition = it },
                        onSecondarySelected = { secondaryPosition = it }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Avisos de los lunes",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Recibe una notificación cuando haya convocatoria.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = notificationsEnabled,
                            onCheckedChange = { notificationsEnabled = it },
                            modifier = Modifier.testTag("notifications_switch")
                        )
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                PlayerStatsEditor(
                    stats = stats,
                    onStatsChange = { stats = it },
                    modifier = Modifier.padding(20.dp)
                )
            }

            val isValid = name.trim().length >= 2
            Button(
                onClick = {
                    if (notificationsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !NotificationHelper.hasNotificationPermission(context)
                    ) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else if (notificationsEnabled) {
                        NotificationHelper.scheduleWeeklyMondayReminder(context)
                    }
                    onSaveProfile(
                        name,
                        buildPositionList(primaryPosition, secondaryPosition),
                        notificationsEnabled,
                        stats,
                        photoUrl,
                        avatarBase64,
                    )
                },
                enabled = isValid && !isBusy && !isProcessingPhoto,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("save_onboarding_profile_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Color.White, strokeWidth = 2.5.dp)
                } else {
                    Text("Guardar ficha y continuar", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
fun ClubOnboardingScreen(
    playerName: String,
    isBusy: Boolean,
    onCreateClub: (String) -> Unit,
    onJoinClub: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    var clubName by remember { mutableStateOf("Peña de los Pachangas") }
    var inviteCode by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = TurfLimeBright, shape = RoundedCornerShape(50)) {
                    Text(
                        text = "PASO 2 DE 2 · TU PEÑA",
                        style = MaterialTheme.typography.labelMedium,
                        color = PitchDeep,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                TextButton(onClick = onSignOut) {
                    Text("Salir")
                }
            }

            Text(
                text = "¡Hola, $playerName!",
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = "Crea una peña nueva para tus colegas o únete con el código que te hayan pasado.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Groups, contentDescription = null, tint = PitchEmerald)
                        Text("Crear peña nueva", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedTextField(
                        value = clubName,
                        onValueChange = { if (it.length <= 50) clubName = it },
                        label = { Text("Nombre del grupo") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_club_name_input")
                    )
                    Button(
                        onClick = { onCreateClub(clubName) },
                        enabled = clubName.trim().length >= 2 && !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("create_club_button")
                    ) {
                        Text("Crear peña y generar código")
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Unirme a la peña de un colega", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { if (it.length <= 20) inviteCode = it.uppercase() },
                        label = { Text("Código de invitación") },
                        placeholder = { Text("Ej. LUNES-4F9A") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("join_club_code_input")
                    )
                    OutlinedButton(
                        onClick = { onJoinClub(inviteCode) },
                        enabled = inviteCode.trim().length >= 4 && !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("join_club_button")
                    ) {
                        Text("Unirme con código")
                    }
                }
            }
        }
    }
}

@Composable
fun ProfileTabScreen(
    profile: PlayerProfile,
    clubs: List<FootballClub>,
    initialGooglePhotoUrl: String = "",
    isAdmin: Boolean = false,
    allPlayers: List<PlayerProfile> = emptyList(),
    isBusy: Boolean,
    contentPadding: PaddingValues,
    onSaveProfile: (String, List<PlayerPosition>, Boolean, PlayerStats, String, String) -> Unit,
    onAdminUpdatePlayer: (String, String, List<PlayerPosition>, PlayerStats, Boolean, Boolean) -> Unit = { _, _, _, _, _, _ -> },
    onJoinClub: (String) -> Unit,
    onTestNotification: () -> Unit,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by remember(profile.displayName) { mutableStateOf(profile.displayName) }
    var primaryPosition by remember(profile.preferredPositions) { mutableStateOf(profile.primaryPosition()) }
    var secondaryPosition by remember(profile.preferredPositions) { mutableStateOf(profile.secondaryPosition()) }
    var stats by remember(profile.stats) { mutableStateOf(profile.stats.sanitized()) }
    var photoUrl by remember(profile.photoUrl) { mutableStateOf(profile.photoUrl) }
    var avatarBase64 by remember(profile.avatarBase64) { mutableStateOf(profile.avatarBase64) }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var notificationsEnabled by remember(profile.notificationsEnabled) { mutableStateOf(profile.notificationsEnabled) }
    var joinCode by remember { mutableStateOf("") }
    var playerSearch by remember { mutableStateOf("") }
    var editingPlayer by remember { mutableStateOf<PlayerProfile?>(null) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isProcessingPhoto = true
                photoError = null
                val encoded = withContext(Dispatchers.IO) { encodeUriToAvatarBase64(context, uri) }
                isProcessingPhoto = false
                if (encoded != null) {
                    avatarBase64 = encoded
                } else {
                    photoError = "No se pudo procesar la imagen. Prueba con otra."
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            NotificationHelper.scheduleWeeklyMondayReminder(context)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Player summary card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        PlayerAvatar(
                            displayName = profile.displayName,
                            avatarBase64 = profile.avatarBase64,
                            photoUrl = profile.photoUrl,
                            size = 62.dp
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = profile.displayName,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                OverallBadge(overall = profile.stats.calculateOverall())
                            }
                            val posText = profile.secondaryPosition()?.let {
                                "Principal: ${profile.primaryPosition().code} · Sec: ${it.code}"
                            } ?: "Principal: ${profile.primaryPosition().code}"
                            Text(
                                text = posText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isAdmin) {
                                    Surface(color = TurfLimeBright, shape = RoundedCornerShape(6.dp)) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.AdminPanelSettings,
                                                contentDescription = null,
                                                tint = PitchDeep,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "ADMIN",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = PitchDeep,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                if (profile.statsLocked && !isAdmin) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Lock,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = "Medias fijadas",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Icon(Icons.Rounded.Badge, contentDescription = null, tint = PitchEmerald)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MiniStatPill("RIT", profile.stats.ritmo)
                        MiniStatPill("TIR", profile.stats.tiro)
                        MiniStatPill("PAS", profile.stats.pase)
                        MiniStatPill("REG", profile.stats.regate)
                        MiniStatPill("DEF", profile.stats.defensa)
                        MiniStatPill("FIS", profile.stats.fisico)
                    }
                }
            }

            // Admin panel (only visible to app admins)
            if (isAdmin) {
                val filteredPlayers = remember(allPlayers, playerSearch) {
                    val query = playerSearch.trim().lowercase()
                    if (query.isBlank()) allPlayers
                    else allPlayers.filter { it.displayName.lowercase().contains(query) }
                }

                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.AdminPanelSettings, contentDescription = null, tint = PitchEmerald)
                            Text("Panel de administrador", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = "${allPlayers.size} ficha(s) registradas. Corrige nombres, posiciones, medias, borra fotos o bloquea las notas de quien se pase.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (allPlayers.size > 5) {
                            OutlinedTextField(
                                value = playerSearch,
                                onValueChange = { playerSearch = it },
                                label = { Text("Buscar jugador") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (filteredPlayers.isEmpty()) {
                            Text(
                                text = "No hay fichas que coincidan.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            filteredPlayers.forEach { target ->
                                val targetUid = target.userId.ifBlank { target.id }
                                val isMe = targetUid == profile.userId.ifBlank { profile.id }
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        PlayerAvatar(
                                            displayName = target.displayName,
                                            avatarBase64 = target.avatarBase64,
                                            photoUrl = target.photoUrl,
                                            size = 38.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = if (isMe) "${target.displayName} (Tú)" else target.displayName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                OverallBadge(overall = target.stats.calculateOverall())
                                                if (target.statsLocked) {
                                                    Icon(
                                                        Icons.Rounded.Lock,
                                                        contentDescription = "Notas bloqueadas",
                                                        tint = MaterialTheme.colorScheme.error,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                            val posSummary = target.secondaryPosition()?.let {
                                                "${target.primaryPosition().code} · 2ª ${it.code}"
                                            } ?: target.primaryPosition().code
                                            Text(
                                                text = posSummary,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { editingPlayer = target },
                                            enabled = !isBusy
                                        ) {
                                            Icon(
                                                Icons.Rounded.Edit,
                                                contentDescription = "Editar ficha de ${target.displayName}",
                                                tint = PitchEmerald
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Edit profile card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("Editar ficha de jugador", style = MaterialTheme.typography.titleMedium)

                    PhotoEditorRow(
                        displayName = name,
                        avatarBase64 = avatarBase64,
                        photoUrl = photoUrl,
                        googlePhotoUrl = initialGooglePhotoUrl,
                        isProcessing = isProcessingPhoto,
                        errorText = photoError,
                        onPickFromGallery = { imagePickerLauncher.launch("image/*") },
                        onUseGooglePhoto = {
                            avatarBase64 = ""
                            photoUrl = initialGooglePhotoUrl
                            photoError = null
                        },
                        onClearPhoto = {
                            avatarBase64 = ""
                            photoUrl = ""
                            photoError = null
                        }
                    )

                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 40) name = it },
                        label = { Text("Nombre o apodo") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_profile_name_input")
                    )

                    DualPositionSelector(
                        primary = primaryPosition,
                        secondary = secondaryPosition,
                        onPrimarySelected = { primaryPosition = it },
                        onSecondarySelected = { secondaryPosition = it }
                    )

                    PlayerStatsEditor(
                        stats = stats,
                        onStatsChange = { stats = it },
                        enabled = !profile.statsLocked || isAdmin
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Recordatorio de los lunes", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Aviso semanal y al abrirse nueva convocatoria",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = notificationsEnabled,
                            onCheckedChange = { enabled ->
                                notificationsEnabled = enabled
                                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !NotificationHelper.hasNotificationPermission(context)
                                ) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else if (enabled) {
                                    NotificationHelper.scheduleWeeklyMondayReminder(context)
                                } else {
                                    NotificationHelper.cancelWeeklyMondayReminder(context)
                                }
                            },
                            modifier = Modifier.testTag("profile_notifications_switch")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveProfile(
                                    name,
                                    buildPositionList(primaryPosition, secondaryPosition),
                                    notificationsEnabled,
                                    stats,
                                    photoUrl,
                                    avatarBase64,
                                )
                            },
                            enabled = name.trim().length >= 2 && !isBusy && !isProcessingPhoto,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("update_profile_button")
                        ) {
                            Text("Guardar cambios")
                        }
                        OutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !NotificationHelper.hasNotificationPermission(context)
                                ) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    onTestNotification()
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("test_notification_button")
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = "Probar aviso", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Probar aviso")
                        }
                    }
                }
            }

            // Club info & invite code card
            clubs.firstOrNull()?.let { club ->
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Tu peña: ${club.name}", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${club.memberUids.size} jugadores registrados con cuenta · Código: ${club.inviteCode}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "¡Únete a nuestra peña '${club.name}' en Pachangas FC! Código de invitación: ${club.inviteCode}"
                                    )
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Invitar colegas"))
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("share_club_code_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Compartir código ${club.inviteCode}")
                        }
                    }
                }
            }

            // Join another club option
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Unirse a otra peña", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { if (it.length <= 20) joinCode = it.uppercase() },
                            placeholder = { Text("LUNES-XXXX") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                onJoinClub(joinCode)
                                joinCode = ""
                            },
                            enabled = joinCode.trim().length >= 4 && !isBusy,
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text("Unirse")
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("sign_out_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Cerrar sesión")
            }
        }
    }

    editingPlayer?.let { target ->
        AdminEditPlayerDialog(
            player = target,
            isBusy = isBusy,
            onDismiss = { editingPlayer = null },
            onSave = { newName, positions, newStats, locked, clearPhoto ->
                val targetUid = target.userId.ifBlank { target.id }
                onAdminUpdatePlayer(targetUid, newName, positions, newStats, locked, clearPhoto)
                editingPlayer = null
            }
        )
    }
}

@Composable
private fun AdminEditPlayerDialog(
    player: PlayerProfile,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, List<PlayerPosition>, PlayerStats, Boolean, Boolean) -> Unit,
) {
    val playerKey = player.userId.ifBlank { player.id }
    var name by remember(playerKey) { mutableStateOf(player.displayName) }
    var primaryPos by remember(playerKey) { mutableStateOf(player.primaryPosition()) }
    var secondaryPos by remember(playerKey) { mutableStateOf(player.secondaryPosition()) }
    var stats by remember(playerKey) { mutableStateOf(player.stats.sanitized()) }
    var statsLocked by remember(playerKey) { mutableStateOf(player.statsLocked) }
    var clearPhoto by remember(playerKey) { mutableStateOf(false) }

    val hasPhoto = player.avatarBase64.isNotBlank() || player.photoUrl.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar ficha (Admin)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PlayerAvatar(
                        displayName = name,
                        avatarBase64 = if (clearPhoto) "" else player.avatarBase64,
                        photoUrl = if (clearPhoto) "" else player.photoUrl,
                        size = 48.dp
                    )
                    if (hasPhoto) {
                        TextButton(onClick = { clearPhoto = !clearPhoto }) {
                            Text(if (clearPhoto) "Restaurar foto" else "Quitar foto")
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    label = { Text("Nombre o apodo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                DualPositionSelector(
                    primary = primaryPos,
                    secondary = secondaryPos,
                    onPrimarySelected = { primaryPos = it },
                    onSecondarySelected = { secondaryPos = it }
                )

                PlayerStatsEditor(
                    stats = stats,
                    onStatsChange = { stats = it },
                    enabled = true
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bloquear estadísticas", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Impide que este jugador modifique sus propias notas.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = statsLocked,
                        onCheckedChange = { statsLocked = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        name,
                        buildPositionList(primaryPos, secondaryPos),
                        stats,
                        statsLocked,
                        clearPhoto
                    )
                },
                enabled = name.trim().length >= 2 && !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = PitchEmerald, contentColor = Color.White)
            ) {
                Text("Guardar ficha")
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
private fun PhotoEditorRow(
    displayName: String,
    avatarBase64: String,
    photoUrl: String,
    googlePhotoUrl: String,
    isProcessing: Boolean,
    errorText: String?,
    onPickFromGallery: () -> Unit,
    onUseGooglePhoto: () -> Unit,
    onClearPhoto: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                PlayerAvatar(
                    displayName = displayName,
                    avatarBase64 = avatarBase64,
                    photoUrl = photoUrl,
                    size = 64.dp
                )
                if (isProcessing) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = onPickFromGallery,
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(40.dp)
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Elegir foto")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (googlePhotoUrl.isNotBlank() && (avatarBase64.isNotBlank() || photoUrl != googlePhotoUrl)) {
                        TextButton(onClick = onUseGooglePhoto, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                            Text("Usar Google", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (avatarBase64.isNotBlank() || photoUrl.isNotBlank()) {
                        TextButton(onClick = onClearPhoto, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                            Text("Quitar", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun MiniStatPill(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "${value.coerceIn(1, 99)}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
    }
}