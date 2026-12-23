import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";

const rawCreds = process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
const rawUrl = (process.env.PWA_URL || "").trim();

if (!rawCreds) {
  console.error("Falta el secreto FIREBASE_SERVICE_ACCOUNT_JSON.");
  process.exit(1);
}
if (!rawUrl) {
  console.error("Falta el secreto PWA_URL.");
  process.exit(1);
}

let serviceAccount;
try {
  serviceAccount = JSON.parse(rawCreds);
} catch {
  console.error("FIREBASE_SERVICE_ACCOUNT_JSON no es un JSON válido.");
  process.exit(1);
}

const pwaUrl = rawUrl.endsWith("/") ? rawUrl : `${rawUrl}/`;
const iconUrl = new URL("icons/icon-192.png", pwaUrl).toString();

initializeApp({
  credential: cert(serviceAccount)
});

const db = getFirestore();
const messaging = getMessaging();

const HOUR_MS = 60 * 60 * 1000;
const DAY_MS = 24 * HOUR_MS;
const MVP_OPEN_DELAY_MS = HOUR_MS;
const MVP_CLOSE_DELAY_MS = 2 * HOUR_MS;
const TIMEZONE = "Europe/Madrid";
const WEEKDAY_MAP = { Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6, Sun: 7 };
const WEEKDAY_PLURAL = {
  1: "Lunes",
  2: "Martes",
  3: "Miércoles",
  4: "Jueves",
  5: "Viernes",
  6: "Sábados",
  7: "Domingos"
};
const now = Date.now();

function pad2(n) {
  return String(Math.floor(Math.max(0, Number(n) || 0))).padStart(2, "0");
}

function getMadridParts(epochMs) {
  const fmt = new Intl.DateTimeFormat("en-US", {
    timeZone: TIMEZONE,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    weekday: "short",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false
  });
  const map = {};
  for (const part of fmt.formatToParts(new Date(epochMs))) {
    map[part.type] = part.value;
  }
  const hour = Number(map.hour) === 24 ? 0 : Number(map.hour);
  return {
    year: Number(map.year),
    month: Number(map.month),
    day: Number(map.day),
    weekday: WEEKDAY_MAP[map.weekday] || 1,
    hour,
    minute: Number(map.minute)
  };
}

function madridLocalToEpochMs(year, month, day, hour, minute) {
  let guessUtc = Date.UTC(year, month - 1, day, hour, minute);
  const targetAsUtc = Date.UTC(year, month - 1, day, hour, minute);
  for (let i = 0; i < 2; i++) {
    const loc = getMadridParts(guessUtc);
    const locAsUtc = Date.UTC(loc.year, loc.month - 1, loc.day, loc.hour, loc.minute);
    const offsetMs = locAsUtc - guessUtc;
    guessUtc = targetAsUtc - offsetMs;
  }
  return guessUtc;
}

function getNextScheduledMatch(schedule) {
  const targetDay = Math.min(7, Math.max(1, Number(schedule.dayOfWeek) || 1));
  const hour = Math.min(23, Math.max(0, Number.isFinite(Number(schedule.hour)) ? Number(schedule.hour) : 22));
  const minute = Math.min(59, Math.max(0, Number(schedule.minute) || 0));

  const cur = getMadridParts(now);
  const daysAhead = (targetDay - cur.weekday + 7) % 7;

  const computeFor = (offsetDays) => {
    const d = new Date(Date.UTC(cur.year, cur.month - 1, cur.day + offsetDays));
    const y = d.getUTCFullYear();
    const m = d.getUTCMonth() + 1;
    const day = d.getUTCDate();
    const epochMs = madridLocalToEpochMs(y, m, day, hour, minute);
    return { epochMs, dateKey: `${y}-${pad2(m)}-${pad2(day)}` };
  };

  let next = computeFor(daysAhead);
  if (next.epochMs <= now) {
    next = computeFor(daysAhead + 7);
  }
  return next;
}

function extractStringMap(raw) {
  const out = {};
  if (!raw || typeof raw !== "object") return out;
  for (const [k, v] of Object.entries(raw)) {
    if (typeof k === "string" && typeof v === "string" && k && v) out[k] = v;
  }
  return out;
}

