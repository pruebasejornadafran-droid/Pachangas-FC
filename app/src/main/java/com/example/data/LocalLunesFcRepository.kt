package com.example.data

import com.example.domain.GeneratedTeams
import com.example.model.AttendanceStatus
import com.example.model.Convocatoria
import com.example.model.ConvocatoriaStatus
import com.example.model.FootballClub
import com.example.model.MatchAttendee
import com.example.model.PlayerPosition
import com.example.model.PlayerProfile
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class LocalLunesFcRepository {

    private val lock = Any()

    private val profilesFlow = MutableStateFlow>(emptyMap())
    private val clubsFlow = MutableStateFlow<List<FootballClub>>(emptyList())
    private val convocatoriasFlow = MutableStateFlow<List<Convocatoria>>(emptyList())
    private val attendeesFlow = MutableStateFlow>>(emptyMap())

    fun observePlayerProfile(userId: String): Flow<PlayerProfile?> =
        profilesFlow.map { map -> map[userId] }

    fun observeMyClubs(userId: String): Flow<List<FootballClub>> =
        clubsFlow.map { list -> list.filter { club -> userId in club.memberUids } }

    fun observeConvocatorias(userId: String): Flow<List<Convocatoria>> =
        convocatoriasFlow.map { list ->
            list.filter { conv -> userId in conv.memberUids }
                .sortedByDescending { conv -> conv.matchDateEpochMs }
        }

    fun observeAttendees(convocatoriaId: String, userId: String): Flow<List<MatchAttendee>> =
        attendeesFlow.map { map ->
            val current = map[convocatoriaId] ?: emptyList()
            current
                .filter { att -> att.memberUids.isEmpty() || userId in att.memberUids }
                .sortedWith(
                    compareBy<MatchAttendee> { it.guest }
                        .thenBy { it.displayName.lowercase() }
                )
        }

    suspend fun savePlayerProfile(
        userId: String,
        displayName: String,
        preferredPositions: List<PlayerPosition>,
        notificationsEnabled: Boolean,
    ): Result<Unit> = runCatching {
        val cleanName = displayName.trim()
        require(cleanName.length in 2..40) { "El nombre debe tener entre 2 y 40 caracteres." }
        val positionCodes = preferredPositions.map { it.code }.distinct().take(4)
        require(positionCodes.isNotEmpty()) { "Selecciona al menos una posición preferida." }

        synchronized(lock) {
            val current = profilesFlow.value
            val existing = current[userId]
            val updated = PlayerProfile(
                id = existing?.id?.ifBlank { userId } ?: userId,
                userId = userId,
                displayName = cleanName,
                preferredPositions = positionCodes,
                clubId = existing?.clubId,
                notificationsEnabled = notificationsEnabled,
            )
            profilesFlow.value = current + (userId to updated)
        }
    }

    suspend fun createClub(userId: String, clubName: String): Result<FootballClub> = runCatching {
        val cleanName = clubName.trim()
        require(cleanName.length in 2..50) { "El nombre de la peña debe tener entre 2 y 50 caracteres." }

        val suffix = UUID.randomUUID().toString().replace("-", "").take(4).uppercase()
        val inviteCode = "LUNES-$suffix"
        val newClub = FootballClub(
            id = inviteCode,
            name = cleanName,
            ownerId = userId,
            inviteCode = inviteCode,
            memberUids = listOf(userId),
        )

        synchronized(lock) {
            clubsFlow.value = clubsFlow.value + newClub
            val currentProfiles = profilesFlow.value
            val p = currentProfiles[userId]
            if (p != null) {
                profilesFlow.value = currentProfiles + (userId to p.copy(clubId = inviteCode))
            }
        }
        newClub
    }

    suspend fun joinClubByCode(userId: String, rawCode: String): Result<FootballClub> = runCatching {
        val code = rawCode.trim().uppercase()
        require(code.length in 4..20 && code.matches(Regex("^[A-Z0-9\\-]+$"))) {
            "Introduce un código de invitación válido (ej. LUNES-A1B2)."
        }

        synchronized(lock) {
            val existingClub = clubsFlow.value.firstOrNull {
                it.id.equals(code, ignoreCase = true) || it.inviteCode.equals(code, ignoreCase = true)
            }

            val targetClub = if (existingClub != null) {
                val updated = existingClub.copy(memberUids = (existingClub.memberUids + userId).distinct())
                clubsFlow.value = clubsFlow.value.map { if (it.id == existingClub.id) updated else it }
                updated
            } else {
                val joined = FootballClub(
                    id = code,
                    name = "Peña $code",
                    ownerId = userId,
                    inviteCode = code,
                    memberUids = listOf(userId),
                )
                clubsFlow.value = clubsFlow.value + joined
                joined
            }

            val currentProfiles = profilesFlow.value
            val p = currentProfiles[userId]
            if (p != null) {
                profilesFlow.value = currentProfiles + (userId to p.copy(clubId = targetClub.id))
            }
            targetClub
        }
    }

    suspend fun createConvocatoria(
        userId: String,
        club: FootballClub,
        title: String,
        location: String,
        matchDateEpochMs: Long,
        minPlayers: Int = 14,
    ): Result<String> = runCatching {
        val cleanTitle = title.trim()
        val cleanLocation = location.trim()
        require(cleanTitle.length in 3..80) { "El título debe tener entre 3 y 80 caracteres." }
        require(cleanLocation.length <= 80) { "El campo no puede superar los 80 caracteres." }
        require(matchDateEpochMs > 0L) { "Selecciona una fecha válida." }
        require(minPlayers in 2..30) { "El mínimo de jugadores debe estar entre 2 y 30." }

        val convId = "conv_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val members = (club.memberUids + userId).distinct()

        val newConv = Convocatoria(
            id = convId,
            clubId = club.id,
            ownerId = userId,
            memberUids = members,
            title = cleanTitle,
            location = cleanLocation,
            matchDateEpochMs = matchDateEpochMs,
            minPlayers = minPlayers.toLong(),
            status = ConvocatoriaStatus.OPEN.name,
            attendeeIds = emptyList(),
        )

        synchronized(lock) {
            convocatoriasFlow.value = convocatoriasFlow.value + newConv
            clubsFlow.value = clubsFlow.value.map {
                if (it.id == club.id) it.copy(latestConvocatoriaId = convId) else it
            }
        }
        convId
    }

    suspend fun setMyAttendance(
        userId: String,
        convocatoria: Convocatoria,
        profile: PlayerProfile,
        confirming: Boolean,
    ): Result<Unit> = runCatching {
        val status = if (confirming) AttendanceStatus.CONFIRMED.name else AttendanceStatus.DECLINED.name
        val positions = profile.preferredPositions.ifEmpty { listOf(PlayerPosition.MED.code) }
        val members = (convocatoria.memberUids + userId).distinct()

        synchronized(lock) {
            val map = attendeesFlow.value
            val currentList = map[convocatoria.id] ?: emptyList()
            val existingIndex = currentList.indexOfFirst { it.id == userId || it.userId == userId }
            val updatedList = if (existingIndex >= 0) {
                currentList.mapIndexed { idx, item ->
                    if (idx == existingIndex) {
                        item.copy(
                            displayName = profile.displayName,
                            preferredPositions = positions,
                            attendanceStatus = status,
                            memberUids = members,
                        )
                    } else item
                }
            } else {
                currentList + MatchAttendee(
                    id = userId,
                    convocatoriaId = convocatoria.id,
                    clubId = convocatoria.clubId,
                    userId = userId,
                    addedByUid = userId,
                    memberUids = members,
                    displayName = profile.displayName,
                    preferredPositions = positions,
                    guest = false,
                    attendanceStatus = status,
                )
            }
            attendeesFlow.value = map + (convocatoria.id to updatedList)

            convocatoriasFlow.value = convocatoriasFlow.value.map {
                if (it.id == convocatoria.id) {
                    it.copy(
                        memberUids = members,
                        attendeeIds = (it.attendeeIds + userId).distinct()
                    )
                } else it
            }
        }
    }

    suspend fun addManualSubstitute(
        userId: String,
        convocatoria: Convocatoria,
        substituteName: String,
        position: PlayerPosition,
    ): Result<Unit> = runCatching {
        val cleanName = substituteName.trim()
        require(cleanName.length in 2..40) { "El nombre del suplente debe tener entre 2 y 40 caracteres." }

        val guestId = "guest_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val members = (convocatoria.memberUids + userId).distinct()
        val guest = MatchAttendee(
            id = guestId,
            convocatoriaId = convocatoria.id,
            clubId = convocatoria.clubId,
            userId = "",
            addedByUid = userId,
            memberUids = members,
            displayName = cleanName,
            preferredPositions = listOf(position.code),
            guest = true,
            attendanceStatus = AttendanceStatus.CONFIRMED.name,
        )

        synchronized(lock) {
            val map = attendeesFlow.value
            val currentList = map[convocatoria.id] ?: emptyList()
            attendeesFlow.value = map + (convocatoria.id to (currentList + guest))

            convocatoriasFlow.value = convocatoriasFlow.value.map {
                if (it.id == convocatoria.id) {
                    it.copy(
                        memberUids = members,
                        attendeeIds = (it.attendeeIds + guestId).distinct()
                    )
                } else it
            }
        }
    }

    suspend fun removeAttendee(convocatoriaId: String, attendeeId: String): Result<Unit> = runCatching {
        synchronized(lock) {
            val map = attendeesFlow.value
            val currentList = map[convocatoriaId] ?: emptyList()
            attendeesFlow.value = map + (convocatoriaId to currentList.filterNot { it.id == attendeeId })

            convocatoriasFlow.value = convocatoriasFlow.value.map {
                if (it.id == convocatoriaId) {
                    it.copy(attendeeIds = it.attendeeIds.filterNot { id -> id == attendeeId })
                } else it
            }
        }
    }

    suspend fun saveGeneratedTeams(convocatoriaId: String, teams: GeneratedTeams): Result<Unit> = runCatching {
        synchronized(lock) {
            convocatoriasFlow.value = convocatoriasFlow.value.map {
                if (it.id == convocatoriaId) {
                    it.copy(
                        teamA = teams.teamA,
                        teamB = teams.teamB,
                        status = ConvocatoriaStatus.TEAMS_READY.name,
                    )
                } else it
            }
        }
    }

    suspend fun markConvocatoriaCompleted(convocatoriaId: String): Result<Unit> = runCatching {
        synchronized(lock) {
            convocatoriasFlow.value = convocatoriasFlow.value.map {
                if (it.id == convocatoriaId) it.copy(status = ConvocatoriaStatus.COMPLETED.name)
                else it
            }
        }
    }
}
