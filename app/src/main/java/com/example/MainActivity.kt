package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.PachangasFcRepository
import com.example.model.AttendanceStatus
import com.example.model.ConvocatoriaStatus
import com.example.model.UiState
import com.example.notifications.MvpNotificationHelper
import com.example.notifications.NotificationHelper
import com.example.ui.PachangasFcViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOut
import com.example.ui.components.formatMatchDate
import com.example.ui.screens.ClubOnboardingScreen
import com.example.ui.screens.ConsejoDelBarScreen
import com.example.ui.screens.ConvocatoriasScreen
import com.example.ui.screens.OnboardingProfileScreen
import com.example.ui.screens.ProfileTabScreen
import com.example.ui.screens.TeamsScreen
import com.example.ui.theme.PachangasFcTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import java.util.concurrent.TimeUnit

private enum class MainTab(val label: String) {
    CONVOCATORIAS("Partidos"),
    EQUIPOS("Equipos"),
    PERFIL("Perfil"),
}

private fun tabIcon(tab: MainTab, selected: Boolean): ImageVector = when (tab) {
    MainTab.CONVOCATORIAS -> if (selected) Icons.Rounded.EventAvailable else Icons.Outlined.EventAvailable
    MainTab.EQUIPOS -> if (selected) Icons.Rounded.Groups else Icons.Outlined.Groups
    MainTab.PERFIL -> if (selected) Icons.Rounded.Person else Icons.Outlined.Person
}

class MainActivity : ComponentActivity() {
    private var pendingConvocatoriaId by mutableStateOf<String?>(null)
    private var pendingOpenMvpVoting by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        NotificationHelper.ensureChannel(this)
        MvpNotificationHelper.ensureChannel(this)
        pendingConvocatoriaId = intent?.getStringExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID)
        pendingOpenMvpVoting = intent?.getBooleanExtra(MvpNotificationHelper.EXTRA_OPEN_MVP_VOTING, false) == true

        setContent {
            PachangasFcTheme {
                AppContent(
                    deepLinkConvocatoriaId = pendingConvocatoriaId,
                    deepLinkOpenMvpVoting = pendingOpenMvpVoting,
                    onConsumeDeepLink = {
                        pendingConvocatoriaId = null
                        pendingOpenMvpVoting = false
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val convId = intent.getStringExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID)
        if (!convId.isNullOrBlank()) {
            pendingConvocatoriaId = convId
        }
        if (intent.getBooleanExtra(MvpNotificationHelper.EXTRA_OPEN_MVP_VOTING, false)) {
            pendingOpenMvpVoting = true
        }
    }
}

@Composable
fun AppContent(
    deepLinkConvocatoriaId: String?,
    deepLinkOpenMvpVoting: Boolean,
    onConsumeDeepLink: () -> Unit,
) {
    val auth = remember { Firebase.auth }
    var currentUser by remember { mutableStateOf(auth.currentUser) }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = { currentUser = auth.currentUser }
        )
    } else {
        AuthenticatedShell(
            currentUserId = user.uid,
            defaultDisplayName = user.displayName.orEmpty(),
            defaultPhotoUrl = user.photoUrl?.toString().orEmpty(),
            deepLinkConvocatoriaId = deepLinkConvocatoriaId,
            deepLinkOpenMvpVoting = deepLinkOpenMvpVoting,
            onConsumeDeepLink = onConsumeDeepLink,
        )
    }
}

