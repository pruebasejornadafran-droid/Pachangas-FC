// Horarios semanales recurrentes (zona horaria Europe/Madrid).
// Dia ISO de la semana: 1 = Lunes ... 7 = Domingo.

export const TIMEZONE = "Europe/Madrid";

export const WEEKDAYS = [
  { iso: 1, short: "Lun", label: "Lunes" },
  { iso: 2, short: "Mar", label: "Martes" },
  { iso: 3, short: "Mié", label: "Miércoles" },
  { iso: 4, short: "Jue", label: "Jueves" },
  { iso: 5, short: "Vie", label: "Viernes" },
  { iso: 6, short: "Sáb", label: "Sábado" },
  { iso: 7, short: "Dom", label: "Domingo" }
];

export const OPEN_BEFORE_OPTIONS = [
  { hours: 24, label: "1 día antes (24 h)" },
  { hours: 48, label: "2 días antes (48 h)" },
  { hours: 72, label: "3 días antes (72 h)" },
  { hours: 96, label: "4 días antes (96 h)" },
  { hours: 120, label: "5 días antes (120 h)" },
  { hours: 168, label: "1 semana antes (168 h)" }
];

export const DEFAULT_SCHEDULE = {
  scheduleEnabled: true,
  scheduleDayOfWeek: 1, // Lunes
  scheduleHour: 22,
  scheduleMinute: 0,
  autoOpenHoursBefore: 48, // 2 dias antes por defecto
  defaultMinPlayers: 14
};

const WEEKDAY_MAP = { Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6, Sun: 7 };

export function weekdayLabel(iso) {
  return WEEKDAYS.find((w) => w.iso === Number(iso))?.label || "Lunes";
}

export function pad2(n) {
  return String(Math.floor(Math.max(0, Number(n) || 0))).padStart(2, "0");
}

export function formatTimeHHMM(hour, minute) {
  return `${pad2(hour)}:${pad2(minute)}`;
}

export function parseTimeHHMM(str) {
  const m = /^([01]?\d|2[0-3]):([0-5]\d)$/.exec(String(str || "").trim());
  if (!m) return { hour: 22, minute: 0 };
  return { hour: Number(m[1]), minute: Number(m[2]) };
}

export function normalizeClubSchedule(club) {
  const c = club || {};
  const hasSchedule =
    typeof c.scheduleEnabled === "boolean" ||
    Number.isFinite(Number(c.scheduleDayOfWeek));
  const day = Number(c.scheduleDayOfWeek);
  const hour = c.scheduleHour !== undefined ? Number(c.scheduleHour) : NaN;
  const minute = c.scheduleMinute !== undefined ? Number(c.scheduleMinute) : NaN;
  const openH = Number(c.autoOpenHoursBefore);
  const minP = Number(c.defaultMinPlayers);

  return {
    configured: hasSchedule,
    scheduleEnabled: c.scheduleEnabled === true,
    scheduleDayOfWeek: Number.isFinite(day) && day >= 1 && day <= 7 ? Math.round(day) : DEFAULT_SCHEDULE.scheduleDayOfWeek,
    scheduleHour: Number.isFinite(hour) && hour >= 0 && hour <= 23 ? Math.round(hour) : DEFAULT_SCHEDULE.scheduleHour,
    scheduleMinute: Number.isFinite(minute) && minute >= 0 && minute <= 59 ? Math.round(minute) : DEFAULT_SCHEDULE.scheduleMinute,
    autoOpenHoursBefore: Number.isFinite(openH) && openH >= 6 && openH <= 168 ? Math.round(openH) : DEFAULT_SCHEDULE.autoOpenHoursBefore,
    defaultTitle: String(c.defaultTitle || "").trim(),
    defaultLocation: String(c.defaultLocation || "").trim(),
    defaultMinPlayers: Number.isFinite(minP) && minP >= 2 && minP <= 30 ? Math.round(minP) : DEFAULT_SCHEDULE.defaultMinPlayers
  };
}

export function getMadridParts(epochMs) {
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

export function madridLocalToEpochMs(year, month, day, hour, minute) {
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

export function getNextScheduledMatch(schedule, nowMs = Date.now()) {
  const targetDay = Math.min(7, Math.max(1, Number(schedule.scheduleDayOfWeek ?? schedule.dayOfWeek) || 1));
  const rawHour = schedule.scheduleHour ?? schedule.hour;
  const hour = Math.min(23, Math.max(0, Number.isFinite(Number(rawHour)) ? Number(rawHour) : 22));
  const minute = Math.min(59, Math.max(0, Number(schedule.scheduleMinute ?? schedule.minute) || 0));
  const autoOpenHours = Math.min(168, Math.max(6, Number(schedule.autoOpenHoursBefore) || 48));

  const cur = getMadridParts(nowMs);
  const daysAhead = (targetDay - cur.weekday + 7) % 7;

  const computeFor = (offsetDays) => {
    const d = new Date(Date.UTC(cur.year, cur.month - 1, cur.day + offsetDays));
    const y = d.getUTCFullYear();
    const m = d.getUTCMonth() + 1;
    const day = d.getUTCDate();
    const epochMs = madridLocalToEpochMs(y, m, day, hour, minute);
    const dateKey = `${y}-${pad2(m)}-${pad2(day)}`;
    return {
      epochMs,
      dateKey,
      openAtMs: epochMs - autoOpenHours * 60 * 60 * 1000
    };
  };

  let next = computeFor(daysAhead);
  if (next.epochMs <= nowMs) {
    next = computeFor(daysAhead + 7);
  }
  return next;
}

export function formatShortOpenBefore(hours) {
  const h = Math.round(Number(hours) || 48);
  if (h % 24 === 0) {
    const days = h / 24;
    return days === 1 ? "1 día antes" : `${days} días antes`;
  }
  return `${h} h antes`;
}

export function formatScheduleSummary(club) {
  const s = normalizeClubSchedule(club);
  if (!s.configured) return "Sin horario semanal configurado";
  if (!s.scheduleEnabled) return `Horario en pausa (${weekdayLabel(s.scheduleDayOfWeek)} · ${formatTimeHHMM(s.scheduleHour, s.scheduleMinute)})`;
  return `${weekdayLabel(s.scheduleDayOfWeek)} · ${formatTimeHHMM(s.scheduleHour, s.scheduleMinute)} · Abre ${formatShortOpenBefore(s.autoOpenHoursBefore)}`;
}

export function formatMatchDateEs(epochMs) {
  if (!epochMs) return "Fecha pendiente";
  try {
    const d = new Date(Number(epochMs));
    const dayPart = d.toLocaleDateString("es-ES", {
      timeZone: TIMEZONE,
      weekday: "long",
      day: "numeric",
      month: "short"
    });
    const timePart = d.toLocaleTimeString("es-ES", {
      timeZone: TIMEZONE,
      hour: "2-digit",
      minute: "2-digit"
    });
    return `${dayPart.charAt(0).toUpperCase() + dayPart.slice(1)} · ${timePart}`;
  } catch {
    return new Date(Number(epochMs)).toLocaleString("es-ES");
  }
}

export function defaultTitleForClub(club) {
  const s = normalizeClubSchedule(club);
  if (s.defaultTitle) return s.defaultTitle;
  const day = weekdayLabel(s.scheduleDayOfWeek);
  return `Partido de los ${day === "Sábado" ? "Sábados" : day === "Domingo" ? "Domingos" : day === "Miércoles" ? "Miércoles" : day === "Jueves" ? "Jueves" : day === "Viernes" ? "Viernes" : day === "Martes" ? "Martes" : "Lunes"}`;
}