const NERF_NONE_VALUE = "__NONE__";
const NERF_MIN_VOTES = 2;
const DEFAULT_NERF_PENALTY = 2;

function computeNerfOutcome(votes, nameLookup) {
  const counts = {};
  for (const target of Object.values(votes || {})) {
    if (!target || target === NERF_NONE_VALUE) continue;
    counts[target] = (counts[target] || 0) + 1;
  }
  const entries = Object.entries(counts);
  if (entries.length === 0) return { targetIds: [], targetNames: [] };
  const maxVotes = Math.max(...entries.map(([, c]) => c));
  if (maxVotes < NERF_MIN_VOTES) return { targetIds: [], targetNames: [] };
  const tied = entries.filter(([, c]) => c === maxVotes).map(([id]) => id);
  if (tied.length > 1) return { targetIds: [], targetNames: [] };
  const winnerId = tied[0];
  return {
    targetIds: [winnerId],
    targetNames: [nameLookup[winnerId] || "Jugador"]
  };
}

function applyPenaltyToMap(raw, pts, keys) {
  const src = raw || {};
  const out = {};
  for (const k of keys) {
    const n = Math.round(Number(src[k]));
    const base = Number.isFinite(n) ? n : 60;
    out[k] = Math.min(99, Math.max(1, base - pts));
  }
  return out;
}

function computeWinners(votes, nameLookup) {
  const vals = Object.values(votes);
  if (vals.length === 0) return { winnerIds: [], winnerNames: [] };
  const counts = {};
  for (const id of vals) counts[id] = (counts[id] || 0) + 1;
  const max = Math.max(...Object.values(counts));
  const winnerIds = Object.keys(counts)
    .filter((id) => counts[id] === max)
    .sort((a, b) => (nameLookup[a] || a).localeCompare(nameLookup[b] || b, "es"));
  const winnerNames = winnerIds.map((id) => nameLookup[id] || "Jugador");
  return { winnerIds, winnerNames };
}

function formatDateEs(epochMs) {
  if (!epochMs) return "";
  try {
    return new Date(epochMs).toLocaleString("es-ES", {
      timeZone: TIMEZONE,
      weekday: "short",
      day: "numeric",
      month: "short",
      hour: "2-digit",
      minute: "2-digit"
    });
  } catch {
    return "";
  }
}

async function getTokenEntriesForUsers(uids) {
  const unique = Array.from(new Set((uids || []).filter(Boolean)));
  const entries = [];
  for (const uid of unique) {
    const pSnap = await db.collection("players").doc(uid).get();
    if (pSnap.exists && pSnap.data()?.notificationsEnabled === false) continue;
    const tSnap = await db.collection("players").doc(uid).collection("pushTokens").get();
    for (const d of tSnap.docs) {
      const token = d.data()?.token;
      if (typeof token === "string" && token.length >= 20) {
        entries.push({ token, ref: d.ref });
      }
    }
  }
  return entries;
}

async function sendPushToUsers(uids, { title, body, type }) {
  const entries = await getTokenEntriesForUsers(uids);
  if (entries.length === 0) return 0;

  let sent = 0;
  for (let i = 0; i < entries.length; i += 500) {
    const chunk = entries.slice(i, i + 500);
    const resp = await messaging.sendEachForMulticast({
      tokens: chunk.map((e) => e.token),
      notification: { title, body },
      webpush: {
        headers: { Urgency: "high" },
        notification: { icon: iconUrl, badge: iconUrl },
        fcmOptions: { link: pwaUrl }
      },
      data: { url: pwaUrl, type: type || "general" }
    });
    sent += resp.successCount;

    for (let j = 0; j < resp.responses.length; j++) {
      const code = resp.responses[j].error?.code;
      if (
        code === "messaging/registration-token-not-registered" ||
        code === "messaging/invalid-registration-token"
      ) {
        await chunk[j].ref.delete().catch(() => {});
      }
    }
  }
  return sent;
}


function sanitizeStatsForRoster(raw) {
  const s = raw || {};
  const clamp = (v) => {
    const n = Math.round(Number(v));
    if (!Number.isFinite(n)) return 60;
    return Math.min(99, Math.max(1, n));
  };
  return {
    ritmo: clamp(s.ritmo),
    tiro: clamp(s.tiro),
    pase: clamp(s.pase),
    regate: clamp(s.regate),
    defensa: clamp(s.defensa),
    fisico: clamp(s.fisico)
  };
}

