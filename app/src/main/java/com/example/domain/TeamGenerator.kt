package com.example.domain

import com.example.model.AttendanceStatus
import com.example.model.MatchAttendee
import com.example.model.PlayerPosition
import com.example.model.TeamSlot
import kotlin.random.Random

data class GeneratedTeams(
    val teamA: List<TeamSlot>,
    val teamB: List<TeamSlot>,
)

object TeamGenerator {

    /**
     * Randomly generates two balanced teams from confirmed players, assigning
     * players to each position (POR, DEF, MED, DEL) based on their preferred positions.
     */
    fun generateRandomTeams(
        attendees: List<MatchAttendee>,
        minPlayers: Int = 14,
        random: Random = Random.Default,
    ): GeneratedTeams {
        val confirmed = attendees.filter {
            AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED
        }
        require(confirmed.size >= minPlayers) {
            "Se necesitan al menos $minPlayers jugadores confirmados (actual: ${confirmed.size})."
        }

        val pool = confirmed.shuffled(random).toMutableList()
        val total = pool.size
        val targetA = (total + 1) / 2
        val targetB = total / 2

        val slotsA = buildPositionTemplate(targetA)
        val slotsB = buildPositionTemplate(targetB)

        val teamA = mutableListOf<TeamSlot>()
        val teamB = mutableListOf<TeamSlot>()

        // Interleave slot filling (POR first, then DEF, MED, DEL) so both teams get equal priority
        val maxSlots = maxOf(slotsA.size, slotsB.size)
        for (index in 0 until maxSlots) {
            if (index < slotsA.size && pool.isNotEmpty()) {
                val pos = slotsA[index]
                teamA += pickBestPlayerForPosition(pool, pos, random)
            }
            if (index < slotsB.size && pool.isNotEmpty()) {
                val pos = slotsB[index]
                teamB += pickBestPlayerForPosition(pool, pos, random)
            }
        }

        val positionOrder = listOf("POR", "DEF", "MED", "DEL")
        return GeneratedTeams(
            teamA = teamA.sortedBy { positionOrder.indexOf(it.assignedPosition) },
            teamB = teamB.sortedBy { positionOrder.indexOf(it.assignedPosition) },
        )
    }

    private fun buildPositionTemplate(teamSize: Int): List<PlayerPosition> {
        if (teamSize <= 0) return emptyList()
        val result = mutableListOf<PlayerPosition>()
        // 1 Goalkeeper
        result += PlayerPosition.POR
        if (teamSize == 1) return result

        // Standard 7v7 base: 1 POR, 2 DEF, 2 MED, 2 DEL; scales cleanly for larger rosters
        val cycle = listOf(
            PlayerPosition.DEF,
            PlayerPosition.MED,
            PlayerPosition.DEL,
            PlayerPosition.DEF,
            PlayerPosition.MED,
            PlayerPosition.DEL,
            PlayerPosition.MED,
            PlayerPosition.DEF,
            PlayerPosition.DEL,
        )
        var idx = 0
        while (result.size < teamSize) {
            result += cycle[idx % cycle.size]
            idx++
        }
        return result
    }

    private fun pickBestPlayerForPosition(
        pool: MutableList<MatchAttendee>,
        position: PlayerPosition,
        random: Random,
    ): TeamSlot {
        // 1. Prefer specialists who have this position and fewer total preferred positions
        val matching = pool.filter { attendee ->
            attendee.preferredPositions.any { it.equals(position.code, ignoreCase = true) }
        }

        val chosen: MatchAttendee
        val isNatural: Boolean
        if (matching.isNotEmpty()) {
            // Sort by fewest preferred positions so single-position goalkeepers/strikers get priority,
            // while keeping random tie-breaking from initial shuffle.
            val minFlex = matching.minOf { it.preferredPositions.size }
            val topCandidates = matching.filter { it.preferredPositions.size == minFlex }
            chosen = topCandidates[random.nextInt(topCandidates.size)]
            isNatural = true
        } else {
            chosen = pool[random.nextInt(pool.size)]
            isNatural = false
        }

        pool.remove(chosen)
        return TeamSlot(
            playerId = chosen.id,
            displayName = chosen.displayName,
            assignedPosition = position.code,
            preferredPositions = chosen.preferredPositions,
            guest = chosen.guest,
            naturalPosition = isNatural,
        )
    }
}
