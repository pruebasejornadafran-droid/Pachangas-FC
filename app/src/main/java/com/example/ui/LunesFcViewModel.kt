package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.PachangasFcRepository
import com.example.domain.TeamGenerator
import com.example.model.ConsejoDelBarCase
import com.example.model.Convocatoria
import com.example.model.ConvocatoriaStatus
import com.example.model.FootballClub
import com.example.model.MatchAttendee
import com.example.model.MvpRankingEntry
import com.example.model.PlayerPosition
import com.example.model.PlayerProfile
import com.example.model.PlayerStats
import com.example.model.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class PachangasFcViewModel(
    private val repository: PachangasFcRepository = PachangasFcRepository(),
    val currentUserId: String,
) : ViewModel() {

    private val _selectedConvocatoriaId = MutableStateFlow<String?>(null)
    val selectedConvocatoriaId: StateFlow<String?> = _selectedConvocatoriaId.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    val isAdminState: StateFlow<Boolean> = repository.observeIsAdmin(currentUserId)
        .catch { error ->
            if (error is CancellationException) throw error
            emit(false)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = false
        )

    val allPlayersState: StateFlow<UiState<List<PlayerProfile>>> = isAdminState
        .flatMapLatest { isAdmin ->
            if (!isAdmin) {
                flowOf<UiState<List<PlayerProfile>>>(UiState.Success(emptyList()))
            } else {
                repository.observeAllPlayers(currentUserId)
                    .map<List<PlayerProfile>, UiState<List<PlayerProfile>>> { UiState.Success(it) }
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(unwrapError(error, "No se pudieron cargar las fichas de jugadores"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Success(emptyList())
        )

    val profileState: StateFlow<UiState<PlayerProfile?>> = repository.observePlayerProfile(currentUserId)
        .map<PlayerProfile?, UiState<PlayerProfile?>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            emit(unwrapError(error, "No se pudo cargar tu perfil"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val clubsState: StateFlow<UiState<List<FootballClub>>> = repository.observeMyClubs(currentUserId)
        .map<List<FootballClub>, UiState<List<FootballClub>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            emit(unwrapError(error, "No se pudo cargar tu peña"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val consejoCasesState: StateFlow<UiState<List<ConsejoDelBarCase>>> = clubsState
        .flatMapLatest { state ->
            val clubs = (state as? UiState.Success)?.data.orEmpty()
            if (clubs.isEmpty()) {
                flowOf<UiState<List<ConsejoDelBarCase>>>(UiState.Success(emptyList()))
            } else {
                val flows = clubs.map { club ->
                    repository.observeActiveConsejoCases(club.id, currentUserId)
                        .catch { error ->
                            if (error is CancellationException) throw error
                            Log.w(TAG, "Error observando Consejo del BAR en ${club.id}", error)
                            emit(emptyList())
                        }
                }
                combine(flows) { arrays ->
                    arrays.flatMap { it }
                        .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                }.map<List<ConsejoDelBarCase>, UiState<List<ConsejoDelBarCase>>> { UiState.Success(it) }
            }
        }
        .catch { error ->
            if (error is CancellationException) throw error
            emit(unwrapError(error, "No se pudo cargar el Consejo del BAR"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Success(emptyList())
        )

    val convocatoriasState: StateFlow<UiState<List<Convocatoria>>> = repository.observeConvocatorias(currentUserId)
        .map<List<Convocatoria>, UiState<List<Convocatoria>>> { list ->
            if (_selectedConvocatoriaId.value == null && list.isNotEmpty()) {
                val active = list.firstOrNull { ConvocatoriaStatus.fromRaw(it.status) != ConvocatoriaStatus.COMPLETED }
                _selectedConvocatoriaId.value = (active ?: list.first()).id
            }
            UiState.Success(list)
        }
        .catch { error ->
            if (error is CancellationException) throw error
            emit(unwrapError(error, "No se pudieron cargar las convocatorias"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val mvpRankingState: StateFlow<List<MvpRankingEntry>> = combine(convocatoriasState, clubsState) { convState, clubState ->
        val convs = (convState as? UiState.Success)?.data.orEmpty()
        val activeClubId = (clubState as? UiState.Success)?.data?.firstOrNull()?.id
        val scopedConvs = if (activeClubId != null) {
            convs.filter { it.clubId == activeClubId }
        } else {
            convs
        }

        val counts = mutableMapOf<String, Int>()
        val latestName = mutableMapOf<String, String>()

        scopedConvs
            .filter { it.mvpVotingClosed && it.mvpWinnerIds.isNotEmpty() }
            .sortedBy { it.matchDateEpochMs }
            .forEach { conv ->
                conv.mvpWinnerIds.forEachIndexed { index, uid ->
                    if (uid.isNotBlank()) {
                        counts[uid] = (counts[uid] ?: 0) + 1
                        val name = conv.mvpWinnerNames.getOrNull(index)?.takeIf { it.isNotBlank() }
                        if (name != null) {
                            latestName[uid] = name
                        }
                    }
                }
            }

        counts.entries
            .map { (uid, total) ->
                MvpRankingEntry(
                    userId = uid,
                    displayName = latestName[uid] ?: "Jugador",
                    mvpCount = total,
                )
            }
            .sortedWith(compareByDescending<MvpRankingEntry> { it.mvpCount }.thenBy { it.displayName.lowercase() })
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = emptyList()
    )

    val attendeesState: StateFlow<UiState<List<MatchAttendee>>> = _selectedConvocatoriaId
        .flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf<UiState<List<MatchAttendee>>>(UiState.Success(emptyList()))
            } else {
                repository.observeAttendees(convId, currentUserId)
                    .map<List<MatchAttendee>, UiState<List<MatchAttendee>>> { UiState.Success(it) }
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(unwrapError(error, "No se pudo cargar la lista de asistentes"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private fun <T> unwrapError(error: Throwable, fallback: String): UiState<T> {
        Log.w(TAG, "Stream error: $fallback", error)
        return UiState.Error(error.localizedMessage ?: fallback)
    }

    fun selectConvocatoria(convocatoriaId: String?) {
        _selectedConvocatoriaId.value = convocatoriaId
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun saveProfile(
        displayName: String,
        positions: List<PlayerPosition>,
        notificationsEnabled: Boolean,
        stats: PlayerStats = PlayerStats(),
        photoUrl: String = "",
        avatarBase64: String = "",
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.savePlayerProfile(
                displayName = displayName,
                preferredPositions = positions,
                notificationsEnabled = notificationsEnabled,
                stats = stats,
                photoUrl = photoUrl,
                avatarBase64 = avatarBase64,
            )
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = "Perfil guardado"
                onSaved()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al guardar el perfil"
            }
        }
    }

    fun voteConsejoDelBar(clubId: String, offenderId: String, voteYes: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.voteConsejoDelBar(clubId, offenderId, voteYes)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = if (voteYes) {
                    "Voto registrado: SÍ, es un jugón"
                } else {
                    "Voto registrado: NO, ¡que se baje la media!"
                }
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al registrar tu voto"
            }
        }
    }

    fun closeConsejoDelBar(clubId: String, offenderId: String, onClosed: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.closeConsejoDelBar(clubId, offenderId)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = "El Consejo del BAR ha cerrado el caso"
                onClosed()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al cerrar el caso"
            }
        }
    }

    fun voteMvp(
        convocatoria: Convocatoria,
        attendees: List<MatchAttendee>,
        candidateUserId: String,
        onVoted: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.voteMvp(convocatoria, attendees, candidateUserId)
            _isBusy.value = false
            result.onSuccess { closedNow ->
                _actionMessage.value = if (closedNow) {
                    "¡Voto enviado! Votación cerrada: ya tenemos MVP del día"
                } else {
                    "¡Voto de MVP registrado!"
                }
                onVoted()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "No se pudo registrar tu voto de MVP"
            }
        }
    }

    fun finalizeMvpVotingIfReady(
        convocatoria: Convocatoria,
        attendees: List<MatchAttendee>,
        forceClose: Boolean = false,
    ) {
        viewModelScope.launch {
            if (forceClose) _isBusy.value = true
            val result = repository.finalizeMvpVotingIfReady(convocatoria, attendees, forceClose)
            if (forceClose) _isBusy.value = false
            result.onSuccess { closedNow ->
                if (closedNow && forceClose) {
                    _actionMessage.value = "Votación del MVP cerrada y recuento actualizado"
                }
            }.onFailure { err ->
                if (forceClose) {
                    _actionMessage.value = err.localizedMessage ?: "No se pudo cerrar la votación del MVP"
                }
            }
        }
    }

    fun adminUpdatePlayer(
        targetUserId: String,
        displayName: String,
        positions: List<PlayerPosition>,
        stats: PlayerStats,
        statsLocked: Boolean,
        clearPhoto: Boolean = false,
        onUpdated: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.adminUpdatePlayerProfile(
                targetUserId = targetUserId,
                displayName = displayName,
                preferredPositions = positions,
                stats = stats,
                statsLocked = statsLocked,
                clearPhoto = clearPhoto,
            )
            _isBusy.value = false
            result.onSuccess { syncedCount ->
                _actionMessage.value = if (syncedCount > 0) {
                    "Ficha de $displayName actualizada (sincronizada en $syncedCount partido(s) activo(s))"
                } else {
                    "Ficha de $displayName actualizada"
                }
                onUpdated()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al actualizar la ficha"
            }
        }
    }

    fun createClub(name: String, onCreated: (FootballClub) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createClub(name)
            _isBusy.value = false
            result.onSuccess { club ->
                _actionMessage.value = "Peña creada. Código: ${club.inviteCode}"
                onCreated(club)
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al crear la peña"
            }
        }
    }

    fun joinClub(code: String, onJoined: (FootballClub) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.joinClubByCode(code)
            _isBusy.value = false
            result.onSuccess { club ->
                _actionMessage.value = "Te has unido a ${club.name}"
                onJoined(club)
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "No se pudo unir con ese código"
            }
        }
    }

    fun createConvocatoria(
        club: FootballClub,
        title: String,
        location: String,
        matchDateEpochMs: Long,
        minPlayers: Int = 14,
        onCreated: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createConvocatoria(club, title, location, matchDateEpochMs, minPlayers)
            _isBusy.value = false
            result.onSuccess { id ->
                _selectedConvocatoriaId.value = id
                _actionMessage.value = "Convocatoria creada y lista para confirmar"
                onCreated(id)
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al crear la convocatoria"
            }
        }
    }

    fun confirmAttendance(convocatoria: Convocatoria, profile: PlayerProfile, confirming: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.setMyAttendance(convocatoria, profile, confirming)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = if (confirming) {
                    "¡Asistencia confirmada para el partido!"
                } else {
                    "Has indicado que no puedes asistir."
                }
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al actualizar tu asistencia"
            }
        }
    }

    fun addManualSubstitute(
        convocatoria: Convocatoria,
        name: String,
        primaryPosition: PlayerPosition,
        secondaryPosition: PlayerPosition? = null,
        estimatedOverall: Int = 60,
        onAdded: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.addManualSubstitute(
                convocatoria = convocatoria,
                substituteName = name,
                primaryPosition = primaryPosition,
                secondaryPosition = secondaryPosition,
                estimatedOverall = estimatedOverall,
            )
            _isBusy.value = false
            result.onSuccess {
                val posLabel = listOfNotNull(
                    primaryPosition.code,
                    secondaryPosition?.takeIf { it != primaryPosition }?.code
                ).joinToString("/")
                _actionMessage.value = "$name añadido como suplente ($posLabel · Media $estimatedOverall)"
                onAdded()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al añadir suplente"
            }
        }
    }

    fun removeAttendee(convocatoriaId: String, attendeeId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.removeAttendee(convocatoriaId, attendeeId)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = "Jugador retirado de la lista"
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "No se pudo retirar al jugador"
            }
        }
    }

    fun generateRandomTeams(
        convocatoria: Convocatoria,
        attendees: List<MatchAttendee>,
        balanceByRating: Boolean = false,
    ) {
        viewModelScope.launch {
            try {
                val minRequired = convocatoria.minPlayers.toInt().coerceAtLeast(2)
                val teams = TeamGenerator.generateRandomTeams(
                    attendees = attendees,
                    minPlayers = minRequired,
                    balanceByRating = balanceByRating,
                )
                _isBusy.value = true
                val result = repository.saveGeneratedTeams(convocatoria.id, teams)
                _isBusy.value = false
                result.onSuccess {
                    _actionMessage.value = if (balanceByRating) {
                        "¡Equipos equilibrados por posición y media!"
                    } else {
                        "¡Equipos sorteados aleatoriamente por posición!"
                    }
                }.onFailure { err ->
                    _actionMessage.value = err.localizedMessage ?: "Error al guardar los equipos"
                }
            } catch (e: IllegalArgumentException) {
                _actionMessage.value = e.message
            }
        }
    }

    fun markCompleted(convocatoriaId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.markConvocatoriaCompleted(convocatoriaId)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = "Partido cerrado como finalizado"
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al cerrar el partido"
            }
        }
    }

    companion object {
        private const val TAG = "PachangasFcVM"
        private const val STOP_TIMEOUT_MILLIS = 5000L

        fun factory(userId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PachangasFcViewModel(
                        repository = PachangasFcRepository(),
                        currentUserId = userId,
                    ) as T
                }
            }
    }
}