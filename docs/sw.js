// App shell is cached for offline use; the CSV and photos are network-first with cache fallback.
const CACHE = 'bdb-v1';
const SHELL = ['./', 'index.html', 'styles.css', 'app.js', 'manifest.webmanifest', 'icon.svg', 'icon-192.png', 'icon-512.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k))))
    .then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  const sameOrigin = url.origin === location.origin;
  const isShell = sameOrigin && SHELL.some(p => url.pathname.endsWith('/' + p.replace('./', '')));
  if (isShell) {
    // stale-while-revalidate
    e.respondWith(caches.open(CACHE).then(async c => {
      const hit = await c.match(req);
      const net = fetch(req).then(r => { if (r.ok) c.put(req, r.clone()); return r; }).catch(() => hit);
      return hit || net;
    }));
    return;
  }
  // network-first for data, photos, everything else (cache key ignores the ?t= cache buster)
  const key = new Request(url.origin + url.pathname);
  e.respondWith(fetch(req).then(r => {
    if (r.ok || r.type === 'opaque') caches.open(CACHE).then(c => c.put(key, r.clone()));
    return r;
  }).catch(() => caches.match(key)));
});
