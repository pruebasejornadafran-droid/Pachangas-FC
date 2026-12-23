import { initializeApp } from "https://www.gstatic.com/firebasejs/10.12.2/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  signInWithPopup,
  signInWithRedirect,
  getRedirectResult,
  onAuthStateChanged,
  signOut as fbSignOut,
  browserLocalPersistence,
  setPersistence
} from "https://www.gstatic.com/firebasejs/10.12.2/firebase-auth.js";
import {
  getFirestore,
  collection,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  onSnapshot,
  query,
  where,
  arrayUnion,
  arrayRemove,
  serverTimestamp,
  runTransaction
} from "https://www.gstatic.com/firebasejs/10.12.2/firebase-firestore.js";

import { firebaseConfig, isFirebaseConfigured } from "./firebase-config.js";
import {
  getPushCapability,
  isPushEnabledLocally,
  bindForegroundPushMessages,
  enableBrowserPush,
  syncExistingPushToken,
  disableBrowserPush
} from "./push-notifications.js";
import {
  POSITIONS,
  hasPosition,
  sanitizeStats,
  hasGkStats,
  sanitizeGkStats,
  calculateOverall,
  calculateGkOverall,
  calculateEffectiveOverall,
  generateRandomTeams
} from "./team-generator.js";
import {
  WEEKDAYS,
  OPEN_BEFORE_OPTIONS,
  DEFAULT_SCHEDULE,
  weekdayLabel,
  formatTimeHHMM,
  parseTimeHHMM,
  normalizeClubSchedule,
  getNextScheduledMatch,
  formatShortOpenBefore,
  formatScheduleSummary,
  formatMatchDateEs,
  defaultTitleForClub
} from "./schedule.js";

const CONSEJO_THRESHOLD = 85;
const MVP_OPEN_DELAY_MS = 60 * 60 * 1000;
const MVP_CLOSE_DELAY_MS = 2 * 60 * 60 * 1000;
const NERF_NONE_VALUE = "__NONE__";
const NERF_MIN_VOTES = 2;
const DEFAULT_NERF_PENALTY = 2;
const MAX_GOALS_PER_PLAYER = 30;
const MAX_OWN_GOALS = 20;
const MAX_AVATAR_BASE64 = 45000;
const SELECTED_CLUB_KEY = "pfc_selected_club_id";

const STAT_META = [
  ["ritmo", "RIT", "Ritmo"],
  ["tiro", "TIR", "Tiro"],
  ["pase", "PAS", "Pase"],
  ["regate", "REG", "Regate"],
  ["defensa", "DEF", "Defensa"],
  ["fisico", "FIS", "Físico"]
];
const GK_STAT_META = [
  ["estirada", "EST", "Estirada"],
  ["paradas", "PAR", "Paradas"],
  ["saque", "SAQ", "Saque"],
  ["reflejos", "REF", "Reflejos"],
  ["velocidad", "VEL", "Velocidad"],
  ["posicionamiento", "POS", "Posicionamiento"]
];
const POS_LABEL = {
  POR: "Portero",
  DEF: "Defensa",
  MED: "Centrocampista",
  DEL: "Delantero"
};

let app = null;
let auth = null;
let db = null;
let toastTimer = null;
let consejoAudio = null;
let consejoAudioMuted = false;
let consejoAudioCaseKey = null;
let autoOpenInFlight = false;
const attemptedAutoOpenKeys = new Set();
const syncedOwnRosterSigs = new Map();
let subscribedMembersClubId = null;

const unsubs = {
  profile: null,
  admin: null,
  players: null,
  clubs: null,
  clubMembers: null,
  convs: null,
  attendees: null,
  consejos: []
};

const state = {
  booting: true,
  configMissing: false,
  user: null,
  authError: "",
  busy: false,

  isAdmin: false,
  allPlayers: [],
  pushChecked: false,
  pushSupported: false,
  pushMessage: "",
  pushEnabled: false,
  pushBusy: false,

  profileLoaded: false,
  profile: null,
  clubsLoaded: false,
  clubs: [],
  selectedClubId: localStorage.getItem(SELECTED_CLUB_KEY) || null,
  convsLoaded: false,
  convocatorias: [],
  selectedConvId: null,
  attendeesLoaded: false,
  attendees: [],
  clubMembersLoaded: false,
  clubMembers: [],
  consejoCases: [],

  tab: "partidos", // partidos | equipos | plantilla | perfil
  teamsView: "pitch", // pitch | list
  plantillaView: "cards", // cards | list
  plantillaSort: "ovr", // ovr | name | mvp | pos
  plantillaFilter: "all", // all | pending | confirmed | declined
  historyTab: "goals", // goals | mvp | wins | matches
  myGoalsDraftByConv: {}, // { [convId]: number }
  cardModeByUid: {}, // { [uid]: "gk" | "field" }
  balanceByRating: false,
  dismissedCaseKeys: new Set(),
  manualCaseKey: null,
  iosBannerDismissed: localStorage.getItem("pfc_ios_tip_dismissed") === "1",

  onboardDraft: null,
  profileDraft: null,
  profileDraftSourceSig: "",
  modal: null
};

const $app = document.getElementById("app");
const $modalRoot = document.getElementById("modal-root");
const $toast = document.getElementById("toast");

// ---------- Utilities ----------

function esc(val) {
  return String(val ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function safeImageSrc(avatarBase64, photoUrl) {
  const b64 = String(avatarBase64 || "").trim();
  if (b64 && /^[A-Za-z0-9+/=\s]+$/.test(b64) && b64.length <= MAX_AVATAR_BASE64 + 500) {
    return `data:image/jpeg;base64,${b64.replace(/\s+/g, "")}`;
  }
  const url = String(photoUrl || "").trim();
  if (/^https?:\/\//i.test(url)) return url;
  return "";
}

function initials(name) {
  const parts = String(name || "?").trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

function randomHex(len) {
  const arr = new Uint8Array(Math.ceil(len / 2));
  if (window.crypto && window.crypto.getRandomValues) {
    window.crypto.getRandomValues(arr);
  } else {
    for (let i = 0; i < arr.length; i++) arr[i] = Math.floor(Math.random() * 256);
  }
  return Array.from(arr).map((b) => b.toString(16).padStart(2, "0")).join("").slice(0, len);
}

function showToast(msg) {
  if (!msg) return;
  $toast.textContent = String(msg);
  const hasNav = Boolean(state.user && state.profile && state.clubs.length > 0 && !getActiveConsejoCase());
  $toast.classList.toggle("no-nav", !hasNav);
  $toast.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => $toast.classList.add("hidden"), 3400);
}

function isIosSafariNotStandalone() {
  const ua = navigator.userAgent || "";
  const isIos = /iPad|iPhone|iPod/.test(ua) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
  const isStandalone = window.matchMedia("(display-mode: standalone)").matches || window.navigator.standalone === true;
  return isIos && !isStandalone && !state.iosBannerDismissed;
}

function toDatetimeLocalValue(epochMs) {
  const d = new Date(epochMs);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function formatCountdown(msRemaining) {
  if (msRemaining <= 0) return "en unos instantes";
  const totalMin = Math.ceil(msRemaining / 60000);
  const days = Math.floor(totalMin / (60 * 24));
  const hours = Math.floor((totalMin % (60 * 24)) / 60);
  const mins = totalMin % 60;
  if (days > 0) return `${days} d ${hours} h`;
  if (hours > 0) return `${hours} h ${mins} min`;
  return `${mins} min`;
}

function ovrBadgeClass(ovr) {
  if (ovr >= 85) return "ovr-gold";
  if (ovr >= 70) return "ovr-green";
  return "ovr-low";
}

function futTierClass(ovr) {
  if (ovr === null || ovr === undefined || !Number.isFinite(Number(ovr))) return "fut-empty";
  if (ovr >= 85) return "fut-special";
  if (ovr >= 75) return "fut-gold";
  if (ovr >= 65) return "fut-silver";
  return "fut-bronze";
}

function getPlayerRoles(positions) {
  const arr = Array.isArray(positions) && positions.length ? positions : ["MED"];
  const hasGk = hasPosition(arr, "POR");
  const hasField = arr.some((p) => String(p || "").toUpperCase() !== "POR");
  const isPrimaryGk = String(arr[0] || "").toUpperCase() === "POR";
  const outfieldPos = arr.find((p) => String(p || "").toUpperCase() !== "POR") || "MED";
  return { hasGk, hasField, isPrimaryGk, isDual: hasGk && hasField, outfieldPos };
}

function cloneGkOrFallback(rawGk, fallbackStats) {
  if (hasGkStats(rawGk)) return sanitizeGkStats(rawGk);
  return sanitizeGkStats(null, calculateOverall(fallbackStats || {}));
}

function statBarClass(val) {
  if (val >= 85) return "high";
  if (val >= 70) return "mid";
  return "";
}

function posBadgeHtml(code, wildcard = false) {
  const c = String(code || "MED").toUpperCase();
  const cls = ["POR", "DEF", "MED", "DEL"].includes(c) ? `pos-${c.toLowerCase()}` : "pos-med";
  return `<span class="pos-badge ${cls}${wildcard ? " wildcard" : ""}">${esc(c)}${wildcard ? "*" : ""}</span>`;
}

function avatarHtml(name, avatarBase64, photoUrl, size = 42, variant = "") {
  const src = safeImageSrc(avatarBase64, photoUrl);
  const cls = `avatar${variant ? " " + variant : ""}`;
  const style = `width:${size}px;height:${size}px;font-size:${Math.round(size * 0.36)}px;`;
  if (src) {
    return `<div class="${cls}" style="${style}"><img src="${esc(src)}" alt="${esc(name)}" loading="lazy" /></div>`;
  }
  return `<div class="${cls}" style="${style}">${esc(initials(name))}</div>`;
}

function extractStringMap(raw) {
  if (!raw || typeof raw !== "object") return {};
  const out = {};
  for (const [k, v] of Object.entries(raw)) {
    if (typeof k === "string" && typeof v === "string" && k && v) out[k] = v;
  }
  return out;
}

function extractBoolMap(raw) {
  if (!raw || typeof raw !== "object") return {};
  const out = {};
  for (const [k, v] of Object.entries(raw)) {
    if (typeof k === "string" && v === true) out[k] = true;
  }
  return out;
}

function clampInt(val, min, max, fallback = 0) {
  const n = Math.round(Number(val));
  if (!Number.isFinite(n)) return fallback;
  return Math.min(max, Math.max(min, n));
}

function extractIntMap(raw, min = 0, max = MAX_GOALS_PER_PLAYER) {
  if (!raw || typeof raw !== "object") return {};
  const out = {};
  for (const [k, v] of Object.entries(raw)) {
    if (typeof k !== "string" || !k) continue;
    const n = Math.round(Number(v));
    if (Number.isFinite(n) && n >= min && n <= max) {
      out[k] = n;
    }
  }
  return out;
}

function normalizeConv(docSnap) {
  const d = docSnap.data() || {};
  return {
    id: docSnap.id,
    clubId: d.clubId || "",
    ownerId: d.ownerId || "",
    memberUids: Array.isArray(d.memberUids) ? d.memberUids : [],
    title: d.title || "",
    location: d.location || "",
    matchDateEpochMs: Number(d.matchDateEpochMs) || 0,
    minPlayers: Number(d.minPlayers) || 14,
    status: d.status || "OPEN",
    attendeeIds: Array.isArray(d.attendeeIds) ? d.attendeeIds : [],
    teamA: Array.isArray(d.teamA) ? d.teamA : [],
    teamB: Array.isArray(d.teamB) ? d.teamB : [],
    mvpVotes: extractStringMap(d.mvpVotes),
    mvpWinnerIds: Array.isArray(d.mvpWinnerIds) ? d.mvpWinnerIds : [],
    mvpWinnerNames: Array.isArray(d.mvpWinnerNames) ? d.mvpWinnerNames : [],
    mvpVotingClosed: d.mvpVotingClosed === true,
    nerfVotes: extractStringMap(d.nerfVotes),
    nerfTargetIds: Array.isArray(d.nerfTargetIds) ? d.nerfTargetIds : [],
    nerfTargetNames: Array.isArray(d.nerfTargetNames) ? d.nerfTargetNames : [],
    nerfVotingClosed: d.nerfVotingClosed === true,
    nerfPenaltyPoints: Number.isFinite(Number(d.nerfPenaltyPoints))
      ? Math.min(5, Math.max(1, Math.round(Number(d.nerfPenaltyPoints))))
      : null,
    nerfPenaltyApplied: d.nerfPenaltyApplied === true,
    goalsByPlayer: extractIntMap(d.goalsByPlayer, 0, MAX_GOALS_PER_PLAYER),
    ownGoalsA: clampInt(d.ownGoalsA, 0, MAX_OWN_GOALS, 0),
    ownGoalsB: clampInt(d.ownGoalsB, 0, MAX_OWN_GOALS, 0),
    goalsLocked: d.goalsLocked === true,
    autoGenerated: d.autoGenerated === true
  };
}

function normalizeAttendee(docSnap) {
  const d = docSnap.data() || {};
  return {
    id: docSnap.id,
    convocatoriaId: d.convocatoriaId || "",
    clubId: d.clubId || "",
    userId: d.userId || "",
    addedByUid: d.addedByUid || "",
    memberUids: Array.isArray(d.memberUids) ? d.memberUids : [],
    displayName: d.displayName || "Jugador",
    preferredPositions: Array.isArray(d.preferredPositions) && d.preferredPositions.length ? d.preferredPositions : ["MED"],
    stats: sanitizeStats(d.stats),
    gkStats: hasGkStats(d.gkStats) ? sanitizeGkStats(d.gkStats) : null,
    photoUrl: d.photoUrl || "",
    avatarBase64: d.avatarBase64 || "",
    guest: d.guest === true,
    attendanceStatus: d.attendanceStatus || "CONFIRMED"
  };
}

function getActiveClub() {
  if (state.clubs.length === 0) return null;
  const found = state.clubs.find((c) => c.id === state.selectedClubId);
  return found || state.clubs[0];
}

function canManageClub(club) {
  if (!club || !state.user) return false;
  return state.isAdmin || club.ownerId === state.user.uid;
}

function getClubConvocatorias(clubId = getActiveClub()?.id) {
  if (!clubId) return [];
  return state.convocatorias
    .filter((c) => c.clubId === clubId)
    .sort((a, b) => b.matchDateEpochMs - a.matchDateEpochMs);
}

function pickBestConvIdForClub(clubId) {
  const list = getClubConvocatorias(clubId);
  if (list.length === 0) return null;
  const active = list.find((c) => c.status !== "COMPLETED");
  return (active || list[0]).id;
}

function getSelectedConv() {
  const list = getClubConvocatorias();
  if (list.length === 0) return null;
  return list.find((c) => c.id === state.selectedConvId) || list.find((c) => c.status !== "COMPLETED") || list[0];
}

function getEligibleMvpPlayers(attendees = state.attendees) {
  return attendees.filter(
    (a) => !a.guest && a.userId && String(a.attendanceStatus).toUpperCase() === "CONFIRMED"
  );
}

function computeMvpRanking(clubId = getActiveClub()?.id) {
  const scoped = getClubConvocatorias(clubId);
  const counts = {};
  const names = {};
  scoped
    .filter((c) => c.mvpVotingClosed && c.mvpWinnerIds.length > 0)
    .sort((a, b) => a.matchDateEpochMs - b.matchDateEpochMs)
    .forEach((c) => {
      c.mvpWinnerIds.forEach((uid, i) => {
        if (!uid) return;
        counts[uid] = (counts[uid] || 0) + 1;
        if (c.mvpWinnerNames[i]) names[uid] = c.mvpWinnerNames[i];
      });
    });
  return Object.entries(counts)
    .map(([userId, mvpCount]) => ({ userId, displayName: names[userId] || "Jugador", mvpCount }))
    .sort((a, b) => b.mvpCount - a.mvpCount || a.displayName.localeCompare(b.displayName, "es"));
}


function getMatchRosterForGoals(conv, attendeesForConv = null) {
  const teamA = Array.isArray(conv?.teamA) ? conv.teamA : [];
  const teamB = Array.isArray(conv?.teamB) ? conv.teamB : [];
  const hasTeams = teamA.length > 0 && teamB.length > 0;
  const seen = new Set();
  const list = [];

  const pushEntry = (id, displayName, team, isGuest, pos) => {
    if (!id || seen.has(id)) return;
    seen.add(id);
    list.push({
      id,
      displayName: displayName || "Jugador",
      team, // "A" | "B" | "NONE"
      isGuest: Boolean(isGuest),
      pos: pos || "MED"
    });
  };

  if (hasTeams) {
    teamA.forEach((s) => pushEntry(s.playerId, s.displayName, "A", s.guest, s.assignedPosition));
    teamB.forEach((s) => pushEntry(s.playerId, s.displayName, "B", s.guest, s.assignedPosition));
  }
  if (Array.isArray(attendeesForConv)) {
    attendeesForConv
      .filter((a) => String(a.attendanceStatus).toUpperCase() === "CONFIRMED")
      .forEach((a) => pushEntry(a.id || a.userId, a.displayName, "NONE", a.guest, a.preferredPositions?.[0]));
  }
  return { hasTeams, list };
}

function computeMatchScore(conv, customGoals = null, customOwnA = null, customOwnB = null) {
  const goalsMap = customGoals !== null ? customGoals : (conv?.goalsByPlayer || {});
  const ownA = clampInt(customOwnA !== null ? customOwnA : conv?.ownGoalsA, 0, MAX_OWN_GOALS, 0);
  const ownB = clampInt(customOwnB !== null ? customOwnB : conv?.ownGoalsB, 0, MAX_OWN_GOALS, 0);
  const teamA = Array.isArray(conv?.teamA) ? conv.teamA : [];
  const teamB = Array.isArray(conv?.teamB) ? conv.teamB : [];
  const hasTeams = teamA.length > 0 && teamB.length > 0;

  let teamAGoals = 0;
  let teamBGoals = 0;
  const scorersA = [];
  const scorersB = [];

  teamA.forEach((s) => {
    const g = clampInt(goalsMap[s.playerId], 0, MAX_GOALS_PER_PLAYER, 0);
    if (g > 0) {
      teamAGoals += g;
      scorersA.push({ playerId: s.playerId, name: s.displayName || "Jugador", goals: g, guest: Boolean(s.guest) });
    }
  });
  teamB.forEach((s) => {
    const g = clampInt(goalsMap[s.playerId], 0, MAX_GOALS_PER_PLAYER, 0);
    if (g > 0) {
      teamBGoals += g;
      scorersB.push({ playerId: s.playerId, name: s.displayName || "Jugador", goals: g, guest: Boolean(s.guest) });
    }
  });

  scorersA.sort((a, b) => b.goals - a.goals || a.name.localeCompare(b.name, "es"));
  scorersB.sort((a, b) => b.goals - a.goals || a.name.localeCompare(b.name, "es"));

  const scoreA = teamAGoals + ownA;
  const scoreB = teamBGoals + ownB;
  const hasAnyEntry = Object.keys(goalsMap).length > 0 || ownA > 0 || ownB > 0;
  const hasResult = hasTeams && (hasAnyEntry || conv?.goalsLocked === true);
  const totalLoggedGoals = Object.values(goalsMap).reduce((acc, v) => acc + clampInt(v, 0, MAX_GOALS_PER_PLAYER, 0), 0) + ownA + ownB;

  return {
    hasTeams,
    hasResult,
    hasAnyEntry,
    teamAGoals,
    teamBGoals,
    ownA,
    ownB,
    scoreA,
    scoreB,
    scorersA,
    scorersB,
    totalLoggedGoals
  };
}

function computeClubHistory(clubId = getActiveClub()?.id) {
  const scoped = getClubConvocatorias(clubId)
    .slice()
    .sort((a, b) => a.matchDateEpochMs - b.matchDateEpochMs);

  const byPlayer = {};
  const ensure = (id, name, isGuest = false) => {
    if (!id) return null;
    if (!byPlayer[id]) {
      byPlayer[id] = {
        userId: id,
        displayName: name || "Jugador",
        isGuest: Boolean(isGuest || String(id).startsWith("guest_")),
        goals: 0,
        matches: 0,
        scoredMatches: 0,
        wins: 0,
        draws: 0,
        losses: 0,
        mvpCount: 0
      };
    } else if (name && name !== "Jugador") {
      byPlayer[id].displayName = name;
    }
    return byPlayer[id];
  };

  const recentResults = [];

  for (const c of scoped) {
    const ms = computeMatchScore(c);
    const seenInMatch = new Set();

    if (ms.hasTeams) {
      const aWon = ms.hasResult && ms.scoreA > ms.scoreB;
      const bWon = ms.hasResult && ms.scoreB > ms.scoreA;
      const isDraw = ms.hasResult && ms.scoreA === ms.scoreB;

      c.teamA.forEach((s) => {
        const entry = ensure(s.playerId, s.displayName, s.guest);
        if (!entry || seenInMatch.has(s.playerId)) return;
        seenInMatch.add(s.playerId);
        if (c.status === "COMPLETED" || ms.hasResult || Date.now() >= c.matchDateEpochMs) {
          entry.matches += 1;
        }
        if (ms.hasResult) {
          entry.scoredMatches += 1;
          if (aWon) entry.wins += 1;
          else if (isDraw) entry.draws += 1;
          else entry.losses += 1;
        }
      });

      c.teamB.forEach((s) => {
        const entry = ensure(s.playerId, s.displayName, s.guest);
        if (!entry || seenInMatch.has(s.playerId)) return;
        seenInMatch.add(s.playerId);
        if (c.status === "COMPLETED" || ms.hasResult || Date.now() >= c.matchDateEpochMs) {
          entry.matches += 1;
        }
        if (ms.hasResult) {
          entry.scoredMatches += 1;
          if (bWon) entry.wins += 1;
          else if (isDraw) entry.draws += 1;
          else entry.losses += 1;
        }
      });

      if (ms.hasResult) {
        recentResults.push({
          convId: c.id,
          title: c.title || "Partido",
          matchDateEpochMs: c.matchDateEpochMs,
          scoreA: ms.scoreA,
          scoreB: ms.scoreB,
          goalsLocked: c.goalsLocked
        });
      }
    }

    // Goals from goalsByPlayer (works even if teams weren't sorted!)
    for (const [pid, rawGoals] of Object.entries(c.goalsByPlayer || {})) {
      const g = clampInt(rawGoals, 0, MAX_GOALS_PER_PLAYER, 0);
      const isGuest = String(pid).startsWith("guest_");
      const memberName = state.clubMembers.find((m) => (m.userId || m.id) === pid)?.displayName;
      const entry = ensure(pid, memberName || null, isGuest);
      if (!entry) continue;
      entry.goals += g;
      if (!ms.hasTeams && !seenInMatch.has(pid)) {
        seenInMatch.add(pid);
        entry.matches += 1;
      }
    }

    // MVPs
    if (c.mvpVotingClosed && c.mvpWinnerIds.length > 0) {
      c.mvpWinnerIds.forEach((uid, i) => {
        if (!uid) return;
        const entry = ensure(uid, c.mvpWinnerNames[i] || null, false);
        if (entry) entry.mvpCount += 1;
      });
    }
  }

  const all = Object.values(byPlayer).map((p) => ({
    ...p,
    goalsPerMatch: p.matches > 0 ? p.goals / p.matches : 0,
    winRate: p.scoredMatches > 0 ? Math.round((p.wins / p.scoredMatches) * 100) : 0
  }));

  const goalsRanking = all
    .filter((p) => p.goals > 0)
    .sort((a, b) => b.goals - a.goals || b.goalsPerMatch - a.goalsPerMatch || a.displayName.localeCompare(b.displayName, "es"));

  const mvpRanking = all
    .filter((p) => p.mvpCount > 0)
    .sort((a, b) => b.mvpCount - a.mvpCount || a.displayName.localeCompare(b.displayName, "es"));

  const winsRanking = all
    .filter((p) => !p.isGuest && p.scoredMatches > 0)
    .sort((a, b) => b.wins - a.wins || b.winRate - a.winRate || b.draws - a.draws || a.displayName.localeCompare(b.displayName, "es"));

  const matchesRanking = all
    .filter((p) => !p.isGuest && p.matches > 0)
    .sort((a, b) => b.matches - a.matches || b.wins - a.wins || b.goals - a.goals || a.displayName.localeCompare(b.displayName, "es"));

  recentResults.sort((a, b) => b.matchDateEpochMs - a.matchDateEpochMs);

  return { byPlayer, goalsRanking, mvpRanking, winsRanking, matchesRanking, recentResults };
}

function selectClub(clubId, switchToPartidos = false) {
  if (!clubId || !state.clubs.some((c) => c.id === clubId)) return;
  state.selectedClubId = clubId;
  localStorage.setItem(SELECTED_CLUB_KEY, clubId);
  subscribeClubMembers(clubId);
  const nextConvId = pickBestConvIdForClub(clubId);
  if (nextConvId !== state.selectedConvId) {
    state.selectedConvId = nextConvId;
    subscribeAttendees(nextConvId);
  }
  if (switchToPartidos) state.tab = "partidos";
  maybeEnsureScheduledMatch();
  maybeSyncOwnRosterInActiveClubs();
  render();
}

function getActiveConsejoCase() {
  if (!state.user || state.clubs.length === 0) return null;
  const uid = state.user.uid;
  if (state.manualCaseKey) {
    return state.consejoCases.find((c) => `${c.clubId}_${c.id}` === state.manualCaseKey) || null;
  }
  return (
    state.consejoCases.find((c) => {
      const key = `${c.clubId}_${c.id}`;
      return !state.dismissedCaseKeys.has(key) && !c.votesYes[uid] && !c.votesNo[uid];
    }) || null
  );
}

function stopConsejoAudio() {
  if (consejoAudio) {
    try {
      consejoAudio.pause();
      consejoAudio.currentTime = 0;
    } catch {}
    consejoAudio = null;
  }
  consejoAudioCaseKey = null;
}

function syncConsejoAudio(activeCase) {
  if (!activeCase) {
    stopConsejoAudio();
    return;
  }
  const key = `${activeCase.clubId}_${activeCase.id}`;
  if (consejoAudioCaseKey === key) {
    if (consejoAudio) consejoAudio.muted = consejoAudioMuted;
    return;
  }
  stopConsejoAudio();
  consejoAudioCaseKey = key;
  try {
    const audio = new Audio("assets/cantos_gregorianos.mp3");
    audio.loop = true;
    audio.volume = 0.7;
    audio.muted = consejoAudioMuted;
    audio.addEventListener("error", () => {
      if (consejoAudio === audio) consejoAudio = null;
    });
    consejoAudio = audio;
    audio.play().catch(() => {});
  } catch {}
}

async function compressImageToBase64(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error("No se pudo leer la imagen."));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error("Formato de imagen no válido."));
      img.onload = () => {
        const size = 220;
        const canvas = document.createElement("canvas");
        canvas.width = size;
        canvas.height = size;
        const ctx = canvas.getContext("2d");
        const side = Math.min(img.width, img.height);
        const sx = (img.width - side) / 2;
        const sy = (img.height - side) / 2;
        ctx.drawImage(img, sx, sy, side, side, 0, 0, size, size);

        let quality = 0.78;
        let base64 = "";
        while (quality >= 0.3) {
          const dataUrl = canvas.toDataURL("image/jpeg", quality);
          base64 = dataUrl.split(",")[1] || "";
          if (base64.length <= MAX_AVATAR_BASE64) break;
          quality -= 0.1;
        }
        if (base64.length > MAX_AVATAR_BASE64) {
          reject(new Error("La imagen sigue siendo demasiado grande. Prueba con otra."));
        } else {
          resolve(base64);
        }
      };
      img.src = reader.result;
    };
    reader.readAsDataURL(file);
  });
}

// ---------- Firestore Subscriptions ----------

function clearSubs() {
  ["profile", "admin", "players", "clubs", "clubMembers", "convs", "attendees"].forEach((k) => {
    if (typeof unsubs[k] === "function") {
      try { unsubs[k](); } catch {}
    }
    unsubs[k] = null;
  });
  subscribedMembersClubId = null;
  unsubs.consejos.forEach((fn) => {
    try { fn(); } catch {}
  });
  unsubs.consejos = [];
}

function normalizeClubMember(docSnap) {
  const d = docSnap.data() || {};
  return {
    id: docSnap.id,
    userId: d.userId || docSnap.id,
    displayName: d.displayName || "Jugador",
    preferredPositions: Array.isArray(d.preferredPositions) && d.preferredPositions.length ? d.preferredPositions : ["MED"],
    stats: sanitizeStats(d.stats),
    gkStats: hasGkStats(d.gkStats) ? sanitizeGkStats(d.gkStats) : null,
    photoUrl: d.photoUrl || "",
    avatarBase64: d.avatarBase64 || "",
    statsLocked: d.statsLocked === true
  };
}

