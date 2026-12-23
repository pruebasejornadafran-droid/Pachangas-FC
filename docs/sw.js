importScripts("https://www.gstatic.com/firebasejs/10.12.2/firebase-app-compat.js");
importScripts("https://www.gstatic.com/firebasejs/10.12.2/firebase-messaging-compat.js");

const CACHE_NAME = "pachangas-fc-pwa-v10";
const STATIC_ASSETS = [
  "./",
  "./index.html",
  "./styles.css",
  "./app.js",
  "./push-notifications.js",
  "./team-generator.js",
  "./firebase-config.js",
  "./manifest.webmanifest",
  "./icons/icon-192.png",
  "./icons/icon-512.png",
  "./icons/apple-touch-icon.png",
  "./assets/img_pitch_banner.jpg",
  "./schedule.js"
];

// Pega aquí los mismos datos públicos que en docs/firebase-config.js
const pfcFirebaseConfig = {
  apiKey: "PEGA_TU_API_KEY",
  authDomain: "pachangas-fc.firebaseapp.com",
  projectId: "pachangas-fc",
  storageBucket: "pachangas-fc.firebasestorage.app",
  messagingSenderId: "PEGA_TU_MESSAGING_SENDER_ID",
  appId: "PEGA_TU_APP_ID"
};

if (pfcFirebaseConfig.apiKey && !pfcFirebaseConfig.apiKey.startsWith("PEGA_")) {
  try {
    firebase.initializeApp(pfcFirebaseConfig);
    const messaging = firebase.messaging();
    messaging.onBackgroundMessage((payload) => {
      // Si el envío ya trae objeto `notification`, el navegador lo muestra solo (evita duplicados)
      if (payload && payload.notification) return;
      const data = (payload && payload.data) || {};
      if (data.title) {
        self.registration.showNotification(data.title, {
          body: data.body || "",
          icon: "./icons/icon-192.png",
          badge: "./icons/icon-192.png",
          data: { url: data.url || "./" }
        });
      }
    });
  } catch (err) {
    console.warn("FCM init warning:", err);
  }
}

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(STATIC_ASSETS)).catch(() => {})
  );
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    )
  );
  self.clients.claim();
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;

  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;

  event.respondWith(
    fetch(req)
      .then((res) => {
        if (res && res.ok && res.type === "basic") {
          const clone = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(req, clone));
        }
        return res;
      })
      .catch(() => caches.match(req).then((cached) => cached || caches.match("./index.html")))
  );
});