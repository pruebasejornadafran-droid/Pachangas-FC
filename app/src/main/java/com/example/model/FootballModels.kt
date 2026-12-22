package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlin.math.roundToInt

enum class PlayerPosition(
    val code: String,
    val label: String,
    val shortLabel: String,
) {
    POR("POR", "Portero", "POR"),
    DEF("DEF", "Defensa", "DEF"),
    MED("MED", "Centrocampista", "MED"),
    DEL("DEL", "Delantero", "DEL");

    companion object {
        fun fromCode(raw: String?): PlayerPosition =
            entries.firstOrNull { it.code.equals(raw, ignoreCase = true) } ?: MED
    }
}

enum class ConvocatoriaStatus {
    OPEN,
    TEAMS_READY,
    COMPLETED;

    companion object {
        fun fromRaw(raw: String?): ConvocatoriaStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OPEN
    }
}

enum class AttendanceStatus {
    CONFIRMED,
    DECLINED;

    companion object {
        fun fromRaw(raw: String?): AttendanceStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DECLINED
    }
}

@Keep
@IgnoreExtraProperties
data class PlayerStats(
    val ritmo: Int = 60,
    val tiro: Int = 60,
    val pase: Int = 60,
    val regate: Int = 60,
    val defensa: Int = 60,
    val fisico: Int = 60,
) {
    fun sanitized(): PlayerStats = PlayerStats(
        ritmo = ritmo.coerceIn(1, 99),
        tiro = tiro.coerceIn(1, 99),
        pase = pase.coerceIn(1, 99),
        regate = regate.coerceIn(1, 99),
        defensa = defensa.coerceIn(1, 99),
        fisico = fisico.coerceIn(1, 99),
    )

    fun calculateOverall(): Int {
        val s = sanitized()
        return ((s.ritmo + s.tiro + s.pase + s.regate + s.defensa + s.fisico) / 6.0)
            .roundToInt()
            .coerceIn(1, 99)
    }

    fun toMap(): Map<String, Any> {
        val s = sanitized()
        return mapOf(
            "ritmo" to s.ritmo,
            "tiro" to s.tiro,
            "pase" to s.pase,
            "regate" to s.regate,
            "defensa" to s.defensa,
            "fisico" to s.fisico,
        )
    }

    companion object {
        fun uniform(value: Int): PlayerStats {
            val v = value.coerceIn(1, 99)
            return PlayerStats(v, v, v, v, v, v)
        }
    }
}

@Keep
@IgnoreExtraProperties
data class PlayerProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val preferredPositions: List<String> = listOf(PlayerPosition.MED.code),
    val stats: PlayerStats = PlayerStats(),
    val statsLocked: Boolean = false,
    val photoUrl: String = "",
    val avatarBase64: String = "",
    val clubId: String? = null,
    val notificationsEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun primaryPosition(): PlayerPosition =
        PlayerPosition.fromCode(preferredPositions.firstOrNull())

    fun secondaryPosition(): PlayerPosition? =
        preferredPositions.getOrNull(1)
            ?.let { PlayerPosition.fromCode(it) }
            ?.takeIf { it != primaryPosition() }
}

@Keep
@IgnoreExtraProperties
data class FootballClub(
    @DocumentId val id: String = "",
    val name: String = "",
    val ownerId: String = "",
    val inviteCode: String = "",
    val memberUids: List<String> = emptyList(),
    val latestConvocatoriaId: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ConsejoDelBarCase(
    @DocumentId val id: String = "",
    val clubId: String = "",
    val offenderName: String = "",
    val offenderPhotoUrl: String = "",
    val offenderAvatarBase64: String = "",
    val stats: PlayerStats = PlayerStats(),
    val overall: Int = 60,
    val votesYes: Map<String, Boolean> = emptyMap(),
    val votesNo: Map<String, Boolean> = emptyMap(),
    val status: String = "ACTIVE",
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class TeamSlot(
    val playerId: String = "",
    val displayName: String = "",
    val assignedPosition: String = PlayerPosition.MED.code,
    val preferredPositions: List<String> = emptyList(),
    val guest: Boolean = false,
    val naturalPosition: Boolean = true,
    val overall: Int = 60,
) {
    fun toMap(): Map<String, Any> = mapOf(
        "playerId" to playerId,
        "displayName" to displayName,
        "assignedPosition" to assignedPosition,
        "preferredPositions" to preferredPositions,
        "guest" to guest,
        "naturalPosition" to naturalPosition,
        "overall" to overall.coerceIn(1, 99),
    )
}

@Keep
@IgnoreExtraProperties
data class Convocatoria(
    @DocumentId val id: String = "",
    val clubId: String = "",
    val ownerId: String = "",
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val location: String = "",
    val matchDateEpochMs: Long = 0L,
    val minPlayers: Long = 14L,
    val status: String = ConvocatoriaStatus.OPEN.name,
    val attendeeIds: List<String> = emptyList(),
    val teamA: List<TeamSlot> = emptyList(),
    val teamB: List<TeamSlot> = emptyList(),
    val mvpVotes: Map<String, String> = emptyMap(),
    val mvpWinnerIds: List<String> = emptyList(),
    val mvpWinnerNames: List<String> = emptyList(),
    val mvpVotingClosed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

data class MvpRankingEntry(
    val userId: String,
    val displayName: String,
    val mvpCount: Int,
)

@Keep
@IgnoreExtraProperties
data class MatchAttendee(
    @DocumentId val id: String = "",
    val convocatoriaId: String = "",
    val clubId: String = "",
    val userId: String = "",
    val addedByUid: String = "",
    val memberUids: List<String> = emptyList(),
    val displayName: String = "",
    val preferredPositions: List<String> = listOf(PlayerPosition.MED.code),
    val stats: PlayerStats = PlayerStats(),
    val photoUrl: String = "",
    val avatarBase64: String = "",
    val guest: Boolean = false,
    val attendanceStatus: String = AttendanceStatus.CONFIRMED.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}