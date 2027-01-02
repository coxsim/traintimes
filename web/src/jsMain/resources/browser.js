const app=document.querySelector('#app')
const store=new Promise(resolve=>{
  const req=indexedDB.open('commute',1)
  req.onupgradeneeded=()=>req.result.createObjectStore('boards')
  req.onsuccess=()=>resolve(req.result)
  req.onerror=()=>resolve(null)
}).catch(()=>null)
async function db(key,value){
  const conn=await store
  if(!conn)return
  return new Promise(resolve=>{
    const table=conn.transaction('boards','readwrite').objectStore('boards')
    const r=value===undefined?table.get(key):table.put(value,key)
    r.onsuccess=()=>resolve(r.result)
    r.onerror=()=>resolve()
  })
}
async function cleanup(clear=false){
  const conn=await store
  if(!conn)return
  const table=conn.transaction('boards','readwrite').objectStore('boards')
  if(clear){table.clear();return}
  const req=table.openCursor()
  req.onsuccess=()=>{
    const c=req.result
    if(c){if(c.value.stamp?.expires<=Date.now())c.delete();c.continue()}
  }
}
let user,auth,signOut,mode,uid
let timer
function notify(message){
  clearTimeout(timer)
  const toast=document.querySelector('#toast')||Object.assign(document.createElement('div'),{id:'toast',role:'status'})
  ;(document.querySelector('dialog[open]')||document.body).appendChild(toast)
  toast.textContent=message
  timer=setTimeout(()=>toast.textContent='',3500)
}
const format=opts=>new Intl.DateTimeFormat('en-GB',{timeZone:'Europe/London',...opts})
const clock=format({hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
const dates=format({weekday:'long',day:'numeric',month:'long'})
const ukDate=format({year:'numeric',month:'numeric',day:'numeric'})
function tomorrow(){
  const [day,month,year]=ukDate.format(Date.now()).split('/').map(Number)
  return new Date(Date.UTC(year,month-1,day+1)).toISOString().slice(0,10)
}
window.bridge={
  tomorrow,
  notify,clock:t=>clock.format(t),day:t=>dates.format(t),
  logout:async()=>{await cleanup(true);await signOut(auth);location.reload()},
  async request(url,body){
    const key=uid+url, pref=url==='/api/preferences'
    try{
      if(mode==='demo'&&pref){
        if(body)await db(key,JSON.parse(body))
        return JSON.stringify(await db(key)??{})
      }
      const headers={}
      if(user) headers.Authorization='Bearer '+await user.getIdToken()
      const response=await fetch(url,{method:body?'PUT':'GET',body:body||undefined,headers,signal:AbortSignal.timeout(18000)})
      if([401,403].includes(response.status)){
        await cleanup(true)
        app.innerHTML='<section class="login">This Google account does not have access.<br><button id="out">Sign out</button></section>'
        document.querySelector('#out').onclick=window.bridge.logout
        window.denied=true
        return ''
      }
      if(!response.ok) throw Error('Unavailable')
      const data=await response.json()
      await db(key,data)
      if(!pref)cleanup().catch(()=>{})
      return JSON.stringify(data)
    }catch{
      if(body)return ''
      const data=await db(key)
      if(!data)return ''
      if(pref)return JSON.stringify(data)
      const now=Date.now()
      if(data.stamp.expires<=now || data.end<=now)return ''
      for(const item of [data,...(data.journeys||[]).flatMap(j=>j.legs)]){
        item.stamp.failed=now
        item.stamp.cached=true
      }
      if(data.journeys)data.partial=true
      return JSON.stringify(data)
    }
  }
}
async function start(){
  if('serviceWorker' in navigator)navigator.serviceWorker.register('/sw.js')
  const config=await (await fetch('/config')).json()
  mode=config.mode
  window.bridge.demo=mode==='demo'
  uid='demo'
  if(mode!=='demo'){
    const {initializeApp}=await import('https://www.gstatic.com/firebasejs/11.6.1/firebase-app.js')
    const firebase=await import('https://www.gstatic.com/firebasejs/11.6.1/firebase-auth.js')
    auth=firebase.getAuth(initializeApp({...config,authDomain:config.projectId+'.firebaseapp.com'}))
    signOut=firebase.signOut
    await auth.authStateReady()
    if(!auth.currentUser){
      app.innerHTML='<section class="login"><img src="/icon.svg" width="50"><h1>Commute</h1><button id="signin">Sign in with Google</button></section>'
      await new Promise(resolve=>{
        document.querySelector('#signin').onclick=()=>firebase.signInWithPopup(auth,new firebase.GoogleAuthProvider())
          .then(resolve).catch(()=>notify('Could not sign in. Please try again.'))
      })
    }
    user=auth.currentUser
    uid=user.uid
    window.bridge.email=user.email
  }
  await import('/commute-web.mjs')
}
start().catch(e=>{console.error(e);app.innerHTML='<section class="login">Could not load Commute. <a href="/">Retry</a></section>'})
