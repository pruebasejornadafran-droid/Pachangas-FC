package com.example.domain

import com.example.model.AttendanceStatus
import com.example.model.MatchAttendee
import com.example.model.PlayerPosition
import com.example.model.TeamSlot
import kotlin.math.abs
import kotlin.random.Random

data class GeneratedTeams(
    val teamA: List<TeamSlot>,
    val teamB: List<TeamSlot>,
)

object TeamGenerator {

    /**
     * Genera dos equipos priorizando primero la posición principal (índice 0),
     * después la secundaria (índice 1+) y por último comodines fuera de posición.
     * Si balanceByRating = true, nivela además la suma de medias entre ambos equipos.
     */
    fun generateRandomTeams(
        attendees: List<MatchAttendee>,
        minPlayers: Int = 14,
        random: Random = Random.Default,
        balanceByRating: Boolean = false,
    ): GeneratedTeams {
        val confirmed = attendees.filter {
            AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED
        }
        require(confirmed.size >= minPlayers) {
            "Se necesitan al menos $minPlayers jugadores confirmados (actual:${confirmed.size})."
        }

        val pool = confirmed.shuffled(random).toMutableList()
        val total = pool.size
        val targetA = (total + 1) / 2
        val targetB = total / 2

        val slotsA = buildPositionTemplate(targetA)
        val slotsB = buildPositionTemplate(targetB)

        val teamA = mutableListOf<TeamSlot>()
        val teamB = mutableListOf<TeamSlot>()

        val maxSlots = maxOf(slotsA.size, slotsB.size)
        for (index in 0 until maxSlots) {
            val needA = index < slotsA.size && pool.isNotEmpty()
            val needB = index < slotsB.size && pool.isNotEmpty()

            val aFirst = if (balanceByRating && needA && needB) {
                val sumA = teamA.sumOf { it.overall }
                val sumB = teamB.sumOf { it.overall }
                if (sumA == sumB) random.nextBoolean() else sumA < sumB
            } else {
                true
            }

            if (aFirst) {
                if (needA && pool.isNotEmpty()) {
                    teamA += pickBestPlayerForPosition(pool, slotsA[index], random, balanceByRating)
                }
                if (needB && pool.isNotEmpty()) {
                    teamB += pickBestPlayerForPosition(pool, slotsB[index], random, balanceByRating)
                }
            } else {
                if (needB && pool.isNotEmpty()) {
                    teamB += pickBestPlayerForPosition(pool, slotsB[index], random, balanceByRating)
                }
                if (needA && pool.isNotEmpty()) {
                    teamA += pickBestPlayerForPosition(pool, slotsA[index], random, balanceByRating)
                }
            }
        }

        if (balanceByRating) {
            balanceTeamsBySamePositionSwaps(teamA, teamB)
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
        result += PlayerPosition.POR
        if (teamSize == 1) return result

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
        balanceByRating: Boolean,
    ): TeamSlot {
        val primaryMatches = pool.filter { attendee ->
            attendee.preferredPositions.firstOrNull().equals(position.code, ignoreCase = true)
        }
        val secondaryMatches = if (primaryMatches.isEmpty()) {
            pool.filter { attendee ->
                attendee.preferredPositions.drop(1).any { it.equals(position.code, ignoreCase = true) }
            }
        } else {
            emptyList()
        }

        val tier = when {
            primaryMatches.isNotEmpty() -> primaryMatches
            secondaryMatches.isNotEmpty() -> secondaryMatches
            else -> pool
        }
        val isNatural = primaryMatches.isNotEmpty() || secondaryMatches.isNotEmpty()

        val chosen = if (balanceByRating) {
            val maxRating = tier.maxOf { it.stats.calculateOverall() }
            val top = tier.filter { it.stats.calculateOverall() == maxRating }
            top[random.nextInt(top.size)]
        } else if (isNatural) {
            val minFlex = tier.minOf { it.preferredPositions.size }
            val topCandidates = tier.filter { it.preferredPositions.size == minFlex }
            topCandidates[random.nextInt(topCandidates.size)]
        } else {
            tier[random.nextInt(tier.size)]
        }

        pool.remove(chosen)
        return TeamSlot(
            playerId = chosen.id,
            displayName = chosen.displayName,
            assignedPosition = position.code,
            preferredPositions = chosen.preferredPositions,
            guest = chosen.guest,
            naturalPosition = isNatural,
            overall = chosen.stats.calculateOverall(),
        )
    }

    private fun balanceTeamsBySamePositionSwaps(
        teamA: MutableList<TeamSlot>,
        teamB: MutableList<TeamSlot>,
    ) {
        var improved = true
        while (improved) {
            improved = false
            val sumA = teamA.sumOf { it.overall }
            val sumB = teamB.sumOf { it.overall }
            val currentDiff = abs(sumA - sumB)
            if (currentDiff <= 1) break

            var bestI = -1
            var bestJ = -1
            var bestDiff = currentDiff

            for (i in teamA.indices) {
                for (j in teamB.indices) {
                    if (teamA[i].assignedPosition != teamB[j].assignedPosition) continue
                    val newDiff = abs((sumA - teamA[i].overall + teamB[j].overall) - (sumB - teamB[j].overall + teamA[i].overall))
                    if (newDiff < bestDiff) {
                        bestDiff = newDiff
                        bestI = i
                        bestJ = j
                    }
                }
            }

            if (bestI != -1 && bestJ != -1) {
                val tmp = teamA[bestI]
                teamA[bestI] = teamB[bestJ]
                teamB[bestJ] = tmp
                improved = true
            }
        }
    }
}