function subscribeClubMembers(clubId) {
  if (clubId && clubId === subscribedMembersClubId && unsubs.clubMembers) {
    return;
  }
  if (typeof unsubs.clubMembers === "function") {
    try { unsubs.clubMembers(); } catch {}
    unsubs.clubMembers = null;
  }
  subscribedMembersClubId = clubId || null;
  state.clubMembersLoaded = false;
  state.clubMembers = [];
  if (!state.user || !clubId) {
    render();
    return;
  }
  unsubs.clubMembers = onSnapshot(
    collection(db, "clubs", clubId, "members"),
    (snap) => {
      state.clubMembers = snap.docs
        .map(normalizeClubMember)
        .sort((a, b) => calculateOverall(b.stats) - calculateOverall(a.stats) || a.displayName.localeCompare(b.displayName, "es"));
      state.clubMembersLoaded = true;
      render();
    },
    (err) => {
      console.warn("Error club members:", err);
      state.clubMembersLoaded = true;
      render();
    }
  );
}

function buildMemberRosterPayload(uid, source) {
  const positions = Array.isArray(source.preferredPositions) && source.preferredPositions.length
    ? source.preferredPositions.slice(0, 2)
    : ["MED"];
  const payload = {
    userId: uid,
    displayName: String(source.displayName || "Jugador").trim().slice(0, 40),
    preferredPositions: positions,
    stats: sanitizeStats(source.stats),
    photoUrl: String(source.photoUrl || "").trim().slice(0, 500),
    avatarBase64: String(source.avatarBase64 || "").trim().slice(0, MAX_AVATAR_BASE64),
    statsLocked: source.statsLocked === true
  };
  if (hasGkStats(source.gkStats)) {
    payload.gkStats = sanitizeGkStats(source.gkStats);
  }
  return payload;
}

async function syncMemberRosterAcrossClubs(uid, clubIds, payload) {
  for (const clubId of clubIds) {
    if (!clubId) continue;
    try {
      await setDoc(doc(db, "clubs", clubId, "members", uid), {
        ...payload,
        updatedAt: serverTimestamp()
      });
    } catch (err) {
      console.warn(`syncMemberRoster(${clubId}/${uid}):`, err);
    }
  }
}

async function maybeSyncOwnRosterInActiveClubs() {
  if (!state.user || !state.profile || !state.clubsLoaded || state.clubs.length === 0) return;
  const uid = state.user.uid;
  const payload = buildMemberRosterPayload(uid, state.profile);
  const sig = JSON.stringify(payload);
  for (const club of state.clubs) {
    const key = `${club.id}_${uid}`;
    if (syncedOwnRosterSigs.get(key) === sig) continue;
    syncedOwnRosterSigs.set(key, sig);
    try {
      await setDoc(doc(db, "clubs", club.id, "members", uid), {
        ...payload,
        updatedAt: serverTimestamp()
      });
    } catch (err) {
      syncedOwnRosterSigs.delete(key);
      console.warn("maybeSyncOwnRoster:", err);
    }
  }
}

function subscribeAttendees(convId) {
  if (typeof unsubs.attendees === "function") {
    try { unsubs.attendees(); } catch {}
    unsubs.attendees = null;
  }
  state.attendeesLoaded = false;
  state.attendees = [];
  if (!state.user || !convId) {
    render();
    return;
  }
  const uid = state.user.uid;
  const q = query(
    collection(db, "convocatorias", convId, "attendees"),
    where("memberUids", "array-contains", uid)
  );
  unsubs.attendees = onSnapshot(
    q,
    (snap) => {
      state.attendees = snap.docs
        .map(normalizeAttendee)
        .sort((a, b) => Number(a.guest) - Number(b.guest) || a.displayName.localeCompare(b.displayName, "es"));
      state.attendeesLoaded = true;
      maybeAutoCloseMvp();
      maybeAutoCloseNerf();
      render();
    },
    (err) => {
      console.warn("Error attendees:", err);
      state.attendeesLoaded = true;
      render();
    }
  );
}

function subscribeConsejos() {
  unsubs.consejos.forEach((fn) => {
    try { fn(); } catch {}
  });
  unsubs.consejos = [];
  if (!state.user || state.clubs.length === 0) {
    state.consejoCases = [];
    return;
  }
  const perClub = new Map();
  const recompute = () => {
    const merged = [];
    for (const arr of perClub.values()) merged.push(...arr);
    merged.sort((a, b) => b.createdMs - a.createdMs);
    state.consejoCases = merged;
    render();
  };
  state.clubs.forEach((club) => {
    const q = query(
      collection(db, "clubs", club.id, "consejo_del_bar"),
      where("status", "==", "ACTIVE")
    );
    const fn = onSnapshot(
      q,
      (snap) => {
        const list = snap.docs.map((ds) => {
          const d = ds.data() || {};
          return {
            id: ds.id,
            clubId: d.clubId || club.id,
            clubName: club.name || "Peña",
            offenderName: d.offenderName || "Jugador",
            offenderPhotoUrl: d.offenderPhotoUrl || "",
            offenderAvatarBase64: d.offenderAvatarBase64 || "",
            stats: sanitizeStats(d.stats),
            gkStats: hasGkStats(d.gkStats) ? sanitizeGkStats(d.gkStats) : null,
            overall: Number(d.overall) || calculateOverall(d.stats),
            votesYes: extractBoolMap(d.votesYes),
            votesNo: extractBoolMap(d.votesNo),
            status: d.status || "ACTIVE",
            createdMs: d.createdAt?.toMillis ? d.createdAt.toMillis() : 0
          };
        });
        perClub.set(club.id, list);
        recompute();
      },
      (err) => console.warn("Consejo del BAR listener error:", err)
    );
    unsubs.consejos.push(fn);
  });
}

function subscribeUserData(user) {
  clearSubs();
  const uid = user.uid;

  unsubs.admin = onSnapshot(
    doc(db, "admins", uid),
    (snap) => {
      const next = snap.exists();
      if (state.isAdmin !== next) {
        state.isAdmin = next;
        if (next && !unsubs.players) {
          unsubs.players = onSnapshot(
            collection(db, "players"),
            (psnap) => {
              state.allPlayers = psnap.docs
                .map((ds) => ({ id: ds.id, ...(ds.data() || {}), stats: sanitizeStats(ds.data()?.stats) }))
                .sort((a, b) => (a.displayName || "").localeCompare(b.displayName || "", "es"));
              render();
            },
            (err) => console.warn("players list error:", err)
          );
        }
        render();
      }
    },
    () => {
      state.isAdmin = false;
    }
  );

  unsubs.profile = onSnapshot(
    doc(db, "players", uid),
    (snap) => {
      if (snap.exists()) {
        const d = snap.data() || {};
        state.profile = {
          id: snap.id,
          userId: d.userId || uid,
          displayName: d.displayName || "",
          preferredPositions: Array.isArray(d.preferredPositions) && d.preferredPositions.length ? d.preferredPositions : ["MED"],
          stats: sanitizeStats(d.stats),
          gkStats: hasGkStats(d.gkStats) ? sanitizeGkStats(d.gkStats) : null,
          statsLocked: d.statsLocked === true,
          photoUrl: d.photoUrl || "",
          avatarBase64: d.avatarBase64 || "",
          clubId: d.clubId || null,
          notificationsEnabled: d.notificationsEnabled !== false
        };
        const sig = JSON.stringify([
          state.profile.displayName,
          state.profile.preferredPositions,
          state.profile.stats,
          state.profile.gkStats,
          state.profile.statsLocked,
          state.profile.photoUrl,
          state.profile.avatarBase64.length,
          state.profile.notificationsEnabled
        ]);
        if (!state.profileDraft || state.profileDraftSourceSig !== sig) {
          state.profileDraftSourceSig = sig;
          state.profileDraft = {
            displayName: state.profile.displayName,
            primaryPos: state.profile.preferredPositions[0] || "MED",
            secondaryPos: state.profile.preferredPositions[1] || "",
            stats: { ...state.profile.stats },
            gkStats: cloneGkOrFallback(state.profile.gkStats, state.profile.stats),
            photoUrl: state.profile.photoUrl,
            avatarBase64: state.profile.avatarBase64,
            notificationsEnabled: state.profile.notificationsEnabled
          };
        }
      } else {
        state.profile = null;
        if (!state.onboardDraft) {
          state.onboardDraft = {
            displayName: (user.displayName || "").slice(0, 40),
            primaryPos: "MED",
            secondaryPos: "",
            stats: sanitizeStats({}),
            gkStats: sanitizeGkStats({}),
            photoUrl: (user.photoURL || "").slice(0, 500),
            avatarBase64: "",
            notificationsEnabled: true
          };
        }
      }
      state.profileLoaded = true;
      maybeSyncOwnRosterInActiveClubs();
      render();
    },
    (err) => {
      console.error("profile error:", err);
      state.profileLoaded = true;
      showToast("Error cargando tu perfil: " + (err.message || err.code));
      render();
    }
  );

  const clubsQ = query(collection(db, "clubs"), where("memberUids", "array-contains", uid));
  unsubs.clubs = onSnapshot(
    clubsQ,
    (snap) => {
      state.clubs = snap.docs
        .map((ds) => ({
          id: ds.id,
          ...(ds.data() || {}),
          memberUids: Array.isArray(ds.data()?.memberUids) ? ds.data().memberUids : []
        }))
        .sort((a, b) => (a.name || "").localeCompare(b.name || "", "es"));
      state.clubsLoaded = true;

      if (state.clubs.length > 0 && !state.clubs.some((c) => c.id === state.selectedClubId)) {
        state.selectedClubId = state.clubs[0].id;
        localStorage.setItem(SELECTED_CLUB_KEY, state.selectedClubId);
      } else if (state.clubs.length === 0) {
        state.selectedClubId = null;
        localStorage.removeItem(SELECTED_CLUB_KEY);
      }

      const activeClub = getActiveClub();
      if (activeClub) {
        subscribeClubMembers(activeClub.id);
      } else {
        subscribeClubMembers(null);
      }
      if (activeClub && state.convsLoaded) {
        const clubList = getClubConvocatorias(activeClub.id);
        if (!clubList.some((c) => c.id === state.selectedConvId)) {
          const nextId = pickBestConvIdForClub(activeClub.id);
          if (nextId !== state.selectedConvId) {
            state.selectedConvId = nextId;
            subscribeAttendees(nextId);
          }
        }
      }
      subscribeConsejos();
      maybeEnsureScheduledMatch();
      maybeSyncOwnRosterInActiveClubs();
      render();
    },
    (err) => {
      console.error("clubs error:", err);
      state.clubsLoaded = true;
      render();
    }
  );

  const convsQ = query(collection(db, "convocatorias"), where("memberUids", "array-contains", uid));
  unsubs.convs = onSnapshot(
    convsQ,
    (snap) => {
      state.convocatorias = snap.docs
        .map(normalizeConv)
        .sort((a, b) => b.matchDateEpochMs - a.matchDateEpochMs);
      state.convsLoaded = true;

      const activeClub = getActiveClub();
      if (activeClub) {
        const clubList = getClubConvocatorias(activeClub.id);
        if (!clubList.some((c) => c.id === state.selectedConvId)) {
          const nextId = pickBestConvIdForClub(activeClub.id);
          if (nextId !== state.selectedConvId) {
            state.selectedConvId = nextId;
            subscribeAttendees(nextId);
          }
        }
      }
      maybeAutoCloseMvp();
      maybeAutoCloseNerf();
      maybeEnsureScheduledMatch();
      render();
    },
    (err) => {
      console.error("convocatorias error:", err);
      state.convsLoaded = true;
      render();
    }
  );
}

// ---------- Actions ----------

async function runAction(fn, successMsg) {
  if (state.busy) return;
  state.busy = true;
  render();
  try {
    const res = await fn();
    if (successMsg) {
      showToast(typeof successMsg === "function" ? successMsg(res) : successMsg);
    }
    return res;
  } catch (err) {
    console.error(err);
    showToast(err?.message || "Ha ocurrido un error al guardar en Firebase.");
  } finally {
    state.busy = false;
    render();
  }
}

async function handleGoogleLogin() {
  state.authError = "";
  state.busy = true;
  render();
  try {
    const provider = new GoogleAuthProvider();
    provider.setCustomParameters({ prompt: "select_account" });
    await signInWithPopup(auth, provider);
  } catch (err) {
    const code = err?.code || "";
    if (code === "auth/popup-blocked" || code === "auth/operation-not-supported-in-this-environment") {
      try {
        const provider = new GoogleAuthProvider();
        await signInWithRedirect(auth, provider);
        return;
      } catch (e2) {
        state.authError = e2?.message || "No se pudo abrir el inicio de sesión de Google.";
      }
    } else if (code === "auth/unauthorized-domain") {
      state.authError = `El dominio "${window.location.hostname}" no está autorizado en Firebase. Añádelo en Authentication -> Configuración -> Dominios autorizados.`;
    } else if (code !== "auth/popup-closed-by-user" && code !== "auth/cancelled-popup-request") {
      state.authError = err?.message || "Error al iniciar sesión con Google.";
    }
  } finally {
    state.busy = false;
    render();
  }
}

async function handleSignOut() {
  stopConsejoAudio();
  clearSubs();
  if (state.user && localStorage.getItem("pfc_push_token_id")) {
    await disableBrowserPush(app, db, state.user.uid).catch(() => {});
  }
  try {
    await fbSignOut(auth);
  } catch (err) {
    showToast("Error cerrando sesión: " + (err?.message || ""));
  }
}

async function savePlayerProfile(draft) {
  const uid = state.user.uid;
  const cleanName = String(draft.displayName || "").trim();
  if (cleanName.length < 2 || cleanName.length > 40) {
    throw new Error("El nombre debe tener entre 2 y 40 caracteres.");
  }
  const positions = [draft.primaryPos];
  if (draft.secondaryPos && draft.secondaryPos !== draft.primaryPos) positions.push(draft.secondaryPos);
  const cleanStats = sanitizeStats(draft.stats);
  const { hasGk, hasField } = getPlayerRoles(positions);
  const cleanGkStats = hasGk ? sanitizeGkStats(draft.gkStats, calculateOverall(cleanStats)) : null;
  const cleanPhotoUrl = String(draft.photoUrl || "").trim().slice(0, 500);
  const cleanAvatarBase64 = String(draft.avatarBase64 || "").trim();
  if (cleanAvatarBase64.length > MAX_AVATAR_BASE64) {
    throw new Error("La imagen de perfil es demasiado grande.");
  }

  const ref = doc(db, "players", uid);
  const existing = await getDoc(ref);
  let statsWereApplied = false;
  let statsChanged = true;

  if (existing.exists()) {
    const data = existing.data() || {};
    const isLocked = data.statsLocked === true;
    const prevStats = data.stats || null;
    const prevGk = hasGkStats(data.gkStats) ? sanitizeGkStats(data.gkStats) : null;
    const fieldChanged =
      !prevStats ||
      STAT_META.some(([k]) => Math.round(Number(prevStats[k])) !== cleanStats[k]);
    const gkChanged =
      Boolean(cleanGkStats) &&
      (!prevGk || GK_STAT_META.some(([k]) => prevGk[k] !== cleanGkStats[k]));
    statsChanged = fieldChanged || gkChanged;

    const updates = {
      displayName: cleanName,
      preferredPositions: positions,
      photoUrl: cleanPhotoUrl,
      avatarBase64: cleanAvatarBase64,
      notificationsEnabled: Boolean(draft.notificationsEnabled),
      updatedAt: serverTimestamp()
    };
    if (!isLocked || state.isAdmin) {
      updates.stats = cleanStats;
      if (cleanGkStats) updates.gkStats = cleanGkStats;
      statsWereApplied = true;
    }
    await updateDoc(ref, updates);
  } else {
    const createDoc = {
      userId: uid,
      displayName: cleanName,
      preferredPositions: positions,
      stats: cleanStats,
      photoUrl: cleanPhotoUrl,
      avatarBase64: cleanAvatarBase64,
      notificationsEnabled: Boolean(draft.notificationsEnabled),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    };
    if (cleanGkStats) createDoc.gkStats = cleanGkStats;
    await setDoc(ref, createDoc);
    statsWereApplied = true;
  }

  // Leer versión autoritativa desde players/{uid} y reflejarla en la plantilla de todas sus peñas
  const freshSnap = await getDoc(ref);
  const freshData = freshSnap.exists() ? freshSnap.data() || {} : {};
  const finalStats = sanitizeStats(freshData.stats || cleanStats);
  const finalGkStats = hasGkStats(freshData.gkStats) ? sanitizeGkStats(freshData.gkStats) : null;
  const rosterPayload = buildMemberRosterPayload(uid, {
    displayName: freshData.displayName || cleanName,
    preferredPositions: freshData.preferredPositions || positions,
    stats: finalStats,
    gkStats: finalGkStats,
    photoUrl: freshData.photoUrl ?? cleanPhotoUrl,
    avatarBase64: freshData.avatarBase64 ?? cleanAvatarBase64,
    statsLocked: freshData.statsLocked === true
  });
  const memberClubIds = Array.from(
    new Set([
      ...state.clubs.map((c) => c.id),
      ...(freshData.clubId ? [freshData.clubId] : [])
    ])
  );
  if (memberClubIds.length > 0) {
    await syncMemberRosterAcrossClubs(uid, memberClubIds, rosterPayload);
    const sig = JSON.stringify(rosterPayload);
    memberClubIds.forEach((cid) => syncedOwnRosterSigs.set(`${cid}_${uid}`, sig));
  }

  const fieldOvr = hasField ? calculateOverall(finalStats) : 0;
  const gkOvr = hasGk && finalGkStats ? calculateGkOverall(finalGkStats) : 0;
  const triggerOvr = Math.max(fieldOvr, gkOvr);
  if (statsWereApplied && triggerOvr >= CONSEJO_THRESHOLD) {
    await summonConsejoDelBarIfNeeded(
      uid,
      freshData.clubId || null,
      rosterPayload.displayName,
      rosterPayload.photoUrl,
      rosterPayload.avatarBase64,
      finalStats,
      hasGk ? finalGkStats : null,
      triggerOvr,
      statsChanged
    );
  }
}

async function summonConsejoDelBarIfNeeded(uid, fallbackClubId, offenderName, photoUrl, avatarBase64, stats, gkStats, overall, resetVotes) {
  try {
    const clubQ = query(collection(db, "clubs"), where("memberUids", "array-contains", uid));
    const clubSnap = await getDocs(clubQ);
    let clubIds = clubSnap.docs.map((d) => d.id);
    if (clubIds.length === 0 && fallbackClubId) clubIds = [fallbackClubId];

    for (const clubId of clubIds) {
      const caseRef = doc(db, "clubs", clubId, "consejo_del_bar", uid);
      const existing = await getDoc(caseRef);
      const alreadyActive = existing.exists() && existing.data()?.status === "ACTIVE";
      if (alreadyActive && !resetVotes) {
        await updateDoc(caseRef, {
          offenderName,
          offenderPhotoUrl: photoUrl,
          offenderAvatarBase64: avatarBase64
        });
      } else {
        const payload = {
          clubId,
          offenderName,
          offenderPhotoUrl: photoUrl,
          offenderAvatarBase64: avatarBase64,
          stats,
          overall: Math.round(overall),
          votesYes: {},
          votesNo: {},
          status: "ACTIVE",
          createdAt: serverTimestamp()
        };
        if (hasGkStats(gkStats)) payload.gkStats = sanitizeGkStats(gkStats);
        await setDoc(caseRef, payload);
      }
    }
  } catch (err) {
    console.warn("No se pudo convocar al Consejo del BAR:", err);
  }
}

async function voteConsejo(clubId, offenderId, voteYes) {
  const uid = state.user.uid;
  const caseRef = doc(db, "clubs", clubId, "consejo_del_bar", offenderId);
  await runTransaction(db, async (tx) => {
    const snap = await tx.get(caseRef);
    if (!snap.exists()) throw new Error("Este caso ya no existe.");
    const data = snap.data() || {};
    const yes = extractBoolMap(data.votesYes);
    const no = extractBoolMap(data.votesNo);
    if (voteYes) {
      yes[uid] = true;
      delete no[uid];
    } else {
      no[uid] = true;
      delete yes[uid];
    }
    tx.update(caseRef, { votesYes: yes, votesNo: no });
  });
}

async function closeConsejo(clubId, offenderId) {
  const caseRef = doc(db, "clubs", clubId, "consejo_del_bar", offenderId);
  await updateDoc(caseRef, { status: "COMPLETED" });
  if (state.manualCaseKey === `${clubId}_${offenderId}`) state.manualCaseKey = null;
}

function getClubNerfSettings(club) {
  const rawPts = Number(club?.nerfPenaltyPoints);
  return {
    enabled: club?.nerfVotingEnabled === true,
    penaltyPoints: Number.isFinite(rawPts)
      ? Math.min(5, Math.max(1, Math.round(rawPts)))
      : DEFAULT_NERF_PENALTY
  };
}

function validateScheduleDraft(draft) {
  const { hour, minute } = parseTimeHHMM(draft.timeStr || "22:00");
  const day = Math.min(7, Math.max(1, Number(draft.scheduleDayOfWeek) || 1));
  const openH = Math.min(168, Math.max(6, Number(draft.autoOpenHoursBefore) || 48));
  const minP = Math.min(30, Math.max(2, Math.round(Number(draft.defaultMinPlayers) || 14)));
  const nerfPts = Math.min(5, Math.max(1, Math.round(Number(draft.nerfPenaltyPoints) || DEFAULT_NERF_PENALTY)));
  return {
    scheduleEnabled: Boolean(draft.scheduleEnabled),
    scheduleDayOfWeek: day,
    scheduleHour: hour,
    scheduleMinute: minute,
    autoOpenHoursBefore: openH,
    defaultTitle: String(draft.defaultTitle || "").trim().slice(0, 80),
    defaultLocation: String(draft.defaultLocation || "").trim().slice(0, 80),
    defaultMinPlayers: minP,
    nerfVotingEnabled: Boolean(draft.nerfVotingEnabled),
    nerfPenaltyPoints: nerfPts
  };
}

async function createClubWithSchedule(draft) {
  const uid = state.user.uid;
  const cleanName = String(draft.name || "").trim();
  if (cleanName.length < 2 || cleanName.length > 50) {
    throw new Error("El nombre de la peña debe tener entre 2 y 50 caracteres.");
  }
  const sched = validateScheduleDraft(draft);
  const code = `PFC-${randomHex(4).toUpperCase()}`;
  await setDoc(doc(db, "clubs", code), {
    name: cleanName,
    ownerId: uid,
    inviteCode: code,
    memberUids: [uid],
    ...sched,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  });
  const pRef = doc(db, "players", uid);
  const pSnap = await getDoc(pRef);
  if (pSnap.exists()) {
    await updateDoc(pRef, { clubId: code, updatedAt: serverTimestamp() });
    const rosterPayload = buildMemberRosterPayload(uid, pSnap.data() || {});
    await syncMemberRosterAcrossClubs(uid, [code], rosterPayload);
    syncedOwnRosterSigs.set(`${code}_${uid}`, JSON.stringify(rosterPayload));
  }
  state.selectedClubId = code;
  localStorage.setItem(SELECTED_CLUB_KEY, code);
  subscribeClubMembers(code);
  attemptedAutoOpenKeys.clear();
  return code;
}

async function updateClubSchedule(clubId, draft) {
  const cleanName = String(draft.name || "").trim();
  if (cleanName.length < 2 || cleanName.length > 50) {
    throw new Error("El nombre de la peña debe tener entre 2 y 50 caracteres.");
  }
  const sched = validateScheduleDraft(draft);
  await updateDoc(doc(db, "clubs", clubId), {
    name: cleanName,
    ...sched,
    updatedAt: serverTimestamp()
  });
  for (const k of Array.from(attemptedAutoOpenKeys)) {
    if (k.startsWith(`${clubId}_`)) attemptedAutoOpenKeys.delete(k);
  }
}

async function joinClubByCode(rawCode) {
  const uid = state.user.uid;
  const code = String(rawCode || "").trim().toUpperCase();
  if (code.length < 4 || code.length > 20 || !/^[A-Z0-9-]+$/.test(code)) {
    throw new Error("Introduce un código válido (ej. PFC-A1B2 o LUNES-A1B2).");
  }
  const clubRef = doc(db, "clubs", code);
  const snap = await getDoc(clubRef);
  if (!snap.exists()) {
    throw new Error(`No existe ninguna peña con el código ${code}.`);
  }
  const club = snap.data() || {};
  const members = Array.isArray(club.memberUids) ? club.memberUids : [];
  if (!members.includes(uid)) {
    await updateDoc(clubRef, {
      memberUids: arrayUnion(uid),
      updatedAt: serverTimestamp()
    });
  }
  const pRef = doc(db, "players", uid);
  const pSnap = await getDoc(pRef);
  if (pSnap.exists()) {
    await updateDoc(pRef, { clubId: code, updatedAt: serverTimestamp() });
    const rosterPayload = buildMemberRosterPayload(uid, pSnap.data() || {});
    await syncMemberRosterAcrossClubs(uid, [code], rosterPayload);
    syncedOwnRosterSigs.set(`${code}_${uid}`, JSON.stringify(rosterPayload));
  }
  if (club.latestConvocatoriaId) {
    try {
      await syncMemberToConvocatoria(club.latestConvocatoriaId, uid);
    } catch (e) {
      console.warn("syncMemberToConvocatoria:", e);
    }
  }
  state.selectedClubId = code;
  localStorage.setItem(SELECTED_CLUB_KEY, code);
  subscribeClubMembers(code);
  return club.name || code;
}

async function leaveClub(club) {
  const uid = state.user.uid;
  if (club.ownerId === uid) {
    throw new Error("Como creador de la peña no puedes salir de ella.");
  }
  try {
    await deleteDoc(doc(db, "clubs", club.id, "members", uid));
  } catch (err) {
    console.warn("leaveClub member doc delete:", err);
  }
  syncedOwnRosterSigs.delete(`${club.id}_${uid}`);
  await updateDoc(doc(db, "clubs", club.id), {
    memberUids: arrayRemove(uid),
    updatedAt: serverTimestamp()
  });
  if (state.selectedClubId === club.id) {
    const rest = state.clubs.filter((c) => c.id !== club.id);
    state.selectedClubId = rest[0]?.id || null;
    if (state.selectedClubId) localStorage.setItem(SELECTED_CLUB_KEY, state.selectedClubId);
    else localStorage.removeItem(SELECTED_CLUB_KEY);
  }
}

async function syncMemberToConvocatoria(convId, uid) {
  const convRef = doc(db, "convocatorias", convId);
  const snap = await getDoc(convRef);
  if (!snap.exists()) return;
  const conv = snap.data() || {};
  const members = Array.isArray(conv.memberUids) ? conv.memberUids : [];
  if (!members.includes(uid)) {
    await updateDoc(convRef, {
      memberUids: arrayUnion(uid),
      updatedAt: serverTimestamp()
    });
  }
  const attIds = Array.isArray(conv.attendeeIds) ? conv.attendeeIds : [];
  for (const attId of attIds) {
    const attRef = doc(db, "convocatorias", convId, "attendees", attId);
    const asnap = await getDoc(attRef);
    if (!asnap.exists()) continue;
    const amembers = Array.isArray(asnap.data()?.memberUids) ? asnap.data().memberUids : [];
    if (!amembers.includes(uid)) {
      await updateDoc(attRef, {
        memberUids: arrayUnion(uid),
        updatedAt: serverTimestamp()
      });
    }
  }
}