const GK_KEYS = ["estirada", "paradas", "saque", "reflejos", "velocidad", "posicionamiento"];

function hasGkStatsForRoster(raw) {
  return Boolean(raw && typeof raw === "object" && GK_KEYS.every((k) => Number.isFinite(Number(raw[k]))));
}

function sanitizeGkStatsForRoster(raw) {
  const s = raw || {};
  const clamp = (v) => {
    const n = Math.round(Number(v));
    if (!Number.isFinite(n)) return 60;
    return Math.min(99, Math.max(1, n));
  };
  return {
    estirada: clamp(s.estirada),
    paradas: clamp(s.paradas),
    saque: clamp(s.saque),
    reflejos: clamp(s.reflejos),
    velocidad: clamp(s.velocidad),
    posicionamiento: clamp(s.posicionamiento)
  };
}

function sameRosterData(a, b) {
  if (!a) return false;
  if (a.userId !== b.userId) return false;
  if (a.displayName !== b.displayName) return false;
  if (Boolean(a.statsLocked) !== Boolean(b.statsLocked)) return false;
  if (String(a.photoUrl || "") !== String(b.photoUrl || "")) return false;
  if (String(a.avatarBase64 || "") !== String(b.avatarBase64 || "")) return false;
  const pA = Array.isArray(a.preferredPositions) ? a.preferredPositions : [];
  const pB = Array.isArray(b.preferredPositions) ? b.preferredPositions : [];
  if (pA.length !== pB.length || pA.some((v, i) => v !== pB[i])) return false;
  const sA = a.stats || {};
  const sB = b.stats || {};
  const fieldOk = ["ritmo", "tiro", "pase", "regate", "defensa", "fisico"].every(
    (k) => Number(sA[k]) === Number(sB[k])
  );
  if (!fieldOk) return false;
  const aHasGk = hasGkStatsForRoster(a.gkStats);
  const bHasGk = hasGkStatsForRoster(b.gkStats);
  if (aHasGk !== bHasGk) return false;
  if (aHasGk) {
    return GK_KEYS.every((k) => Number(a.gkStats[k]) === Number(b.gkStats[k]));
  }
  return true;
}

// 0. Sincroniza la plantilla pública interna clubs/{clubId}/members/{uid} desde players/{uid}
async function syncClubMembersRoster() {
  const clubsSnap = await db.collection("clubs").get();
  const playerCache = new Map();
  let updatedCount = 0;

  for (const clubDoc of clubsSnap.docs) {
    const club = clubDoc.data() || {};
    const members = Array.from(new Set((Array.isArray(club.memberUids) ? club.memberUids : []).filter(Boolean)));
    const memberSet = new Set(members);

    const existingSnap = await clubDoc.ref.collection("members").get();
    const existingByUid = new Map();
    for (const d of existingSnap.docs) {
      if (!memberSet.has(d.id)) {
        await d.ref.delete().catch(() => {});
        continue;
      }
      existingByUid.set(d.id, d.data() || {});
    }

    for (const uid of members) {
      if (!playerCache.has(uid)) {
        const pSnap = await db.collection("players").doc(uid).get();
        playerCache.set(uid, pSnap.exists ? (pSnap.data() || {}) : null);
      }
      const p = playerCache.get(uid);
      if (!p || !p.displayName) continue;

      const desired = {
        userId: uid,
        displayName: String(p.displayName).trim().slice(0, 40),
        preferredPositions:
          Array.isArray(p.preferredPositions) && p.preferredPositions.length
            ? p.preferredPositions.slice(0, 2)
            : ["MED"],
        stats: sanitizeStatsForRoster(p.stats),
        photoUrl: String(p.photoUrl || "").trim().slice(0, 500),
        avatarBase64: String(p.avatarBase64 || "").trim().slice(0, 60000),
        statsLocked: p.statsLocked === true
      };
      if (hasGkStatsForRoster(p.gkStats)) {
        desired.gkStats = sanitizeGkStatsForRoster(p.gkStats);
      }

      if (!sameRosterData(existingByUid.get(uid), desired)) {
        await clubDoc.ref.collection("members").doc(uid).set({
          ...desired,
          updatedAt: FieldValue.serverTimestamp()
        });
        updatedCount++;
      }
    }
  }
  return updatedCount;
}

