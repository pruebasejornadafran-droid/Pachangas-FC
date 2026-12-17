package com.example

import com.example.domain.TeamGenerator
import com.example.model.AttendanceStatus
import com.example.model.MatchAttendee
import com.example.model.PlayerPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TeamGeneratorTest {

    private fun attendee(
        id: String,
        name: String,
        positions: List<PlayerPosition>,
        guest: Boolean = false,
        status: AttendanceStatus = AttendanceStatus.CONFIRMED,
    ) = MatchAttendee(
        id = id,
        convocatoriaId = "conv_1",
        clubId = "LUNES-1234",
        userId = if (guest) "" else id,
        addedByUid = "u1",
        memberUids = listOf("u1"),
        displayName = name,
        preferredPositions = positions.map { it.code },
        guest = guest,
        attendanceStatus = status.name,
    )

    @Test(expected = IllegalArgumentException::class)
    fun generateRandomTeams_requiresAtLeast14Confirmed() {
        val players = (1..13).map {
            attendee("u$it", "Jugador $it", listOf(PlayerPosition.MED))
        } + attendee("u14", "No Viene", listOf(PlayerPosition.DEL), status = AttendanceStatus.DECLINED)

        TeamGenerator.generateRandomTeams(players, minPlayers = 14)
    }

    @Test
    fun generateRandomTeams_balances14PlayersIncludingManualSubstitutesAndCoversPositions() {
        val players = listOf(
            attendee("p1", "Portero 1", listOf(PlayerPosition.POR)),
            attendee("p2", "Portero 2", listOf(PlayerPosition.POR), guest = true),
            attendee("d1", "Defensa 1", listOf(PlayerPosition.DEF)),
            attendee("d2", "Defensa 2", listOf(PlayerPosition.DEF)),
            attendee("d3", "Defensa 3", listOf(PlayerPosition.DEF)),
            attendee("d4", "Defensa 4", listOf(PlayerPosition.DEF), guest = true),
            attendee("m1", "Medio 1", listOf(PlayerPosition.MED)),
            attendee("m2", "Medio 2", listOf(PlayerPosition.MED)),
            attendee("m3", "Medio 3", listOf(PlayerPosition.MED)),
            attendee("m4", "Medio 4", listOf(PlayerPosition.MED, PlayerPosition.DEF)),
            attendee("f1", "Delantero 1", listOf(PlayerPosition.DEL)),
            attendee("f2", "Delantero 2", listOf(PlayerPosition.DEL)),
            attendee("f3", "Delantero 3", listOf(PlayerPosition.DEL)),
            attendee("f4", "Delantero 4", listOf(PlayerPosition.DEL), guest = true),
        )

        val teams = TeamGenerator.generateRandomTeams(players, minPlayers = 14, random = Random(42))

        assertEquals(7, teams.teamA.size)
        assertEquals(7, teams.teamB.size)

        val allIds = (teams.teamA + teams.teamB).map { it.playerId }.toSet()
        assertEquals(14, allIds.size)

        assertEquals(1, teams.teamA.count { it.assignedPosition == "POR" })
        assertEquals(1, teams.teamB.count { it.assignedPosition == "POR" })
        assertTrue(teams.teamA.any { it.assignedPosition == "DEF" })
        assertTrue(teams.teamA.any { it.assignedPosition == "MED" })
        assertTrue(teams.teamA.any { it.assignedPosition == "DEL" })
        assertTrue(teams.teamB.any { it.assignedPosition == "DEF" })
        assertTrue(teams.teamB.any { it.assignedPosition == "MED" })
        assertTrue(teams.teamB.any { it.assignedPosition == "DEL" })
        assertEquals(3, (teams.teamA + teams.teamB).count { it.guest })
    }
}
