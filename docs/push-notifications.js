import {
  getMessaging,
  getToken,
  deleteToken,
  onMessage,
  isSupported
} from "https://www.gstatic.com/firebasejs/10.12.2/firebase-messaging.js";
import {
  doc,
  setDoc,
  deleteDoc,
  serverTimestamp
} from "https://www.gstatic.com/firebasejs/10.12.2/firebase-firestore.js";
import { VAPID_KEY, isPushConfigured } from "./firebase-config.js";

const KEY_ENABLED = "pfc_push_enabled";
const KEY_TOKEN_ID = "pfc_push_token_id";

let messagingInstance = null;
let foregroundBound = false;

export function detectPlatform() {
  const ua = navigator.userAgent || "";
  const isIos = /iPad|iPhone|iPod/.test(ua) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
  const isStandalone = window.matchMedia("(display-mode: standalone)").matches || window.navigator.standalone === true;
  if (isIos) return isStandalone ? "ios-pwa" : "ios-safari";
  if (/Android/i.test(ua)) return isStandalone ? "android-pwa" : "android-web";
  return "desktop-web";
}

export async function getPushCapability() {
  if (!isPushConfigured()) {
    return { supported: false, reason: "config", message: "Falta añadir VAPID_KEY en docs/firebase-config.js." };
  }
  const platform = detectPlatform();
  if (platform === "ios-safari") {
    return {
      supported: false,
      reason: "ios-install",
      message: "En iPhone, primero pulsa Compartir → «Añadir a pantalla de inicio» y activa los avisos abriendo la app desde ese icono."
    };
  }
  if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
    return {
      supported: false,
      reason: "unsupported",
      message: "Este navegador no admite notificaciones push."
    };
  }
  try {
    const ok = await isSupported();
    if (!ok) {
      return {
        supported: false,
        reason: "unsupported",
        message: "Este navegador no es compatible con Firebase Cloud Messaging."
      };
    }
  } catch {
    return {
      supported: false,
      reason: "unsupported",
      message: "No se pudo comprobar el soporte de notificaciones push."
    };
  }
  return { supported: true, platform, permission: Notification.permission };
}

export function isPushEnabledLocally() {
  return localStorage.getItem(KEY_ENABLED) === "1" && "Notification" in window && Notification.permission === "granted";
}

async function hashToken(token) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("")
    .slice(0, 32);
}

async function getMessagingSafe(app) {
  if (!messagingInstance) {
    messagingInstance = getMessaging(app);
  }
  return messagingInstance;
}

export async function bindForegroundPushMessages(app, onForegroundToast) {
  if (foregroundBound) return;
  const cap = await getPushCapability();
  if (!cap.supported) return;
  try {
    const messaging = await getMessagingSafe(app);
    onMessage(messaging, (payload) => {
      const title = payload?.notification?.title || payload?.data?.title || "Pachangas FC";
      const body = payload?.notification?.body || payload?.data?.body || "";
      if (onForegroundToast) onForegroundToast(body ? `${title}: ${body}` : title);
    });
    foregroundBound = true;
  } catch (err) {
    console.warn("onMessage bind error:", err);
  }
}

export async function enableBrowserPush(app, db, uid) {
  const cap = await getPushCapability();
  if (!cap.supported) throw new Error(cap.message);

  const permission = await Notification.requestPermission();
  if (permission !== "granted") {
    throw new Error("Permiso de notificaciones denegado en el navegador.");
  }

  const registration = await navigator.serviceWorker.register("./sw.js", { scope: "./" });
  await navigator.serviceWorker.ready;

  const messaging = await getMessagingSafe(app);
  const token = await getToken(messaging, {
    vapidKey: VAPID_KEY,
    serviceWorkerRegistration: registration
  });
  if (!token) {
    throw new Error("No se pudo obtener el token push del navegador.");
  }

  const tokenId = await hashToken(token);
  await setDoc(doc(db, "players", uid, "pushTokens", tokenId), {
    token,
    platform: cap.platform,
    userAgent: (navigator.userAgent || "").slice(0, 180),
    updatedAt: serverTimestamp()
  });

  localStorage.setItem(KEY_ENABLED, "1");
  localStorage.setItem(KEY_TOKEN_ID, tokenId);
  return tokenId;
}

export async function syncExistingPushToken(app, db, uid) {
  if (!isPushEnabledLocally()) return;
  const cap = await getPushCapability();
  if (!cap.supported) return;
  try {
    const registration = await navigator.serviceWorker.register("./sw.js", { scope: "./" });
    await navigator.serviceWorker.ready;
    const messaging = await getMessagingSafe(app);
    const token = await getToken(messaging, {
      vapidKey: VAPID_KEY,
      serviceWorkerRegistration: registration
    });
    if (!token) return;
    const tokenId = await hashToken(token);
    await setDoc(doc(db, "players", uid, "pushTokens", tokenId), {
      token,
      platform: cap.platform,
      userAgent: (navigator.userAgent || "").slice(0, 180),
      updatedAt: serverTimestamp()
    });
    localStorage.setItem(KEY_TOKEN_ID, tokenId);
  } catch (err) {
    console.warn("syncExistingPushToken:", err);
  }
}

export async function disableBrowserPush(app, db, uid) {
  const tokenId = localStorage.getItem(KEY_TOKEN_ID);
  if (uid && tokenId) {
    try {
      await deleteDoc(doc(db, "players", uid, "pushTokens", tokenId));
    } catch (err) {
      console.warn("delete token doc:", err);
    }
  }
  try {
    const cap = await getPushCapability();
    if (cap.supported) {
      const messaging = await getMessagingSafe(app);
      await deleteToken(messaging);
    }
  } catch (err) {
    console.warn("deleteToken:", err);
  }
  localStorage.removeItem(KEY_ENABLED);
  localStorage.removeItem(KEY_TOKEN_ID);
}