// Crea la convocatoria semanal con ID determinista (${clubId}_${YYYY-MM-DD}) para evitar duplicados
async function openScheduledMatch(club, autoGenerated = false) {
  const sched = normalizeClubSchedule(club);
  const next = getNextScheduledMatch(sched);
  const convId = `${club.id}_${next.dateKey}`;
  const convRef = doc(db, "convocatorias", convId);
  const members = Array.from(new Set([...(club.memberUids || []), state.user.uid]));
  const title = defaultTitleForClub(club).slice(0, 80);
  const location = sched.defaultLocation.slice(0, 80);
  const minP = sched.defaultMinPlayers;

  const created = await runTransaction(db, async (tx) => {
    const existing = await tx.get(convRef);
    if (existing.exists()) return false;
    tx.set(convRef, {
      clubId: club.id,
      ownerId: club.ownerId || state.user.uid,
      memberUids: members,
      title,
      location,
      matchDateEpochMs: next.epochMs,
      minPlayers: minP,
      status: "OPEN",
      attendeeIds: [],
      autoGenerated,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    tx.update(doc(db, "clubs", club.id), {
      latestConvocatoriaId: convId,
      updatedAt: serverTimestamp()
    });
    return true;
  });

  state.selectedConvId = convId;
  subscribeAttendees(convId);
  return { convId, created };
}

async function maybeEnsureScheduledMatch() {
  if (!state.user || !state.clubsLoaded || !state.convsLoaded || autoOpenInFlight) return;
  const club = getActiveClub();
  if (!club) return;
  const sched = normalizeClubSchedule(club);
  if (!sched.scheduleEnabled) return;
  const next = getNextScheduledMatch(sched);
  const nowMs = Date.now();
  if (nowMs < next.openAtMs || nowMs >= next.epochMs) return;

  const convId = `${club.id}_${next.dateKey}`;
  if (state.convocatorias.some((c) => c.id === convId)) return;
  if (attemptedAutoOpenKeys.has(convId)) return;

  attemptedAutoOpenKeys.add(convId);
  autoOpenInFlight = true;
  try {
    await openScheduledMatch(club, true);
  } catch (err) {
    console.warn("No se pudo abrir automáticamente el partido desde cliente (se encargará GitHub Actions):", err);
  } finally {
    autoOpenInFlight = false;
  }
}

async function createExtraConvocatoria(club, title, location, matchDateEpochMs, minPlayers) {
  const uid = state.user.uid;
  const cleanTitle = String(title || "").trim();
  const cleanLocation = String(location || "").trim();
  const minP = Math.round(Number(minPlayers));
  const dateMs = Math.round(Number(matchDateEpochMs));
  if (cleanTitle.length < 3 || cleanTitle.length > 80) throw new Error("El título debe tener entre 3 y 80 caracteres.");
  if (cleanLocation.length > 80) throw new Error("El campo no puede superar los 80 caracteres.");
  if (!Number.isFinite(dateMs) || dateMs <= 0) throw new Error("Selecciona una fecha válida.");
  if (minP < 2 || minP > 30) throw new Error("El mínimo de jugadores debe estar entre 2 y 30.");

  const members = Array.from(new Set([...(club.memberUids || []), uid]));
  const convRef = doc(collection(db, "convocatorias"));
  await setDoc(convRef, {
    clubId: club.id,
    ownerId: uid,
    memberUids: members,
    title: cleanTitle,
    location: cleanLocation,
    matchDateEpochMs: dateMs,
    minPlayers: minP,
    status: "OPEN",
    attendeeIds: [],
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  });
  await updateDoc(doc(db, "clubs", club.id), {
    latestConvocatoriaId: convRef.id,
    updatedAt: serverTimestamp()
  });
  state.selectedConvId = convRef.id;
  subscribeAttendees(convRef.id);
}

async function setMyAttendance(conv, confirming) {
  const uid = state.user.uid;
  const profile = state.profile;
  if (!profile) throw new Error("Primero completa tu perfil.");
  const convRef = doc(db, "convocatorias", conv.id);
  const attRef = doc(db, "convocatorias", conv.id, "attendees", uid);
  const status = confirming ? "CONFIRMED" : "DECLINED";
  const positions = profile.preferredPositions.slice(0, 2);
  if (positions.length === 0) positions.push("MED");
  const stats = sanitizeStats(profile.stats);
  const gkStatsPayload = hasGkStats(profile.gkStats) ? sanitizeGkStats(profile.gkStats) : null;
  const existing = await getDoc(attRef);

  if (existing.exists()) {
    const upd = {
      displayName: profile.displayName,
      preferredPositions: positions,
      stats,
      photoUrl: String(profile.photoUrl || "").slice(0, 500),
      avatarBase64: String(profile.avatarBase64 || "").slice(0, MAX_AVATAR_BASE64),
      attendanceStatus: status,
      updatedAt: serverTimestamp()
    };
    if (gkStatsPayload) upd.gkStats = gkStatsPayload;
    await updateDoc(attRef, upd);
  } else {
    const members = Array.from(new Set([...(conv.memberUids || []), uid]));
    const attDoc = {
      convocatoriaId: conv.id,
      clubId: conv.clubId,
      userId: uid,
      addedByUid: uid,
      memberUids: members,
      displayName: profile.displayName,
      preferredPositions: positions,
      stats,
      photoUrl: String(profile.photoUrl || "").slice(0, 500),
      avatarBase64: String(profile.avatarBase64 || "").slice(0, MAX_AVATAR_BASE64),
      guest: false,
      attendanceStatus: status,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    };
    if (gkStatsPayload) attDoc.gkStats = gkStatsPayload;
    await setDoc(attRef, attDoc);
    await updateDoc(convRef, {
      attendeeIds: arrayUnion(uid),
      updatedAt: serverTimestamp()
    });
  }
}

async function addSubstitute(conv, name, primaryPos, secondaryPos, overall) {
  const uid = state.user.uid;
  const cleanName = String(name || "").trim();
  if (cleanName.length < 2 || cleanName.length > 40) throw new Error("El nombre debe tener entre 2 y 40 caracteres.");
  const positions = [primaryPos];
  if (secondaryPos && secondaryPos !== primaryPos) positions.push(secondaryPos);
  const v = Math.min(99, Math.max(1, Math.round(Number(overall) || 60)));
  const stats = { ritmo: v, tiro: v, pase: v, regate: v, defensa: v, fisico: v };
  const guestDoc = {
    convocatoriaId: conv.id,
    clubId: conv.clubId,
    userId: "",
    addedByUid: uid,
    memberUids: Array.from(new Set([...(conv.memberUids || []), uid])),
    displayName: cleanName,
    preferredPositions: positions,
    stats,
    photoUrl: "",
    avatarBase64: "",
    guest: true,
    attendanceStatus: "CONFIRMED",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  };
  if (hasPosition(positions, "POR")) {
    guestDoc.gkStats = { estirada: v, paradas: v, saque: v, reflejos: v, velocidad: v, posicionamiento: v };
  }

  const guestId = `guest_${randomHex(10)}`;
  const convRef = doc(db, "convocatorias", conv.id);
  const attRef = doc(db, "convocatorias", conv.id, "attendees", guestId);

  await setDoc(attRef, guestDoc);
  await updateDoc(convRef, {
    attendeeIds: arrayUnion(guestId),
    updatedAt: serverTimestamp()
  });
}

async function updateGuestAttendee(convId, attId, name, primaryPos, secondaryPos, overall) {
  const cleanName = String(name || "").trim();
  if (cleanName.length < 2 || cleanName.length > 40) throw new Error("El nombre debe tener entre 2 y 40 caracteres.");
  const positions = [primaryPos];
  if (secondaryPos && secondaryPos !== primaryPos) positions.push(secondaryPos);
  const v = Math.min(99, Math.max(1, Math.round(Number(overall) || 60)));
  const stats = { ritmo: v, tiro: v, pase: v, regate: v, defensa: v, fisico: v };
  const upd = {
    displayName: cleanName,
    preferredPositions: positions,
    stats,
    updatedAt: serverTimestamp()
  };
  if (hasPosition(positions, "POR")) {
    upd.gkStats = { estirada: v, paradas: v, saque: v, reflejos: v, velocidad: v, posicionamiento: v };
  }
  await updateDoc(doc(db, "convocatorias", convId, "attendees", attId), upd);
}

async function removeAttendee(convId, attId) {
  await deleteDoc(doc(db, "convocatorias", convId, "attendees", attId));
  await updateDoc(doc(db, "convocatorias", convId), {
    attendeeIds: arrayRemove(attId),
    updatedAt: serverTimestamp()
  });
}

async function handleGenerateTeams(conv) {
  const minReq = Math.max(2, Number(conv.minPlayers) || 14);
  const teams = generateRandomTeams(state.attendees, minReq, state.balanceByRating);
  await updateDoc(doc(db, "convocatorias", conv.id), {
    teamA: teams.teamA,
    teamB: teams.teamB,
    status: "TEAMS_READY",
    updatedAt: serverTimestamp()
  });
  state.tab = "equipos";
}

async function markCompleted(convId) {
  await updateDoc(doc(db, "convocatorias", convId), {
    status: "COMPLETED",
    updatedAt: serverTimestamp()
  });
}


async function saveMyGoals(conv, rawGoals) {
  if (!conv) throw new Error("Partido no encontrado.");
  if (conv.goalsLocked) throw new Error("El acta de este partido ya está cerrada por el administrador.");
  const uid = state.user.uid;
  const g = clampInt(rawGoals, 0, MAX_GOALS_PER_PLAYER, 0);
  const convRef = doc(db, "convocatorias", conv.id);

  await runTransaction(db, async (tx) => {
    const snap = await tx.get(convRef);
    if (!snap.exists()) throw new Error("Este partido ya no existe.");
    const data = snap.data() || {};
    if (data.goalsLocked === true) {
      throw new Error("El acta de este partido ya está cerrada.");
    }
    const goalsMap = { ...extractIntMap(data.goalsByPlayer, 0, MAX_GOALS_PER_PLAYER), [uid]: g };
    tx.update(convRef, {
      goalsByPlayer: goalsMap,
      updatedAt: serverTimestamp()
    });
  });

  delete state.myGoalsDraftByConv[conv.id];
  return g;
}

async function saveAdminMatchGoals(conv, club, draft) {
  if (!canManageClub(club)) {
    throw new Error("Solo el creador de la peña o el administrador puede editar el acta.");
  }
  const cleanGoals = {};
  for (const row of draft.rows || []) {
    cleanGoals[row.id] = clampInt(draft.goalsByPlayer[row.id], 0, MAX_GOALS_PER_PLAYER, 0);
  }
  for (const [k, v] of Object.entries(draft.goalsByPlayer || {})) {
    if (!(k in cleanGoals)) {
      cleanGoals[k] = clampInt(v, 0, MAX_GOALS_PER_PLAYER, 0);
    }
  }
  await updateDoc(doc(db, "convocatorias", conv.id), {
    goalsByPlayer: cleanGoals,
    ownGoalsA: clampInt(draft.ownGoalsA, 0, MAX_OWN_GOALS, 0),
    ownGoalsB: clampInt(draft.ownGoalsB, 0, MAX_OWN_GOALS, 0),
    goalsLocked: Boolean(draft.goalsLocked),
    updatedAt: serverTimestamp()
  });
}

function buildNameLookup(conv, eligible) {
  const map = {};
  [...(conv.teamA || []), ...(conv.teamB || [])].forEach((s) => {
    if (!s.guest && s.playerId && s.displayName) map[s.playerId] = s.displayName;
  });
  eligible.forEach((a) => {
    if (a.userId && a.displayName) map[a.userId] = a.displayName;
  });
  return map;
}

function computeWinners(votes, nameLookup) {
  const entries = Object.values(votes);
  if (entries.length === 0) return { winnerIds: [], winnerNames: [] };
  const counts = {};
  entries.forEach((id) => {
    counts[id] = (counts[id] || 0) + 1;
  });
  const maxV = Math.max(...Object.values(counts));
  const winnerIds = Object.keys(counts)
    .filter((id) => counts[id] === maxV)
    .sort((a, b) => (nameLookup[a] || a).localeCompare(nameLookup[b] || b, "es"));
  const winnerNames = winnerIds.map((id) => nameLookup[id] || "Jugador");
  return { winnerIds, winnerNames };
}

async function voteMvp(conv, candidateUid) {
  const uid = state.user.uid;
  const nowMs = Date.now();
  if (nowMs < conv.matchDateEpochMs + MVP_OPEN_DELAY_MS) {
    throw new Error("La votación del MVP se abre 1 hora después de la hora del partido.");
  }
  const eligible = getEligibleMvpPlayers();
  const eligibleIds = new Set(eligible.map((a) => a.userId));
  if (!eligibleIds.has(uid)) throw new Error("Solo los jugadores confirmados con cuenta pueden votar.");
  if (!eligibleIds.has(candidateUid)) throw new Error("El jugador elegido no está entre los confirmados.");
  if (eligibleIds.size > 1 && candidateUid === uid) throw new Error("No puedes votarte a ti mismo.");

  const lookup = buildNameLookup(conv, eligible);
  const convRef = doc(db, "convocatorias", conv.id);

  return await runTransaction(db, async (tx) => {
    const snap = await tx.get(convRef);
    const data = snap.data() || {};
    if (data.mvpVotingClosed === true) throw new Error("La votación del MVP ya está cerrada.");
    const votes = { ...extractStringMap(data.mvpVotes), [uid]: candidateUid };
    const allVoted = eligibleIds.size > 0 && Array.from(eligibleIds).every((id) => Boolean(votes[id]));
    const deadline = nowMs >= conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
    const shouldClose = allVoted || deadline;
    const updates = { mvpVotes: votes, updatedAt: serverTimestamp() };
    if (shouldClose) {
      const { winnerIds, winnerNames } = computeWinners(votes, lookup);
      updates.mvpWinnerIds = winnerIds;
      updates.mvpWinnerNames = winnerNames;
      updates.mvpVotingClosed = true;
    }
    tx.update(convRef, updates);
    return shouldClose;
  });
}

let autoClosingConvId = null;
async function finalizeMvpVoting(conv, forceClose = false) {
  if (!conv || conv.mvpVotingClosed) return false;
  const eligible = getEligibleMvpPlayers();
  const eligibleIds = new Set(eligible.map((a) => a.userId));
  const deadline = Date.now() >= conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
  const lookup = buildNameLookup(conv, eligible);
  const convRef = doc(db, "convocatorias", conv.id);

  return await runTransaction(db, async (tx) => {
    const snap = await tx.get(convRef);
    const data = snap.data() || {};
    if (data.mvpVotingClosed === true) return false;
    const votes = extractStringMap(data.mvpVotes);
    const allVoted = eligibleIds.size > 0 && Array.from(eligibleIds).every((id) => Boolean(votes[id]));
    if (!forceClose && !allVoted && !deadline) return false;
    const { winnerIds, winnerNames } = computeWinners(votes, lookup);
    tx.update(convRef, {
      mvpWinnerIds: winnerIds,
      mvpWinnerNames: winnerNames,
      mvpVotingClosed: true,
      updatedAt: serverTimestamp()
    });
    return true;
  });
}

function maybeAutoCloseMvp() {
  const conv = getSelectedConv();
  if (!conv || !state.attendeesLoaded || conv.mvpVotingClosed || !conv.matchDateEpochMs) return;
  if (autoClosingConvId === conv.id) return;
  const eligible = getEligibleMvpPlayers();
  const eligibleIds = eligible.map((a) => a.userId);
  const allVoted = eligibleIds.length > 0 && eligibleIds.every((id) => Boolean(conv.mvpVotes[id]));
  const deadline = Date.now() >= conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
  if (allVoted || deadline) {
    autoClosingConvId = conv.id;
    finalizeMvpVoting(conv, false)
      .catch((e) => console.warn("autoCloseMvp:", e))
      .finally(() => {
        if (autoClosingConvId === conv.id) autoClosingConvId = null;
      });
  }
}

function computeNerfOutcome(votes, nameLookup) {
  const counts = {};
  for (const target of Object.values(votes || {})) {
    if (!target || target === NERF_NONE_VALUE) continue;
    counts[target] = (counts[target] || 0) + 1;
  }
  const entries = Object.entries(counts);
  if (entries.length === 0) {
    return { targetIds: [], targetNames: [], reason: "no_votes", maxVotes: 0 };
  }
  const maxVotes = Math.max(...entries.map(([, c]) => c));
  if (maxVotes < NERF_MIN_VOTES) {
    return { targetIds: [], targetNames: [], reason: "min_votes", maxVotes };
  }
  const tied = entries.filter(([, c]) => c === maxVotes).map(([id]) => id);
  if (tied.length > 1) {
    return { targetIds: [], targetNames: [], reason: "tie", maxVotes };
  }
  const winnerId = tied[0];
  return {
    targetIds: [winnerId],
    targetNames: [nameLookup[winnerId] || "Jugador"],
    reason: "applied",
    maxVotes
  };
}

function applyPenaltyToStatMap(statsObj, pts, keys) {
  const out = {};
  for (const k of keys) {
    const cur = Math.round(Number(statsObj?.[k]));
    const safe = Number.isFinite(cur) ? cur : 60;
    out[k] = Math.min(99, Math.max(1, safe - pts));
  }
  return out;
}

async function voteNerf(conv, club, candidateUid) {
  const nerfCfg = getClubNerfSettings(club);
  if (!nerfCfg.enabled) {
    throw new Error("La votación de bajada de media está desactivada en esta peña.");
  }
  const uid = state.user.uid;
  const nowMs = Date.now();
  if (nowMs < conv.matchDateEpochMs + MVP_OPEN_DELAY_MS) {
    throw new Error("La votación se abre 1 hora después de la hora del partido.");
  }
  const eligible = getEligibleMvpPlayers();
  const eligibleIds = new Set(eligible.map((a) => a.userId));
  if (!eligibleIds.has(uid)) {
    throw new Error("Solo los jugadores confirmados con cuenta pueden votar.");
  }
  if (candidateUid !== NERF_NONE_VALUE) {
    if (!eligibleIds.has(candidateUid)) {
      throw new Error("El jugador elegido no está entre los confirmados.");
    }
    if (eligibleIds.size > 1 && candidateUid === uid) {
      throw new Error("No puedes votarte a ti mismo.");
    }
  }

  const lookup = buildNameLookup(conv, eligible);
  const convRef = doc(db, "convocatorias", conv.id);

  return await runTransaction(db, async (tx) => {
    const snap = await tx.get(convRef);
    const data = snap.data() || {};
    if (data.nerfVotingClosed === true) {
      throw new Error("La votación de bajada de media ya está cerrada.");
    }
    const votes = { ...extractStringMap(data.nerfVotes), [uid]: candidateUid };
    const allVoted = eligibleIds.size > 0 && Array.from(eligibleIds).every((id) => Boolean(votes[id]));
    const deadline = nowMs >= conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
    const shouldClose = allVoted || deadline;
    const updates = { nerfVotes: votes, updatedAt: serverTimestamp() };
    if (shouldClose) {
      const outcome = computeNerfOutcome(votes, lookup);
      updates.nerfTargetIds = outcome.targetIds;
      updates.nerfTargetNames = outcome.targetNames;
      updates.nerfVotingClosed = true;
      updates.nerfPenaltyPoints = nerfCfg.penaltyPoints;
    }
    tx.update(convRef, updates);
    return shouldClose;
  });
}

let autoClosingNerfConvId = null;
async function finalizeNerfVoting(conv, club, forceClose = false) {
  if (!conv || conv.nerfVotingClosed) return false;
  const nerfCfg = getClubNerfSettings(club);
  if (!nerfCfg.enabled && !state.isAdmin) return false;

  const eligible = getEligibleMvpPlayers();
  const eligibleIds = new Set(eligible.map((a) => a.userId));
  const deadline = Date.now() >= conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
  const lookup = buildNameLookup(conv, eligible);
  const convRef = doc(db, "convocatorias", conv.id);

  return await runTransaction(db, async (tx) => {
    const snap = await tx.get(convRef);
    const data = snap.data() || {};
    if (data.nerfVotingClosed === true) return false;
    const votes = extractStringMap(data.nerfVotes);
    const allVoted = eligibleIds.size > 0 && Array.from(eligibleIds).every((id) => Boolean(votes[id]));
    if (!forceClose && !allVoted && !deadline) return false;
    const outcome = computeNerfOutcome(votes, lookup);
    tx.update(convRef, {
      nerfTargetIds: outcome.targetIds,
      nerfTargetNames: outcome.targetNames,
      nerfVotingClosed: true,
      nerfPenaltyPoints: nerfCfg.penaltyPoints,
      updatedAt: serverTimestamp()
    });
    return true;
  });
}

async function applyNerfPenaltyAsAdmin(conv, club) {
  if (!state.isAdmin) {
    throw new Error("Solo un administrador global puede aplicar la bajada manualmente (también se aplica sola en GitHub Actions).");
  }
  const nerfCfg = getClubNerfSettings(club);
  const convRef = doc(db, "convocatorias", conv.id);

  const result = await runTransaction(db, async (tx) => {
    const convSnap = await tx.get(convRef);
    if (!convSnap.exists()) throw new Error("Este partido ya no existe.");
    const fd = convSnap.data() || {};
    if (fd.nerfVotingClosed !== true) throw new Error("Primero cierra la votación.");
    if (fd.nerfPenaltyApplied === true) return { skipped: true };

    const targets = Array.isArray(fd.nerfTargetIds) ? fd.nerfTargetIds.filter(Boolean) : [];
    const pts = Math.min(5, Math.max(1, Math.round(Number(fd.nerfPenaltyPoints || nerfCfg.penaltyPoints) || DEFAULT_NERF_PENALTY)));
    if (targets.length !== 1) {
      tx.update(convRef, {
        nerfPenaltyApplied: true,
        nerfPenaltyPoints: pts,
        updatedAt: serverTimestamp()
      });
      return { skipped: true };
    }

    const targetUid = targets[0];
    const pRef = doc(db, "players", targetUid);
    const pSnap = await tx.get(pRef);
    if (!pSnap.exists()) {
      tx.update(convRef, {
        nerfPenaltyApplied: true,
        nerfPenaltyPoints: pts,
        updatedAt: serverTimestamp()
      });
      return { skipped: true };
    }

    const pData = pSnap.data() || {};
    const newStats = applyPenaltyToStatMap(sanitizeStats(pData.stats), pts, STAT_META.map(([k]) => k));
    const pUpdate = { stats: newStats, updatedAt: serverTimestamp() };
    let newGkStats = null;
    if (hasGkStats(pData.gkStats)) {
      newGkStats = applyPenaltyToStatMap(sanitizeGkStats(pData.gkStats), pts, GK_STAT_META.map(([k]) => k));
      pUpdate.gkStats = newGkStats;
    }

    tx.update(pRef, pUpdate);
    tx.update(convRef, {
      nerfPenaltyApplied: true,
      nerfPenaltyPoints: pts,
      updatedAt: serverTimestamp()
    });
    return {
      skipped: false,
      targetUid,
      targetName: pData.displayName || fd.nerfTargetNames?.[0] || "Jugador",
      pts,
      newStats,
      newGkStats
    };
  });

  if (!result || result.skipped) return result;

  try {
    const freshSnap = await getDoc(doc(db, "players", result.targetUid));
    if (freshSnap.exists()) {
      const rosterPayload = buildMemberRosterPayload(result.targetUid, freshSnap.data() || {});
      const clubQ = query(collection(db, "clubs"), where("memberUids", "array-contains", result.targetUid));
      const clubSnap = await getDocs(clubQ);
      const clubIds = clubSnap.docs.map((d) => d.id);
      if (clubIds.length > 0) {
        await syncMemberRosterAcrossClubs(result.targetUid, clubIds, rosterPayload);
      }
      const cQ = query(collection(db, "convocatorias"), where("attendeeIds", "array-contains", result.targetUid));
      const cSnap = await getDocs(cQ);
      for (const cdoc of cSnap.docs) {
        if (cdoc.data()?.status === "COMPLETED") continue;
        const attRef = doc(db, "convocatorias", cdoc.id, "attendees", result.targetUid);
        const asnap = await getDoc(attRef);
        if (asnap.exists()) {
          const au = { stats: result.newStats, updatedAt: serverTimestamp() };
          if (result.newGkStats) au.gkStats = result.newGkStats;
          await updateDoc(attRef, au);
        }
      }
    }
  } catch (err) {
    console.warn("applyNerfPenaltyAsAdmin sync warning:", err);
  }
  return result;
}

function maybeAutoCloseNerf() {
  const conv = getSelectedConv();
  const club = getActiveClub();
  if (!conv || !club || !getClubNerfSettings(club).enabled) return;
  if (!state.attendeesLoaded || conv.nerfVotingClosed || !conv.matchDateEpochMs) return;
  if (autoClosingNerfConvId === conv.id) return;
  const eligible = getEligibleMvpPlayers();
  const eligibleIds = eligible.map((a) => a.userId);
  const allVoted = eligibleIds.length > 0 && eligibleIds.every((id) => Boolean(conv.nerfVotes[id]));
  const deadline = Date.now() >= conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
  if (allVoted || deadline) {
    autoClosingNerfConvId = conv.id;
    finalizeNerfVoting(conv, club, false)
      .catch((e) => console.warn("autoCloseNerf:", e))
      .finally(() => {
        if (autoClosingNerfConvId === conv.id) autoClosingNerfConvId = null;
      });
  }
}

async function adminUpdatePlayer(targetUid, draft) {
  const cleanName = String(draft.displayName || "").trim();
  if (cleanName.length < 2 || cleanName.length > 40) throw new Error("El nombre debe tener entre 2 y 40 caracteres.");
  const positions = [draft.primaryPos];
  if (draft.secondaryPos && draft.secondaryPos !== draft.primaryPos) positions.push(draft.secondaryPos);
  const stats = sanitizeStats(draft.stats);
  const hasGk = hasPosition(positions, "POR");
  const cleanGkStats = hasGk ? sanitizeGkStats(draft.gkStats, calculateOverall(stats)) : null;

  const playerUpdates = {
    displayName: cleanName,
    preferredPositions: positions,
    stats,
    statsLocked: Boolean(draft.statsLocked),
    updatedAt: serverTimestamp()
  };
  if (cleanGkStats) playerUpdates.gkStats = cleanGkStats;
  if (draft.clearPhoto) {
    playerUpdates.photoUrl = "";
    playerUpdates.avatarBase64 = "";
  }
  await updateDoc(doc(db, "players", targetUid), playerUpdates);

  try {
    const tSnap = await getDoc(doc(db, "players", targetUid));
    if (tSnap.exists()) {
      const rosterPayload = buildMemberRosterPayload(targetUid, tSnap.data() || {});
      const clubQ = query(collection(db, "clubs"), where("memberUids", "array-contains", targetUid));
      const clubSnap = await getDocs(clubQ);
      const clubIds = clubSnap.docs.map((d) => d.id);
      if (clubIds.length > 0) {
        await syncMemberRosterAcrossClubs(targetUid, clubIds, rosterPayload);
      }
    }
  } catch (err) {
    console.warn("adminUpdatePlayer roster sync:", err);
  }

  let synced = 0;
  try {
    const q = query(collection(db, "convocatorias"), where("attendeeIds", "array-contains", targetUid));
    const snap = await getDocs(q);
    for (const cdoc of snap.docs) {
      if (cdoc.data()?.status === "COMPLETED") continue;
      const attRef = doc(db, "convocatorias", cdoc.id, "attendees", targetUid);
      const asnap = await getDoc(attRef);
      if (asnap.exists()) {
        const au = { displayName: cleanName, preferredPositions: positions, stats, updatedAt: serverTimestamp() };
        if (cleanGkStats) au.gkStats = cleanGkStats;
        if (draft.clearPhoto) {
          au.photoUrl = "";
          au.avatarBase64 = "";
        }
        await updateDoc(attRef, au);
        synced++;
      }
    }
  } catch (e) {
    console.warn("sync active convs:", e);
  }
  return synced;
}

// ---------- Shared UI Helpers ----------

function renderPosSelectorHtml(prefix, primary, secondary) {
  return `
    <div class="col">
      <span class="title-sm">Posición principal</span>
      <div class="chips-row">
        ${POSITIONS.map(
          (p) => `<button type="button" class="chip${primary === p ? " active" : ""}" data-action="${prefix}-primary" data-pos="${p}">${p} · ${POS_LABEL[p]}</button>`
        ).join("")}
      </div>
    </div>
    <div class="col">
      <span class="title-sm">Posición secundaria (opcional)</span>
      <div class="chips-row">
        <button type="button" class="chip${!secondary ? " active" : ""}" data-action="${prefix}-secondary" data-pos="">Ninguna</button>
        ${POSITIONS.filter((p) => p !== primary)
          .map(
            (p) => `<button type="button" class="chip${secondary === p ? " active" : ""}" data-action="${prefix}-secondary" data-pos="${p}">${p}</button>`
          )
          .join("")}
      </div>
    </div>
  `;
}

function renderSingleStatBlockHtml(prefix, group, title, meta, values, calcFn, disabled = false) {
  const ovr = calcFn(values);
  return `
    <div class="stat-group-box">
      <div class="row-between">
        <span class="title-sm">${esc(title)}</span>
        <span class="row" style="gap:6px;">
          <span class="text-xs">Media</span>
          <span class="ovr-badge ${ovrBadgeClass(ovr)}" id="${prefix}-${group}-ovr">${ovr}</span>
        </span>
      </div>
      ${meta
        .map(
          ([key, short, label]) => `
        <div class="stat-row">
          <div class="row-between">
            <span class="text-xs" style="font-weight:700;">${short} · ${label}</span>
            <span class="title-sm" id="${prefix}-${group}-val-${key}">${values[key]}</span>
          </div>
          <input type="range" min="1" max="99" value="${values[key]}" data-stat-prefix="${prefix}" data-stat-group="${group}" data-stat-key="${key}" ${disabled ? "disabled" : ""} />
        </div>
      `
        )
        .join("")}
    </div>
  `;
}

function renderRoleStatsEditorHtml(prefix, primaryPos, secondaryPos, stats, gkStats, disabled = false) {
  const positions = [primaryPos, secondaryPos].filter(Boolean);
  const { hasGk, hasField, isPrimaryGk } = getPlayerRoles(positions);
  const s = sanitizeStats(stats);
  const gk = hasGk ? sanitizeGkStats(gkStats, calculateOverall(s)) : null;

  const gkBlock = hasGk
    ? renderSingleStatBlockHtml(
        prefix,
        "gk",
        "🧤 Estadísticas de portero",
        GK_STAT_META,
        gk,
        calculateGkOverall,
        disabled
      )
    : "";
  const fieldBlock = hasField
    ? renderSingleStatBlockHtml(
        prefix,
        "field",
        hasGk ? "⚽ Estadísticas de campo (2ª pos.)" : "Estadísticas de jugador",
        STAT_META,
        s,
        calculateOverall,
        disabled
      )
    : "";

  if (hasGk && hasField) {
    return `<div class="col" style="gap:10px;">${isPrimaryGk ? gkBlock + fieldBlock : fieldBlock + gkBlock}</div>`;
  }
  return hasGk ? gkBlock : fieldBlock;
}

function renderSchedulePreviewText(draft) {
  const { hour, minute } = parseTimeHHMM(draft.timeStr || "22:00");
  if (!draft.scheduleEnabled) {
    return `<div class="schedule-preview paused">Apertura automática en pausa. Los partidos solo se abrirán si alguien pulsa <strong>+ Partido extra</strong>.</div>`;
  }
  const next = getNextScheduledMatch({
    scheduleDayOfWeek: draft.scheduleDayOfWeek,
    scheduleHour: hour,
    scheduleMinute: minute,
    autoOpenHoursBefore: draft.autoOpenHoursBefore
  });
  const nowMs = Date.now();
  const openLabel = formatShortOpenBefore(draft.autoOpenHoursBefore);
  if (nowMs >= next.openAtMs) {
    return `<div class="schedule-preview">⚡ <strong>Próximo partido:</strong> ${esc(formatMatchDateEs(next.epochMs))}<br/>Ya está dentro de la ventana (${esc(openLabel)}): se abrirá automáticamente al guardar o en la próxima revisión.</div>`;
  }
  return `<div class="schedule-preview">📅 <strong>Próximo partido:</strong> ${esc(formatMatchDateEs(next.epochMs))}<br/>🔓 <strong>Se abrirá solo:</strong> ${esc(formatMatchDateEs(next.openAtMs))} (${esc(openLabel)}).</div>`;
}

function renderScheduleFieldsHtml(draft) {
  return `
    <div class="switch-row">
      <div class="col flex-1">
        <span class="title-sm">Apertura automática semanal</span>
        <span class="text-xs">Abre la convocatoria sola para que todos pulsen «¡Voy a jugar!» sin mandar códigos nuevos.</span>
      </div>
      <label class="switch">
        <input type="checkbox" id="sched-enabled" ${draft.scheduleEnabled ? "checked" : ""} />
        <span class="switch-track"></span>
      </label>
    </div>

    <div class="col">
      <span class="title-sm">Día fijo del partido</span>
      <div class="weekday-grid">
        ${WEEKDAYS.map(
          (w) => `<button type="button" class="day-btn${Number(draft.scheduleDayOfWeek) === w.iso ? " active" : ""}" data-action="sched-day" data-day="${w.iso}">${w.short}</button>`
        ).join("")}
      </div>
    </div>

    <div class="two-col">
      <div class="field">
        <label for="sched-time">Hora (Madrid)</label>
        <input id="sched-time" type="time" class="input" value="${esc(draft.timeStr)}" />
      </div>
      <div class="field">
        <label for="sched-open-before">Abrir antes</label>
        <select id="sched-open-before" class="select-input">
          ${OPEN_BEFORE_OPTIONS.map(
            (opt) => `<option value="${opt.hours}"${Number(draft.autoOpenHoursBefore) === opt.hours ? " selected" : ""}>${esc(opt.label)}</option>`
          ).join("")}
        </select>
      </div>
    </div>

    <div class="field">
      <label for="sched-location">Campo habitual</label>
      <input id="sched-location" class="input" maxlength="80" placeholder="Ej. Santo Domingo / Polideportivo" value="${esc(draft.defaultLocation)}" />
    </div>

    <div class="field">
      <label for="sched-title">Título por defecto (opcional)</label>
      <input id="sched-title" class="input" maxlength="80" placeholder="Ej. Pachanga de los ${esc(weekdayLabel(draft.scheduleDayOfWeek))}" value="${esc(draft.defaultTitle)}" />
    </div>

    <div class="row-between">
      <span class="title-sm">Mínimo para sortear</span>
      <div class="row" style="gap:6px;">
        <button type="button" class="btn btn-sm btn-outline" data-action="sched-min-dec">-2</button>
        <strong id="sched-min-val">${draft.defaultMinPlayers}</strong>
        <button type="button" class="btn btn-sm btn-outline" data-action="sched-min-inc">+2</button>
      </div>
    </div>

    <div id="sched-preview-box">${renderSchedulePreviewText(draft)}</div>

    <div class="divider"></div>

    <div class="col" style="gap:10px;">
      <div class="switch-row">
        <div class="col flex-1">
          <span class="title-sm">📉 Votación para bajar media</span>
          <span class="text-xs">Opcional (desactivada por defecto). Actívala solo si la peña está de acuerdo en votar tras cada partido quién debería bajar puntos.</span>
        </div>
        <label class="switch">
          <input type="checkbox" id="sched-nerf-enabled" ${draft.nerfVotingEnabled ? "checked" : ""} />
          <span class="switch-track"></span>
        </label>
      </div>

      <div id="sched-nerf-opts" class="${draft.nerfVotingEnabled ? "" : "hidden"}" style="display:flex;flex-direction:column;gap:8px;">
        <div class="field">
          <label for="sched-nerf-pts">Penalización al más votado</label>
          <select id="sched-nerf-pts" class="select-input">
            ${[1, 2, 3, 4, 5]
              .map(
                (pts) => `<option value="${pts}"${Number(draft.nerfPenaltyPoints || DEFAULT_NERF_PENALTY) === pts ? " selected" : ""}>-${pts} ${pts === 1 ? "punto" : "puntos"} en cada atributo</option>`
              )
              .join("")}
          </select>
        </div>
        <div class="sub-surface">
          <p class="text-xs">Se abre 1 h tras el partido (junto al MVP). Incluye la opción «Nadie hoy». Hacen falta al menos ${NERF_MIN_VOTES} votos al mismo jugador y sin empate para aplicar la bajada.</p>
        </div>
      </div>
    </div>
  `;
}

// ---------- Screens ----------

function renderConfigMissingScreen() {
  return `
    <div class="screen" style="justify-content:center;">
      <div class="container">
        <div class="setup-card">
          <div class="row">
            <img src="icons/icon-192.png" alt="Pachangas FC" style="width:52px;height:52px;border-radius:14px;" />
            <div>
              <h1 class="title-lg">Falta conectar Firebase Web</h1>
              <p class="text-muted">Revisa docs/firebase-config.js</p>
            </div>
          </div>
          <p class="text-muted">Conserva tu archivo <code>docs/firebase-config.js</code> con tus claves reales de Firebase Web y vuelve a cargar la página.</p>
        </div>
      </div>
    </div>
  `;
}

function renderAuthScreen() {
  return `
    <div class="auth-screen">
      <div class="auth-hero-bg"></div>
      <div class="auth-hero-overlay"></div>
      <div class="auth-card">
        <img src="icons/icon-192.png" alt="Pachangas FC" class="auth-logo" />
        <div>
          <h1 class="auth-title">Pachangas FC</h1>
          <p class="auth-subtitle">Crea tu peña una sola vez, fija día y hora y deja que los partidos se abran solos cada semana.</p>
        </div>
        ${state.authError ? `<div class="auth-error">${esc(state.authError)}</div>` : ""}
        <button class="btn-google" data-action="login-google" ${state.busy ? "disabled" : ""}>
          <svg width="20" height="20" viewBox="0 0 24 24" aria-hidden="true">
            <path fill="#4285F4" d="M23.745 12.27c0-.7-.06-1.4-.19-2.07H12v4.51h6.6c-.29 1.52-1.14 2.82-2.4 3.68v3.05h3.88c2.27-2.09 3.665-5.17 3.665-9.17z"/>
            <path fill="#34A853" d="M12 24c3.24 0 5.95-1.08 7.93-2.91l-3.88-3.05c-1.08.72-2.45 1.16-4.05 1.16-3.12 0-5.77-2.11-6.72-4.96H1.29v3.14C3.26 21.3 7.31 24 12 24z"/>
            <path fill="#FBBC05" d="M5.28 14.24c-.24-.72-.38-1.49-.38-2.24s.14-1.52.38-2.24V6.62H1.29C.47 8.24 0 10.06 0 12s.47 3.76 1.29 5.38l3.99-3.14z"/>
            <path fill="#EA4335" d="M12 4.75c1.77 0 3.35.61 4.6 1.8l3.42-3.42C17.95 1.19 15.24 0 12 0 7.31 0 3.26 2.7 1.29 6.62l3.99 3.14c.95-2.85 3.6-4.96 6.72-4.96z"/>
          </svg>
          ${state.busy ? "Conectando..." : "Entrar con Google"}
        </button>
        <p class="auth-note">Usa tu misma cuenta de Google que en la app Android para compartir peñas, partidos y estadísticas.</p>
      </div>
    </div>
  `;
}

function renderOnboardingProfileScreen() {
  const d = state.onboardDraft || {
    displayName: "",
    primaryPos: "MED",
    secondaryPos: "",
    stats: sanitizeStats({}),
    gkStats: sanitizeGkStats({}),
    photoUrl: "",
    avatarBase64: "",
    notificationsEnabled: true
  };
  return `
    <div class="screen">
      <div class="container">
        <div class="row-between">
          <div>
            <h1 class="title-lg">Crea tu ficha de jugador</h1>
            <p class="text-muted">Así entrarás en el sorteo de equipos</p>
          </div>
          <button class="btn-text" data-action="sign-out">Salir</button>
        </div>

        <div class="card">
          <div class="row">
            ${avatarHtml(d.displayName || "Tú", d.avatarBase64, d.photoUrl, 56)}
            <div class="col flex-1">
              <label class="btn btn-sm btn-primary-soft" style="width:fit-content;cursor:pointer;">
                Subir foto
                <input type="file" accept="image/*" class="sr-only" data-action="upload-avatar-onboard" />
              </label>
              <span class="text-xs">Opcional · se comprime automáticamente</span>
            </div>
          </div>

          <div class="field">
            <label for="ob-name">Nombre o mote</label>
            <input id="ob-name" class="input" maxlength="40" value="${esc(d.displayName)}" placeholder="Ej. Fran" data-input-target="onboard-name" />
          </div>

          ${renderPosSelectorHtml("onboard", d.primaryPos, d.secondaryPos)}
          <div class="divider"></div>
          ${renderRoleStatsEditorHtml("onboard", d.primaryPos, d.secondaryPos, d.stats, d.gkStats, false)}

          <button class="btn btn-primary btn-block" data-action="save-onboard" ${state.busy ? "disabled" : ""}>
            ${state.busy ? "Guardando..." : "Guardar y continuar"}
          </button>
        </div>
      </div>
    </div>
  `;
}

function renderClubOnboardingScreen() {
  return `
    <div class="screen">
      <div class="container">
        <div class="row-between">
          <div>
            <h1 class="title-lg">Hola, ${esc(state.profile?.displayName)}</h1>
            <p class="text-muted">Entra a una peña con su código fijo o crea una nueva</p>
          </div>
          <button class="btn-text" data-action="sign-out">Salir</button>
        </div>

        <div class="card">
          <h2 class="title-md">Unirme a una peña existente</h2>
          <p class="text-muted">El código de la peña es permanente: solo lo introduces una vez y ya te aparecerán todos sus partidos automáticos.</p>
          <div class="field">
            <input id="join-club-code" class="input" maxlength="20" placeholder="PFC-XXXX o LUNES-XXXX" style="text-transform:uppercase;" />
          </div>
          <button class="btn btn-primary btn-block" data-action="join-club-submit" ${state.busy ? "disabled" : ""}>
            Unirme a la peña
          </button>
        </div>

        <div class="card">
          <h2 class="title-md">Crear una peña nueva</h2>
          <p class="text-muted">Elige el día y hora habitual (ej. Lunes 22:00 o Jueves 21:00) y los partidos se abrirán solos 2 días antes.</p>
          <button class="btn btn-outline btn-block" data-action="open-create-club">
            + Crear peña con horario semanal
          </button>
        </div>
      </div>
    </div>
  `;
}

function renderIosInstallBanner() {
  if (!isIosSafariNotStandalone()) return "";
  return `
    <div class="ios-banner">
      <div class="flex-1">
        <strong>Instala Pachangas FC en tu iPhone:</strong> pulsa <strong>Compartir</strong> en Safari y elige <strong>«Añadir a pantalla de inicio»</strong>.
      </div>
      <button class="btn-icon" style="width:28px;height:28px;color:inherit;" data-action="dismiss-ios-tip" aria-label="Cerrar aviso">✕</button>
    </div>
  `;
}

function formatScorersLine(scorers, ownGoals) {
  const parts = (scorers || []).map((s) => `${s.name}${s.goals > 1 ? ` ×${s.goals}` : ""}`);
  if (ownGoals > 0) parts.push(`p.p. ×${ownGoals}`);
  return parts.join(", ");
}

function renderGoalsCard(conv, club) {
  if (!conv || !conv.matchDateEpochMs) return "";
  const nowMs = Date.now();
  const hasGoalsData = Object.keys(conv.goalsByPlayer || {}).length > 0 || conv.ownGoalsA > 0 || conv.ownGoalsB > 0 || conv.goalsLocked;
  if (conv.status !== "COMPLETED" && nowMs < conv.matchDateEpochMs && !hasGoalsData) return "";

  const uid = state.user.uid;
  const isManager = canManageClub(club);
  const attForConv = conv.id === state.selectedConvId ? state.attendees : [];
  const { hasTeams, list: roster } = getMatchRosterForGoals(conv, attForConv);
  const ms = computeMatchScore(conv);

  const regularPlayers = roster.filter((p) => !p.isGuest);
  const loggedRegular = regularPlayers.filter((p) => Object.prototype.hasOwnProperty.call(conv.goalsByPlayer, p.id)).length;
  const unloggedTotal = roster.filter((p) => !Object.prototype.hasOwnProperty.call(conv.goalsByPlayer, p.id)).length;

  const isInMatch = regularPlayers.some((p) => p.id === uid);
  const hasSavedMine = Object.prototype.hasOwnProperty.call(conv.goalsByPlayer, uid);
  const savedMine = hasSavedMine ? conv.goalsByPlayer[uid] : 0;
  const draftMine = Object.prototype.hasOwnProperty.call(state.myGoalsDraftByConv, conv.id)
    ? state.myGoalsDraftByConv[conv.id]
    : savedMine;

  const beforeMvp = !conv.mvpVotingClosed && nowMs < conv.matchDateEpochMs + MVP_OPEN_DELAY_MS;
  let subtitle = "";
  if (conv.goalsLocked) {
    subtitle = `Acta cerrada · ${ms.totalLoggedGoals} gol(es) totales`;
  } else if (beforeMvp) {
    subtitle = `Apunta tus goles antes de votar al MVP · ${loggedRegular}/${regularPlayers.length} registrados`;
  } else {
    subtitle = `Acta abierta · ${loggedRegular}/${regularPlayers.length} registrados`;
  }

  const scorersALine = formatScorersLine(ms.scorersA, ms.ownA);
  const scorersBLine = formatScorersLine(ms.scorersB, ms.ownB);

  // If no teams sorted, still list anyone who scored
  const flatScorers = !hasTeams
    ? Object.entries(conv.goalsByPlayer || {})
        .filter(([, g]) => g > 0)
        .map(([pid, g]) => {
          const pl = roster.find((r) => r.id === pid);
          return `${pl?.displayName || "Jugador"}${g > 1 ? ` ×${g}` : ""}`;
        })
        .join(", ")
    : "";

  return `
    <div class="card card-goals">
      <div class="row">
        <div style="width:38px;height:38px;border-radius:50%;background:var(--primary-container);display:flex;align-items:center;justify-content:center;font-size:20px;flex-shrink:0;">⚽</div>
        <div class="col flex-1">
          <div class="title-md">Resultado y goles</div>
          <div class="text-xs">${esc(subtitle)}</div>
        </div>
        ${conv.goalsLocked ? `<span class="pill-lock">🔒 Cerrada</span>` : ""}
      </div>

      ${
        hasTeams
          ? `<div class="scoreboard-box">
              <div class="scoreboard-main">
                <div class="scoreboard-team left">
                  <span class="team-dot" style="background:var(--blue);"></span>
                  <span class="title-sm">Azul</span>
                </div>
                <div class="scoreboard-score">
                  ${ms.hasResult ? `${ms.scoreA} – ${ms.scoreB}` : "– : –"}
                </div>
                <div class="scoreboard-team right">
                  <span class="title-sm">Naranja</span>
                  <span class="team-dot" style="background:var(--coral);"></span>
                </div>
              </div>
              ${
                ms.hasResult
                  ? scorersALine || scorersBLine
                    ? `<div class="scoreboard-scorers">
                        <div class="scoreboard-scorer-col left">${esc(scorersALine || "Sin goles")}</div>
                        <div class="scoreboard-scorer-col right">${esc(scorersBLine || "Sin goles")}</div>
                      </div>`
                    : `<p class="text-xs" style="text-align:center;">0 – 0 registrado sin goleadores.</p>`
                  : `<p class="text-xs" style="text-align:center;">Aún nadie ha apuntado goles en este partido.</p>`
              }
            </div>`
          : flatScorers
          ? `<div class="sub-surface"><span class="text-xs"><strong>Goleadores:</strong> ${esc(flatScorers)}</span></div>`
          : ""
      }

      ${
        isInMatch && !conv.goalsLocked
          ? `<div class="goal-entry-box">
              <div class="row-between" style="flex-wrap:wrap;gap:6px;">
                <span class="title-sm">${hasSavedMine ? `✅ Tus goles: ${savedMine}` : "⚽ ¿Cuántos goles metiste?"}</span>
                ${beforeMvp && !hasSavedMine ? `<span class="status-pill pending">Antes del MVP</span>` : ""}
              </div>
              <div class="row-between" style="gap:8px;flex-wrap:wrap;">
                <div class="stepper-inline">
                  <button type="button" class="stepper-btn" data-action="my-goals-dec" data-conv-id="${esc(conv.id)}" aria-label="Restar gol">−</button>
                  <span class="stepper-val" id="my-goals-val-${esc(conv.id)}">${draftMine}</span>
                  <button type="button" class="stepper-btn" data-action="my-goals-inc" data-conv-id="${esc(conv.id)}" aria-label="Sumar gol">+</button>
                </div>
                <button type="button" class="btn btn-sm btn-primary flex-1" data-action="save-my-goals" data-conv-id="${esc(conv.id)}" ${state.busy ? "disabled" : ""}>
                  ${hasSavedMine ? "Actualizar mis goles" : "Guardar mis goles"}
                </button>
              </div>
              ${!hasSavedMine ? `<span class="text-xs">Aunque sea <strong>0</strong>, guárdalo para cerrar tu parte del acta.</span>` : ""}
            </div>`
          : conv.goalsLocked
          ? `<p class="text-xs">El acta está cerrada. Solo el creador de la peña o el admin puede modificarla.</p>`
          : ""
      }

      ${
        isManager
          ? `<div class="row-between" style="gap:8px;flex-wrap:wrap;">
              <button type="button" class="btn btn-sm btn-outline btn-block" data-action="open-match-goals-modal" ${state.busy ? "disabled" : ""}>
                ✏️ Gestionar acta / goles${unloggedTotal > 0 && !conv.goalsLocked ? ` (${unloggedTotal} sin apuntar)` : ""}
              </button>
            </div>`
          : ""
      }
    </div>
  `;
}

function renderMvpCard(conv) {
  if (!conv || !conv.matchDateEpochMs) return "";
  const nowMs = Date.now();
  const openAt = conv.matchDateEpochMs + MVP_OPEN_DELAY_MS;
  const closeAt = conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
  if (!conv.mvpVotingClosed && nowMs < conv.matchDateEpochMs) return "";

  const eligible = getEligibleMvpPlayers();
  const isEligible = eligible.some((a) => a.userId === state.user.uid);
  const myVoteUid = conv.mvpVotes[state.user.uid] || "";
  const myVoteName = myVoteUid
    ? eligible.find((a) => a.userId === myVoteUid)?.displayName ||
      [...conv.teamA, ...conv.teamB].find((s) => s.playerId === myVoteUid)?.displayName ||
      "Jugador"
    : "";
  const voteCount = Object.keys(conv.mvpVotes).length;
  const activeClub = getActiveClub();
  const canForceClose = state.isAdmin || conv.ownerId === state.user.uid || activeClub?.ownerId === state.user.uid;

  let subtitle = "";
  if (conv.mvpVotingClosed) {
    subtitle = `Recuento cerrado · ${voteCount} voto(s)`;
  } else if (nowMs < openAt) {
    subtitle = `Se abre en ${Math.max(1, Math.round((openAt - nowMs) / 60000))} min (1 h tras el inicio)`;
  } else if (nowMs < closeAt) {
    subtitle = `Abierta · ${voteCount}/${eligible.length} votos · cierra en ${Math.max(1, Math.round((closeAt - nowMs) / 60000))} min`;
  } else {
    subtitle = "Tiempo cumplido · cerrando recuento...";
  }

  let body = "";
  if (conv.mvpVotingClosed) {
    if (conv.mvpWinnerNames.length > 0) {
      const winnerLabel =
        conv.mvpWinnerNames.length === 1
          ? `Ganador: ${conv.mvpWinnerNames[0]}`
          : `Empate: ${conv.mvpWinnerNames.join(" y ")}`;
      body = `
        <div class="sub-surface" style="background:rgba(245,197,66,0.2);">
          <div class="title-sm">🏆 ${esc(winnerLabel)}</div>
          <div class="text-xs">Sumado al ranking de MVPs de la peña.</div>
        </div>
      `;
    } else {
      body = `<p class="text-muted">La votación terminó sin votos registrados.</p>`;
    }
  } else if (nowMs < openAt) {
    body = `<p class="text-muted">⏱️ 1 hora después del inicio del partido se abrirá la votación entre los asistentes (sin suplentes).</p>`;
  } else {
    if (isEligible) {
      if (!myVoteUid) {
        body = `
          <button class="btn btn-gold btn-block" data-action="open-mvp-modal" ${state.busy || eligible.length === 0 ? "disabled" : ""}>
            🗳️ Elegir MVP del partido
          </button>
        `;
      } else {
        body = `
          <div class="row-between">
            <span class="title-sm truncate">✅ Tu voto: ${esc(myVoteName)}</span>
            <button class="btn btn-sm btn-outline" data-action="open-mvp-modal" ${state.busy ? "disabled" : ""}>Cambiar</button>
          </div>
        `;
      }
    } else {
      body = `<p class="text-muted">Solo los jugadores con cuenta confirmados en este partido pueden votar.</p>`;
    }
    if (canForceClose && voteCount > 0) {
      body += `<div style="text-align:right;"><button class="btn-text" data-action="force-close-mvp" ${state.busy ? "disabled" : ""}>Cerrar votación ahora</button></div>`;
    }
  }

  return `
    <div class="card card-mvp">
      <div class="row">
        <div style="width:38px;height:38px;border-radius:50%;background:rgba(245,197,66,0.22);display:flex;align-items:center;justify-content:center;font-size:20px;flex-shrink:0;">🏆</div>
        <div class="col flex-1">
          <div class="title-md">${conv.mvpVotingClosed ? "MVP del partido" : "Votación MVP del día"}</div>
          <div class="text-xs">${esc(subtitle)}</div>
        </div>
      </div>
      ${body}
    </div>
  `;
}

function renderNerfCard(conv, club) {
  const nerfCfg = getClubNerfSettings(club);
  if (!nerfCfg.enabled) return "";
  if (!conv || !conv.matchDateEpochMs) return "";
  const nowMs = Date.now();
  const openAt = conv.matchDateEpochMs + MVP_OPEN_DELAY_MS;
  const closeAt = conv.matchDateEpochMs + MVP_CLOSE_DELAY_MS;
  if (!conv.nerfVotingClosed && nowMs < conv.matchDateEpochMs) return "";

  const eligible = getEligibleMvpPlayers();
  const isEligible = eligible.some((a) => a.userId === state.user.uid);
  const myVoteUid = conv.nerfVotes[state.user.uid] || "";
  const myVoteLabel =
    myVoteUid === NERF_NONE_VALUE
      ? "Nadie hoy (paso)"
      : myVoteUid
      ? eligible.find((a) => a.userId === myVoteUid)?.displayName ||
        [...conv.teamA, ...conv.teamB].find((s) => s.playerId === myVoteUid)?.displayName ||
        "Jugador"
      : "";
  const voteCount = Object.keys(conv.nerfVotes).length;
  const canForceClose = state.isAdmin || conv.ownerId === state.user.uid || club?.ownerId === state.user.uid;
  const activePts = conv.nerfPenaltyPoints || nerfCfg.penaltyPoints;

  let subtitle = "";
  if (conv.nerfVotingClosed) {
    subtitle = `Recuento cerrado · ${voteCount} voto(s) · Penalización: -${activePts} pts`;
  } else if (nowMs < openAt) {
    subtitle = `Se abre en ${Math.max(1, Math.round((openAt - nowMs) / 60000))} min (1 h tras el inicio)`;
  } else if (nowMs < closeAt) {
    subtitle = `Abierta · ${voteCount}/${eligible.length} votos · cierra en ${Math.max(1, Math.round((closeAt - nowMs) / 60000))} min`;
  } else {
    subtitle = "Tiempo cumplido · cerrando recuento...";
  }

  let body = "";
  if (conv.nerfVotingClosed) {
    if (conv.nerfTargetNames.length === 1) {
      body = `
        <div class="sub-surface" style="background:rgba(220,38,38,0.14);display:flex;flex-direction:column;gap:8px;">
          <div class="title-sm">📉 Señalado: ${esc(conv.nerfTargetNames[0])} (-${activePts} pts)</div>
          <div class="text-xs">
            ${
              conv.nerfPenaltyApplied
                ? `✅ Bajada de ${activePts} pt(s) ya aplicada en su ficha y plantilla.`
                : `⏳ Pendiente de aplicarse automáticamente en la próxima revisión de GitHub Actions.`
            }
          </div>
          ${
            !conv.nerfPenaltyApplied && state.isAdmin
              ? `<button class="btn btn-sm btn-danger-outline" data-action="apply-nerf-penalty" ${state.busy ? "disabled" : ""}>
                  Aplicar bajada ahora (-${activePts} pts)
                </button>`
              : ""
          }
        </div>
      `;
    } else {
      const outcome = computeNerfOutcome(conv.nerfVotes, buildNameLookup(conv, eligible));
      const reasonTxt =
        outcome.reason === "tie"
          ? "Hubo empate en la votación, así que nadie baja hoy."
          : outcome.reason === "min_votes"
          ? `Nadie alcanzó el mínimo de ${NERF_MIN_VOTES} votos.`
          : "No hubo votos para bajar media en este partido.";
      body = `<div class="sub-surface"><p class="text-muted">🤝 ${esc(reasonTxt)}</p></div>`;
    }
  } else if (nowMs < openAt) {
    body = `<p class="text-muted">⏱️ 1 hora tras el inicio podrás votar si alguien merece bajar -${activePts} pts (mín. ${NERF_MIN_VOTES} votos, sin empate).</p>`;
  } else {
    if (isEligible) {
      if (!myVoteUid) {
        body = `
          <button class="btn btn-danger-outline btn-block" data-action="open-nerf-modal" ${state.busy || eligible.length === 0 ? "disabled" : ""}>
            📉 Votar bajada de media (-${activePts})
          </button>
        `;
      } else {
        body = `
          <div class="row-between">
            <span class="title-sm truncate">✅ Tu voto: ${esc(myVoteLabel)}</span>
            <button class="btn btn-sm btn-outline" data-action="open-nerf-modal" ${state.busy ? "disabled" : ""}>Cambiar</button>
          </div>
        `;
      }
    } else {
      body = `<p class="text-muted">Solo los jugadores con cuenta confirmados en este partido pueden votar.</p>`;
    }
    if (canForceClose && voteCount > 0) {
      body += `<div style="text-align:right;"><button class="btn-text" style="color:var(--red);" data-action="force-close-nerf" ${state.busy ? "disabled" : ""}>Cerrar votación ahora</button></div>`;
    }
  }

  return `
    <div class="card card-nerf">
      <div class="row">
        <div style="width:38px;height:38px;border-radius:50%;background:rgba(220,38,38,0.16);display:flex;align-items:center;justify-content:center;font-size:20px;flex-shrink:0;">📉</div>
        <div class="col flex-1">
          <div class="title-md">${conv.nerfVotingClosed ? "Resultado · Bajada de media" : "Votación · Bajada de media"}</div>
          <div class="text-xs">${esc(subtitle)}</div>
        </div>
      </div>
      ${body}
    </div>
  `;
}

function renderClubHistoryCard(club) {
  const hist = computeClubHistory(club?.id);
  const tab = state.historyTab || "goals";
  const medal = (idx) => (idx === 0 ? "🥇" : idx === 1 ? "🥈" : idx === 2 ? "🥉" : `#${idx + 1}`);

  const renderRow = (entry, idx, badgeText, subText, highlight = false) => {
    const isMe = !entry.isGuest && entry.userId === state.user?.uid;
    const tapAttrs = entry.isGuest
      ? ""
      : `player-tap" role="button" tabindex="0" data-action="open-player-card" data-source="roster" data-player-id="${esc(entry.userId)}" data-slot-name="${esc(entry.displayName)}" data-slot-guest="0`;
    return `
      ${idx > 0 ? `<div class="divider"></div>` : ""}
      <div class="row-between ${entry.isGuest ? "" : tapAttrs}" style="padding:5px 2px;">
        <div class="row flex-1" style="gap:8px;min-width:0;">
          <span class="title-sm" style="min-width:26px;">${medal(idx)}</span>
          <div class="col flex-1" style="gap:1px;">
            <span class="truncate" style="font-weight:${idx === 0 || isMe ? "800" : "600"};">${esc(entry.displayName)}${entry.isGuest ? " (Sup.)" : isMe ? " (Tú)" : ""}</span>
            ${subText ? `<span class="text-xs">${esc(subText)}</span>` : ""}
          </div>
        </div>
        <span class="ovr-badge ${highlight ? "ovr-gold" : idx === 0 ? "ovr-green" : "ovr-low"}">${esc(badgeText)}</span>
      </div>`;
  };

  let bodyHtml = "";
  if (tab === "goals") {
    bodyHtml = hist.goalsRanking.length === 0
      ? `<p class="text-muted">Todavía no hay goles apuntados en esta peña. Al terminar cada partido saldrá aquí el Pichichi.</p>`
      : hist.goalsRanking
          .slice(0, 15)
          .map((e, i) =>
            renderRow(
              e,
              i,
              e.goals === 1 ? "1 gol" : `${e.goals} goles`,
              `${e.matches} part. · ${e.goalsPerMatch.toFixed(2)} goles/part.`,
              i === 0
            )
          )
          .join("");
  } else if (tab === "mvp") {
    bodyHtml = hist.mvpRanking.length === 0
      ? `<p class="text-muted">Todavía no hay MVPs en esta peña. Una hora después de cada partido se abre la votación.</p>`
      : hist.mvpRanking
          .slice(0, 15)
          .map((e, i) =>
            renderRow(
              e,
              i,
              e.mvpCount === 1 ? "1 MVP" : `${e.mvpCount} MVPs`,
              e.matches > 0 ? `${e.matches} part. jugados` : "",
              i === 0
            )
          )
          .join("");
  } else if (tab === "wins") {
    bodyHtml = hist.winsRanking.length === 0
      ? `<p class="text-muted">Todavía no hay partidos con resultado registrado para calcular victorias.</p>`
      : hist.winsRanking
          .slice(0, 15)
          .map((e, i) =>
            renderRow(
              e,
              i,
              `${e.wins} V`,
              `${e.draws} E · ${e.losses} D · ${e.winRate}% vic.`,
              i === 0
            )
          )
          .join("");
  } else {
    const appearances = hist.matchesRanking.length === 0
      ? `<p class="text-muted">Aún no hay partidos disputados con equipos sorteados.</p>`
      : hist.matchesRanking
          .slice(0, 12)
          .map((e, i) =>
            renderRow(
              e,
              i,
              `${e.matches} PJ`,
              `${e.goals} goles · ${e.wins} V · ${e.mvpCount} MVP`,
              i === 0
            )
          )
          .join("");

    const resultsList = hist.recentResults.length === 0
      ? ""
      : `<div class="divider" style="margin:6px 0;"></div>
         <div class="title-sm">Últimos resultados</div>
         <div class="col" style="gap:6px;">
           ${hist.recentResults
             .slice(0, 8)
             .map(
               (r) => `
               <button type="button" class="history-result-row" data-action="select-conv" data-id="${esc(r.convId)}">
                 <div class="col flex-1" style="text-align:left;">
                   <span class="title-sm truncate">${esc(r.title)}</span>
                   <span class="text-xs">${esc(formatMatchDateEs(r.matchDateEpochMs))}${r.goalsLocked ? " · 🔒" : ""}</span>
                 </div>
                 <span class="result-pill">
                   <span style="color:var(--blue);">${r.scoreA}</span>
                   <span>–</span>
                   <span style="color:var(--coral);">${r.scoreB}</span>
                 </span>
               </button>`
             )
             .join("")}
         </div>`;

    bodyHtml = appearances + resultsList;
  }

  return `
    <div class="card">
      <div class="row-between">
        <div class="row" style="gap:8px;">
          <span style="font-size:20px;">📊</span>
          <div class="col" style="gap:1px;">
            <span class="title-md">Histórico · ${esc(club?.name || "Peña")}</span>
            <span class="text-xs">Últimos 12 meses (limpieza automática anual)</span>
          </div>
        </div>
      </div>

      <div class="history-tabs">
        <button type="button" class="history-tab-btn${tab === "goals" ? " active" : ""}" data-action="history-tab" data-tab="goals">⚽ Goles</button>
        <button type="button" class="history-tab-btn${tab === "mvp" ? " active" : ""}" data-action="history-tab" data-tab="mvp">🏆 MVPs</button>
        <button type="button" class="history-tab-btn${tab === "wins" ? " active" : ""}" data-action="history-tab" data-tab="wins">✅ Victorias</button>
        <button type="button" class="history-tab-btn${tab === "matches" ? " active" : ""}" data-action="history-tab" data-tab="matches">📅 Partidos</button>
      </div>

      <div class="col" style="gap:2px;">${bodyHtml}</div>
    </div>
  `;
}

function renderAttendeeRow(att, isCompleted) {
  const isMe = !att.guest && att.userId === state.user.uid;
  const isGkCard = String(att.preferredPositions?.[0] || "").toUpperCase() === "POR" && hasGkStats(att.gkStats);
  const ovr = calculateEffectiveOverall(att.stats, att.gkStats, att.preferredPositions);
  const canEditGuest = !isCompleted && att.guest;
  const canRemove = !isCompleted && (att.guest || isMe);
  return `
    <div class="card card-compact">
      <div class="row">
        <div class="row flex-1 player-tap" role="button" tabindex="0" data-action="open-player-card" data-player-id="${esc(att.id)}">
          ${avatarHtml(att.displayName, att.avatarBase64, att.photoUrl, 42, att.guest ? "avatar-guest" : "avatar-reg")}
          <div class="col flex-1">
            <div class="row-wrap" style="gap:6px;">
              <span class="title-sm truncate">${esc(att.displayName)}${isMe ? " (Tú)" : ""}</span>
              <span class="ovr-badge ${ovrBadgeClass(ovr)}">${isGkCard ? "🧤 " : ""}${ovr}</span>
              ${att.guest ? `<span class="pill-guest">Suplente</span>` : ""}
            </div>
            <div class="row" style="gap:6px;">
              ${posBadgeHtml(att.preferredPositions[0])}
              ${att.preferredPositions[1] ? `<span class="text-xs">2ª: ${esc(att.preferredPositions[1])}</span>` : ""}
            </div>
          </div>
        </div>
        <div class="icon-btn-group">
          ${canEditGuest ? `<button class="btn-icon" data-action="edit-guest" data-id="${esc(att.id)}" title="Editar suplente">✏️</button>` : ""}
          ${canRemove ? `<button class="btn-icon" data-action="remove-attendee" data-id="${esc(att.id)}" title="Quitar jugador">🗑️</button>` : ""}
        </div>
      </div>
    </div>
  `;
}

function renderNextScheduledMatchCard(club, isManager) {
  const sched = normalizeClubSchedule(club);
  if (!sched.scheduleEnabled) {
    return `
      <div class="card" style="text-align:center;align-items:center;padding:24px 18px;">
        <div style="font-size:38px;">📅</div>
        <h2 class="title-lg">${sched.configured ? "Horario automático en pausa" : "Sin partido abierto ahora"}</h2>
        <p class="text-muted">${sched.configured ? "Activa el horario semanal de la peña para que las convocatorias se abran solas." : "Configura el día y la hora de la peña para que se abra el partido automáticamente cada semana."}</p>
        ${
          isManager
            ? `<div class="btn-pair-equal" style="width:100%;">
                <button class="btn btn-primary" data-action="open-schedule-modal">⚙️ Horario</button>
                <button class="btn btn-outline" data-action="open-create-conv">+ Partido extra</button>
              </div>`
            : `<button class="btn btn-outline" data-action="open-create-conv">+ Partido extra</button>`
        }
      </div>
    `;
  }

  const next = getNextScheduledMatch(sched);
  const msToOpen = next.openAtMs - Date.now();
  return `
    <div class="card">
      <div class="row">
        <div style="width:42px;height:42px;border-radius:14px;background:var(--primary-container);display:flex;align-items:center;justify-content:center;font-size:22px;flex-shrink:0;">🗓️</div>
        <div class="col flex-1">
          <div class="title-md">Próximo: ${esc(defaultTitleForClub(club))}</div>
          <div class="text-muted">${esc(formatMatchDateEs(next.epochMs))}${sched.defaultLocation ? ` · ${esc(sched.defaultLocation)}` : ""}</div>
        </div>
      </div>
      <div class="schedule-preview">
        ${
          msToOpen > 0
            ? `🔓 La convocatoria se abrirá <strong>automáticamente</strong> el <strong>${esc(formatMatchDateEs(next.openAtMs))}</strong> (${esc(formatShortOpenBefore(sched.autoOpenHoursBefore))} · falta ${esc(formatCountdown(msToOpen))}).`
            : `⚡ Ya estamos en el plazo de apertura (${esc(formatShortOpenBefore(sched.autoOpenHoursBefore))}). Puedes abrirlo ahora o esperar unos minutos a que se abra solo.`
        }
      </div>
      ${
        isManager
          ? `<div class="btn-pair-equal">
              <button class="btn btn-primary" data-action="open-scheduled-now" ${state.busy ? "disabled" : ""}>Abrir este ya</button>
              <button class="btn btn-outline" data-action="open-schedule-modal">⚙️ Horario</button>
            </div>`
          : msToOpen <= 0
          ? `<button class="btn btn-primary btn-block" data-action="open-scheduled-now" ${state.busy ? "disabled" : ""}>Abrir convocatoria ahora</button>`
          : ""
      }
    </div>
  `;
}

function renderPartidosTab() {
  const club = getActiveClub();
  if (!club) return "";
  const isManager = canManageClub(club);
  const sched = normalizeClubSchedule(club);
  const clubConvs = getClubConvocatorias(club.id);
  const conv = getSelectedConv();
  const hasOpenConv = clubConvs.some((c) => c.status !== "COMPLETED");

  const confirmed = state.attendees.filter((a) => a.attendanceStatus === "CONFIRMED");
  const declined = state.attendees.filter((a) => a.attendanceStatus === "DECLINED");
  const myAtt = state.attendees.find((a) => !a.guest && a.userId === state.user.uid);
  const isCompleted = conv?.status === "COMPLETED";
  const minReq = Math.max(2, conv?.minPlayers || 14);
  const canGenerate = Boolean(conv && confirmed.length >= minReq && !isCompleted);

  const statusLabel =
    conv?.status === "TEAMS_READY"
      ? "EQUIPOS SORTEADOS"
      : conv?.status === "COMPLETED"
      ? "PARTIDO FINALIZADO"
      : conv?.autoGenerated
      ? "ABIERTO AUTOMÁTICAMENTE"
      : "CONVOCATORIA ABIERTA";

  const pct = conv ? Math.min(100, Math.round((confirmed.length / minReq) * 100)) : 0;

  return `
    <div class="container">
      ${renderIosInstallBanner()}

      ${
        state.clubs.length > 1
          ? `<div class="chips-row">
              ${state.clubs
                .map(
                  (c) => `<button class="club-pill-btn${c.id === club.id ? " active" : ""}" data-action="select-club" data-club-id="${esc(c.id)}">${esc(c.name)}</button>`
                )
                .join("")}
            </div>`
          : ""
      }

      <div class="card card-compact club-switcher-card">
        <div class="row-between">
          <div class="col flex-1">
            <div class="title-md truncate">${esc(club.name)}</div>
            <div class="row-wrap" style="gap:6px;margin-top:2px;">
              <span class="code-chip">${esc(club.inviteCode)}</span>
              <button type="button" class="inline-link-btn" data-action="go-tab" data-tab="plantilla">👥 ${club.memberUids.length} miembros · Ver plantilla</button>
            </div>
          </div>
          <div class="icon-btn-group">
            <button class="btn-icon" data-action="share-club-code" title="Compartir código fijo de la peña">📤</button>
            ${isManager ? `<button class="btn-icon" data-action="open-schedule-modal" title="Configurar horario semanal">⚙️</button>` : ""}
            <button class="btn btn-sm btn-primary" data-action="open-create-conv" title="Crear partido extra">+ Extra</button>
          </div>
        </div>
        <div class="row-wrap" style="gap:6px;">
          <span class="schedule-badge${sched.scheduleEnabled ? " active" : ""}">🗓️ ${esc(formatScheduleSummary(club))}</span>
          ${getClubNerfSettings(club).enabled ? `<span class="schedule-badge nerf">📉 Bajada de media (-${getClubNerfSettings(club).penaltyPoints})</span>` : ""}
          ${state.clubs.length === 1 ? `<button class="btn-text" style="padding:2px 6px;font-size:12px;" data-action="go-tab" data-tab="perfil">+ Otra peña</button>` : ""}
        </div>
      </div>

      ${
        !sched.configured && isManager
          ? `<div class="schedule-banner">
              <div><strong>¿Tenéis día fijo (ej. lunes 22:00 o jueves 21:00)?</strong> Configura el horario semanal y la convocatoria se abrirá sola 2 días antes.</div>
              <button class="btn btn-sm btn-primary" style="width:fit-content;" data-action="open-schedule-modal">Configurar horario semanal</button>
            </div>`
          : ""
      }

      ${!hasOpenConv ? renderNextScheduledMatchCard(club, isManager) : ""}

      ${
        clubConvs.length > 1
          ? `<div class="chips-row">
              ${clubConvs
                .slice(0, 8)
                .map(
                  (c) => `<button class="chip${c.id === conv?.id ? " active" : ""}" data-action="select-conv" data-id="${esc(c.id)}">${esc(c.title)}${c.status === "COMPLETED" ? " ✓" : ""}</button>`
                )
                .join("")}
            </div>`
          : ""
      }

      ${
        conv
          ? `
        <div class="card hero-card">
          <div class="hero-banner">
            <div class="hero-banner-content">
              <span class="pill pill-lime">${statusLabel}</span>
              <div class="hero-banner-title">${esc(conv.title)}</div>
            </div>
          </div>
          <div class="hero-body">
            <div class="row-between" style="flex-wrap:wrap;gap:8px;">
              <span class="text-muted">📅 ${esc(formatMatchDateEs(conv.matchDateEpochMs))}</span>
              ${conv.location ? `<span class="text-muted">📍 ${esc(conv.location)}</span>` : ""}
            </div>

            <div class="col" style="gap:6px;">
              <div class="row-between">
                <span class="title-sm text-emerald">${confirmed.length} / ${minReq} confirmados</span>
                <span class="text-xs">${confirmed.length >= minReq ? "¡Mínimo alcanzado!" : `Faltan ${minReq - confirmed.length}`}</span>
              </div>
              <div class="progress-track">
                <div class="progress-fill${confirmed.length >= minReq ? " full" : ""}" style="width:${pct}%"></div>
              </div>
            </div>

            ${
              !isCompleted
                ? `<div class="btn-pair">
                    <button class="btn ${myAtt?.attendanceStatus === "CONFIRMED" ? "btn-primary" : "btn-primary-soft"}" data-action="confirm-yes" ${state.busy ? "disabled" : ""}>
                      ${myAtt?.attendanceStatus === "CONFIRMED" ? "✓ Confirmado" : "¡Voy a jugar!"}
                    </button>
                    <button class="btn ${myAtt?.attendanceStatus === "DECLINED" ? "btn-danger-outline" : "btn-outline"}" data-action="confirm-no" ${state.busy ? "disabled" : ""}>
                      ✕ No voy
                    </button>
                  </div>`
                : ""
            }
          </div>
        </div>

        ${renderGoalsCard(conv, club)}
        ${renderMvpCard(conv)}
        ${renderNerfCard(conv, club)}

        <div class="card">
          <div class="title-md">${canGenerate ? `¡Ya sois ${confirmed.length}! Listos para sortear` : isCompleted ? "Partido finalizado" : `Faltan ${minReq - confirmed.length} para llegar a ${minReq}`}</div>
          <p class="text-muted">Se priorizará la posición principal y se usará la secundaria como comodín.</p>
          <div class="switch-row">
            <div class="col flex-1">
              <span class="title-sm">Equilibrar por media</span>
              <span class="text-xs">${state.balanceByRating ? "Nivela las medias de ambos equipos." : "Solo aleatorio por posición."}</span>
            </div>
            <label class="switch">
              <input type="checkbox" data-action="toggle-balance" ${state.balanceByRating ? "checked" : ""} ${isCompleted ? "disabled" : ""} />
              <span class="switch-track"></span>
            </label>
          </div>
          <div class="btn-pair">
            <button class="btn btn-outline" data-action="open-add-sub" ${isCompleted || state.busy ? "disabled" : ""}>👤+ Suplente</button>
            <button class="btn btn-primary" data-action="generate-teams" ${!canGenerate || state.busy ? "disabled" : ""}>
              🔀 ${conv.status === "TEAMS_READY" ? "Re-sortear" : "Sortear equipos"}
            </button>
          </div>
        </div>

        <div class="row-between" style="padding:2px 2px 0;">
          <span class="title-md">Confirmados (${confirmed.length})</span>
          <span class="text-xs">Toca un jugador para ver su ficha</span>
        </div>

        ${
          confirmed.length === 0
            ? `<div class="sub-surface"><p class="text-muted">Aún no hay jugadores confirmados. Pulsa «¡Voy a jugar!» para abrir la lista.</p></div>`
            : `<div class="list-gap">${confirmed.map((a) => renderAttendeeRow(a, isCompleted)).join("")}</div>`
        }

        ${
          declined.length > 0
            ? `<div class="title-sm text-muted" style="margin-top:6px;">No asisten (${declined.length})</div>
               <div class="list-gap">${declined.map((a) => renderAttendeeRow(a, true)).join("")}</div>`
            : ""
        }`
          : ""
      }

      ${renderClubHistoryCard(club)}
    </div>
  `;
}

function groupByLine(slots, reverse = false) {
  const order = reverse ? ["DEL", "MED", "DEF", "POR"] : ["POR", "DEF", "MED", "DEL"];
  return order
    .map((pos) => slots.filter((s) => String(s.assignedPosition).toUpperCase() === pos))
    .filter((row) => row.length > 0);
}

function renderEquiposTab() {
  const club = getActiveClub();
  const conv = getSelectedConv();
  if (!conv) {
    return `
      <div class="container">
        <div class="card" style="text-align:center;align-items:center;padding:28px 20px;">
          <div style="font-size:40px;">📋</div>
          <h2 class="title-lg">Sin equipos todavía</h2>
          <p class="text-muted">Cuando se abra el próximo partido en ${esc(club?.name || "tu peña")} podrás sortear los equipos aquí.</p>
          <button class="btn btn-primary" data-action="go-tab" data-tab="partidos">Ir a Partidos</button>
        </div>
      </div>
    `;
  }

  const teamA = conv.teamA || [];
  const teamB = conv.teamB || [];
  const hasTeams = teamA.length > 0 && teamB.length > 0;
  const isCompleted = conv.status === "COMPLETED";
  const ms = computeMatchScore(conv);
  const avg = (team) => (team.length ? (team.reduce((acc, s) => acc + (Number(s.overall) || 60), 0) / team.length).toFixed(1) : "0.0");

  return `
    <div class="container">
      <div class="row-between">
        <div class="col flex-1">
          <h1 class="title-lg truncate">${esc(conv.title)}</h1>
          <p class="text-muted">${esc(club?.name || "")} · ${esc(formatMatchDateEs(conv.matchDateEpochMs))}</p>
        </div>
        ${hasTeams ? `<button class="btn-icon" data-action="share-teams" title="Compartir equipos">📤</button>` : ""}
      </div>

      ${
        !hasTeams
          ? `
        <div class="card" style="text-align:center;align-items:center;padding:26px 20px;">
          <div style="font-size:38px;">🔀</div>
          <h2 class="title-md">Equipos aún sin sortear</h2>
          <p class="text-muted">Confirma al menos ${conv.minPlayers} jugadores en Partidos y pulsa Sortear equipos.</p>
          <button class="btn btn-primary" data-action="go-tab" data-tab="partidos">Ir a Partidos</button>
        </div>`
          : `
        <div class="card">
          <div class="row-between">
            <div class="row" style="gap:8px;">
              <span class="team-dot" style="background:var(--blue);"></span>
              <div>
                <div class="title-sm">Equipo Azul (${teamA.length})</div>
                <div class="text-xs">Media ${avg(teamA)}</div>
              </div>
            </div>
            <span class="${ms.hasResult ? "scoreboard-score-sm" : "title-sm text-muted"}">${ms.hasResult ? `${ms.scoreA} – ${ms.scoreB}` : "VS"}</span>
            <div class="row" style="gap:8px;text-align:right;">
              <div>
                <div class="title-sm">Equipo Naranja (${teamB.length})</div>
                <div class="text-xs">Media ${avg(teamB)}</div>
              </div>
              <span class="team-dot" style="background:var(--coral);"></span>
            </div>
          </div>

          <div class="btn-pair-equal">
            <button class="btn btn-sm ${state.teamsView === "pitch" ? "btn-primary-soft" : "btn-outline"}" data-action="teams-view" data-view="pitch">Pizarra</button>
            <button class="btn btn-sm ${state.teamsView === "list" ? "btn-primary-soft" : "btn-outline"}" data-action="teams-view" data-view="list">Lista</button>
          </div>
        </div>

        ${
          state.teamsView === "pitch"
            ? `
          <div class="pitch">
            <div class="pitch-box-top"></div>
            <div class="pitch-line-mid"></div>
            <div class="pitch-circle"></div>
            <div class="pitch-box-bottom"></div>

            <div class="pitch-half">
              ${groupByLine(teamA, false)
                .map(
                  (line) => `<div class="pitch-row">
                  ${line
                    .map(
                      (p) => `<button type="button" class="pitch-player" data-action="open-player-card" data-player-id="${esc(p.playerId)}" data-slot-name="${esc(p.displayName)}" data-slot-pos="${esc(p.assignedPosition)}" data-slot-ovr="${esc(p.overall)}" data-slot-guest="${p.guest ? "1" : "0"}">
                      <div class="pitch-dot team-a">${esc(p.assignedPosition)}</div>
                      <span class="pitch-name">${esc(p.displayName)}</span>
                    </button>`
                    )
                    .join("")}
                </div>`
                )
                .join("")}
            </div>

            <div class="pitch-half">
              ${groupByLine(teamB, true)
                .map(
                  (line) => `<div class="pitch-row">
                  ${line
                    .map(
                      (p) => `<button type="button" class="pitch-player" data-action="open-player-card" data-player-id="${esc(p.playerId)}" data-slot-name="${esc(p.displayName)}" data-slot-pos="${esc(p.assignedPosition)}" data-slot-ovr="${esc(p.overall)}" data-slot-guest="${p.guest ? "1" : "0"}">
                      <div class="pitch-dot team-b">${esc(p.assignedPosition)}</div>
                      <span class="pitch-name">${esc(p.displayName)}</span>
                    </button>`
                    )
                    .join("")}
                </div>`
                )
                .join("")}
            </div>
          </div>
          <p class="text-xs" style="text-align:center;">Toca cualquier jugador para ver su ficha · Arriba: Azul · Abajo: Naranja</p>`
            : `
          <div class="card">
            <div class="row" style="gap:8px;"><span class="team-dot" style="background:var(--blue);"></span><span class="title-md">Equipo Azul · Media ${avg(teamA)}</span></div>
            ${teamA
              .map(
                (p) => `<div class="row-between player-tap" role="button" tabindex="0" style="padding:4px 2px;" data-action="open-player-card" data-player-id="${esc(p.playerId)}" data-slot-name="${esc(p.displayName)}" data-slot-pos="${esc(p.assignedPosition)}" data-slot-ovr="${esc(p.overall)}" data-slot-guest="${p.guest ? "1" : "0"}">
                <div class="row" style="gap:8px;min-width:0;">
                  ${posBadgeHtml(p.assignedPosition, !p.naturalPosition)}
                  <span class="truncate">${esc(p.displayName)}${p.guest ? " (Sup.)" : ""}</span>
                </div>
                <span class="ovr-badge ${ovrBadgeClass(Number(p.overall) || 60)}">${esc(p.overall)}</span>
              </div>`
              )
              .join("")}
          </div>
          <div class="card">
            <div class="row" style="gap:8px;"><span class="team-dot" style="background:var(--coral);"></span><span class="title-md">Equipo Naranja · Media ${avg(teamB)}</span></div>
            ${teamB
              .map(
                (p) => `<div class="row-between player-tap" role="button" tabindex="0" style="padding:4px 2px;" data-action="open-player-card" data-player-id="${esc(p.playerId)}" data-slot-name="${esc(p.displayName)}" data-slot-pos="${esc(p.assignedPosition)}" data-slot-ovr="${esc(p.overall)}" data-slot-guest="${p.guest ? "1" : "0"}">
                <div class="row" style="gap:8px;min-width:0;">
                  ${posBadgeHtml(p.assignedPosition, !p.naturalPosition)}
                  <span class="truncate">${esc(p.displayName)}${p.guest ? " (Sup.)" : ""}</span>
                </div>
                <span class="ovr-badge ${ovrBadgeClass(Number(p.overall) || 60)}">${esc(p.overall)}</span>
              </div>`
              )
              .join("")}
          </div>`
        }

        ${
          !isCompleted
            ? `<div class="btn-pair-equal">
                <button class="btn btn-outline" data-action="generate-teams" ${state.busy ? "disabled" : ""}>🔀 Re-sortear</button>
                <button class="btn btn-primary" data-action="mark-completed" ${state.busy ? "disabled" : ""}>✓ Finalizar partido</button>
              </div>`
            : `<div class="sub-surface" style="text-align:center;"><span class="title-sm">Partido marcado como finalizado</span></div>`
        }`
      }
    </div>
  `;
}

function getActiveClubRosterEntries(club) {
  const conv = getSelectedConv();
  const isActiveMatch = Boolean(conv && conv.status !== "COMPLETED");
  const attByUid = new Map();
  if (isActiveMatch && state.attendeesLoaded) {
    state.attendees
      .filter((a) => !a.guest && a.userId)
      .forEach((a) => attByUid.set(a.userId, a));
  }
  const clubHist = computeClubHistory(club?.id);
  const mvpMap = new Map(clubHist.mvpRanking.map((r) => [r.userId, r.mvpCount]));
  const rosterByUid = new Map();
  state.clubMembers.forEach((m) => rosterByUid.set(m.userId || m.id, m));

  const adminByUid = new Map();
  if (state.isAdmin) {
    state.allPlayers.forEach((p) => adminByUid.set(p.id, p));
  }

  const allUids = Array.from(new Set([...(club?.memberUids || []), ...rosterByUid.keys()]));
  return allUids.map((uid) => {
    const m = rosterByUid.get(uid) || null;
    const att = attByUid.get(uid) || null;
    const adm = adminByUid.get(uid) || null;
    const selfP = uid === state.user?.uid ? state.profile : null;

    const src = m || adm || selfP || att;
    const positions = src?.preferredPositions?.length ? src.preferredPositions : [];
    const stats = src && src.stats ? sanitizeStats(src.stats) : null;
    const gkStats =
      hasGkStats(m?.gkStats)
        ? sanitizeGkStats(m.gkStats)
        : hasGkStats(adm?.gkStats)
        ? sanitizeGkStats(adm.gkStats)
        : hasGkStats(selfP?.gkStats)
        ? sanitizeGkStats(selfP.gkStats)
        : hasGkStats(att?.gkStats)
        ? sanitizeGkStats(att.gkStats)
        : null;

    const roles = getPlayerRoles(positions);
    const overall = stats
      ? calculateEffectiveOverall(stats, gkStats, positions)
      : gkStats
      ? calculateGkOverall(gkStats)
      : null;

    const matchStatus = isActiveMatch
      ? att?.attendanceStatus === "CONFIRMED"
        ? "CONFIRMED"
        : att?.attendanceStatus === "DECLINED"
        ? "DECLINED"
        : "PENDING"
      : null;

    return {
      userId: uid,
      displayName: src?.displayName || "Jugador sin ficha",
      positions,
      roles,
      stats,
      gkStats,
      overall,
      fieldOverall: stats ? calculateOverall(stats) : null,
      gkOverall: gkStats ? calculateGkOverall(gkStats) : null,
      hasProfile: Boolean(src),
      avatarBase64: src?.avatarBase64 || "",
      photoUrl: src?.photoUrl || "",
      statsLocked: Boolean(m?.statsLocked || adm?.statsLocked || selfP?.statsLocked),
      isOwner: club?.ownerId === uid,
      isMe: uid === state.user?.uid,
      mvpCount: mvpMap.get(uid) || 0,
      goals: clubHist.byPlayer[uid]?.goals || 0,
      wins: clubHist.byPlayer[uid]?.wins || 0,
      matches: clubHist.byPlayer[uid]?.matches || 0,
      matchStatus
    };
  });
}

function getCardDisplayMode(entry) {
  if (!entry.roles.hasGk) return "field";
  const saved = state.cardModeByUid[entry.userId];
  if (entry.roles.isDual) {
    if (saved === "gk" || saved === "field") return saved;
    return entry.roles.isPrimaryGk ? "gk" : "field";
  }
  return entry.gkStats ? "gk" : "field";
}

function renderFutCardHtml(e) {
  const mode = getCardDisplayMode(e);
  const showGk = mode === "gk" && Boolean(e.gkStats);
  const displayOvr = e.hasProfile ? (showGk ? e.gkOverall : e.fieldOverall) : null;
  const tier = futTierClass(displayOvr);
  const mainPos = e.positions[0] || "";
  const secondPos = e.positions[1] || "";
  const badgePos = showGk
    ? "POR"
    : e.roles.isPrimaryGk && e.roles.isDual
    ? e.roles.outfieldPos
    : mainPos || "—";

  const avatarSrc = safeImageSrc(e.avatarBase64, e.photoUrl);
  const avatarInner = avatarSrc
    ? `<img src="${esc(avatarSrc)}" alt="${esc(e.displayName)}" loading="lazy" />`
    : `<span class="fut-initials">${esc(initials(e.displayName))}</span>`;

  const statusHtml =
    e.matchStatus === "CONFIRMED"
      ? `<span class="fut-status confirmed" title="Confirmado para jugar">✓ Juega</span>`
      : e.matchStatus === "DECLINED"
      ? `<span class="fut-status declined" title="No asiste">✕ No va</span>`
      : e.matchStatus === "PENDING"
      ? `<span class="fut-status pending" title="Aún sin responder">👀 Pend.</span>`
      : "";

  const leftStats = showGk ? GK_STAT_META.slice(0, 3) : STAT_META.slice(0, 3);
  const rightStats = showGk ? GK_STAT_META.slice(3, 6) : STAT_META.slice(3, 6);
  const statObj = showGk ? e.gkStats : e.stats;
  const missingGkNote = e.roles.hasGk && !e.gkStats && e.hasProfile && e.roles.isPrimaryGk;

  return `
    <div class="fut-card ${tier}${showGk ? " fut-is-gk" : ""}">
      <div class="fut-card-hit" role="button" tabindex="0" data-action="open-player-card" data-source="roster" data-player-id="${esc(e.userId)}" data-slot-name="${esc(e.displayName)}" data-slot-guest="0">
        <div class="fut-topbar">
          <div class="fut-flags">
            ${e.isOwner ? `<span title="Creador de la peña">👑</span>` : ""}
            ${e.statsLocked ? `<span title="Notas fijadas por admin">🔒</span>` : ""}
            ${e.mvpCount > 0 ? `<span class="fut-mvp">🏆${e.mvpCount}</span>` : ""}
            ${e.goals > 0 ? `<span class="fut-goals">⚽${e.goals}</span>` : ""}
          </div>
          ${statusHtml}
        </div>

        <div class="fut-hero">
          <div class="fut-rating-col">
            <div class="fut-ovr">${displayOvr !== null ? displayOvr : "--"}</div>
            <div class="fut-pos">${esc(badgePos)}</div>
            ${secondPos ? `<div class="fut-pos-sub">${esc(e.roles.isPrimaryGk && !showGk ? "POR" : secondPos)}</div>` : ""}
            ${showGk ? `<div class="fut-gk-icon" title="Carta de portero">🧤</div>` : ""}
          </div>
          <div class="fut-photo-wrap">
            ${avatarInner}
          </div>
        </div>

        <div class="fut-name" title="${esc(e.displayName)}">
          ${esc(e.displayName)}${e.isMe ? " · TÚ" : ""}
        </div>

        <div class="fut-divider"></div>

        ${
          statObj
            ? `<div class="fut-stats-grid">
                <div class="fut-stat-col">
                  ${leftStats
                    .map(
                      ([k, short]) => `<div class="fut-stat-item"><span class="fut-stat-val">${statObj[k]}</span><span class="fut-stat-lbl">${short}</span></div>`
                    )
                    .join("")}
                </div>
                <div class="fut-stat-sep"></div>
                <div class="fut-stat-col">
                  ${rightStats
                    .map(
                      ([k, short]) => `<div class="fut-stat-item"><span class="fut-stat-val">${statObj[k]}</span><span class="fut-stat-lbl">${short}</span></div>`
                    )
                    .join("")}
                </div>
              </div>
              ${missingGkNote ? `<div class="fut-legacy-note">Stats de campo (sin GK aún)</div>` : ""}`
            : `<div class="fut-empty-msg">Pendiente de<br/>sincronizar ficha</div>`
        }
      </div>

      ${
        e.roles.isDual && e.hasProfile
          ? `<div class="fut-mode-switch">
              <button type="button" class="fut-mode-btn${mode === "gk" ? " active" : ""}" data-action="card-mode-toggle" data-uid="${esc(e.userId)}" data-mode="gk"${!e.gkStats ? ' disabled title="Faltan stats de portero"' : ""}>🧤 POR</button>
              <button type="button" class="fut-mode-btn${mode === "field" ? " active" : ""}" data-action="card-mode-toggle" data-uid="${esc(e.userId)}" data-mode="field">⚽ ${esc(e.roles.outfieldPos)}</button>
            </div>`
          : ""
      }
    </div>
  `;
}

function renderPlantillaTab() {
  const club = getActiveClub();
  if (!club) return "";
  const conv = getSelectedConv();
  const isActiveMatch = Boolean(conv && conv.status !== "COMPLETED");
  const allEntries = getActiveClubRosterEntries(club);
  const withStats = allEntries.filter((e) => e.overall !== null);
  const avgClub = withStats.length
    ? (withStats.reduce((acc, e) => acc + e.overall, 0) / withStats.length).toFixed(1)
    : "—";

  const confirmedCount = isActiveMatch ? allEntries.filter((e) => e.matchStatus === "CONFIRMED").length : 0;
  const declinedCount = isActiveMatch ? allEntries.filter((e) => e.matchStatus === "DECLINED").length : 0;
  const pendingCount = isActiveMatch ? allEntries.filter((e) => e.matchStatus === "PENDING").length : 0;
  const missingCount = allEntries.filter((e) => !e.hasProfile).length;

  let filtered = allEntries.slice();
  if (isActiveMatch && state.plantillaFilter !== "all") {
    const want = state.plantillaFilter.toUpperCase();
    filtered = filtered.filter((e) => e.matchStatus === want);
  }

  const posOrder = { POR: 0, DEF: 1, MED: 2, DEL: 3 };
  if (state.plantillaSort === "name") {
    filtered.sort((a, b) => a.displayName.localeCompare(b.displayName, "es"));
  } else if (state.plantillaSort === "mvp") {
    filtered.sort((a, b) => b.mvpCount - a.mvpCount || (b.overall ?? -1) - (a.overall ?? -1) || a.displayName.localeCompare(b.displayName, "es"));
  } else if (state.plantillaSort === "goals") {
    filtered.sort((a, b) => b.goals - a.goals || b.matches - a.matches || (b.overall ?? -1) - (a.overall ?? -1));
  } else if (state.plantillaSort === "wins") {
    filtered.sort((a, b) => b.wins - a.wins || b.matches - a.matches || (b.overall ?? -1) - (a.overall ?? -1));
  } else if (state.plantillaSort === "pos") {
    filtered.sort((a, b) => (posOrder[a.positions[0]] ?? 9) - (posOrder[b.positions[0]] ?? 9) || (b.overall ?? -1) - (a.overall ?? -1));
  } else {
    filtered.sort((a, b) => (b.overall ?? -1) - (a.overall ?? -1) || b.mvpCount - a.mvpCount || a.displayName.localeCompare(b.displayName, "es"));
  }

  const statusPill = (st) => {
    if (st === "CONFIRMED") return `<span class="status-pill confirmed">✓ Juega</span>`;
    if (st === "DECLINED") return `<span class="status-pill declined">✕ No va</span>`;
    if (st === "PENDING") return `<span class="status-pill pending">👀 Sin responder</span>`;
    return "";
  };

  return `
    <div class="container">
      ${
        state.clubs.length > 1
          ? `<div class="chips-row">
              ${state.clubs
                .map(
                  (c) => `<button class="club-pill-btn${c.id === club.id ? " active" : ""}" data-action="select-club" data-club-id="${esc(c.id)}">${esc(c.name)}</button>`
                )
                .join("")}
            </div>`
          : ""
      }

      <div class="card">
        <div class="row-between">
          <div class="col flex-1">
            <h1 class="title-lg truncate">Plantilla · ${esc(club.name)}</h1>
            <p class="text-muted">Cartas de toda la peña, hayan respondido o no.</p>
          </div>
          <button class="btn-icon" data-action="share-club-code" title="Compartir código fijo">📤</button>
        </div>

        <div class="roster-stats-grid">
          <div class="roster-stat-box">
            <div class="roster-stat-val">${allEntries.length}</div>
            <div class="roster-stat-lbl">Miembros</div>
          </div>
          <div class="roster-stat-box">
            <div class="roster-stat-val">${avgClub}</div>
            <div class="roster-stat-lbl">Media peña</div>
          </div>
          <div class="roster-stat-box">
            <div class="roster-stat-val">${isActiveMatch ? confirmedCount : "—"}</div>
            <div class="roster-stat-lbl">Juegan</div>
          </div>
          <div class="roster-stat-box">
            <div class="roster-stat-val" style="${isActiveMatch && pendingCount > 0 ? "color:var(--amber);" : ""}">${isActiveMatch ? pendingCount : "—"}</div>
            <div class="roster-stat-lbl">Sin responder</div>
          </div>
        </div>

        <div class="btn-pair-equal">
          <button class="btn btn-sm ${state.plantillaView === "cards" ? "btn-primary-soft" : "btn-outline"}" data-action="plantilla-view" data-view="cards">🃏 Cartas</button>
          <button class="btn btn-sm ${state.plantillaView === "list" ? "btn-primary-soft" : "btn-outline"}" data-action="plantilla-view" data-view="list">☰ Lista</button>
        </div>
      </div>

      <div class="col" style="gap:8px;">
        <div class="chips-row">
          <button class="chip${state.plantillaSort === "ovr" ? " active" : ""}" data-action="plantilla-sort" data-sort="ovr">Media ↓</button>
          <button class="chip${state.plantillaSort === "pos" ? " active" : ""}" data-action="plantilla-sort" data-sort="pos">Posición</button>
          <button class="chip${state.plantillaSort === "goals" ? " active" : ""}" data-action="plantilla-sort" data-sort="goals">Goles ↓</button>
          <button class="chip${state.plantillaSort === "mvp" ? " active" : ""}" data-action="plantilla-sort" data-sort="mvp">MVPs ↓</button>
          <button class="chip${state.plantillaSort === "wins" ? " active" : ""}" data-action="plantilla-sort" data-sort="wins">Victorias ↓</button>
          <button class="chip${state.plantillaSort === "name" ? " active" : ""}" data-action="plantilla-sort" data-sort="name">Nombre</button>
        </div>
        ${
          isActiveMatch
            ? `<div class="chips-row">
                <button class="chip${state.plantillaFilter === "all" ? " active" : ""}" data-action="plantilla-filter" data-filter="all">Todos (${allEntries.length})</button>
                <button class="chip${state.plantillaFilter === "pending" ? " active" : ""}" data-action="plantilla-filter" data-filter="pending">Sin responder (${pendingCount})</button>
                <button class="chip${state.plantillaFilter === "confirmed" ? " active" : ""}" data-action="plantilla-filter" data-filter="confirmed">Juegan (${confirmedCount})</button>
                <button class="chip${state.plantillaFilter === "declined" ? " active" : ""}" data-action="plantilla-filter" data-filter="declined">No van (${declinedCount})</button>
              </div>`
            : ""
        }
      </div>

      ${
        !state.clubMembersLoaded && allEntries.every((e) => !e.hasProfile)
          ? `<div class="sub-surface"><p class="text-muted">Cargando integrantes...</p></div>`
          : filtered.length === 0
          ? `<div class="sub-surface"><p class="text-muted">No hay jugadores en este filtro.</p></div>`
          : state.plantillaView === "cards"
          ? `<div class="fut-grid">${filtered.map(renderFutCardHtml).join("")}</div>`
          : `<div class="list-gap">
              ${filtered
                .map((e) => {
                  const isGkPrimary = e.roles.isPrimaryGk && Boolean(e.gkStats);
                  return `
                  <div class="card card-compact">
                    <div class="row player-tap" role="button" tabindex="0" data-action="open-player-card" data-source="roster" data-player-id="${esc(e.userId)}" data-slot-name="${esc(e.displayName)}" data-slot-guest="0">
                      ${avatarHtml(e.displayName, e.avatarBase64, e.photoUrl, 44, "avatar-reg")}
                      <div class="col flex-1">
                        <div class="row-wrap" style="gap:6px;">
                          <span class="title-sm truncate">${esc(e.displayName)}${e.isMe ? " (Tú)" : ""}${e.isOwner ? " 👑" : ""}</span>
                          ${e.overall !== null ? `<span class="ovr-badge ${ovrBadgeClass(e.overall)}">${isGkPrimary ? "🧤 " : ""}${e.overall}</span>` : `<span class="pill-guest">Sin ficha</span>`}
                          ${e.statsLocked ? `<span class="text-xs" title="Notas fijadas por admin">🔒</span>` : ""}
                          ${e.mvpCount > 0 ? `<span class="ovr-badge ovr-gold">🏆 ${e.mvpCount}</span>` : ""}
                          ${e.goals > 0 ? `<span class="ovr-badge ovr-green">⚽ ${e.goals}</span>` : ""}
                        </div>
                        <div class="row-wrap" style="gap:6px;">
                          ${e.positions[0] ? posBadgeHtml(e.positions[0]) : `<span class="text-xs">Pendiente de sincronizar</span>`}
                          ${e.positions[1] ? `<span class="text-xs">2ª: ${esc(e.positions[1])}</span>` : ""}
                          ${statusPill(e.matchStatus)}
                        </div>
                      </div>
                      <span class="text-muted" style="font-size:18px;">›</span>
                    </div>
                  </div>`;
                })
                .join("")}
            </div>`
      }

      ${
        missingCount > 0
          ? `<p class="text-xs" style="text-align:center;">Hay ${missingCount} miembro(s) cuya ficha aparecerá automáticamente en cuanto abran la web o en la próxima ejecución de GitHub Actions.</p>`
          : ""
      }
    </div>
  `;
}

function renderPerfilTab() {
  const p = state.profile;
  const d = state.profileDraft;
  const pRoles = getPlayerRoles(p.preferredPositions);
  const ovr = calculateEffectiveOverall(p.stats, p.gkStats, p.preferredPositions);
  const showGkSummary = pRoles.hasGk && hasGkStats(p.gkStats);
  const showFieldSummary = pRoles.hasField || !showGkSummary;
  const statsLockedForUser = p.statsLocked && !state.isAdmin;
  const activeClub = getActiveClub();

  return `
    <div class="container">
      <div class="card">
        <div class="row">
          ${avatarHtml(p.displayName, p.avatarBase64, p.photoUrl, 58)}
          <div class="col flex-1">
            <div class="row-wrap" style="gap:6px;">
              <span class="title-lg truncate">${esc(p.displayName)}</span>
              <span class="ovr-badge ${ovrBadgeClass(ovr)}">${pRoles.isPrimaryGk && showGkSummary ? "🧤 " : ""}${ovr}</span>
            </div>
            <div class="row-wrap" style="gap:6px;">
              ${posBadgeHtml(p.preferredPositions[0])}
              ${p.preferredPositions[1] ? `<span class="text-xs">2ª: ${esc(p.preferredPositions[1])}</span>` : ""}
              ${p.statsLocked ? `<span class="pill-lock">🔒 Notas fijadas</span>` : ""}
            </div>
          </div>
        </div>
        ${
          showGkSummary
            ? `<div class="col" style="gap:4px;">
                <span class="text-xs" style="font-weight:700;">🧤 Portero · Media ${calculateGkOverall(p.gkStats)}</span>
                <div class="mini-stats">
                  ${GK_STAT_META.map(
                    ([k, short]) => `<div><div class="mini-stat-label">${short}</div><div class="mini-stat-val">${p.gkStats[k]}</div></div>`
                  ).join("")}
                </div>
              </div>`
            : ""
        }
        ${
          showFieldSummary
            ? `<div class="col" style="gap:4px;">
                ${showGkSummary ? `<span class="text-xs" style="font-weight:700;">⚽ Jugador de campo · Media ${calculateOverall(p.stats)}</span>` : ""}
                <div class="mini-stats">
                  ${STAT_META.map(
                    ([k, short]) => `<div><div class="mini-stat-label">${short}</div><div class="mini-stat-val">${p.stats[k]}</div></div>`
                  ).join("")}
                </div>
              </div>`
            : ""
        }
      </div>

      <div class="card">
        <div class="row-between">
          <h2 class="title-md">Mis peñas (${state.clubs.length})</h2>
          <button class="btn btn-sm btn-primary-soft" data-action="open-create-club">+ Crear</button>
        </div>
        <p class="text-xs">El código sirve solo para entrar una vez a la peña. Los partidos se abren solos según el horario de cada grupo.</p>
        ${state.clubs
          .map((c) => {
            const isSelected = c.id === activeClub?.id;
            const isOwner = c.ownerId === state.user.uid;
            const canEdit = canManageClub(c);
            return `
          <div class="sub-surface col" style="gap:8px;${isSelected ? "outline:1.5px solid var(--emerald);" : ""}">
            <div class="row-between">
              <div class="col flex-1">
                <span class="title-sm truncate">${esc(c.name)}${isSelected ? " · Activa" : ""}</span>
                <span class="text-xs">${esc(formatScheduleSummary(c))}</span>
                <div class="row-wrap" style="gap:6px;margin-top:2px;">
                  <span class="code-chip">${esc(c.inviteCode)}</span>
                  <span class="text-xs">${c.memberUids.length} miembros</span>
                </div>
              </div>
            </div>
            <div class="club-card-actions">
              ${!isSelected ? `<button class="btn btn-sm btn-primary" data-action="select-club-go" data-club-id="${esc(c.id)}">Abrir</button>` : ""}
              <button class="btn btn-sm btn-primary-soft" data-action="open-club-plantilla" data-club-id="${esc(c.id)}">👥 Plantilla</button>
              <button class="btn btn-sm btn-outline" data-action="copy-code" data-code="${esc(c.inviteCode)}">Copiar código</button>
              ${canEdit ? `<button class="btn btn-sm btn-outline" data-action="open-schedule-modal" data-club-id="${esc(c.id)}">⚙️ Horario</button>` : ""}
              ${!isOwner ? `<button class="btn btn-sm btn-danger-outline" data-action="leave-club" data-club-id="${esc(c.id)}" ${state.busy ? "disabled" : ""}>Salir</button>` : ""}
            </div>
          </div>`;
          })
          .join("")}
        <div class="row" style="gap:8px;">
          <input id="profile-join-code" class="input flex-1" placeholder="Unirse (PFC-XXXX o LUNES-XXXX)" style="text-transform:uppercase;height:44px;" />
          <button class="btn btn-sm btn-primary" style="height:44px;" data-action="profile-join-club" ${state.busy ? "disabled" : ""}>Unirme</button>
        </div>
      </div>

      <div class="card">
        <h2 class="title-md">Editar ficha de jugador</h2>
        <div class="row">
          ${avatarHtml(d.displayName || p.displayName, d.avatarBase64, d.photoUrl, 48)}
          <div class="row" style="gap:8px;flex-wrap:wrap;">
            <label class="btn btn-sm btn-primary-soft" style="cursor:pointer;">
              Cambiar foto
              <input type="file" accept="image/*" class="sr-only" data-action="upload-avatar-profile" />
            </label>
            ${
              d.avatarBase64 || d.photoUrl
                ? `<button class="btn btn-sm btn-outline" data-action="clear-avatar-profile">Quitar</button>`
                : ""
            }
          </div>
        </div>

        <div class="field">
          <label for="prof-name">Nombre o mote</label>
          <input id="prof-name" class="input" maxlength="40" value="${esc(d.displayName)}" data-input-target="profile-name" />
        </div>

        ${renderPosSelectorHtml("profile", d.primaryPos, d.secondaryPos)}
        <div class="divider"></div>
        ${statsLockedForUser ? `<p class="text-xs" style="color:var(--red);font-weight:700;">🔒 Un administrador ha fijado tus estadísticas.</p>` : ""}
        ${renderRoleStatsEditorHtml("profile", d.primaryPos, d.secondaryPos, d.stats, d.gkStats, statsLockedForUser)}

        <p class="text-xs">Si guardas una media de ${CONSEJO_THRESHOLD} o más, se convocará automáticamente al Consejo del BAR.</p>

        <button class="btn btn-primary btn-block" data-action="save-profile" ${state.busy ? "disabled" : ""}>
          ${state.busy ? "Guardando..." : "Guardar cambios"}
        </button>
      </div>

      ${
        state.isAdmin
          ? `
        <div class="card">
          <h2 class="title-md">🛡️ Panel de administrador</h2>
          <p class="text-muted">Ajusta fichas, medias o bloquea estadísticas de cualquier jugador.</p>
          <div class="list-gap">
            ${state.allPlayers
              .map((pl) => {
                const plOvr = calculateEffectiveOverall(pl.stats, pl.gkStats, pl.preferredPositions);
                return `
                <div class="sub-surface row-between">
                  <div class="row flex-1 player-tap" role="button" tabindex="0" style="min-width:0;" data-action="open-player-card" data-player-id="${esc(pl.id)}">
                    ${avatarHtml(pl.displayName, pl.avatarBase64, pl.photoUrl, 36)}
                    <div class="col flex-1">
                      <div class="row" style="gap:6px;">
                        <span class="title-sm truncate">${esc(pl.displayName)}${pl.id === state.user.uid ? " (Tú)" : ""}</span>
                        <span class="ovr-badge ${ovrBadgeClass(plOvr)}">${plOvr}</span>
                        ${pl.statsLocked ? `<span class="text-xs">🔒</span>` : ""}
                      </div>
                      <span class="text-xs">${esc((pl.preferredPositions || ["MED"]).join(" / "))}</span>
                    </div>
                  </div>
                  <button class="btn-icon" data-action="admin-edit-player" data-id="${esc(pl.id)}" title="Editar ficha">✏️</button>
                </div>`;
              })
              .join("")}
          </div>
        </div>`
          : ""
      }

      <div class="card">
        <h2 class="title-md">🔔 Notificaciones en este navegador</h2>
        ${
          !state.pushChecked
            ? `<p class="text-muted">Comprobando compatibilidad...</p>`
            : !state.pushSupported
            ? `<p class="text-muted">${esc(state.pushMessage)}</p>`
            : state.pushEnabled
            ? `<p class="text-muted">Activadas en este dispositivo: convocatorias, Consejo del BAR y MVPs.</p>
               <button class="btn btn-outline btn-block" data-action="disable-push" ${state.pushBusy ? "disabled" : ""}>
                 ${state.pushBusy ? "Desactivando..." : "Desactivar avisos en este dispositivo"}
               </button>`
            : `<p class="text-muted">Opcional: recíbelas en este móvil u ordenador aunque cierres la app.</p>
               <button class="btn btn-primary btn-block" data-action="enable-push" ${state.pushBusy ? "disabled" : ""}>
                 ${state.pushBusy ? "Activando..." : "Activar avisos en este dispositivo"}
               </button>`
        }
      </div>

      <button class="btn btn-outline btn-block" data-action="sign-out">Cerrar sesión</button>
    </div>
  `;
}

function renderConsejoOverlay(activeCase) {
  const uid = state.user.uid;
  const isOffender = activeCase.id === uid;
  const totalYes = Object.keys(activeCase.votesYes).length;
  const totalNo = Object.keys(activeCase.votesNo).length;
  const totalVotes = totalYes + totalNo;
  const hasVoted = Boolean(activeCase.votesYes[uid] || activeCase.votesNo[uid]);
  const myVoteYes = Boolean(activeCase.votesYes[uid]);
  const yesPct = totalVotes > 0 ? Math.round((totalYes / totalVotes) * 100) : 50;
  const clubOwnerId = state.clubs.find((c) => c.id === activeCase.clubId)?.ownerId;
  const canClose = state.isAdmin || clubOwnerId === uid;

  return `
    <div class="consejo-overlay">
      <div class="consejo-inner">
        <div class="row-between" style="width:100%;">
          <span style="font-size:11px;font-weight:800;color:#E5C158;letter-spacing:0.04em;">${esc((activeCase.clubName || "PACHANGAS FC").toUpperCase())} · CONSEJO DEL BAR</span>
          <div class="row" style="gap:4px;">
            <button class="btn-icon" style="color:#E5C158;" data-action="consejo-mute" title="Silenciar o activar audio">
              ${consejoAudioMuted ? "🔇" : "🔊"}
            </button>
            <button class="btn-icon" style="color:#E5C158;" data-action="consejo-dismiss" title="Cerrar">✕</button>
          </div>
        </div>

        <div>
          <div class="consejo-title-big">EL CONSEJO DEL BAR</div>
          <div class="consejo-subtitle">HA SIDO CONVOCADO</div>
        </div>

        <div class="consejo-alert">
          EL JUGADOR ${esc(activeCase.offenderName.toUpperCase())} HA INCURRIDO EN BLASFEMIA
        </div>

        <div class="consejo-meme-box">
          <img src="assets/meme_consejo_bar.jpg" alt="El Consejo del BAR" onerror="this.style.display='none';this.nextElementSibling.style.display='flex';" />
          <div style="display:none;flex-direction:column;align-items:center;gap:8px;padding:18px;text-align:center;color:#B7C2BA;">
            <span style="font-size:52px;">🔨</span>
            <span style="font-size:12px;">Opcional: sube <code>meme_consejo_bar.jpg</code> en <code>docs/assets/</code></span>
          </div>
          <div class="consejo-scroll-badge">HORA DE DELIBERAR</div>
        </div>

        <div class="consejo-card">
          <div class="row-between">
            <div class="row flex-1" style="min-width:0;">
              ${avatarHtml(activeCase.offenderName, activeCase.offenderAvatarBase64, activeCase.offenderPhotoUrl, 44)}
              <div class="col flex-1">
                <span style="font-size:17px;font-weight:800;color:#FFF;" class="truncate">${esc(activeCase.offenderName)}</span>
                <span style="font-size:12px;color:#A7B3AC;">¿Pretende tener esta media de crack?</span>
              </div>
            </div>
            <span class="ovr-badge ovr-gold">${activeCase.overall}</span>
          </div>
          <div class="divider" style="background:#26332A;"></div>
          ${
            hasGkStats(activeCase.gkStats) && calculateGkOverall(activeCase.gkStats) >= CONSEJO_THRESHOLD
              ? `<div style="font-size:10px;color:#E5C158;font-weight:800;text-align:center;">🧤 STATS DE PORTERO</div>
                 <div style="display:grid;grid-template-columns:repeat(6,1fr);gap:6px;text-align:center;">
                   ${GK_STAT_META.map(
                     ([k, short]) => `<div><div style="font-size:10px;color:#A7B3AC;font-weight:700;">${short}</div><div style="font-size:14px;font-weight:800;color:#FFF;">${activeCase.gkStats[k]}</div></div>`
                   ).join("")}
                 </div>`
              : `<div style="display:grid;grid-template-columns:repeat(6,1fr);gap:6px;text-align:center;">
                   ${STAT_META.map(
                     ([k, short]) => `<div><div style="font-size:10px;color:#A7B3AC;font-weight:700;">${short}</div><div style="font-size:14px;font-weight:800;color:#FFF;">${activeCase.stats[k]}</div></div>`
                   ).join("")}
                 </div>`
          }
          <div style="font-size:12px;color:#E5C158;text-align:center;">Se ha puesto ${activeCase.overall} de media. ¿Se le mantiene o se le baja?</div>
        </div>

        ${
          isOffender
            ? `
          <div class="consejo-card" style="text-align:center;">
            <div style="font-size:13px;font-weight:800;color:#E5C158;">Tu destino está en manos del Consejo (no puedes votarte)</div>
            <div style="font-size:12px;color:#D5DDD8;">Votación actual: ${totalYes} SÍ vs ${totalNo} NO</div>
            <div class="consejo-bar-track"><div class="consejo-bar-fill" style="width:${yesPct}%"></div></div>
          </div>`
            : !hasVoted
            ? `
          <div class="btn-pair-equal" style="width:100%;">
            <button class="btn" style="background:#1E5128;color:#FFF;" data-action="consejo-vote-yes" ${state.busy ? "disabled" : ""}>👍 SÍ (Mantener)</button>
            <button class="btn" style="background:#7A1C1C;color:#FFF;" data-action="consejo-vote-no" ${state.busy ? "disabled" : ""}>🔨 NO (¡Bájale!)</button>
          </div>`
            : `
          <div class="consejo-card" style="text-align:center;">
            <div style="font-size:13px;font-weight:800;color:${myVoteYes ? "#66BB6A" : "#FF6B6B"};">
              ${myVoteYes ? "Has votado: SÍ, se la mantiene" : "Has votado: NO, ¡que se la baje!"}
            </div>
            <div style="font-size:12px;color:#D5DDD8;">Votación actual: ${totalYes} SÍ vs ${totalNo} NO</div>
            <div class="consejo-bar-track"><div class="consejo-bar-fill" style="width:${yesPct}%"></div></div>
            <button class="btn btn-sm btn-outline" style="color:#D5DDD8;border-color:#3E5748;margin-top:4px;" data-action="${myVoteYes ? "consejo-vote-no" : "consejo-vote-yes"}" ${state.busy ? "disabled" : ""}>
              ${myVoteYes ? "Cambiar a NO" : "Cambiar a SÍ"}
            </button>
          </div>`
        }

        ${
          canClose
            ? `<button class="btn btn-block" style="border:1.5px solid #E5C158;color:#E5C158;background:transparent;" data-action="consejo-close-case" ${state.busy ? "disabled" : ""}>
                🔨 Cerrar caso (dictar sentencia)
              </button>`
            : ""
        }

        <button class="btn-text" style="color:#E5C158;" data-action="consejo-dismiss">
          ${hasVoted || isOffender ? "Cerrar deliberación" : "Decidir más tarde"}
        </button>
      </div>
    </div>
  `;
}

// ---------- Modals ----------

function buildPlayerCardModal(btn) {
  const lookupId = btn.dataset.playerId || "";
  const preferRoster = btn.dataset.source === "roster";
  const att = state.attendees.find(
    (a) => a.id === lookupId || (!a.guest && a.userId && a.userId === lookupId)
  );
  const clubMember = state.clubMembers.find(
    (cm) => cm.userId === lookupId || cm.id === lookupId || (!att?.guest && att?.userId && (cm.userId === att.userId || cm.id === att.userId))
  );
  const adminPl = state.isAdmin
    ? state.allPlayers.find((p) => p.id === lookupId || p.id === att?.userId)
    : null;
  const selfProfile = !att?.guest && (lookupId === state.user?.uid || att?.userId === state.user?.uid)
    ? state.profile
    : null;

  const isGuest = preferRoster ? false : (att ? att.guest : btn.dataset.slotGuest === "1");
  const primarySrc = isGuest ? att : (preferRoster ? (clubMember || adminPl || selfProfile || att) : (att || clubMember || adminPl || selfProfile));
  const fallbackSrc = isGuest ? null : (clubMember || adminPl || selfProfile || att);

  const displayName = primarySrc?.displayName || fallbackSrc?.displayName || btn.dataset.slotName || "Jugador";
  const positions = primarySrc?.preferredPositions?.length
    ? primarySrc.preferredPositions
    : fallbackSrc?.preferredPositions?.length
    ? fallbackSrc.preferredPositions
    : [btn.dataset.slotPos || "MED"];
  const avatarBase64 = primarySrc?.avatarBase64 || fallbackSrc?.avatarBase64 || "";
  const photoUrl = primarySrc?.photoUrl || fallbackSrc?.photoUrl || "";
  const stats = primarySrc?.stats
    ? sanitizeStats(primarySrc.stats)
    : fallbackSrc?.stats
    ? sanitizeStats(fallbackSrc.stats)
    : null;
  const gkStats = hasGkStats(primarySrc?.gkStats)
    ? sanitizeGkStats(primarySrc.gkStats)
    : hasGkStats(fallbackSrc?.gkStats)
    ? sanitizeGkStats(fallbackSrc.gkStats)
    : null;
  const overall = stats || gkStats
    ? calculateEffectiveOverall(stats, gkStats, positions)
    : (btn.dataset.slotOvr ? Number(btn.dataset.slotOvr) : null);
  const statsLocked = Boolean(clubMember?.statsLocked || adminPl?.statsLocked || selfProfile?.statsLocked);
  const realUid = isGuest ? "" : (clubMember?.userId || att?.userId || adminPl?.id || selfProfile?.userId || lookupId);
  const clubHist = getActiveClub() ? computeClubHistory(getActiveClub().id) : null;
  const histStats = realUid && clubHist ? (clubHist.byPlayer[realUid] || null) : null;
  const mvpEntry = histStats ? { mvpCount: histStats.mvpCount } : null;
  const conv = getSelectedConv();
  const isCompleted = conv?.status === "COMPLETED";
  const isActiveMatch = Boolean(conv && !isCompleted);
  const matchStatus = (!isGuest && isActiveMatch && getActiveClub()?.memberUids?.includes(realUid))
    ? (att?.attendanceStatus === "CONFIRMED" ? "CONFIRMED" : att?.attendanceStatus === "DECLINED" ? "DECLINED" : "PENDING")
    : null;

  return {
    type: "player-card",
    attId: att?.id || "",
    adminTargetUid: !isGuest && state.isAdmin && (adminPl || realUid) ? (adminPl?.id || realUid) : "",
    displayName,
    positions,
    avatarBase64,
    photoUrl,
    stats,
    gkStats,
    overall,
    isGuest,
    canEditGuest: Boolean(isGuest && att && !isCompleted),
    statsLocked,
    mvpCount: mvpEntry ? mvpEntry.mvpCount : 0,
    histStats,
    isMe: !isGuest && realUid === state.user?.uid,
    matchStatus
  };
}

function renderModal() {
  const m = state.modal;
  if (!m) {
    $modalRoot.innerHTML = "";
    document.body.classList.toggle("modal-open", Boolean(getActiveConsejoCase()));
    return;
  }
  document.body.classList.add("modal-open");

  if (m.type === "player-card") {
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <div class="player-card-header">
            ${avatarHtml(m.displayName, m.avatarBase64, m.photoUrl, 66, m.isGuest ? "avatar-guest" : "avatar-reg")}
            <div class="col flex-1">
              <div class="row-wrap" style="gap:6px;">
                <h2 class="title-lg truncate">${esc(m.displayName)}${m.isMe ? " (Tú)" : ""}</h2>
                ${m.overall !== null ? `<span class="ovr-badge ${ovrBadgeClass(m.overall)}">${m.overall}</span>` : `<span class="pill-guest">Sin ficha</span>`}
              </div>
              <div class="row-wrap" style="gap:6px;">
                ${posBadgeHtml(m.positions[0])}
                ${m.positions[1] ? `<span class="text-xs">2ª: ${esc(m.positions[1])}</span>` : ""}
                ${m.isGuest ? `<span class="pill-guest">Suplente</span>` : ""}
                ${m.matchStatus === "CONFIRMED" ? `<span class="status-pill confirmed">✓ Juega</span>` : m.matchStatus === "DECLINED" ? `<span class="status-pill declined">✕ No va</span>` : m.matchStatus === "PENDING" ? `<span class="status-pill pending">👀 Sin responder</span>` : ""}
                ${m.statsLocked ? `<span class="pill-lock">🔒 Notas fijadas</span>` : ""}
                ${m.mvpCount > 0 ? `<span class="ovr-badge ovr-gold">🏆 ${m.mvpCount}</span>` : ""}
              </div>
            </div>
          </div>

          ${
            m.histStats && (m.histStats.matches > 0 || m.histStats.goals > 0 || m.histStats.mvpCount > 0)
              ? `<div class="col" style="gap:6px;">
                  <div class="roster-stats-grid">
                    <div class="roster-stat-box">
                      <div class="roster-stat-val">⚽ ${m.histStats.goals}</div>
                      <div class="roster-stat-lbl">Goles</div>
                    </div>
                    <div class="roster-stat-box">
                      <div class="roster-stat-val">${m.histStats.matches}</div>
                      <div class="roster-stat-lbl">Partidos</div>
                    </div>
                    <div class="roster-stat-box">
                      <div class="roster-stat-val">${m.histStats.wins}</div>
                      <div class="roster-stat-lbl">Victorias</div>
                    </div>
                    <div class="roster-stat-box">
                      <div class="roster-stat-val">🏆 ${m.histStats.mvpCount}</div>
                      <div class="roster-stat-lbl">MVPs</div>
                    </div>
                  </div>
                  ${
                    m.histStats.scoredMatches > 0
                      ? `<p class="text-xs" style="text-align:center;">Balance en la peña (12 meses): <strong>${m.histStats.wins}V · ${m.histStats.draws}E · ${m.histStats.losses}D</strong> (${Math.round((m.histStats.wins / m.histStats.scoredMatches) * 100)}% victorias)</p>`
                      : ""
                  }
                </div>`
              : ""
          }

          ${(() => {
            const roles = getPlayerRoles(m.positions);
            const hasGkBlock = roles.hasGk && hasGkStats(m.gkStats);
            const hasFieldBlock = Boolean(m.stats) && (roles.hasField || !hasGkBlock);
            const renderBars = (meta, obj) => `<div class="stat-bars">
              ${meta
                .map(([k, short, label]) => {
                  const v = obj[k];
                  return `<div class="stat-bar-row">
                    <span class="stat-bar-label" title="${label}">${short}</span>
                    <div class="stat-bar-track"><div class="stat-bar-fill ${statBarClass(v)}" style="width:${Math.max(4, v)}%"></div></div>
                    <span class="stat-bar-val">${v}</span>
                  </div>`;
                })
                .join("")}
            </div>`;
            if (!hasGkBlock && !hasFieldBlock) {
              return m.overall !== null
                ? `<div class="sub-surface"><p class="text-muted">Media registrada en este partido: <strong>${m.overall}</strong>. El desglose de atributos no está disponible todavía para este jugador.</p></div>`
                : `<div class="sub-surface"><p class="text-muted">Este miembro aún no ha sincronizado su ficha en la plantilla. Aparecerá en cuanto abra la web o tras la próxima pasada de GitHub Actions.</p></div>`;
            }
            const gkHtml = hasGkBlock
              ? `<div class="col" style="gap:6px;"><span class="title-sm">🧤 Portero · Media ${calculateGkOverall(m.gkStats)}</span>${renderBars(GK_STAT_META, m.gkStats)}</div>`
              : "";
            const fieldHtml = hasFieldBlock
              ? `<div class="col" style="gap:6px;">${hasGkBlock ? `<span class="title-sm">⚽ Jugador de campo · Media ${calculateOverall(m.stats)}</span>` : ""}${renderBars(STAT_META, m.stats)}</div>`
              : "";
            return roles.isPrimaryGk ? gkHtml + fieldHtml : fieldHtml + gkHtml;
          })()}

          <div class="btn-pair-equal">
            ${
              m.adminTargetUid
                ? `<button class="btn btn-primary-soft" data-action="admin-edit-player" data-id="${esc(m.adminTargetUid)}">✏️ Editar (Admin)</button>`
                : m.canEditGuest
                ? `<button class="btn btn-primary-soft" data-action="edit-guest" data-id="${esc(m.attId)}">✏️ Editar suplente</button>`
                : `<button class="btn btn-outline" style="visibility:hidden;" aria-hidden="true">.</button>`
            }
            <button class="btn btn-outline" data-action="close-modal">Cerrar</button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "club-schedule" || m.type === "create-club") {
    const isCreate = m.type === "create-club";
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">${isCreate ? "Nueva peña" : "Configuración de la peña"}</h2>
          <p class="text-muted">${isCreate ? "Generaremos un código permanente y podrás fijar el horario y reglas del grupo." : "Ajusta el horario semanal y si activáis la votación para bajar media."}</p>
          <div class="field">
            <label for="sched-name">Nombre de la peña</label>
            <input id="sched-name" class="input" maxlength="50" placeholder="Ej. Pachangas de los Jueves" value="${esc(m.name)}" />
          </div>
          ${renderScheduleFieldsHtml(m)}
          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-primary" data-action="${isCreate ? "submit-create-club" : "submit-club-schedule"}" ${state.busy ? "disabled" : ""}>
              ${isCreate ? "Crear peña" : "Guardar horario"}
            </button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "create-conv") {
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">Partido extra / puntual</h2>
          <p class="text-muted">Para un amistoso o excepción puntual fuera del horario fijo semanal.</p>
          <div class="field">
            <label for="mc-title">Título del partido</label>
            <input id="mc-title" class="input" maxlength="80" value="${esc(m.title)}" />
          </div>
          <div class="field">
            <label for="mc-loc">Campo / Lugar</label>
            <input id="mc-loc" class="input" maxlength="80" value="${esc(m.location)}" />
          </div>
          <div class="field">
            <label for="mc-date">Fecha y hora</label>
            <input id="mc-date" type="datetime-local" class="input" value="${esc(m.dateValue)}" />
          </div>
          <div class="row-between">
            <span class="title-sm">Mínimo para sortear</span>
            <div class="row" style="gap:6px;">
              <button type="button" class="btn btn-sm btn-outline" data-action="mc-min-dec">-2</button>
              <strong id="mc-min-val">${m.minPlayers}</strong>
              <button type="button" class="btn btn-sm btn-outline" data-action="mc-min-inc">+2</button>
            </div>
          </div>
          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-primary" data-action="submit-create-conv" ${state.busy ? "disabled" : ""}>Crear partido</button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "substitute") {
    const isEdit = Boolean(m.attId);
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">${isEdit ? "Editar suplente" : "Añadir suplente sin app"}</h2>
          <p class="text-muted">Indica su nombre, posiciones y una media orientativa para el sorteo.</p>
          <div class="field">
            <label for="sub-name">Nombre</label>
            <input id="sub-name" class="input" maxlength="40" placeholder="Ej. Javi (amigo de Fran)" value="${esc(m.name)}" />
          </div>
          ${renderPosSelectorHtml("sub", m.primaryPos, m.secondaryPos)}
          <div class="stat-row">
            <div class="row-between">
              <span class="title-sm">Media estimada</span>
              <span class="ovr-badge ${ovrBadgeClass(m.overall)}" id="sub-ovr-badge">${m.overall}</span>
            </div>
            <input type="range" min="1" max="99" value="${m.overall}" data-action="sub-overall" />
          </div>
          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-primary" data-action="submit-sub" ${state.busy ? "disabled" : ""}>${isEdit ? "Guardar" : "Sumar al equipo"}</button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "nerf") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    const nerfCfg = getClubNerfSettings(club);
    const eligible = getEligibleMvpPlayers();
    const candidates = eligible.length > 1 ? eligible.filter((a) => a.userId !== state.user.uid) : eligible;
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">📉 Votar bajada de media</h2>
          <p class="text-muted">¿Crees que alguien se ha pasado con su media hoy? Mínimo ${NERF_MIN_VOTES} votos al mismo jugador y sin empate para bajarle <strong>-${nerfCfg.penaltyPoints} pts</strong> (o pulsa «Nadie hoy»).</p>
          <div class="scroll-list">
            <div class="radio-option radio-nerf${m.selectedUid === NERF_NONE_VALUE ? " selected" : ""}" data-action="nerf-select" data-uid="${NERF_NONE_VALUE}">
              <div class="avatar avatar-reg" style="width:36px;height:36px;font-size:18px;">🤝</div>
              <div class="col flex-1">
                <span class="title-sm">Nadie hoy (paso)</span>
                <span class="text-xs">No penalizar a ningún compañero</span>
              </div>
              <span>${m.selectedUid === NERF_NONE_VALUE ? "●" : "○"}</span>
            </div>
            ${candidates
              .map((p) => {
                const effOvr = calculateEffectiveOverall(p.stats, p.gkStats, p.preferredPositions);
                return `
              <div class="radio-option radio-nerf${m.selectedUid === p.userId ? " selected" : ""}" data-action="nerf-select" data-uid="${esc(p.userId)}">
                ${avatarHtml(p.displayName, p.avatarBase64, p.photoUrl, 36)}
                <div class="col flex-1">
                  <span class="title-sm truncate">${esc(p.displayName)}</span>
                  <div class="row" style="gap:6px;">
                    ${posBadgeHtml(p.preferredPositions[0])}
                    <span class="ovr-badge ${ovrBadgeClass(effOvr)}">${effOvr}</span>
                  </div>
                </div>
                <span>${m.selectedUid === p.userId ? "●" : "○"}</span>
              </div>`;
              })
              .join("")}
          </div>
          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-danger-outline" data-action="submit-nerf" ${!m.selectedUid || !conv || state.busy ? "disabled" : ""}>Enviar voto</button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "mvp") {
    const conv = getSelectedConv();
    const eligible = getEligibleMvpPlayers();
    const candidates = eligible.length > 1 ? eligible.filter((a) => a.userId !== state.user.uid) : eligible;
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">🏆 Votar MVP del día</h2>
          <p class="text-muted">${eligible.length > 1 ? "Elige al mejor del partido (solo jugadores con cuenta, sin suplentes ni autovoto)." : "Modo prueba: eres el único confirmado con cuenta."}</p>
          <div class="scroll-list">
            ${candidates
              .map(
                (p) => `
              <div class="radio-option${m.selectedUid === p.userId ? " selected" : ""}" data-action="mvp-select" data-uid="${esc(p.userId)}">
                ${avatarHtml(p.displayName, p.avatarBase64, p.photoUrl, 36)}
                <div class="col flex-1">
                  <span class="title-sm truncate">${esc(p.displayName)}</span>
                  <span>${posBadgeHtml(p.preferredPositions[0])}</span>
                </div>
                <span>${m.selectedUid === p.userId ? "●" : "○"}</span>
              </div>`
              )
              .join("")}
          </div>
          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-primary" data-action="submit-mvp" ${!m.selectedUid || !conv || state.busy ? "disabled" : ""}>Enviar voto</button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "match-goals") {
    const conv = getSelectedConv();
    const ms = conv ? computeMatchScore(conv, m.goalsByPlayer, m.ownGoalsA, m.ownGoalsB) : null;
    const renderActaRows = (rows) =>
      rows
        .map((r) => {
          const val = clampInt(m.goalsByPlayer[r.id], 0, MAX_GOALS_PER_PLAYER, 0);
          const logged = Boolean(m.loggedIds[r.id]);
          return `
          <div class="acta-row">
            <div class="col flex-1" style="min-width:0;gap:1px;">
              <div class="row-wrap" style="gap:5px;">
                <span class="title-sm truncate">${esc(r.displayName)}</span>
                ${r.isGuest ? `<span class="pill-guest">Sup.</span>` : ""}
              </div>
              <span class="acta-status ${logged ? "ok" : "miss"}" id="acta-status-${esc(r.id)}">${logged ? "✓ Apuntado" : "Sin apuntar"}</span>
            </div>
            <div class="row" style="gap:4px;">
              <button type="button" class="stepper-btn stepper-sm" data-action="acta-dec" data-pid="${esc(r.id)}">−</button>
              <span class="stepper-val stepper-val-sm" id="acta-val-${esc(r.id)}">${val}</span>
              <button type="button" class="stepper-btn stepper-sm" data-action="acta-inc" data-pid="${esc(r.id)}">+</button>
              <button type="button" class="btn-icon" style="width:30px;height:30px;font-size:13px;" data-action="acta-zero" data-pid="${esc(r.id)}" title="Quitar goles (poner a 0)">✕</button>
            </div>
          </div>`;
        })
        .join("");

    const rowsA = m.rows.filter((r) => r.team === "A");
    const rowsB = m.rows.filter((r) => r.team === "B");
    const rowsNone = m.rows.filter((r) => r.team === "NONE");

    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">✏️ Acta y goles del partido</h2>
          <p class="text-muted">Apunta los goles de quien no lo haya hecho o pon a <strong>0</strong> (✕) los que no correspondan.</p>

          ${
            ms?.hasTeams
              ? `<div class="scoreboard-box">
                  <div class="scoreboard-main">
                    <div class="scoreboard-team left"><span class="team-dot" style="background:var(--blue);"></span><span class="title-sm">Azul</span></div>
                    <div class="scoreboard-score" id="acta-score-preview">${ms.scoreA} – ${ms.scoreB}</div>
                    <div class="scoreboard-team right"><span class="title-sm">Naranja</span><span class="team-dot" style="background:var(--coral);"></span></div>
                  </div>
                </div>`
              : ""
          }

          <div class="scroll-list" style="max-height:42dvh;">
            ${
              rowsA.length > 0
                ? `<div class="title-sm" style="color:var(--blue);margin-top:2px;">🔵 Equipo Azul</div>${renderActaRows(rowsA)}`
                : ""
            }
            ${
              rowsB.length > 0
                ? `<div class="title-sm" style="color:var(--coral);margin-top:8px;">🟠 Equipo Naranja</div>${renderActaRows(rowsB)}`
                : ""
            }
            ${
              rowsNone.length > 0
                ? `<div class="title-sm text-muted" style="margin-top:8px;">Sin equipo asignado</div>${renderActaRows(rowsNone)}`
                : ""
            }
            ${
              m.rows.length === 0
                ? `<div class="sub-surface"><p class="text-muted">No hay jugadores confirmados ni equipos sorteados todavía.</p></div>`
                : ""
            }
          </div>

          ${
            ms?.hasTeams
              ? `<div class="divider"></div>
                 <div class="col" style="gap:8px;">
                   <span class="title-sm">Goles en propia puerta (suman al rival)</span>
                   <div class="row-between">
                     <span class="text-xs">A favor de Azul</span>
                     <div class="stepper-inline">
                       <button type="button" class="stepper-btn stepper-sm" data-action="acta-own-dec" data-side="A">−</button>
                       <span class="stepper-val stepper-val-sm" id="acta-own-A">${m.ownGoalsA}</span>
                       <button type="button" class="stepper-btn stepper-sm" data-action="acta-own-inc" data-side="A">+</button>
                     </div>
                   </div>
                   <div class="row-between">
                     <span class="text-xs">A favor de Naranja</span>
                     <div class="stepper-inline">
                       <button type="button" class="stepper-btn stepper-sm" data-action="acta-own-dec" data-side="B">−</button>
                       <span class="stepper-val stepper-val-sm" id="acta-own-B">${m.ownGoalsB}</span>
                       <button type="button" class="stepper-btn stepper-sm" data-action="acta-own-inc" data-side="B">+</button>
                     </div>
                   </div>
                 </div>`
              : ""
          }

          <div class="switch-row">
            <div class="col flex-1">
              <span class="title-sm">🔒 Cerrar acta</span>
              <span class="text-xs">Impide que los jugadores cambien sus goles después de revisarla.</span>
            </div>
            <label class="switch">
              <input type="checkbox" id="acta-locked" ${m.goalsLocked ? "checked" : ""} />
              <span class="switch-track"></span>
            </label>
          </div>

          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-primary" data-action="submit-match-goals" ${state.busy ? "disabled" : ""}>Guardar acta</button>
          </div>
        </div>
      </div>
    `;
  } else if (m.type === "admin-edit") {
    $modalRoot.innerHTML = `
      <div class="modal-backdrop" data-action="modal-backdrop">
        <div class="modal-sheet">
          <h2 class="title-lg">Editar ficha (Admin)</h2>
          <div class="field">
            <label for="adm-name">Nombre</label>
            <input id="adm-name" class="input" maxlength="40" value="${esc(m.displayName)}" />
          </div>
          ${renderPosSelectorHtml("adm", m.primaryPos, m.secondaryPos)}
          <div class="divider"></div>
          ${renderRoleStatsEditorHtml("adm", m.primaryPos, m.secondaryPos, m.stats, m.gkStats, false)}
          <div class="switch-row">
            <span class="title-sm">Bloquear que el jugador edite sus notas</span>
            <label class="switch">
              <input type="checkbox" id="adm-locked" ${m.statsLocked ? "checked" : ""} />
              <span class="switch-track"></span>
            </label>
          </div>
          <div class="switch-row">
            <span class="title-sm">Eliminar foto actual</span>
            <label class="switch">
              <input type="checkbox" id="adm-clear-photo" ${m.clearPhoto ? "checked" : ""} />
              <span class="switch-track"></span>
            </label>
          </div>
          <div class="btn-pair-equal">
            <button class="btn btn-outline" data-action="close-modal">Cancelar</button>
            <button class="btn btn-primary" data-action="submit-admin-edit" ${state.busy ? "disabled" : ""}>Guardar</button>
          </div>
        </div>
      </div>
    `;
  }
}

function render() {
  if (state.configMissing) {
    stopConsejoAudio();
    $app.innerHTML = renderConfigMissingScreen();
    renderModal();
    return;
  }
  if (state.booting) {
    $app.innerHTML = `<div class="loading-screen"><div class="spinner"></div><p class="text-muted">Cargando Pachangas FC...</p></div>`;
    renderModal();
    return;
  }
  if (!state.user) {
    stopConsejoAudio();
    $app.innerHTML = renderAuthScreen();
    renderModal();
    return;
  }
  if (!state.profileLoaded || !state.clubsLoaded) {
    $app.innerHTML = `<div class="loading-screen"><div class="spinner"></div><p class="text-muted">Sincronizando tu peña...</p></div>`;
    renderModal();
    return;
  }
  if (!state.profile) {
    stopConsejoAudio();
    $app.innerHTML = renderOnboardingProfileScreen();
    renderModal();
    return;
  }
  if (state.clubs.length === 0) {
    stopConsejoAudio();
    $app.innerHTML = renderClubOnboardingScreen();
    renderModal();
    return;
  }

  const activeCase = getActiveConsejoCase();
  syncConsejoAudio(activeCase);

  if (activeCase) {
    $app.innerHTML = renderConsejoOverlay(activeCase);
    renderModal();
    return;
  }

  const content =
    state.tab === "equipos"
      ? renderEquiposTab()
      : state.tab === "plantilla"
      ? renderPlantillaTab()
      : state.tab === "perfil"
      ? renderPerfilTab()
      : renderPartidosTab();

  $app.innerHTML = `
    <div class="screen screen-main">
      ${content}
    </div>
    ${
      state.consejoCases.length > 0
        ? `<button class="fab-consejo" data-action="open-consejo-fab">🔨 Consejo (${state.consejoCases.length})</button>`
        : ""
    }
    <nav class="bottom-nav" aria-label="Navegación principal">
      <button class="nav-item${state.tab === "partidos" ? " active" : ""}" data-action="go-tab" data-tab="partidos">
        <span class="nav-icon-pill">📅</span>
        <span>Partidos</span>
      </button>
      <button class="nav-item${state.tab === "equipos" ? " active" : ""}" data-action="go-tab" data-tab="equipos">
        <span class="nav-icon-pill">🏟️</span>
        <span>Equipos</span>
      </button>
      <button class="nav-item${state.tab === "plantilla" ? " active" : ""}" data-action="go-tab" data-tab="plantilla">
        <span class="nav-icon-pill">👥</span>
        <span>Plantilla</span>
      </button>
      <button class="nav-item${state.tab === "perfil" ? " active" : ""}" data-action="go-tab" data-tab="perfil">
        <span class="nav-icon-pill">👤</span>
        <span>Perfil</span>
      </button>
    </nav>
  `;
  renderModal();
}

// ---------- Event Delegation ----------

async function copyOrShare(title, text) {
  if (navigator.share) {
    try {
      await navigator.share({ title, text });
      return;
    } catch {}
  }
  try {
    await navigator.clipboard.writeText(text);
    showToast("Copiado al portapapeles");
  } catch {
    showToast(text);
  }
}

function refreshSchedulePreview() {
  const box = document.getElementById("sched-preview-box");
  if (box && (state.modal?.type === "club-schedule" || state.modal?.type === "create-club")) {
    box.innerHTML = renderSchedulePreviewText(state.modal);
  }
}

document.addEventListener("input", (e) => {
  const el = e.target;
  if (el.dataset.inputTarget === "onboard-name" && state.onboardDraft) {
    state.onboardDraft.displayName = el.value;
    return;
  }
  if (el.dataset.inputTarget === "profile-name" && state.profileDraft) {
    state.profileDraft.displayName = el.value;
    return;
  }
  if (state.modal?.type === "club-schedule" || state.modal?.type === "create-club") {
    if (el.id === "sched-name") { state.modal.name = el.value; return; }
    if (el.id === "sched-time") { state.modal.timeStr = el.value; refreshSchedulePreview(); return; }
    if (el.id === "sched-location") { state.modal.defaultLocation = el.value; return; }
    if (el.id === "sched-title") { state.modal.defaultTitle = el.value; return; }
  }
  if (el.id === "mc-title" && state.modal?.type === "create-conv") { state.modal.title = el.value; return; }
  if (el.id === "mc-loc" && state.modal?.type === "create-conv") { state.modal.location = el.value; return; }
  if (el.id === "mc-date" && state.modal?.type === "create-conv") { state.modal.dateValue = el.value; return; }
  if (el.id === "sub-name" && state.modal?.type === "substitute") { state.modal.name = el.value; return; }
  if (el.id === "adm-name" && state.modal?.type === "admin-edit") { state.modal.displayName = el.value; return; }
  if (el.dataset.action === "sub-overall" && state.modal?.type === "substitute") {
    const val = Math.round(Number(el.value));
    state.modal.overall = val;
    const badge = document.getElementById("sub-ovr-badge");
    if (badge) {
      badge.textContent = String(val);
      badge.className = `ovr-badge ${ovrBadgeClass(val)}`;
    }
    return;
  }
  if (el.dataset.statPrefix && el.dataset.statKey) {
    const prefix = el.dataset.statPrefix;
    const group = el.dataset.statGroup === "gk" ? "gk" : "field";
    const key = el.dataset.statKey;
    const val = Math.round(Number(el.value));
    let targetObj = null;
    if (prefix === "onboard" && state.onboardDraft) targetObj = state.onboardDraft;
    else if (prefix === "profile" && state.profileDraft) targetObj = state.profileDraft;
    else if (prefix === "adm" && state.modal?.type === "admin-edit") targetObj = state.modal;
    if (targetObj) {
      if (group === "gk" && !targetObj.gkStats) {
        targetObj.gkStats = sanitizeGkStats(null, calculateOverall(targetObj.stats));
      }
      const targetStats = group === "gk" ? targetObj.gkStats : targetObj.stats;
      if (targetStats) {
        targetStats[key] = val;
        const valEl = document.getElementById(`${prefix}-${group}-val-${key}`);
        if (valEl) valEl.textContent = String(val);
        const ovrEl = document.getElementById(`${prefix}-${group}-ovr`);
        if (ovrEl) {
          const ovr = group === "gk" ? calculateGkOverall(targetStats) : calculateOverall(targetStats);
          ovrEl.textContent = String(ovr);
          ovrEl.className = `ovr-badge ${ovrBadgeClass(ovr)}`;
        }
      }
    }
  }
});

document.addEventListener("change", async (e) => {
  const el = e.target;
  if (el.dataset.action === "toggle-balance") {
    state.balanceByRating = el.checked;
    render();
    return;
  }
  if (state.modal?.type === "club-schedule" || state.modal?.type === "create-club") {
    if (el.id === "sched-enabled") { state.modal.scheduleEnabled = el.checked; refreshSchedulePreview(); return; }
    if (el.id === "sched-open-before") { state.modal.autoOpenHoursBefore = Number(el.value); refreshSchedulePreview(); return; }
    if (el.id === "sched-nerf-enabled") {
      state.modal.nerfVotingEnabled = el.checked;
      const box = document.getElementById("sched-nerf-opts");
      if (box) box.classList.toggle("hidden", !el.checked);
      return;
    }
    if (el.id === "sched-nerf-pts") {
      state.modal.nerfPenaltyPoints = Number(el.value);
      return;
    }
  }
  if (el.id === "acta-locked" && state.modal?.type === "match-goals") { state.modal.goalsLocked = el.checked; return; }
  if (el.id === "adm-locked" && state.modal?.type === "admin-edit") { state.modal.statsLocked = el.checked; return; }
  if (el.id === "adm-clear-photo" && state.modal?.type === "admin-edit") { state.modal.clearPhoto = el.checked; return; }
  if (el.dataset.action === "upload-avatar-onboard" || el.dataset.action === "upload-avatar-profile") {
    const file = el.files?.[0];
    if (!file) return;
    try {
      const b64 = await compressImageToBase64(file);
      if (el.dataset.action === "upload-avatar-onboard" && state.onboardDraft) {
        state.onboardDraft.avatarBase64 = b64;
        state.onboardDraft.photoUrl = "";
      } else if (state.profileDraft) {
        state.profileDraft.avatarBase64 = b64;
        state.profileDraft.photoUrl = "";
      }
      render();
    } catch (err) {
      showToast(err.message || "Error al procesar la imagen.");
    }
  }
});

document.addEventListener("click", async (e) => {
  const btn = e.target.closest("[data-action]");
  if (!btn) return;
  const action = btn.dataset.action;

  if (action === "modal-backdrop" && e.target !== btn) return;
  if (action === "modal-backdrop" || action === "close-modal") {
    state.modal = null;
    renderModal();
    return;
  }

  // Auth, Push & Navigation
  if (action === "login-google") return handleGoogleLogin();
  if (action === "sign-out") return handleSignOut();
  if (action === "enable-push") {
    if (!state.user || state.pushBusy) return;
    state.pushBusy = true;
    render();
    try {
      await enableBrowserPush(app, db, state.user.uid);
      state.pushEnabled = true;
      await bindForegroundPushMessages(app, showToast);
      showToast("Notificaciones push activadas en este dispositivo");
    } catch (err) {
      showToast(err?.message || "No se pudieron activar las notificaciones.");
    } finally {
      state.pushBusy = false;
      render();
    }
    return;
  }
  if (action === "disable-push") {
    if (!state.user || state.pushBusy) return;
    state.pushBusy = true;
    render();
    try {
      await disableBrowserPush(app, db, state.user.uid);
      state.pushEnabled = false;
      showToast("Notificaciones push desactivadas en este dispositivo");
    } catch (err) {
      showToast(err?.message || "Error desactivando notificaciones.");
    } finally {
      state.pushBusy = false;
      render();
    }
    return;
  }
  if (action === "go-tab") {
    state.tab = btn.dataset.tab;
    window.scrollTo({ top: 0, behavior: "instant" });
    render();
    return;
  }
  if (action === "teams-view") {
    state.teamsView = btn.dataset.view;
    render();
    return;
  }
  if (action === "plantilla-view") {
    state.plantillaView = btn.dataset.view === "list" ? "list" : "cards";
    render();
    return;
  }
  if (action === "card-mode-toggle") {
    e.stopPropagation();
    const uid = btn.dataset.uid;
    const mode = btn.dataset.mode === "gk" ? "gk" : "field";
    if (uid) {
      state.cardModeByUid[uid] = mode;
      render();
    }
    return;
  }
  if (action === "plantilla-sort") {
    state.plantillaSort = btn.dataset.sort || "ovr";
    render();
    return;
  }
  if (action === "plantilla-filter") {
    state.plantillaFilter = btn.dataset.filter || "all";
    render();
    return;
  }
  if (action === "open-club-plantilla") {
    selectClub(btn.dataset.clubId, false);
    state.tab = "plantilla";
    window.scrollTo({ top: 0, behavior: "instant" });
    render();
    return;
  }
  if (action === "dismiss-ios-tip") {
    state.iosBannerDismissed = true;
    localStorage.setItem("pfc_ios_tip_dismissed", "1");
    render();
    return;
  }

  // Player Card Modal
  if (action === "open-player-card") {
    state.modal = buildPlayerCardModal(btn);
    renderModal();
    return;
  }

  // Club Switching & Schedule
  if (action === "select-club") {
    selectClub(btn.dataset.clubId, false);
    return;
  }
  if (action === "select-club-go") {
    selectClub(btn.dataset.clubId, true);
    window.scrollTo({ top: 0, behavior: "instant" });
    return;
  }
  if (action === "open-create-club") {
    state.modal = {
      type: "create-club",
      name: "",
      scheduleEnabled: DEFAULT_SCHEDULE.scheduleEnabled,
      scheduleDayOfWeek: DEFAULT_SCHEDULE.scheduleDayOfWeek,
      timeStr: formatTimeHHMM(DEFAULT_SCHEDULE.scheduleHour, DEFAULT_SCHEDULE.scheduleMinute),
      autoOpenHoursBefore: DEFAULT_SCHEDULE.autoOpenHoursBefore,
      defaultTitle: "",
      defaultLocation: "",
      defaultMinPlayers: DEFAULT_SCHEDULE.defaultMinPlayers,
      nerfVotingEnabled: false,
      nerfPenaltyPoints: DEFAULT_NERF_PENALTY
    };
    renderModal();
    return;
  }
  if (action === "open-schedule-modal") {
    const clubId = btn.dataset.clubId || getActiveClub()?.id;
    const club = state.clubs.find((c) => c.id === clubId);
    if (!club) return;
    const s = normalizeClubSchedule(club);
    const nerfCfg = getClubNerfSettings(club);
    state.modal = {
      type: "club-schedule",
      clubId: club.id,
      name: club.name || "",
      scheduleEnabled: s.configured ? s.scheduleEnabled : true,
      scheduleDayOfWeek: s.scheduleDayOfWeek,
      timeStr: formatTimeHHMM(s.scheduleHour, s.scheduleMinute),
      autoOpenHoursBefore: s.autoOpenHoursBefore,
      defaultTitle: s.defaultTitle,
      defaultLocation: s.defaultLocation,
      defaultMinPlayers: s.defaultMinPlayers,
      nerfVotingEnabled: nerfCfg.enabled,
      nerfPenaltyPoints: nerfCfg.penaltyPoints
    };
    renderModal();
    return;
  }
  if (action === "sched-day" && (state.modal?.type === "club-schedule" || state.modal?.type === "create-club")) {
    state.modal.scheduleDayOfWeek = Number(btn.dataset.day);
    renderModal();
    return;
  }
  if (action === "sched-min-dec" && (state.modal?.type === "club-schedule" || state.modal?.type === "create-club")) {
    state.modal.defaultMinPlayers = Math.max(4, state.modal.defaultMinPlayers - 2);
    const el = document.getElementById("sched-min-val");
    if (el) el.textContent = String(state.modal.defaultMinPlayers);
    return;
  }
  if (action === "sched-min-inc" && (state.modal?.type === "club-schedule" || state.modal?.type === "create-club")) {
    state.modal.defaultMinPlayers = Math.min(24, state.modal.defaultMinPlayers + 2);
    const el = document.getElementById("sched-min-val");
    if (el) el.textContent = String(state.modal.defaultMinPlayers);
    return;
  }
  if (action === "submit-create-club" && state.modal?.type === "create-club") {
    const m = { ...state.modal };
    await runAction(async () => {
      const code = await createClubWithSchedule(m);
      state.modal = null;
      state.tab = "partidos";
      return code;
    }, (code) => `Peña creada. Código fijo: ${code}`);
    return;
  }
  if (action === "submit-club-schedule" && state.modal?.type === "club-schedule") {
    const m = { ...state.modal };
    await runAction(async () => {
      await updateClubSchedule(m.clubId, m);
      state.modal = null;
    }, "Configuración de la peña guardada");
    return;
  }
  if (action === "open-scheduled-now") {
    const club = getActiveClub();
    if (!club) return;
    await runAction(
      () => openScheduledMatch(club, false),
      (res) => (res?.created ? "Convocatoria abierta para la peña" : "Esa convocatoria ya estaba abierta")
    );
    return;
  }
  if (action === "leave-club") {
    const club = state.clubs.find((c) => c.id === btn.dataset.clubId);
    if (!club) return;
    await runAction(() => leaveClub(club), `Has salido de ${club.name}`);
    return;
  }

  // Position selector chips
  const posMatch = action.match(/^(onboard|profile|sub|adm)-(primary|secondary)$/);
  if (posMatch) {
    const [, prefix, kind] = posMatch;
    const pos = btn.dataset.pos || "";
    const target =
      prefix === "onboard"
        ? state.onboardDraft
        : prefix === "profile"
        ? state.profileDraft
        : prefix === "sub" && state.modal?.type === "substitute"
        ? state.modal
        : prefix === "adm" && state.modal?.type === "admin-edit"
        ? state.modal
        : null;
    if (target) {
      if (kind === "primary") {
        target.primaryPos = pos;
        if (target.secondaryPos === pos) target.secondaryPos = "";
      } else {
        target.secondaryPos = pos;
      }
      if (prefix !== "sub" && (target.primaryPos === "POR" || target.secondaryPos === "POR") && !target.gkStats) {
        target.gkStats = sanitizeGkStats(null, calculateOverall(target.stats));
      }
      render();
    }
    return;
  }

  // Profile
  if (action === "save-onboard") {
    await runAction(() => savePlayerProfile(state.onboardDraft), "Perfil guardado");
    return;
  }
  if (action === "clear-avatar-profile" && state.profileDraft) {
    state.profileDraft.avatarBase64 = "";
    state.profileDraft.photoUrl = "";
    render();
    return;
  }
  if (action === "save-profile") {
    await runAction(() => savePlayerProfile(state.profileDraft), "Perfil guardado");
    return;
  }

  // Join & Share club code
  if (action === "join-club-submit") {
    const code = document.getElementById("join-club-code")?.value || "";
    await runAction(() => joinClubByCode(code), (n) => `Te has unido a ${n}`);
    return;
  }
  if (action === "profile-join-club") {
    const code = document.getElementById("profile-join-code")?.value || "";
    await runAction(() => joinClubByCode(code), (n) => `Te has unido a ${n}`);
    return;
  }
  if (action === "copy-code") {
    await copyOrShare("Código Pachangas FC", btn.dataset.code || "");
    return;
  }
  if (action === "share-club-code") {
    const club = getActiveClub();
    if (club) {
      const schedTxt = formatScheduleSummary(club);
      await copyOrShare(
        "Pachangas FC",
        `Únete una sola vez a nuestra peña '${club.name}' en Pachangas FC.\nCódigo fijo: ${club.inviteCode}\nHorario: ${schedTxt}\nWeb iPhone/Android: ${window.location.href}`
      );
    }
    return;
  }

  // Convocatorias
  if (action === "select-conv") {
    const id = btn.dataset.id;
    state.selectedConvId = id;
    subscribeAttendees(id);
    return;
  }
  if (action === "open-create-conv") {
    const club = getActiveClub();
    if (!club) return;
    const s = normalizeClubSchedule(club);
    const next = getNextScheduledMatch(s);
    state.modal = {
      type: "create-conv",
      title: `Partido extra · ${club.name}`,
      location: s.defaultLocation || "Polideportivo Municipal",
      dateValue: toDatetimeLocalValue(next.epochMs),
      minPlayers: s.defaultMinPlayers
    };
    renderModal();
    return;
  }
  if (action === "mc-min-dec" && state.modal?.type === "create-conv") {
    state.modal.minPlayers = Math.max(4, state.modal.minPlayers - 2);
    document.getElementById("mc-min-val").textContent = String(state.modal.minPlayers);
    return;
  }
  if (action === "mc-min-inc" && state.modal?.type === "create-conv") {
    state.modal.minPlayers = Math.min(24, state.modal.minPlayers + 2);
    document.getElementById("mc-min-val").textContent = String(state.modal.minPlayers);
    return;
  }
  if (action === "submit-create-conv" && state.modal?.type === "create-conv") {
    const club = getActiveClub();
    const m = state.modal;
    const ms = new Date(m.dateValue).getTime();
    await runAction(async () => {
      await createExtraConvocatoria(club, m.title, m.location, ms, m.minPlayers);
      state.modal = null;
    }, "Partido extra creado");
    return;
  }
  if (action === "confirm-yes" || action === "confirm-no") {
    const conv = getSelectedConv();
    if (!conv) return;
    const yes = action === "confirm-yes";
    await runAction(
      () => setMyAttendance(conv, yes),
      yes ? "¡Asistencia confirmada!" : "Has indicado que no puedes asistir."
    );
    return;
  }
  if (action === "open-add-sub") {
    state.modal = { type: "substitute", attId: null, name: "", primaryPos: "MED", secondaryPos: "", overall: 60 };
    renderModal();
    return;
  }
  if (action === "edit-guest") {
    const att = state.attendees.find((a) => a.id === btn.dataset.id);
    if (!att) return;
    state.modal = {
      type: "substitute",
      attId: att.id,
      name: att.displayName,
      primaryPos: att.preferredPositions[0] || "MED",
      secondaryPos: att.preferredPositions[1] || "",
      overall: calculateOverall(att.stats)
    };
    renderModal();
    return;
  }
  if (action === "submit-sub" && state.modal?.type === "substitute") {
    const conv = getSelectedConv();
    if (!conv) return;
    const m = state.modal;
    await runAction(async () => {
      if (m.attId) {
        await updateGuestAttendee(conv.id, m.attId, m.name, m.primaryPos, m.secondaryPos, m.overall);
      } else {
        await addSubstitute(conv, m.name, m.primaryPos, m.secondaryPos, m.overall);
      }
      state.modal = null;
    }, m.attId ? "Suplente actualizado" : "Suplente añadido al partido");
    return;
  }
  if (action === "remove-attendee") {
    const conv = getSelectedConv();
    if (!conv) return;
    const id = btn.dataset.id;
    await runAction(() => removeAttendee(conv.id, id), "Jugador retirado de la lista");
    return;
  }
  if (action === "generate-teams") {
    const conv = getSelectedConv();
    if (!conv) return;
    await runAction(
      () => handleGenerateTeams(conv),
      state.balanceByRating ? "¡Equipos equilibrados por media!" : "¡Equipos sorteados por posición!"
    );
    return;
  }
  if (action === "mark-completed") {
    const conv = getSelectedConv();
    if (!conv) return;
    await runAction(async () => {
      await markCompleted(conv.id);
      state.tab = "partidos";
      window.scrollTo({ top: 0, behavior: "instant" });
    }, "Partido finalizado. ¡Apuntad vuestros goles!");
    return;
  }
  if (action === "share-teams") {
    const conv = getSelectedConv();
    if (!conv) return;
    const ms = computeMatchScore(conv);
    const fmt = (arr) =>
      arr
        .map((p) => {
          const g = clampInt(conv.goalsByPlayer?.[p.playerId], 0, MAX_GOALS_PER_PLAYER, 0);
          return `- ${p.assignedPosition}: ${p.displayName} (${p.overall})${g > 0 ? ` ⚽${g}` : ""}`;
        })
        .join("\n");
    const scoreLine = ms.hasResult ? `\nResultado: Azul ${ms.scoreA} – ${ms.scoreB} Naranja\n` : "\n";
    const txt = `⚽ ${conv.title}\n${formatMatchDateEs(conv.matchDateEpochMs)}${scoreLine}\n🔵 Equipo Azul:\n${fmt(conv.teamA)}\n\n🟠 Equipo Naranja:\n${fmt(conv.teamB)}`;
    await copyOrShare(conv.title, txt);
    return;
  }

  // Histórico y goles
  if (action === "history-tab") {
    state.historyTab = btn.dataset.tab || "goals";
    render();
    return;
  }
  if (action === "my-goals-dec" || action === "my-goals-inc") {
    const convId = btn.dataset.convId;
    const conv = state.convocatorias.find((c) => c.id === convId) || getSelectedConv();
    if (!conv) return;
    const current = Object.prototype.hasOwnProperty.call(state.myGoalsDraftByConv, conv.id)
      ? state.myGoalsDraftByConv[conv.id]
      : clampInt(conv.goalsByPlayer[state.user.uid], 0, MAX_GOALS_PER_PLAYER, 0);
    const next = clampInt(current + (action === "my-goals-inc" ? 1 : -1), 0, MAX_GOALS_PER_PLAYER, 0);
    state.myGoalsDraftByConv[conv.id] = next;
    const valEl = document.getElementById(`my-goals-val-${conv.id}`);
    if (valEl) valEl.textContent = String(next);
    return;
  }
  if (action === "save-my-goals") {
    const convId = btn.dataset.convId;
    const conv = state.convocatorias.find((c) => c.id === convId) || getSelectedConv();
    if (!conv) return;
    const val = Object.prototype.hasOwnProperty.call(state.myGoalsDraftByConv, conv.id)
      ? state.myGoalsDraftByConv[conv.id]
      : clampInt(conv.goalsByPlayer[state.user.uid], 0, MAX_GOALS_PER_PLAYER, 0);
    await runAction(
      () => saveMyGoals(conv, val),
      (g) => (g === 0 ? "Guardado: 0 goles registrados" : `¡Guardado! ${g} gol(es) registrados`)
    );
    return;
  }
  if (action === "open-match-goals-modal") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    if (!conv || !canManageClub(club)) return;
    const { list: rows } = getMatchRosterForGoals(conv, state.attendees);
    const goalsCopy = { ...conv.goalsByPlayer };
    const loggedIds = {};
    rows.forEach((r) => {
      if (Object.prototype.hasOwnProperty.call(conv.goalsByPlayer, r.id)) {
        loggedIds[r.id] = true;
      } else {
        goalsCopy[r.id] = 0;
      }
    });
    state.modal = {
      type: "match-goals",
      convId: conv.id,
      rows,
      goalsByPlayer: goalsCopy,
      loggedIds,
      ownGoalsA: conv.ownGoalsA || 0,
      ownGoalsB: conv.ownGoalsB || 0,
      goalsLocked: conv.goalsLocked === true
    };
    renderModal();
    return;
  }
  if ((action === "acta-dec" || action === "acta-inc" || action === "acta-zero") && state.modal?.type === "match-goals") {
    const pid = btn.dataset.pid;
    const cur = clampInt(state.modal.goalsByPlayer[pid], 0, MAX_GOALS_PER_PLAYER, 0);
    const next = action === "acta-zero" ? 0 : clampInt(cur + (action === "acta-inc" ? 1 : -1), 0, MAX_GOALS_PER_PLAYER, 0);
    state.modal.goalsByPlayer[pid] = next;
    state.modal.loggedIds[pid] = true;
    const valEl = document.getElementById(`acta-val-${pid}`);
    if (valEl) valEl.textContent = String(next);
    const stEl = document.getElementById(`acta-status-${pid}`);
    if (stEl) {
      stEl.textContent = "✓ Apuntado";
      stEl.className = "acta-status ok";
    }
    const conv = getSelectedConv();
    const prevEl = document.getElementById("acta-score-preview");
    if (conv && prevEl) {
      const ms = computeMatchScore(conv, state.modal.goalsByPlayer, state.modal.ownGoalsA, state.modal.ownGoalsB);
      prevEl.textContent = `${ms.scoreA} – ${ms.scoreB}`;
    }
    return;
  }
  if ((action === "acta-own-dec" || action === "acta-own-inc") && state.modal?.type === "match-goals") {
    const side = btn.dataset.side === "B" ? "B" : "A";
    const key = side === "A" ? "ownGoalsA" : "ownGoalsB";
    const next = clampInt(state.modal[key] + (action === "acta-own-inc" ? 1 : -1), 0, MAX_OWN_GOALS, 0);
    state.modal[key] = next;
    const el = document.getElementById(`acta-own-${side}`);
    if (el) el.textContent = String(next);
    const conv = getSelectedConv();
    const prevEl = document.getElementById("acta-score-preview");
    if (conv && prevEl) {
      const ms = computeMatchScore(conv, state.modal.goalsByPlayer, state.modal.ownGoalsA, state.modal.ownGoalsB);
      prevEl.textContent = `${ms.scoreA} – ${ms.scoreB}`;
    }
    return;
  }
  if (action === "submit-match-goals" && state.modal?.type === "match-goals") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    const m = state.modal;
    if (!conv || !club) return;
    await runAction(async () => {
      await saveAdminMatchGoals(conv, club, m);
      state.modal = null;
    }, "Acta y goles guardados");
    return;
  }

  // MVP
  if (action === "open-mvp-modal") {
    const conv = getSelectedConv();
    if (!conv) return;
    state.modal = { type: "mvp", selectedUid: conv.mvpVotes[state.user.uid] || "" };
    renderModal();
    return;
  }
  if (action === "mvp-select" && state.modal?.type === "mvp") {
    state.modal.selectedUid = btn.dataset.uid;
    renderModal();
    return;
  }
  if (action === "submit-mvp" && state.modal?.type === "mvp") {
    const conv = getSelectedConv();
    const uid = state.modal.selectedUid;
    if (!conv || !uid) return;
    await runAction(async () => {
      const closed = await voteMvp(conv, uid);
      state.modal = null;
      return closed;
    }, (closed) => (closed ? "¡Voto enviado! Ya tenemos MVP del día" : "¡Voto de MVP registrado!"));
    return;
  }
  if (action === "force-close-mvp") {
    const conv = getSelectedConv();
    if (!conv) return;
    await runAction(() => finalizeMvpVoting(conv, true), "Votación del MVP cerrada");
    return;
  }

  // Bajada de media (Nerf)
  if (action === "open-nerf-modal") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    if (!conv || !getClubNerfSettings(club).enabled) return;
    state.modal = { type: "nerf", selectedUid: conv.nerfVotes[state.user.uid] || "" };
    renderModal();
    return;
  }
  if (action === "nerf-select" && state.modal?.type === "nerf") {
    state.modal.selectedUid = btn.dataset.uid;
    renderModal();
    return;
  }
  if (action === "submit-nerf" && state.modal?.type === "nerf") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    const uid = state.modal.selectedUid;
    if (!conv || !club || !uid) return;
    await runAction(async () => {
      const closed = await voteNerf(conv, club, uid);
      state.modal = null;
      return closed;
    }, (closed) => (closed ? "¡Voto enviado! Votación de bajada cerrada" : "Voto de bajada registrado"));
    return;
  }
  if (action === "force-close-nerf") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    if (!conv || !club) return;
    await runAction(() => finalizeNerfVoting(conv, club, true), "Votación de bajada cerrada");
    return;
  }
  if (action === "apply-nerf-penalty") {
    const conv = getSelectedConv();
    const club = getActiveClub();
    if (!conv || !club) return;
    await runAction(
      () => applyNerfPenaltyAsAdmin(conv, club),
      (res) => (res?.skipped ? "No había bajada pendiente por aplicar" : `Bajada aplicada: ${res.targetName} (-${res.pts} pts)`)
    );
    return;
  }

  // Admin
  if (action === "admin-edit-player") {
    const pl = state.allPlayers.find((x) => x.id === btn.dataset.id);
    if (!pl) return;
    state.modal = {
      type: "admin-edit",
      targetUid: pl.id,
      displayName: pl.displayName || "",
      primaryPos: pl.preferredPositions?.[0] || "MED",
      secondaryPos: pl.preferredPositions?.[1] || "",
      stats: { ...sanitizeStats(pl.stats) },
      gkStats: { ...cloneGkOrFallback(pl.gkStats, pl.stats) },
      statsLocked: pl.statsLocked === true,
      clearPhoto: false
    };
    renderModal();
    return;
  }
  if (action === "submit-admin-edit" && state.modal?.type === "admin-edit") {
    const m = state.modal;
    await runAction(async () => {
      const synced = await adminUpdatePlayer(m.targetUid, m);
      state.modal = null;
      return synced;
    }, (synced) => (synced > 0 ? `Ficha actualizada (sincronizada en ${synced} partido(s))` : "Ficha actualizada"));
    return;
  }

  // Consejo del BAR
  if (action === "open-consejo-fab") {
    const first = state.consejoCases[0];
    if (first) {
      state.manualCaseKey = `${first.clubId}_${first.id}`;
      render();
    }
    return;
  }
  if (action === "consejo-dismiss") {
    const c = getActiveConsejoCase();
    if (c) state.dismissedCaseKeys.add(`${c.clubId}_${c.id}`);
    state.manualCaseKey = null;
    stopConsejoAudio();
    render();
    return;
  }
  if (action === "consejo-mute") {
    consejoAudioMuted = !consejoAudioMuted;
    if (consejoAudio) {
      consejoAudio.muted = consejoAudioMuted;
      if (!consejoAudioMuted) consejoAudio.play().catch(() => {});
    }
    render();
    return;
  }
  if (action === "consejo-vote-yes" || action === "consejo-vote-no") {
    const c = getActiveConsejoCase();
    if (!c) return;
    const yes = action === "consejo-vote-yes";
    state.manualCaseKey = `${c.clubId}_${c.id}`;
    await runAction(
      () => voteConsejo(c.clubId, c.id, yes),
      yes ? "Voto registrado: SÍ, se la mantiene" : "Voto registrado: NO, ¡que se la baje!"
    );
    return;
  }
  if (action === "consejo-close-case") {
    const c = getActiveConsejoCase();
    if (!c) return;
    await runAction(() => closeConsejo(c.clubId, c.id), "El Consejo del BAR ha cerrado el caso");
    return;
  }
});

// Keep MVP countdown & auto-open window fresh every 30s
setInterval(() => {
  if (state.user && state.profile && state.clubs.length > 0 && !getActiveConsejoCase()) {
    maybeEnsureScheduledMatch();
    if (state.tab === "partidos" && !state.modal) {
      maybeAutoCloseMvp();
      maybeAutoCloseNerf();
      render();
    }
  }
}, 30000);

// ---------- Boot ----------

async function boot() {
  if ("serviceWorker" in navigator) {
    navigator.serviceWorker.register("./sw.js").catch(() => {});
  }
  if (!isFirebaseConfigured()) {
    state.configMissing = true;
    state.booting = false;
    render();
    return;
  }
  app = initializeApp(firebaseConfig);
  auth = getAuth(app);
  db = getFirestore(app);
  try {
    await setPersistence(auth, browserLocalPersistence);
  } catch {}
  try {
    await getRedirectResult(auth);
  } catch (err) {
    if (err?.code === "auth/unauthorized-domain") {
      state.authError = `El dominio "${window.location.hostname}" no está autorizado en Firebase.`;
    } else if (err?.message) {
      state.authError = err.message;
    }
  }
  onAuthStateChanged(auth, (user) => {
    state.user = user || null;
    state.booting = false;
    if (user) {
      state.profileLoaded = false;
      state.clubsLoaded = false;
      state.convsLoaded = false;
      subscribeUserData(user);
      getPushCapability().then(async (cap) => {
        state.pushChecked = true;
        state.pushSupported = cap.supported;
        state.pushMessage = cap.message || "";
        state.pushEnabled = cap.supported && isPushEnabledLocally();
        if (state.pushEnabled) {
          await bindForegroundPushMessages(app, showToast);
          await syncExistingPushToken(app, db, user.uid);
        }
        render();
      });
    } else {
      clearSubs();
      state.profile = null;
      state.clubs = [];
      state.convocatorias = [];
      state.attendees = [];
      state.clubMembers = [];
      state.clubMembersLoaded = false;
      syncedOwnRosterSigs.clear();
      state.cardModeByUid = {};
      state.myGoalsDraftByConv = {};
      state.consejoCases = [];
      state.onboardDraft = null;
      state.profileDraft = null;
      state.selectedConvId = null;
      state.isAdmin = false;
      state.allPlayers = [];
      state.pushChecked = false;
      state.pushSupported = false;
      state.pushEnabled = false;
      state.pushMessage = "";
    }
    render();
  });
}

boot();