@Composable
private fun AuthenticatedShell(
    currentUserId: String,
    defaultDisplayName: String,
    defaultPhotoUrl: String,
    deepLinkConvocatoriaId: String?,
    deepLinkOpenMvpVoting: Boolean,
    onConsumeDeepLink: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val viewModel: PachangasFcViewModel = viewModel(
        key = currentUserId,
        factory = PachangasFcViewModel.factory(currentUserId)
    )

    val isAdmin by viewModel.isAdminState.collectAsStateWithLifecycle()
    val allPlayersState by viewModel.allPlayersState.collectAsStateWithLifecycle()
    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val clubsState by viewModel.clubsState.collectAsStateWithLifecycle()
    val consejoCasesState by viewModel.consejoCasesState.collectAsStateWithLifecycle()
    val convocatoriasState by viewModel.convocatoriasState.collectAsStateWithLifecycle()
    val mvpRanking by viewModel.mvpRankingState.collectAsStateWithLifecycle()
    val attendeesState by viewModel.attendeesState.collectAsStateWithLifecycle()
    val selectedConvId by viewModel.selectedConvocatoriaId.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(MainTab.CONVOCATORIAS) }
    var dismissedCaseKeys by remember { mutableStateOf(setOf<String>()) }
    var manuallyOpenedCaseKey by remember { mutableStateOf<String?>(null) }
    var openMvpDialogSignal by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(actionMessage) {
        val msg = actionMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearActionMessage()
        }
    }

    LaunchedEffect(deepLinkConvocatoriaId, deepLinkOpenMvpVoting) {
        if (!deepLinkConvocatoriaId.isNullOrBlank() || deepLinkOpenMvpVoting) {
            if (!deepLinkConvocatoriaId.isNullOrBlank()) {
                viewModel.selectConvocatoria(deepLinkConvocatoriaId)
            }
            if (deepLinkOpenMvpVoting) {
                openMvpDialogSignal = true
            }
            currentTab = MainTab.CONVOCATORIAS
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(convocatoriasState, profileState) {
        val profile = (profileState as? UiState.Success)?.data
        val convs = (convocatoriasState as? UiState.Success)?.data.orEmpty()
        val nowMs = System.currentTimeMillis()

        if (profile != null && profile.notificationsEnabled) {
            val latestOpen = convs.firstOrNull {
                ConvocatoriaStatus.fromRaw(it.status) == ConvocatoriaStatus.OPEN
            }
            if (latestOpen != null && NotificationHelper.shouldNotifyConvocatoriaOnce(context, latestOpen.id)) {
                NotificationHelper.showConvocatoriaNotification(
                    context = context,
                    convocatoriaId = latestOpen.id,
                    title = "Nueva convocatoria: ${latestOpen.title}",
                    body = "${formatMatchDate(latestOpen.matchDateEpochMs)} · Toca para confirmar tu asistencia"
                )
            }
        }

        convs.forEach { conv ->
            MvpNotificationHelper.syncDeadlineAlarm(context, conv)
            val isRecentMatch = conv.matchDateEpochMs > 0L &&
                nowMs <= conv.matchDateEpochMs + TimeUnit.DAYS.toMillis(7)
            if (profile != null &&
                profile.notificationsEnabled &&
                conv.mvpVotingClosed &&
                conv.mvpWinnerNames.isNotEmpty() &&
                isRecentMatch
            ) {
                MvpNotificationHelper.showMvpWinnerNotification(
                    context = context,
                    convocatoriaId = conv.id,
                    matchTitle = conv.title,
                    winnerNames = conv.mvpWinnerNames,
                )
            }
        }
    }

    val handleSignOut: () -> Unit = {
        signOut(
            credentialManager = credentialManager,
            scope = scope,
        )
    }

    when (val pState = profileState) {
        UiState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is UiState.Error -> {
            Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(pState.message, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        is UiState.Success -> {
            val profile = pState.data
            if (profile == null) {
                Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        OnboardingProfileScreen(
                            initialName = defaultDisplayName,
                            initialPhotoUrl = defaultPhotoUrl,
                            isBusy = isBusy,
                            onSaveProfile = { name, positions, notif, stats, photoUrl, avatarBase64 ->
                                viewModel.saveProfile(name, positions, notif, stats, photoUrl, avatarBase64)
                            },
                            onSignOut = handleSignOut
                        )
                    }
                }
            } else {
                when (val cState = clubsState) {
                    UiState.Loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    is UiState.Error -> {
                        Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(cState.message, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    is UiState.Success -> {
                        val clubs = cState.data
                        if (clubs.isEmpty()) {
                            Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                                Box(modifier = Modifier.padding(padding)) {
                                    ClubOnboardingScreen(
                                        playerName = profile.displayName,
                                        isBusy = isBusy,
                                        onCreateClub = { name -> viewModel.createClub(name) },
                                        onJoinClub = { code -> viewModel.joinClub(code) },
                                        onSignOut = handleSignOut
                                    )
                                }
                            }
                        } else {
                            val convocatorias = (convocatoriasState as? UiState.Success)?.data.orEmpty()
                            val selectedConv = convocatorias.firstOrNull { it.id == selectedConvId } ?: convocatorias.firstOrNull()
                            val attendeesLoaded = attendeesState is UiState.Success
                            val attendees = (attendeesState as? UiState.Success)?.data.orEmpty()

                            LaunchedEffect(selectedConv, attendees, attendeesLoaded, profile.notificationsEnabled) {
                                if (selectedConv != null && attendeesLoaded) {
                                    val eligiblePlayers = attendees.filter {
                                        !it.guest &&
                                            it.userId.isNotBlank() &&
                                            AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED
                                    }
                                    val isConfirmedRegistered = eligiblePlayers.any { it.userId == currentUserId }
                                    val hasAlreadyVoted = currentUserId in selectedConv.mvpVotes.keys

                                    MvpNotificationHelper.syncVoteReminderAlarm(
                                        context = context,
                                        convocatoria = selectedConv,
                                        isConfirmedRegisteredAttendee = profile.notificationsEnabled && isConfirmedRegistered,
                                        hasAlreadyVoted = hasAlreadyVoted,
                                    )

                                    if (!selectedConv.mvpVotingClosed && selectedConv.matchDateEpochMs > 0L) {
                                        val eligibleIds = eligiblePlayers.map { it.userId }.toSet()
                                        val allVoted = eligibleIds.isNotEmpty() && eligibleIds.all { it in selectedConv.mvpVotes.keys }
                                        val deadlineReached = System.currentTimeMillis() >=
                                            selectedConv.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_CLOSE_DELAY_MS
                                        if (allVoted || deadlineReached) {
                                            viewModel.finalizeMvpVotingIfReady(
                                                convocatoria = selectedConv,
                                                attendees = attendees,
                                                forceClose = false,
                                            )
                                        }
                                    }
                                }
                            }

                            val activeConsejoCases = (consejoCasesState as? UiState.Success)?.data.orEmpty()
                            val pendingCase = remember(activeConsejoCases, dismissedCaseKeys, manuallyOpenedCaseKey, currentUserId) {
                                if (manuallyOpenedCaseKey != null) {
                                    activeConsejoCases.firstOrNull { "${it.clubId}_${it.id}" == manuallyOpenedCaseKey }
                                } else {
                                    activeConsejoCases.firstOrNull { c ->
                                        val key = "${c.clubId}_${c.id}"
                                        key !in dismissedCaseKeys &&
                                            !c.votesYes.containsKey(currentUserId) &&
                                            !c.votesNo.containsKey(currentUserId)
                                    }
                                }
                            }

                            if (pendingCase != null) {
                                val pendingKey = "${pendingCase.clubId}_${pendingCase.id}"
                                val clubOwnerId = clubs.firstOrNull { it.id == pendingCase.clubId }?.ownerId
                                val canCloseCase = isAdmin || clubOwnerId == currentUserId

                                BackHandler {
                                    dismissedCaseKeys = dismissedCaseKeys + pendingKey
                                    manuallyOpenedCaseKey = null
                                }

                                Scaffold(
                                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                    snackbarHost = { SnackbarHost(snackbarHostState) },
                                ) { _ ->
                                    ConsejoDelBarScreen(
                                        case = pendingCase,
                                        currentUserId = currentUserId,
                                        isBusy = isBusy,
                                        canCloseCase = canCloseCase,
                                        onVote = { voteYes ->
                                            manuallyOpenedCaseKey = pendingKey
                                            viewModel.voteConsejoDelBar(pendingCase.clubId, pendingCase.id, voteYes)
                                        },
                                        onCloseCase = {
                                            viewModel.closeConsejoDelBar(pendingCase.clubId, pendingCase.id) {
                                                manuallyOpenedCaseKey = null
                                            }
                                        },
                                        onClose = {
                                            dismissedCaseKeys = dismissedCaseKeys + pendingKey
                                            manuallyOpenedCaseKey = null
                                        },
                                    )
                                }
                            } else {
                                if (currentTab != MainTab.CONVOCATORIAS) {
                                    BackHandler { currentTab = MainTab.CONVOCATORIAS }
                                }

                                val allPlayers = (allPlayersState as? UiState.Success)?.data.orEmpty()
                                val useRail = LocalConfiguration.current.screenWidthDp >= 600

                                Scaffold(
                                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                    snackbarHost = { SnackbarHost(snackbarHostState) },
                                    floatingActionButton = {
                                        if (activeConsejoCases.isNotEmpty()) {
                                            ExtendedFloatingActionButton(
                                                onClick = {
                                                    val first = activeConsejoCases.first()
                                                    manuallyOpenedCaseKey = "${first.clubId}_${first.id}"
                                                },
                                                containerColor = Color(0xFF1A1508),
                                                contentColor = Color(0xFFF2D16B),
                                                icon = { Icon(Icons.Rounded.Gavel, contentDescription = null) },
                                                text = { Text("Consejo (${activeConsejoCases.size})") },
                                            )
                                        }
                                    },
                                    bottomBar = {
                                        if (!useRail) {
                                            NavigationBar {
                                                MainTab.entries.forEach { tab ->
                                                    val selected = currentTab == tab
                                                    NavigationBarItem(
                                                        selected = selected,
                                                        onClick = { currentTab = tab },
                                                        icon = {
                                                            Icon(
                                                                imageVector = tabIcon(tab, selected),
                                                                contentDescription = tab.label
                                                            )
                                                        },
                                                        label = { Text(tab.label) },
                                                        modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ) { innerPadding ->
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        if (useRail) {
                                            NavigationRail {
                                                MainTab.entries.forEach { tab ->
                                                    val selected = currentTab == tab
                                                    NavigationRailItem(
                                                        selected = selected,
                                                        onClick = { currentTab = tab },
                                                        icon = {
                                                            Icon(
                                                                imageVector = tabIcon(tab, selected),
                                                                contentDescription = tab.label
                                                            )
                                                        },
                                                        label = { Text(tab.label) },
                                                        modifier = Modifier.testTag("rail_${tab.name.lowercase()}")
                                                    )
                                                }
                                            }
                                        }

                                        when (currentTab) {
                                            MainTab.CONVOCATORIAS -> {
                                                ConvocatoriasScreen(
                                                    currentUserId = currentUserId,
                                                    profile = profile,
                                                    clubs = clubs,
                                                    convocatorias = convocatorias,
                                                    selectedConvocatoria = selectedConv,
                                                    attendees = attendees,
                                                    attendeesLoaded = attendeesLoaded,
                                                    isAdmin = isAdmin,
                                                    mvpRanking = mvpRanking,
                                                    openMvpDialogSignal = openMvpDialogSignal,
                                                    isBusy = isBusy,
                                                    contentPadding = innerPadding,
                                                    onConsumeOpenMvpSignal = { openMvpDialogSignal = false },
                                                    onSelectConvocatoria = { viewModel.selectConvocatoria(it) },
                                                    onCreateConvocatoria = { club, title, loc, dateMs, minP ->
                                                        viewModel.createConvocatoria(club, title, loc, dateMs, minP)
                                                    },
                                                    onConfirmAttendance = { conv, confirming ->
                                                        viewModel.confirmAttendance(conv, profile, confirming)
                                                    },
                                                    onAddSubstitute = { conv, subName, primaryPos, secondaryPos, estimatedOverall ->
                                                        viewModel.addManualSubstitute(conv, subName, primaryPos, secondaryPos, estimatedOverall)
                                                    },
                                                    onRemoveAttendee = { convId, attId ->
                                                        viewModel.removeAttendee(convId, attId)
                                                    },
                                                    onGenerateTeams = { conv, attList, balanceByRating ->
                                                        viewModel.generateRandomTeams(conv, attList, balanceByRating)
                                                        currentTab = MainTab.EQUIPOS
                                                    },
                                                    onVoteMvp = { conv, attList, candidateUid ->
                                                        viewModel.voteMvp(conv, attList, candidateUid)
                                                    },
                                                    onFinalizeMvp = { conv, attList, forceClose ->
                                                        viewModel.finalizeMvpVotingIfReady(conv, attList, forceClose)
                                                    },
                                                    onTriggerNotification = { conv ->
                                                        NotificationHelper.showConvocatoriaNotification(
                                                            context = context,
                                                            convocatoriaId = conv.id,
                                                            title = "Convocatoria: ${conv.title}",
                                                            body = "${formatMatchDate(conv.matchDateEpochMs)} · Toca para confirmar tu asistencia"
                                                        )
                                                    }
                                                )
                                            }
                                            MainTab.EQUIPOS -> {
                                                TeamsScreen(
                                                    convocatoria = selectedConv,
                                                    attendees = attendees,
                                                    isBusy = isBusy,
                                                    contentPadding = innerPadding,
                                                    onGenerateTeams = { conv, attList, balanceByRating ->
                                                        viewModel.generateRandomTeams(conv, attList, balanceByRating)
                                                    },
                                                    onMarkCompleted = { convId ->
                                                        viewModel.markCompleted(convId)
                                                    },
                                                    onGoToConvocatoria = { currentTab = MainTab.CONVOCATORIAS }
                                                )
                                            }
                                            MainTab.PERFIL -> {
                                                ProfileTabScreen(
                                                    profile = profile,
                                                    clubs = clubs,
                                                    initialGooglePhotoUrl = defaultPhotoUrl,
                                                    isAdmin = isAdmin,
                                                    allPlayers = allPlayers,
                                                    isBusy = isBusy,
                                                    contentPadding = innerPadding,
                                                    onSaveProfile = { name, positions, notif, stats, photoUrl, avatarBase64 ->
                                                        viewModel.saveProfile(name, positions, notif, stats, photoUrl, avatarBase64)
                                                    },
                                                    onAdminUpdatePlayer = { targetUserId, name, positions, stats, statsLocked, clearPhoto ->
                                                        viewModel.adminUpdatePlayer(targetUserId, name, positions, stats, statsLocked, clearPhoto)
                                                    },
                                                    onJoinClub = { code -> viewModel.joinClub(code) },
                                                    onTestNotification = {
                                                        NotificationHelper.showConvocatoriaNotification(
                                                            context = context,
                                                            convocatoriaId = selectedConv?.id ?: "test",
                                                            title = "Prueba de notificación",
                                                            body = "Notificaciones locales activas en Pachangas FC"
                                                        )
                                                    },
                                                    onSignOut = handleSignOut
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}