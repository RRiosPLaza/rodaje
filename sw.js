const C='rodaje-v2',F=['./','index.html','manifest.webmanifest','icon-192.png','icon-512.png','archivo.woff2'];
self.addEventListener('install',e=>{e.waitUntil(caches.open(C).then(c=>c.addAll(F)));self.skipWaiting()});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(k=>Promise.all(k.filter(n=>n!==C).map(n=>caches.delete(n)))));self.clients.claim()});
self.addEventListener('fetch',e=>{const r=e.request;if(r.method!=='GET'||new URL(r.url).origin!==location.origin)return;
 const net=fetch(r).then(res=>{if(res.ok){const cp=res.clone();caches.open(C).then(c=>c.put(r,cp))}return res});
 if(r.mode==='navigate'){e.respondWith(net.catch(()=>caches.match('index.html')));return}
 e.respondWith(caches.match(r).then(hit=>hit||net));e.waitUntil(net.catch(()=>{}))});
