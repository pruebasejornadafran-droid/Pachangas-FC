package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.LocalLunesFcRepository
import com.example.domain.TeamGenerator
import com.example.model.Convocatoria
import com.example.model.ConvocatoriaStatus
import com.example.model.FootballClub
import com.example.model.MatchAttendee
import com.example.model.PlayerPosition
import com.example.model.PlayerProfile
import com.example.model.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class LunesFcViewModel(
    private val repository: LocalLunesFcRepository = LocalLunesFcRepository(),
    val currentUserId: String = "local-player-1",
) : ViewModel() {

    private val _selectedConvocatoriaId = MutableStateFlow<String?>(null)
    val selectedConvocatoriaId: StateFlow<String?> = _selectedConvocatoriaId.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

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
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.savePlayerProfile(currentUserId, displayName, positions, notificationsEnabled)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = "Perfil guardado"
                onSaved()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Error al guardar el perfil"
            }
        }
    }

    fun createClub(name: String, onCreated: (FootballClub) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createClub(currentUserId, name)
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
            val result = repository.joinClubByCode(currentUserId, code)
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
            val result = repository.createConvocatoria(currentUserId, club, title, location, matchDateEpochMs, minPlayers)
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
            val result = repository.setMyAttendance(currentUserId, convocatoria, profile, confirming)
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
        position: PlayerPosition,
        onAdded: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.addManualSubstitute(currentUserId, convocatoria, name, position)
            _isBusy.value = false
            result.onSuccess {
                _actionMessage.value = "$name añadido como suplente (${position.code})"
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

    fun generateRandomTeams(convocatoria: Convocatoria, attendees: List<MatchAttendee>) {
        viewModelScope.launch {
            try {
                val minRequired = convocatoria.minPlayers.toInt().coerceAtLeast(2)
                val teams = TeamGenerator.generateRandomTeams(attendees, minPlayers = minRequired)
                _isBusy.value = true
                val result = repository.saveGeneratedTeams(convocatoria.id, teams)
                _isBusy.value = false
                result.onSuccess {
                    _actionMessage.value = "¡Equipos sorteados aleatoriamente por posición!"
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

    private companion object {
        const val TAG = "LunesFcVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
"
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

    private companion object {
        const val TAG = "LunesFcVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
