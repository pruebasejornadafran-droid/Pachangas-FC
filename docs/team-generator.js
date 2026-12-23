export const POSITIONS = ["POR", "DEF", "MED", "DEL"];

export const OUTFIELD_STAT_KEYS = ["ritmo", "tiro", "pase", "regate", "defensa", "fisico"];
export const GK_STAT_KEYS = ["estirada", "paradas", "saque", "reflejos", "velocidad", "posicionamiento"];

export function hasPosition(positions, pos) {
  const target = String(pos || "").toUpperCase();
  return Array.isArray(positions) && positions.some((p) => String(p || "").toUpperCase() === target);
}

export function sanitizeStats(raw) {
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

export function hasGkStats(raw) {
  if (!raw || typeof raw !== "object") return false;
  return GK_STAT_KEYS.every((k) => Number.isFinite(Number(raw[k])));
}

export function sanitizeGkStats(raw, fallbackVal = 60) {
  const s = raw || {};
  const fb = Number.isFinite(Number(fallbackVal)) ? Math.min(99, Math.max(1, Math.round(Number(fallbackVal)))) : 60;
  const clamp = (v) => {
    const n = Math.round(Number(v));
    if (!Number.isFinite(n)) return fb;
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

export function calculateOverall(stats) {
  const s = sanitizeStats(stats);
  const avg = (s.ritmo + s.tiro + s.pase + s.regate + s.defensa + s.fisico) / 6;
  return Math.min(99, Math.max(1, Math.round(avg)));
}

export function calculateGkOverall(gkStats) {
  const s = sanitizeGkStats(gkStats);
  const avg = (s.estirada + s.paradas + s.saque + s.reflejos + s.velocidad + s.posicionamiento) / 6;
  return Math.min(99, Math.max(1, Math.round(avg)));
}

export function calculateEffectiveOverall(stats, gkStats, preferredPositions, forPosition = null) {
  const posToCheck = String(
    forPosition || (Array.isArray(preferredPositions) && preferredPositions[0]) || "MED"
  ).toUpperCase();
  if (posToCheck === "POR" && hasGkStats(gkStats)) {
    return calculateGkOverall(gkStats);
  }
  return calculateOverall(stats);
}

function shuffled(arr) {
  const copy = arr.slice();
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    const tmp = copy[i];
    copy[i] = copy[j];
    copy[j] = tmp;
  }
  return copy;
}

function buildPositionTemplate(teamSize) {
  if (teamSize <= 0) return [];
  const result = ["POR"];
  if (teamSize === 1) return result;
  const cycle = ["DEF", "MED", "DEL", "DEF", "MED", "DEL", "MED", "DEF", "DEL"];
  let idx = 0;
  while (result.length < teamSize) {
    result.push(cycle[idx % cycle.length]);
    idx++;
  }
  return result;
}

function pickBestPlayerForPosition(pool, position, balanceByRating) {
  const posUpper = position.toUpperCase();
  const primaryMatches = pool.filter(
    (att) => ((att.preferredPositions && att.preferredPositions[0]) || "").toUpperCase() === posUpper
  );
  const secondaryMatches =
    primaryMatches.length === 0
      ? pool.filter((att) =>
          (att.preferredPositions || []).slice(1).some((p) => (p || "").toUpperCase() === posUpper)
        )
      : [];

  let tier;
  let isNatural;
  if (primaryMatches.length > 0) {
    tier = primaryMatches;
    isNatural = true;
  } else if (secondaryMatches.length > 0) {
    tier = secondaryMatches;
    isNatural = true;
  } else {
    tier = pool;
    isNatural = false;
  }

  const slotRating = (att) =>
    calculateEffectiveOverall(att.stats, att.gkStats, att.preferredPositions, posUpper);

  let chosen;
  if (balanceByRating) {
    const maxRating = Math.max(...tier.map(slotRating));
    const top = tier.filter((a) => slotRating(a) === maxRating);
    chosen = top[Math.floor(Math.random() * top.length)];
  } else if (isNatural) {
    const minFlex = Math.min(...tier.map((a) => (a.preferredPositions || []).length || 1));
    const top = tier.filter((a) => ((a.preferredPositions || []).length || 1) === minFlex);
    chosen = top[Math.floor(Math.random() * top.length)];
  } else {
    chosen = tier[Math.floor(Math.random() * tier.length)];
  }

  const removeIdx = pool.indexOf(chosen);
  if (removeIdx >= 0) pool.splice(removeIdx, 1);

  return {
    playerId: chosen.id || chosen.userId || "",
    displayName: chosen.displayName || "Jugador",
    assignedPosition: position,
    preferredPositions: Array.isArray(chosen.preferredPositions) && chosen.preferredPositions.length
      ? chosen.preferredPositions.slice(0, 2)
      : ["MED"],
    guest: Boolean(chosen.guest),
    naturalPosition: isNatural,
    overall: slotRating(chosen)
  };
}

function balanceTeamsBySamePositionSwaps(teamA, teamB) {
  let improved = true;
  let guard = 0;
  while (improved && guard < 100) {
    improved = false;
    guard++;
    const sumA = teamA.reduce((acc, s) => acc + s.overall, 0);
    const sumB = teamB.reduce((acc, s) => acc + s.overall, 0);
    const currentDiff = Math.abs(sumA - sumB);
    if (currentDiff <= 1) break;

    let bestI = -1;
    let bestJ = -1;
    let bestDiff = currentDiff;

    for (let i = 0; i < teamA.length; i++) {
      for (let j = 0; j < teamB.length; j++) {
        if (teamA[i].assignedPosition !== teamB[j].assignedPosition) continue;
        const newSumA = sumA - teamA[i].overall + teamB[j].overall;
        const newSumB = sumB - teamB[j].overall + teamA[i].overall;
        const newDiff = Math.abs(newSumA - newSumB);
        if (newDiff < bestDiff) {
          bestDiff = newDiff;
          bestI = i;
          bestJ = j;
        }
      }
    }

    if (bestI !== -1 && bestJ !== -1) {
      const tmp = teamA[bestI];
      teamA[bestI] = teamB[bestJ];
      teamB[bestJ] = tmp;
      improved = true;
    }
  }
}

export function generateRandomTeams(attendees, minPlayers = 14, balanceByRating = false) {
  const confirmed = (attendees || []).filter(
    (a) => String(a.attendanceStatus || "").toUpperCase() === "CONFIRMED"
  );
  if (confirmed.length < minPlayers) {
    throw new Error(`Se necesitan al menos ${minPlayers} jugadores confirmados (actual: ${confirmed.length}).`);
  }

  const pool = shuffled(confirmed);
  const total = pool.length;
  const targetA = Math.floor((total + 1) / 2);
  const targetB = Math.floor(total / 2);

  const slotsA = buildPositionTemplate(targetA);
  const slotsB = buildPositionTemplate(targetB);

  const teamA = [];
  const teamB = [];

  const maxSlots = Math.max(slotsA.length, slotsB.length);
  for (let i = 0; i < maxSlots; i++) {
    const needA = i < slotsA.length && pool.length > 0;
    const needB = i < slotsB.length && pool.length > 0;

    let aFirst = true;
    if (balanceByRating && needA && needB) {
      const sumA = teamA.reduce((acc, s) => acc + s.overall, 0);
      const sumB = teamB.reduce((acc, s) => acc + s.overall, 0);
      aFirst = sumA === sumB ? Math.random() < 0.5 : sumA < sumB;
    }

    if (aFirst) {
      if (needA && pool.length > 0) teamA.push(pickBestPlayerForPosition(pool, slotsA[i], balanceByRating));
      if (needB && pool.length > 0) teamB.push(pickBestPlayerForPosition(pool, slotsB[i], balanceByRating));
    } else {
      if (needB && pool.length > 0) teamB.push(pickBestPlayerForPosition(pool, slotsB[i], balanceByRating));
      if (needA && pool.length > 0) teamA.push(pickBestPlayerForPosition(pool, slotsA[i], balanceByRating));
    }
  }

  if (balanceByRating) {
    balanceTeamsBySamePositionSwaps(teamA, teamB);
  }

  const order = { POR: 0, DEF: 1, MED: 2, DEL: 3 };
  const sorter = (a, b) => (order[a.assignedPosition] ?? 9) - (order[b.assignedPosition] ?? 9);
  return {
    teamA: teamA.sort(sorter),
    teamB: teamB.sort(sorter)
  };
}