// 1. Crea partidos semanales recurrentes y sincroniza nuevos miembros en partidos activos
async function processClubsScheduleAndSync() {
  const clubsSnap = await db.collection("clubs").get();
  let createdCount = 0;
  let syncedConvs = 0;

  for (const clubDoc of clubsSnap.docs) {
    const club = clubDoc.data() || {};
    const members = Array.from(new Set((Array.isArray(club.memberUids) ? club.memberUids : []).filter(Boolean)));
    if (members.length === 0) continue;

    // 1a. Sincroniza miembros recién llegados a convocatorias activas de la peña
    const activeConvsSnap = await db
      .collection("convocatorias")
      .where("clubId", "==", clubDoc.id)
      .get();

    for (const cDoc of activeConvsSnap.docs) {
      const c = cDoc.data() || {};
      if (c.status === "COMPLETED") continue;
      const cMembers = Array.isArray(c.memberUids) ? c.memberUids : [];
      const missing = members.filter((uid) => !cMembers.includes(uid));
      if (missing.length > 0) {
        const merged = Array.from(new Set([...cMembers, ...members]));
        await cDoc.ref.update({
          memberUids: merged,
          updatedAt: FieldValue.serverTimestamp()
        });
        const attSnap = await cDoc.ref.collection("attendees").get();
        for (const aDoc of attSnap.docs) {
          const aMembers = Array.isArray(aDoc.data()?.memberUids) ? aDoc.data().memberUids : [];
          if (missing.some((uid) => !aMembers.includes(uid))) {
            await aDoc.ref.update({
              memberUids: Array.from(new Set([...aMembers, ...members])),
              updatedAt: FieldValue.serverTimestamp()
            });
          }
        }
        syncedConvs++;
      }
    }

    // 1b. Si la peña tiene horario recurrente activo, abre el partido X horas antes (por defecto 48 h)
    if (club.scheduleEnabled !== true) continue;

    const autoOpenHours = Math.min(168, Math.max(6, Number(club.autoOpenHoursBefore) || 48));
    const dayOfWeek = Math.min(7, Math.max(1, Number(club.scheduleDayOfWeek) || 1));
    const { epochMs, dateKey } = getNextScheduledMatch({
      dayOfWeek,
      hour: club.scheduleHour,
      minute: club.scheduleMinute
    });

    if (epochMs <= now || epochMs - now > autoOpenHours * HOUR_MS) continue;

    const convId = `${clubDoc.id}_${dateKey}`;
    const convRef = db.collection("convocatorias").doc(convId);
    const defaultTitle =
      String(club.defaultTitle || "").trim() ||
      `Partido de los ${WEEKDAY_PLURAL[dayOfWeek] || "Lunes"}`;

    const created = await db.runTransaction(async (tx) => {
      const existing = await tx.get(convRef);
      if (existing.exists) return false;
      tx.set(convRef, {
        clubId: clubDoc.id,
        ownerId: club.ownerId || members[0],
        memberUids: members,
        title: defaultTitle.slice(0, 80),
        location: String(club.defaultLocation || "").trim().slice(0, 80),
        matchDateEpochMs: epochMs,
        minPlayers: Math.min(30, Math.max(2, Number(club.defaultMinPlayers) || 14)),
        status: "OPEN",
        attendeeIds: [],
        autoGenerated: true,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp()
      });
      tx.update(clubDoc.ref, {
        latestConvocatoriaId: convId,
        updatedAt: FieldValue.serverTimestamp()
      });
      return true;
    });

    if (created) createdCount++;
  }
  return { createdCount, syncedConvs };
}

