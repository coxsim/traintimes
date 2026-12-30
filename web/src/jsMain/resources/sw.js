const version='commute-v1'
self.addEventListener('install',e=>e.waitUntil((async()=>{
  const cache=await caches.open(version)
  await cache.addAll(['/','/style.css','/icon.svg','/browser.js','/scene.svg','/inter.woff2','/site.webmanifest','/config'])
  async function module(path){
    if(await cache.match(path))return
    const r=await fetch(path)
    await cache.put(path,r.clone())
    for(const [,name] of (await r.text()).matchAll(/from ['"]\.\/([^'"]+\.mjs)['"]/g))await module('/'+name)
  }
  await module('/commute-web.mjs')
  await self.skipWaiting()
})()))
self.addEventListener('activate',e=>e.waitUntil(self.clients.claim()))
self.addEventListener('fetch',e=>{
  const u=new URL(e.request.url)
  if(e.request.method!=='GET' || u.pathname.startsWith('/api/') ||
    (u.origin!==location.origin && !u.href.startsWith('https://www.gstatic.com/firebasejs/')))return
  e.respondWith((async()=>{
    const c=await caches.open(version)
    try{
      const r=await fetch(e.request)
      if(r.ok)await c.put(e.request,r.clone())
      return r
    }catch{return await c.match(e.request)||Response.error()}
  })())
})
