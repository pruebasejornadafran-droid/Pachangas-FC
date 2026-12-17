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
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.ConvocatoriaStatus
import com.example.model.UiState
import com.example.notifications.NotificationHelper
import com.example.ui.LunesFcViewModel
import com.example.ui.components.formatMatchDate
import com.example.ui.screens.ClubOnboardingScreen
import com.example.ui.screens.ConvocatoriasScreen
import com.example.ui.screens.OnboardingProfileScreen
import com.example.ui.screens.ProfileTabScreen
import com.example.ui.screens.TeamsScreen
import com.example.ui.theme.LunesFcTheme

private const val LOCAL_USER_ID = "local-player-1"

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        NotificationHelper.ensureChannel(this)
        pendingConvocatoriaId = intent?.getStringExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID)

        setContent {
            LunesFcTheme {
                AppContent(
                    deepLinkConvocatoriaId = pendingConvocatoriaId,
                    onConsumeDeepLink = { pendingConvocatoriaId = null }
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
    }
}

@Composable
fun AppContent(
    deepLinkConvocatoriaId: String?,
    onConsumeDeepLink: () -> Unit,
) {
    AuthenticatedShell(
        currentUserId = LOCAL_USER_ID,
        defaultDisplayName = "Jugador Local",
        deepLinkConvocatoriaId = deepLinkConvocatoriaId,
        onConsumeDeepLink = onConsumeDeepLink,
    )
}

@Composable
private fun AuthenticatedShell(
    currentUserId: String,
    defaultDisplayName: String,
    deepLinkConvocatoriaId: String?,
    onConsumeDeepLink: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: LunesFcViewModel = viewModel(key = currentUserId)

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val clubsState by viewModel.clubsState.collectAsStateWithLifecycle()
    val convocatoriasState by viewModel.convocatoriasState.collectAsStateWithLifecycle()
    val attendeesState by viewModel.attendeesState.collectAsStateWithLifecycle()
    val selectedConvId by viewModel.selectedConvocatoriaId.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(MainTab.CONVOCATORIAS) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(actionMessage) {
        val msg = actionMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearActionMessage()
        }
    }

    LaunchedEffect(deepLinkConvocatoriaId) {
        if (!deepLinkConvocatoriaId.isNullOrBlank()) {
            viewModel.selectConvocatoria(deepLinkConvocatoriaId)
            currentTab = MainTab.CONVOCATORIAS
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(convocatoriasState, profileState) {
        val profile = (profileState as? UiState.Success)?.data
        val convs = (convocatoriasState as? UiState.Success)?.data.orEmpty()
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
    }

    if (currentTab != MainTab.CONVOCATORIAS) {
        BackHandler { currentTab = MainTab.CONVOCATORIAS }
    }

    val handleSignOut: () -> Unit = {}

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
                            isBusy = isBusy,
                            onSaveProfile = { name, positions, notif ->
                                viewModel.saveProfile(name, positions, notif)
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
                            val attendees = (attendeesState as? UiState.Success)?.data.orEmpty()
                            val useRail = LocalConfiguration.current.screenWidthDp >= 600

                            Scaffold(
                                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                snackbarHost = { SnackbarHost(snackbarHostState) },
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
                                                isBusy = isBusy,
                                                contentPadding = innerPadding,
                                                onSelectConvocatoria = { viewModel.selectConvocatoria(it) },
                                                onCreateConvocatoria = { club, title, loc, dateMs, minP ->
                                                    viewModel.createConvocatoria(club, title, loc, dateMs, minP)
                                                },
                                                onConfirmAttendance = { conv, confirming ->
                                                    viewModel.confirmAttendance(conv, profile, confirming)
                                                },
                                                onAddSubstitute = { conv, subName, pos ->
                                                    viewModel.addManualSubstitute(conv, subName, pos)
                                                },
                                                onRemoveAttendee = { convId, attId ->
                                                    viewModel.removeAttendee(convId, attId)
                                                },
                                                onGenerateTeams = { conv, attList ->
                                                    viewModel.generateRandomTeams(conv, attList)
                                                    currentTab = MainTab.EQUIPOS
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
                                                onGenerateTeams = { conv, attList ->
                                                    viewModel.generateRandomTeams(conv, attList)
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
                                                isBusy = isBusy,
                                                contentPadding = innerPadding,
                                                onSaveProfile = { name, positions, notif ->
                                                    viewModel.saveProfile(name, positions, notif)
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
                            val attendees = (attendeesState as? UiState.Success)?.data.orEmpty()
                            val useRail = LocalConfiguration.current.screenWidthDp >= 600

                            Scaffold(
                                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                snackbarHost = { SnackbarHost(snackbarHostState) },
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
                                                isBusy = isBusy,
                                                contentPadding = innerPadding,
                                                onSelectConvocatoria = { viewModel.selectConvocatoria(it) },
                                                onCreateConvocatoria = { club, title, loc, dateMs, minP ->
                                                    viewModel.createConvocatoria(club, title, loc, dateMs, minP)
                                                },
                                                onConfirmAttendance = { conv, confirming ->
                                                    viewModel.confirmAttendance(conv, profile, confirming)
                                                },
                                                onAddSubstitute = { conv, subName, pos ->
                                                    viewModel.addManualSubstitute(conv, subName, pos)
                                                },
                                                onRemoveAttendee = { convId, attId ->
                                                    viewModel.removeAttendee(convId, attId)
                                                },
                                                onGenerateTeams = { conv, attList ->
                                                    viewModel.generateRandomTeams(conv, attList)
                                                    currentTab = MainTab.EQUIPOS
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
                                                onGenerateTeams = { conv, attList ->
                                                    viewModel.generateRandomTeams(conv, attList)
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
                                                isBusy = isBusy,
                                                contentPadding = innerPadding,
                                                onSaveProfile = { name, positions, notif ->
                                                    viewModel.saveProfile(name, positions, notif)
                                                },
                                                onJoinClub = { code -> viewModel.joinClub(code) },
                                                onTestNotification = {
                                                    NotificationHelper.showConvocatoriaNotification(
                                                        context = context,
                                                        convocatoriaId = selectedConv?.id,
                                                        title = selectedConv?.let { "Aviso: ${it.title}" } ?: "¡Lunes de fútbol!",
                                                        body = "Pulsa aquí para abrir la convocatoria y confirmar tu asistencia."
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

private fun tabIcon(tab: MainTab, selected: Boolean) = when (tab) {
    MainTab.CONVOCATORIAS -> if (selected) Icons.Rounded.EventAvailable else Icons.Outlined.EventAvailable
    MainTab.EQUIPOS -> if (selected) Icons.Rounded.Groups else Icons.Outlined.Groups
    MainTab.PERFIL -> if (selected) Icons.Rounded.Person else Icons.Outlined.Person
}