// 2. Avisos del Consejo del BAR
async function processConsejoDelBar() {
  const clubsSnap = await db.collection("clubs").get();
  let sentCount = 0;

  for (const clubDoc of clubsSnap.docs) {
    const club = clubDoc.data() || {};
    const clubLabel = club.name || "tu peña";
    const members = Array.isArray(club.memberUids) ? club.memberUids : [];
    const casesSnap = await clubDoc.ref
      .collection("consejo_del_bar")
      .where("status", "==", "ACTIVE")
      .get();

    for (const caseDoc of casesSnap.docs) {
      const c = caseDoc.data() || {};
      if (c.pushSent === true) continue;
      const createdMs = c.createdAt?.toMillis ? c.createdAt.toMillis() : 0;
      if (createdMs > 0 && now - createdMs > 2 * DAY_MS) {
        await caseDoc.ref.update({ pushSent: true });
        continue;
      }
      sentCount += await sendPushToUsers(members, {
        title: "🔨 ¡El Consejo del BAR ha sido convocado!",
        body: `${c.offenderName || "Un jugador"} (${clubLabel}) se ha puesto ${c.overall || "?"} de media. Entra a deliberar.`,
        type: "consejo"
      });
      await caseDoc.ref.update({ pushSent: true });
    }
  }
  return sentCount;
}

