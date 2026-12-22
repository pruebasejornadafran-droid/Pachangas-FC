import admin from "firebase-admin";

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

admin.initializeApp({
  credential: admin.credential.cert(serviceAccount)
});

const db = admin.firestore();
const messaging = admin.messaging();

const HOUR_MS = 60 * 60 * 1000;
const DAY_MS = 24 * HOUR_MS;
const MVP_OPEN_DELAY_MS = HOUR_MS;
const MVP_CLOSE_DELAY_MS = 2 * HOUR_MS;
const now = Date.now();

function extractStringMap(raw) {
  const out = {};
  if (!raw || typeof raw !== "object") return out;
  for (const [k, v] of Object.entries(raw)) {
    if (typeof k === "string" && typeof v === "string" && k && v) out[k] = v;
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
      timeZone: "Europe/Madrid",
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

async function processClubsAndConsejo() {
  const clubsSnap = await db.collection("clubs").get();
  let sentCount = 0;

  for (const clubDoc of clubsSnap.docs) {
    const club = clubDoc.data() || {};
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
        body: `${c.offenderName || "Un jugador"} se ha puesto ${c.overall || "?"} de media. Entra a deliberar.`,
        type: "consejo"
      });
      await caseDoc.ref.update({ pushSent: true });
    }
  }
  return sentCount;
}

async function processConvocatorias() {
  const convSnap = await db.collection("convocatorias").get();
  let sentCount = 0;

  for (const convDoc of convSnap.docs) {
    let conv = convDoc.data() || {};
    const members = Array.isArray(conv.memberUids) ? conv.memberUids : [];
    const startMs = Number(conv.matchDateEpochMs) || 0;
    const title = conv.title || "Partido de la peña";

    // 1. Nueva convocatoria abierta
    if (conv.status === "OPEN" && conv.pushConvocatoriaSent !== true) {
      if (startMs > now - DAY_MS) {
        sentCount += await sendPushToUsers(members, {
          title: `⚽ Nueva convocatoria: ${title}`,
          body: `${formatDateEs(startMs)} · Entra para confirmar tu asistencia.`,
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

      // 2. Recordatorio +1h para votar MVP (sin suplentes)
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

      // 3. Cierre automático si votaron todos o ya pasaron +2h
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
            updatedAt: admin.firestore.FieldValue.serverTimestamp()
          });
          return true;
        });
        if (closedNow) {
          conv = (await convDoc.ref.get()).data() || conv;
        }
      }
    }

    // 4. Anuncio del MVP ganador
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
  }
  return sentCount;
}

const consejoSent = await processClubsAndConsejo();
const convSent = await processConvocatorias();
console.log(`Push enviados -> Consejo: ${consejoSent}, Partidos/MVP: ${convSent}`);