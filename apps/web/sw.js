const CACHE = "foodbuzz-prod1";
const TILES = "foodbuzz-tiles-v1";
const PRECACHE = [
  "./",
  "index.html",
  "offline.html",
  "manifest.webmanifest",
  "favicon.png",
  "src/styles.css?v=prod1",
  "src/checkout.css?v=prod1",
  "src/account.css?v=prod1",
  "src/main.js?v=prod1",
  "src/icons.js?v=prod1",
  "src/shopping.js?v=prod1",
  "src/checkout.js?v=prod1",
  "src/account.js?v=prod1",
  "src/map.js?v=prod1",
  "brand/inter.woff2",
  "brand/noto-sans-bengali.woff2",
  "brand/wordmark.webp",
  "brand/pwa-192.png",
  "brand/pwa-512.png",
];

self.addEventListener("install", event => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    await Promise.allSettled(PRECACHE.map(url => cache.add(url)));
    await self.skipWaiting();
  })());
});

self.addEventListener("activate", event => {
  event.waitUntil((async () => {
    const names = await caches.keys();
    await Promise.all(names.filter(name => ![CACHE, TILES].includes(name)).map(name => caches.delete(name)));
    await self.clients.claim();
  })());
});

async function trim(cache, limit) {
  const keys = await cache.keys();
  if (keys.length > limit) await Promise.all(keys.slice(0, keys.length - limit).map(key => cache.delete(key)));
}

self.addEventListener("fetch", event => {
  const { request } = event;
  if (request.method !== "GET") return;
  const url = new URL(request.url);

  if (request.mode === "navigate") {
    event.respondWith((async () => {
      try {
        const fresh = await fetch(request);
        const cache = await caches.open(CACHE);
        cache.put(request, fresh.clone());
        return fresh;
      } catch {
        const cache = await caches.open(CACHE);
        return (await cache.match(request)) || (await cache.match("index.html")) || cache.match("offline.html");
      }
    })());
    return;
  }

  if (url.hostname === "tile.openstreetmap.org") {
    event.respondWith((async () => {
      const cache = await caches.open(TILES);
      const hit = await cache.match(request);
      if (hit) return hit;
      const fresh = await fetch(request);
      if (fresh.ok) { cache.put(request, fresh.clone()); trim(cache, 250); }
      return fresh;
    })());
    return;
  }

  if (url.origin !== self.location.origin) return;

  if (/\.(?:js|css|woff2|png|webp|webmanifest|html)$/.test(url.pathname)) {
    event.respondWith((async () => {
      const cache = await caches.open(CACHE);
      const hit = await cache.match(request);
      const update = fetch(request).then(fresh => {
        if (fresh.ok) cache.put(request, fresh.clone());
        return fresh;
      }).catch(() => null);
      event.waitUntil(update);
      return hit || (await update) || Response.error();
    })());
  }
});