// 3. Avisos de convocatorias, MVP (+1h), bajada de media opcional, cierre (+2h) y ganador
async function processConvocatorias() {
  const clubsSnap = await db.collection("clubs").get();
  const clubById = new Map();
  for (const cd of clubsSnap.docs) clubById.set(cd.id, cd.data() || {});

  const convSnap = await db.collection("convocatorias").get();
  let sentCount = 0;
  let nerfAppliedCount = 0;

  for (const convDoc of convSnap.docs) {
    let conv = convDoc.data() || {};
    const club = clubById.get(conv.clubId) || {};
    const nerfEnabled = club.nerfVotingEnabled === true;
    const clubNerfPts = Math.min(5, Math.max(1, Math.round(Number(club.nerfPenaltyPoints) || DEFAULT_NERF_PENALTY)));
    const members = Array.isArray(conv.memberUids) ? conv.memberUids : [];
    const startMs = Number(conv.matchDateEpochMs) || 0;
    const title = conv.title || "Partido de la peña";

    if (conv.status === "OPEN" && conv.pushConvocatoriaSent !== true) {
      if (startMs > now - DAY_MS) {
        sentCount += await sendPushToUsers(members, {
          title: `⚽ Convocatoria abierta: ${title}`,
          body: `${formatDateEs(startMs)} · Entra para pulsar «¡Voy a jugar!»`,
          type: "convocatoria"
        });
      }
      await convDoc.ref.update({ pushConvocatoriaSent: true });
    }

    if (startMs <= 0) continue;

    const needsMvpCheck =
      !conv.mvpVotingClosed && now >= startMs + MVP_OPEN_DELAY_MS;
    if (needsMvpCheck) {
      const attSnap = await convDoc.ref.collection("attendees").get();
      const eligible = attSnap.docs
        .map((d) => d.data() || {})
        .filter((a) => !a.guest && a.userId && a.attendanceStatus === "CONFIRMED");
      const eligibleIds = eligible.map((a) => a.userId);
      const votes = extractStringMap(conv.mvpVotes);

      if (
        conv.pushMvpVoteSent !== true &&
        now >= startMs + MVP_OPEN_DELAY_MS &&
        now < startMs + MVP_CLOSE_DELAY_MS
      ) {
        const pendingVoters = eligibleIds.filter((uid) => !votes[uid]);
        if (pendingVoters.length > 0) {
          sentCount += await sendPushToUsers(pendingVoters, {
            title: "🏆 ¡Hora de votar al MVP!",
            body: `${title} · Elige al mejor del partido (tienes 1 hora).`,
            type: "mvp_vote"
          });
        }
        await convDoc.ref.update({ pushMvpVoteSent: true });
      }

      const allVoted = eligibleIds.length > 0 && eligibleIds.every((uid) => Boolean(votes[uid]));
      const deadlineReached = now >= startMs + MVP_CLOSE_DELAY_MS;
      if (allVoted || deadlineReached) {
        const lookup = {};
        for (const slot of [...(conv.teamA || []), ...(conv.teamB || [])]) {
          if (!slot.guest && slot.playerId && slot.displayName) lookup[slot.playerId] = slot.displayName;
        }
        for (const a of eligible) {
          if (a.userId && a.displayName) lookup[a.userId] = a.displayName;
        }
        const closedNow = await db.runTransaction(async (tx) => {
          const fresh = await tx.get(convDoc.ref);
          const fd = fresh.data() || {};
          if (fd.mvpVotingClosed === true) return false;
          const freshVotes = extractStringMap(fd.mvpVotes);
          const allNow = eligibleIds.length > 0 && eligibleIds.every((uid) => Boolean(freshVotes[uid]));
          if (!allNow && now < startMs + MVP_CLOSE_DELAY_MS) return false;
          const { winnerIds, winnerNames } = computeWinners(freshVotes, lookup);
          tx.update(convDoc.ref, {
            mvpWinnerIds: winnerIds,
            mvpWinnerNames: winnerNames,
            mvpVotingClosed: true,
            updatedAt: FieldValue.serverTimestamp()
          });
          return true;
        });
        if (closedNow) {
          conv = (await convDoc.ref.get()).data() || conv;
        }
      }
    }

    if (conv.mvpVotingClosed === true && conv.pushMvpWinnerSent !== true) {
      const winners = Array.isArray(conv.mvpWinnerNames) ? conv.mvpWinnerNames : [];
      if (winners.length > 0 && now <= startMs + 7 * DAY_MS) {
        const line =
          winners.length === 1
            ? `El MVP del día es ${winners[0]}.`
            : `Empate por el MVP del día: ${winners.join(" y ")}.`;
        sentCount += await sendPushToUsers(members, {
          title: "🏆 ¡Ya tenemos MVP del día!",
          body: `${line} (${title})`,
          type: "mvp_winner"
        });
      }
      await convDoc.ref.update({ pushMvpWinnerSent: true });
    }

    // 3b. Votación opcional para bajar media (solo si el admin la activó en la peña)
    if (nerfEnabled && !conv.nerfVotingClosed && now >= startMs + MVP_OPEN_DELAY_MS) {
      const attSnap = await convDoc.ref.collection("attendees").get();
      const eligible = attSnap.docs
        .map((d) => d.data() || {})
        .filter((a) => !a.guest && a.userId && a.attendanceStatus === "CONFIRMED");
      const eligibleIds = eligible.map((a) => a.userId);
      const nVotes = extractStringMap(conv.nerfVotes);

      if (
        conv.pushNerfVoteSent !== true &&
        now >= startMs + MVP_OPEN_DELAY_MS &&
        now < startMs + MVP_CLOSE_DELAY_MS
      ) {
        const pendingVoters = eligibleIds.filter((uid) => !nVotes[uid]);
        if (pendingVoters.length > 0) {
          sentCount += await sendPushToUsers(pendingVoters, {
            title: `📉 Votación de bajada de media (-${clubNerfPts} pts)`,
            body: `${title} · ¿Alguien se ha inflado la media? (tienes 1 hora o pulsa «Nadie»).`,
            type: "nerf_vote"
          });
        }
        await convDoc.ref.update({ pushNerfVoteSent: true });
      }

      const allVotedNerf = eligibleIds.length > 0 && eligibleIds.every((uid) => Boolean(nVotes[uid]));
      const deadlineReachedNerf = now >= startMs + MVP_CLOSE_DELAY_MS;
      if (allVotedNerf || deadlineReachedNerf) {
        const lookup = {};
        for (const slot of [...(conv.teamA || []), ...(conv.teamB || [])]) {
          if (!slot.guest && slot.playerId && slot.displayName) lookup[slot.playerId] = slot.displayName;
        }
        for (const a of eligible) {
          if (a.userId && a.displayName) lookup[a.userId] = a.displayName;
        }
        const closedNerfNow = await db.runTransaction(async (tx) => {
          const fresh = await tx.get(convDoc.ref);
          const fd = fresh.data() || {};
          if (fd.nerfVotingClosed === true) return false;
          const freshVotes = extractStringMap(fd.nerfVotes);
          const allNow = eligibleIds.length > 0 && eligibleIds.every((uid) => Boolean(freshVotes[uid]));
          if (!allNow && now < startMs + MVP_CLOSE_DELAY_MS) return false;
          const outcome = computeNerfOutcome(freshVotes, lookup);
          tx.update(convDoc.ref, {
            nerfTargetIds: outcome.targetIds,
            nerfTargetNames: outcome.targetNames,
            nerfVotingClosed: true,
            nerfPenaltyPoints: clubNerfPts,
            updatedAt: FieldValue.serverTimestamp()
          });
          return true;
        });
        if (closedNerfNow) {
          conv = (await convDoc.ref.get()).data() || conv;
        }
      }
    }

    // 3c. Aplicar bajada de media de forma atómica (nunca se aplica dos veces)
    if (conv.nerfVotingClosed === true && conv.nerfPenaltyApplied !== true) {
      const applied = await db.runTransaction(async (tx) => {
        const freshConv = await tx.get(convDoc.ref);
        const fd = freshConv.data() || {};
        if (fd.nerfVotingClosed !== true || fd.nerfPenaltyApplied === true) return null;
        const targets = Array.isArray(fd.nerfTargetIds) ? fd.nerfTargetIds.filter(Boolean) : [];
        const pts = Math.min(5, Math.max(1, Math.round(Number(fd.nerfPenaltyPoints || clubNerfPts) || DEFAULT_NERF_PENALTY)));
        if (targets.length !== 1) {
          tx.update(convDoc.ref, {
            nerfPenaltyApplied: true,
            nerfPenaltyPoints: pts,
            updatedAt: FieldValue.serverTimestamp()
          });
          return null;
        }
        const targetUid = targets[0];
        const pRef = db.collection("players").doc(targetUid);
        const pSnap = await tx.get(pRef);
        if (!pSnap.exists) {
          tx.update(convDoc.ref, {
            nerfPenaltyApplied: true,
            nerfPenaltyPoints: pts,
            updatedAt: FieldValue.serverTimestamp()
          });
          return null;
        }
        const pData = pSnap.data() || {};
        const newStats = applyPenaltyToMap(pData.stats, pts, ["ritmo", "tiro", "pase", "regate", "defensa", "fisico"]);
        const playerUpdate = { stats: newStats, updatedAt: FieldValue.serverTimestamp() };
        let newGkStats = null;
        if (hasGkStatsForRoster(pData.gkStats)) {
          newGkStats = applyPenaltyToMap(pData.gkStats, pts, GK_KEYS);
          playerUpdate.gkStats = newGkStats;
        }
        tx.update(pRef, playerUpdate);
        tx.update(convDoc.ref, {
          nerfPenaltyApplied: true,
          nerfPenaltyPoints: pts,
          updatedAt: FieldValue.serverTimestamp()
        });
        return {
          targetUid,
          targetName: pData.displayName || (Array.isArray(fd.nerfTargetNames) && fd.nerfTargetNames[0]) || "Jugador",
          pts,
          newStats,
          newGkStats
        };
      });

      if (applied) {
        nerfAppliedCount++;
        // Sincronizar también convocatorias activas del jugador afectado
        try {
          const activeSnap = await db
            .collection("convocatorias")
            .where("attendeeIds", "array-contains", applied.targetUid)
            .get();
          for (const cdoc of activeSnap.docs) {
            if (cdoc.data()?.status === "COMPLETED") continue;
            const attRef = cdoc.ref.collection("attendees").doc(applied.targetUid);
            const asnap = await attRef.get();
            if (asnap.exists) {
              const au = { stats: applied.newStats, updatedAt: FieldValue.serverTimestamp() };
              if (applied.newGkStats) au.gkStats = applied.newGkStats;
              await attRef.update(au);
            }
          }
        } catch (err) {
          console.warn("sync nerf active attendees:", err);
        }

        if (now <= startMs + 7 * DAY_MS) {
          sentCount += await sendPushToUsers(members, {
            title: "📉 ¡Sentencia de la peña!",
            body: `${applied.targetName} baja -${applied.pts} pts en su ficha (${title}).`,
            type: "nerf_applied"
          });
        }
      }
    }
  }
  return { sentCount, nerfAppliedCount };
}

const { createdCount, syncedConvs } = await processClubsScheduleAndSync();
const consejoSent = await processConsejoDelBar();
const { sentCount: convSent, nerfAppliedCount } = await processConvocatorias();
const rosterSynced = await syncClubMembersRoster();
console.log(
  `Auto-partidos: ${createdCount}, Convs sincronizadas: ${syncedConvs}, Bajadas aplicadas: ${nerfAppliedCount}, Plantillas sincronizadas: ${rosterSynced}, Push -> Consejo: ${consejoSent}, Partidos/MVP/Bajada: ${convSent}`
);
