package com.example.data

import android.content.Context
import android.util.Log
import com.example.domain.GeneratedTeams
import com.example.model.AttendanceStatus
import com.example.model.ConsejoDelBarCase
import com.example.model.Convocatoria
import com.example.model.ConvocatoriaStatus
import com.example.model.FootballClub
import com.example.model.MatchAttendee
import com.example.model.PlayerPosition
import com.example.model.PlayerProfile
import com.example.model.PlayerStats
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class PachangasFcRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance()
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Debes iniciar sesión con Google antes de continuar.")
    }

    private fun handleStreamError(error: Throwable, operationType: OperationType, path: String, expectedUid: String): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }

    fun observeIsAdmin(userId: String): Flow<Boolean> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Usuario no coincide con la sesión actual." }
        emitAll(
            db.collection("admins").document(uid)
                .snapshots()
                .map { snapshot -> snapshot.exists() }
                .catch { error ->
                    if (error is CancellationException) throw error
                    emit(false)
                }
        )
    }

    fun observeAllPlayers(adminUserId: String): Flow<List<PlayerProfile>> = flow {
        val uid = requireUserId()
        require(uid == adminUserId) { "Usuario no coincide con la sesión actual." }
        val path = "players"
        emitAll(
            db.collection("players")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(PlayerProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.displayName.lowercase() }
                }
                .catch { error ->
                    handleStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observePlayerProfile(userId: String): Flow<PlayerProfile?> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Usuario no coincide con la sesión actual." }
        val path = "players/$uid"
        emitAll(
            db.collection("players").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(PlayerProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    handleStreamError(error, OperationType.GET, path, uid)
                }
        )
    }

    fun observeMyClubs(userId: String): Flow<List<FootballClub>> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Usuario no coincide con la sesión actual." }
        val path = "clubs"
        emitAll(
            db.collection("clubs")
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(FootballClub::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    handleStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeActiveConsejoCases(clubId: String, userId: String): Flow<List<ConsejoDelBarCase>> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Usuario no coincide con la sesión actual." }
        require(clubId.isNotBlank()) { "ID de peña inválido." }
        val path = "clubs/$clubId/consejo_del_bar"
        emitAll(
            db.collection("clubs")
                .document(clubId)
                .collection("consejo_del_bar")
                .whereEqualTo("status", "ACTIVE")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(ConsejoDelBarCase::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    handleStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeConvocatorias(userId: String): Flow<List<Convocatoria>> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Usuario no coincide con la sesión actual." }
        val path = "convocatorias"
        emitAll(
            db.collection("convocatorias")
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(Convocatoria::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.matchDateEpochMs }
                }
                .catch { error ->
                    handleStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeAttendees(convocatoriaId: String, userId: String): Flow<List<MatchAttendee>> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Usuario no coincide con la sesión actual." }
        require(convocatoriaId.isNotBlank()) { "ID de convocatoria inválido." }
        val path = "convocatorias/$convocatoriaId/attendees"
        emitAll(
            db.collection("convocatorias")
                .document(convocatoriaId)
                .collection("attendees")
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(MatchAttendee::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(compareBy<MatchAttendee> { it.guest }.thenBy { it.displayName.lowercase() })
                }
                .catch { error ->
                    handleStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun savePlayerProfile(
        displayName: String,
        preferredPositions: List<PlayerPosition>,
        notificationsEnabled: Boolean,
        stats: PlayerStats = PlayerStats(),
        photoUrl: String = "",
        avatarBase64: String = "",
    ): Result<Unit> {
        var docPath = "players/unauthenticated"
        return try {
            val uid = requireUserId()
            val cleanName = displayName.trim()
            require(cleanName.length in 2..40) { "El nombre debe tener entre 2 y 40 caracteres." }
            val positionCodes = preferredPositions.map { it.code }.distinct().take(2)
            require(positionCodes.isNotEmpty()) { "Selecciona al menos una posición principal." }
            val cleanPhotoUrl = photoUrl.trim().take(500)
            val cleanAvatarBase64 = avatarBase64.trim()
            require(cleanAvatarBase64.length <= 45_000) { "La imagen de perfil es demasiado grande." }
            val cleanStats = stats.sanitized()
            val cleanStatsMap = cleanStats.toMap()

            val docRef = db.collection("players").document(uid)
            docPath = docRef.path
            val existingSnap = docRef.get().await()
            var statsWereApplied = false
            var statsChanged = true

            if (existingSnap.exists()) {
                val isLocked = existingSnap.getBoolean("statsLocked") == true
                val isCurrentUserAdmin = if (isLocked) {
                    try {
                        db.collection("admins").document(uid).get().await().exists()
                    } catch (_: Exception) {
                        false
                    }
                } else {
                    false
                }

                val previousStatsMap = existingSnap.get("stats") as? Map<*, *>
                statsChanged = previousStatsMap == null || cleanStatsMap.any { (key, newValue) ->
                    (previousStatsMap[key] as? Number)?.toInt() != (newValue as? Number)?.toInt()
                }

                val updates = mutableMapOf<String, Any>(
                    "displayName" to cleanName,
                    "preferredPositions" to positionCodes,
                    "photoUrl" to cleanPhotoUrl,
                    "avatarBase64" to cleanAvatarBase64,
                    "notificationsEnabled" to notificationsEnabled,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                if (!isLocked || isCurrentUserAdmin) {
                    updates["stats"] = cleanStatsMap
                    statsWereApplied = true
                }
                docRef.update(updates).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to cleanName,
                        "preferredPositions" to positionCodes,
                        "stats" to cleanStatsMap,
                        "photoUrl" to cleanPhotoUrl,
                        "avatarBase64" to cleanAvatarBase64,
                        "notificationsEnabled" to notificationsEnabled,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                statsWereApplied = true
            }

            val overall = cleanStats.calculateOverall()
            if (statsWereApplied && overall >= CONSEJO_DEL_BAR_THRESHOLD) {
                summonConsejoDelBarIfNeeded(
                    uid = uid,
                    fallbackClubId = if (existingSnap.exists()) existingSnap.getString("clubId") else null,
                    offenderName = cleanName,
                    offenderPhotoUrl = cleanPhotoUrl,
                    offenderAvatarBase64 = cleanAvatarBase64,
                    statsMap = cleanStatsMap,
                    overall = overall,
                    resetExistingVotes = statsChanged,
                )
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    private suspend fun summonConsejoDelBarIfNeeded(
        uid: String,
        fallbackClubId: String?,
        offenderName: String,
        offenderPhotoUrl: String,
        offenderAvatarBase64: String,
        statsMap: Map<String, Any>,
        overall: Int,
        resetExistingVotes: Boolean,
    ) {
        try {
            val clubIds = db.collection("clubs")
                .whereArrayContains("memberUids", uid)
                .get()
                .await()
                .documents
                .map { it.id }
                .ifEmpty {
                    listOfNotNull(fallbackClubId?.takeIf { it.isNotBlank() })
                }

            for (clubId in clubIds) {
                val caseRef = db.collection("clubs").document(clubId)
                    .collection("consejo_del_bar").document(uid)
                val existingCase = caseRef.get().await()
                val alreadyActive = existingCase.exists() && existingCase.getString("status") == "ACTIVE"

                if (alreadyActive && !resetExistingVotes) {
                    caseRef.update(
                        mapOf(
                            "offenderName" to offenderName,
                            "offenderPhotoUrl" to offenderPhotoUrl,
                            "offenderAvatarBase64" to offenderAvatarBase64,
                        )
                    ).await()
                } else {
                    caseRef.set(
                        mapOf(
                            "clubId" to clubId,
                            "offenderName" to offenderName,
                            "offenderPhotoUrl" to offenderPhotoUrl,
                            "offenderAvatarBase64" to offenderAvatarBase64,
                            "stats" to statsMap,
                            "overall" to overall,
                            "votesYes" to emptyMap<String, Boolean>(),
                            "votesNo" to emptyMap<String, Boolean>(),
                            "status" to "ACTIVE",
                            "createdAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PachangasFcRepo", "No se pudo convocar al Consejo del BAR (revisa firestore.rules)", e)
        }
    }

    suspend fun voteConsejoDelBar(
        clubId: String,
        offenderId: String,
        voteYes: Boolean,
    ): Result<Unit> {
        var docPath = "clubs/$clubId/consejo_del_bar/$offenderId"
        return try {
            val uid = requireUserId()
            require(clubId.isNotBlank() && offenderId.isNotBlank()) { "Caso inválido." }
            val caseRef = db.collection("clubs")
                .document(clubId)
                .collection("consejo_del_bar")
                .document(offenderId)
            docPath = caseRef.path

            if (voteYes) {
                caseRef.update(
                    FieldPath.of("votesYes", uid), true,
                    FieldPath.of("votesNo", uid), FieldValue.delete(),
                ).await()
            } else {
                caseRef.update(
                    FieldPath.of("votesNo", uid), true,
                    FieldPath.of("votesYes", uid), FieldValue.delete(),
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun closeConsejoDelBar(
        clubId: String,
        offenderId: String,
    ): Result<Unit> {
        var docPath = "clubs/$clubId/consejo_del_bar/$offenderId"
        return try {
            requireUserId()
            require(clubId.isNotBlank() && offenderId.isNotBlank()) { "Caso inválido." }
            val caseRef = db.collection("clubs")
                .document(clubId)
                .collection("consejo_del_bar")
                .document(offenderId)
            docPath = caseRef.path
            caseRef.update("status", "COMPLETED").await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun voteMvp(
        convocatoria: Convocatoria,
        attendees: List<MatchAttendee>,
        candidateUserId: String,
    ): Result<Boolean> {
        val docPath = "convocatorias/${convocatoria.id}"
        return try {
            val uid = requireUserId()
            val nowMs = System.currentTimeMillis()
            require(nowMs >= convocatoria.matchDateEpochMs + MVP_VOTING_OPEN_DELAY_MS) {
                "La votación del MVP se abre 1 hora después de la hora del partido."
            }

            val eligiblePlayers = attendees.filter {
                !it.guest &&
                    it.userId.isNotBlank() &&
                    AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED
            }
            val eligibleIds = eligiblePlayers.map { it.userId }.toSet()
            require(uid in eligibleIds) {
                "Solo los jugadores confirmados con cuenta que asistieron pueden votar el MVP."
            }
            require(candidateUserId in eligibleIds) {
                "El jugador seleccionado no está en la lista de asistentes elegibles."
            }
            if (eligibleIds.size > 1) {
                require(candidateUserId != uid) { "No puedes votarte a ti mismo como MVP." }
            }

            val nameByUid = buildPlayerNameLookup(convocatoria, eligiblePlayers)
            val convRef = db.collection("convocatorias").document(convocatoria.id)

            val closedNow = db.runTransaction { transaction ->
                val snap = transaction.get(convRef)
                val alreadyClosed = snap.getBoolean("mvpVotingClosed") == true
                if (alreadyClosed) {
                    throw IllegalStateException("La votación del MVP ya está cerrada.")
                }

                val currentVotes = extractStringMap(snap.get("mvpVotes"))
                val updatedVotes = currentVotes.toMutableMap().apply {
                    put(uid, candidateUserId)
                }

                val allVoted = eligibleIds.isNotEmpty() && eligibleIds.all { it in updatedVotes.keys }
                val deadlineReached = nowMs >= convocatoria.matchDateEpochMs + MVP_VOTING_CLOSE_DELAY_MS
                val shouldClose = allVoted || deadlineReached

                val updates = mutableMapOf<String, Any>(
                    "mvpVotes" to updatedVotes,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                if (shouldClose) {
                    val (winnerIds, winnerNames) = computeMvpWinners(updatedVotes, nameByUid)
                    updates["mvpWinnerIds"] = winnerIds
                    updates["mvpWinnerNames"] = winnerNames
                    updates["mvpVotingClosed"] = true
                }
                transaction.update(convRef, updates)
                shouldClose
            }.await()

            Result.success(closedNow)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun finalizeMvpVotingIfReady(
        convocatoria: Convocatoria,
        attendees: List<MatchAttendee>,
        forceClose: Boolean = false,
    ): Result<Boolean> {
        val docPath = "convocatorias/${convocatoria.id}"
        return try {
            requireUserId()
            if (convocatoria.mvpVotingClosed) return Result.success(false)

            val nowMs = System.currentTimeMillis()
            val eligiblePlayers = attendees.filter {
                !it.guest &&
                    it.userId.isNotBlank() &&
                    AttendanceStatus.fromRaw(it.attendanceStatus) == AttendanceStatus.CONFIRMED
            }
            val eligibleIds = eligiblePlayers.map { it.userId }.toSet()
            val deadlineReached = nowMs >= convocatoria.matchDateEpochMs + MVP_VOTING_CLOSE_DELAY_MS
            val nameByUid = buildPlayerNameLookup(convocatoria, eligiblePlayers)

            val convRef = db.collection("convocatorias").document(convocatoria.id)
            val closedNow = db.runTransaction { transaction ->
                val snap = transaction.get(convRef)
                if (snap.getBoolean("mvpVotingClosed") == true) return@runTransaction false

                val currentVotes = extractStringMap(snap.get("mvpVotes"))
                val allVoted = eligibleIds.isNotEmpty() && eligibleIds.all { it in currentVotes.keys }
                val shouldClose = forceClose || allVoted || deadlineReached
                if (!shouldClose) return@runTransaction false

                val (winnerIds, winnerNames) = computeMvpWinners(currentVotes, nameByUid)
                transaction.update(
                    convRef,
                    mapOf(
                        "mvpWinnerIds" to winnerIds,
                        "mvpWinnerNames" to winnerNames,
                        "mvpVotingClosed" to true,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                true
            }.await()

            Result.success(closedNow)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    private fun extractStringMap(raw: Any?): Map<String, String> {
        val map = raw as? Map<*, *> ?: return emptyMap()
        val result = mutableMapOf<String, String>()
        for ((k, v) in map) {
            val key = k as? String ?: continue
            val value = v as? String ?: continue
            if (key.isNotBlank() && value.isNotBlank()) {
                result[key] = value
            }
        }
        return result
    }

    private fun buildPlayerNameLookup(
        convocatoria: Convocatoria,
        eligiblePlayers: List<MatchAttendee>,
    ): Map<String, String> {
        val lookup = mutableMapOf<String, String>()
        (convocatoria.teamA + convocatoria.teamB).forEach { slot ->
            if (!slot.guest && slot.playerId.isNotBlank() && slot.displayName.isNotBlank()) {
                lookup[slot.playerId] = slot.displayName
            }
        }
        eligiblePlayers.forEach { att ->
            if (att.userId.isNotBlank() && att.displayName.isNotBlank()) {
                lookup[att.userId] = att.displayName
            }
        }
        return lookup
    }

    private fun computeMvpWinners(
        votes: Map<String, String>,
        nameByUid: Map<String, String>,
    ): Pair<List<String>, List<String>> {
        if (votes.isEmpty()) return emptyList<String>() to emptyList()
        val counts = votes.values.groupingBy { it }.eachCount()
        val maxVotes = counts.values.maxOrNull() ?: return emptyList<String>() to emptyList()
        val winnerIds = counts
            .filterValues { it == maxVotes }
            .keys
            .sortedBy { nameByUid[it]?.lowercase() ?: it }
        val winnerNames = winnerIds.map { uid -> nameByUid[uid] ?: "Jugador" }
        return winnerIds to winnerNames
    }

    suspend fun adminUpdatePlayerProfile(
        targetUserId: String,
        displayName: String,
        preferredPositions: List<PlayerPosition>,
        stats: PlayerStats,
        statsLocked: Boolean,
        clearPhoto: Boolean = false,
    ): Result<Int> {
        var docPath = "players/$targetUserId"
        return try {
            requireUserId()
            require(targetUserId.isNotBlank()) { "ID de jugador inválido." }
            val cleanName = displayName.trim()
            require(cleanName.length in 2..40) { "El nombre debe tener entre 2 y 40 caracteres." }
            val positionCodes = preferredPositions.map { it.code }.distinct().take(2)
            require(positionCodes.isNotEmpty()) { "Selecciona al menos una posición principal." }
            val cleanStatsMap = stats.sanitized().toMap()

            val playerUpdates = mutableMapOf<String, Any>(
                "displayName" to cleanName,
                "preferredPositions" to positionCodes,
                "stats" to cleanStatsMap,
                "statsLocked" to statsLocked,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (clearPhoto) {
                playerUpdates["photoUrl"] = ""
                playerUpdates["avatarBase64"] = ""
            }

            val docRef = db.collection("players").document(targetUserId)
            docPath = docRef.path
            docRef.update(playerUpdates).await()

            var syncedCount = 0
            try {
                val convSnap = db.collection("convocatorias")
                    .whereArrayContains("attendeeIds", targetUserId)
                    .get()
                    .await()

                val activeConvs = convSnap.documents.filter { doc ->
                    ConvocatoriaStatus.fromRaw(doc.getString("status")) != ConvocatoriaStatus.COMPLETED
                }

                val attUpdates = mutableMapOf<String, Any>(
                    "displayName" to cleanName,
                    "preferredPositions" to positionCodes,
                    "stats" to cleanStatsMap,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                if (clearPhoto) {
                    attUpdates["photoUrl"] = ""
                    attUpdates["avatarBase64"] = ""
                }

                for (convDoc in activeConvs) {
                    val attRef = convDoc.reference.collection("attendees").document(targetUserId)
                    if (attRef.get().await().exists()) {
                        attRef.update(attUpdates).await()
                        syncedCount++
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PachangasFcRepo", "No se pudieron sincronizar todas las convocatorias activas", e)
            }

            Result.success(syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createClub(clubName: String): Result<FootballClub> {
        var docPath = "clubs/new"
        return try {
            val uid = requireUserId()
            val cleanName = clubName.trim()
            require(cleanName.length in 2..50) { "El nombre de la peña debe tener entre 2 y 50 caracteres." }

            val suffix = UUID.randomUUID().toString().replace("-", "").take(4).uppercase()
            val inviteCode = "LUNES-$suffix"
            val clubRef = db.collection("clubs").document(inviteCode)
            docPath = clubRef.path

            val payload = mapOf(
                "name" to cleanName,
                "ownerId" to uid,
                "inviteCode" to inviteCode,
                "memberUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            clubRef.set(payload).await()

            val playerRef = db.collection("players").document(uid)
            if (playerRef.get().await().exists()) {
                playerRef.update(
                    mapOf(
                        "clubId" to inviteCode,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            Result.success(
                FootballClub(
                    id = inviteCode,
                    name = cleanName,
                    ownerId = uid,
                    inviteCode = inviteCode,
                    memberUids = listOf(uid),
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun joinClubByCode(rawCode: String): Result<FootballClub> {
        var docPath = "clubs/lookup"
        return try {
            val uid = requireUserId()
            val code = rawCode.trim().uppercase()
            require(code.length in 4..20 && code.matches(Regex("^[A-Z0-9\\-]+$"))) {
                "Introduce un código de invitación válido (ej. LUNES-A1B2)."
            }

            val clubRef = db.collection("clubs").document(code)
            docPath = clubRef.path
            val snap = clubRef.get().await()
            val club = snap.toObject(FootballClub::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: throw IllegalArgumentException("No existe ninguna peña con el código $code.")

            if (uid !in club.memberUids) {
                clubRef.update(
                    mapOf(
                        "memberUids" to (club.memberUids + uid),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            val playerRef = db.collection("players").document(uid)
            if (playerRef.get().await().exists()) {
                playerRef.update(
                    mapOf(
                        "clubId" to code,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            val latestId = club.latestConvocatoriaId
            if (!latestId.isNullOrBlank()) {
                syncMemberToConvocatoria(latestId, uid)
            }

            Result.success(club.copy(memberUids = (club.memberUids + uid).distinct()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun syncMemberToConvocatoria(convocatoriaId: String, uid: String) {
        try {
            val convRef = db.collection("convocatorias").document(convocatoriaId)
            val convSnap = convRef.get().await()
            val conv = convSnap.toObject(Convocatoria::class.java) ?: return
            if (uid !in conv.memberUids) {
                convRef.update(
                    mapOf(
                        "memberUids" to (conv.memberUids + uid),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            for (attendeeId in conv.attendeeIds) {
                val attRef = convRef.collection("attendees").document(attendeeId)
                val attSnap = attRef.get().await()
                val att = attSnap.toObject(MatchAttendee::class.java)
                if (att != null && uid !in att.memberUids) {
                    attRef.update(
                        mapOf(
                            "memberUids" to (att.memberUids + uid),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "convocatorias/$convocatoriaId")
        }
    }

    suspend fun createConvocatoria(
        club: FootballClub,
        title: String,
        location: String,
        matchDateEpochMs: Long,
        minPlayers: Int = 14,
    ): Result<String> {
        var docPath = "convocatorias/new"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim()
            val cleanLocation = location.trim()
            require(cleanTitle.length in 3..80) { "El título debe tener entre 3 y 80 caracteres." }
            require(cleanLocation.length <= 80) { "El campo no puede superar los 80 caracteres." }
            require(matchDateEpochMs > 0L) { "Selecciona una fecha válida." }
            require(minPlayers in 2..30) { "El mínimo de jugadores debe estar entre 2 y 30." }

            val convRef = db.collection("convocatorias").document()
            docPath = convRef.path
            val members = (club.memberUids + uid).distinct()

            val payload = mapOf(
                "clubId" to club.id,
                "ownerId" to uid,
                "memberUids" to members,
                "title" to cleanTitle,
                "location" to cleanLocation,
                "matchDateEpochMs" to matchDateEpochMs,
                "minPlayers" to minPlayers.toLong(),
                "status" to ConvocatoriaStatus.OPEN.name,
                "attendeeIds" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            convRef.set(payload).await()

            db.collection("clubs").document(club.id).update(
                mapOf(
                    "latestConvocatoriaId" to convRef.id,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            Result.success(convRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun setMyAttendance(
        convocatoria: Convocatoria,
        profile: PlayerProfile,
        confirming: Boolean,
    ): Result<Unit> {
        var docPath = "convocatorias/${convocatoria.id}/attendees"
        return try {
            val uid = requireUserId()
            val convRef = db.collection("convocatorias").document(convocatoria.id)
            val attRef = convRef.collection("attendees").document(uid)
            docPath = attRef.path

            val status = if (confirming) AttendanceStatus.CONFIRMED.name else AttendanceStatus.DECLINED.name
            val positions = profile.preferredPositions.take(2).ifEmpty { listOf(PlayerPosition.MED.code) }
            val statsMap = profile.stats.sanitized().toMap()
            val cleanPhotoUrl = profile.photoUrl.trim().take(500)
            val cleanAvatarBase64 = profile.avatarBase64.trim().take(45_000)
            val existing = attRef.get().await()

            if (existing.exists()) {
                attRef.update(
                    mapOf(
                        "displayName" to profile.displayName,
                        "preferredPositions" to positions,
                        "stats" to statsMap,
                        "photoUrl" to cleanPhotoUrl,
                        "avatarBase64" to cleanAvatarBase64,
                        "attendanceStatus" to status,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                attRef.set(
                    mapOf(
                        "convocatoriaId" to convocatoria.id,
                        "clubId" to convocatoria.clubId,
                        "userId" to uid,
                        "addedByUid" to uid,
                        "memberUids" to (convocatoria.memberUids + uid).distinct(),
                        "displayName" to profile.displayName,
                        "preferredPositions" to positions,
                        "stats" to statsMap,
                        "photoUrl" to cleanPhotoUrl,
                        "avatarBase64" to cleanAvatarBase64,
                        "guest" to false,
                        "attendanceStatus" to status,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()

                convRef.update(
                    mapOf(
                        "attendeeIds" to FieldValue.arrayUnion(uid),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addManualSubstitute(
        convocatoria: Convocatoria,
        substituteName: String,
        primaryPosition: PlayerPosition,
        secondaryPosition: PlayerPosition? = null,
        estimatedOverall: Int = 60,
    ): Result<Unit> {
        var docPath = "convocatorias/${convocatoria.id}/attendees/guest"
        return try {
            val uid = requireUserId()
            val cleanName = substituteName.trim()
            require(cleanName.length in 2..40) { "El nombre del suplente debe tener entre 2 y 40 caracteres." }

            val positions = listOfNotNull(
                primaryPosition.code,
                secondaryPosition?.takeIf { it != primaryPosition }?.code
            )
            val statsMap = PlayerStats.uniform(estimatedOverall).toMap()

            val convRef = db.collection("convocatorias").document(convocatoria.id)
            val guestId = "guest_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val attRef = convRef.collection("attendees").document(guestId)
            docPath = attRef.path

            attRef.set(
                mapOf(
                    "convocatoriaId" to convocatoria.id,
                    "clubId" to convocatoria.clubId,
                    "userId" to "",
                    "addedByUid" to uid,
                    "memberUids" to (convocatoria.memberUids + uid).distinct(),
                    "displayName" to cleanName,
                    "preferredPositions" to positions,
                    "stats" to statsMap,
                    "photoUrl" to "",
                    "avatarBase64" to "",
                    "guest" to true,
                    "attendanceStatus" to AttendanceStatus.CONFIRMED.name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            convRef.update(
                mapOf(
                    "attendeeIds" to FieldValue.arrayUnion(guestId),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun removeAttendee(convocatoriaId: String, attendeeId: String): Result<Unit> {
        var docPath = "convocatorias/$convocatoriaId/attendees/$attendeeId"
        return try {
            requireUserId()
            val convRef = db.collection("convocatorias").document(convocatoriaId)
            val attRef = convRef.collection("attendees").document(attendeeId)
            docPath = attRef.path
            attRef.delete().await()

            convRef.update(
                mapOf(
                    "attendeeIds" to FieldValue.arrayRemove(attendeeId),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveGeneratedTeams(convocatoriaId: String, teams: GeneratedTeams): Result<Unit> {
        var docPath = "convocatorias/$convocatoriaId"
        return try {
            requireUserId()
            val convRef = db.collection("convocatorias").document(convocatoriaId)
            docPath = convRef.path
            convRef.update(
                mapOf(
                    "teamA" to teams.teamA.map { it.toMap() },
                    "teamB" to teams.teamB.map { it.toMap() },
                    "status" to ConvocatoriaStatus.TEAMS_READY.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markConvocatoriaCompleted(convocatoriaId: String): Result<Unit> {
        var docPath = "convocatorias/$convocatoriaId"
        return try {
            requireUserId()
            val convRef = db.collection("convocatorias").document(convocatoriaId)
            docPath = convRef.path
            convRef.update(
                mapOf(
                    "status" to ConvocatoriaStatus.COMPLETED.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        const val CONSEJO_DEL_BAR_THRESHOLD = 85
        const val MVP_VOTING_OPEN_DELAY_MS = 60L * 60L * 1000L
        const val MVP_VOTING_CLOSE_DELAY_MS = 2L * 60L * 60L * 1000L
    }
}