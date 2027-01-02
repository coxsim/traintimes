import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import kotlin.js.*

val win:dynamic=js("window")
val doc:dynamic=js("document")
val bridge:dynamic=win.bridge
val demo:Boolean=bridge.demo
val scope=MainScope()
val codec=Json { ignoreUnknownKeys=true;encodeDefaults=true }
fun el(id:String):dynamic=doc.getElementById(id)
fun now()=Date.now().toLong()
fun hm(at:Long=now()):String=bridge.clock(at.toDouble())
fun day(at:Long=now()):String=bridge.day(at.toDouble())
fun toast(s:String){bridge.notify(s)}
fun String.safe()=replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;")
suspend inline fun <reified T> request(path:String,body:String=""):T? {
    val response=bridge.request("/api/$path",body).unsafeCast<Promise<String>>().await()
    return if(response.isBlank()) null else codec.decodeFromString<T>(response)
}
var prefs=Prefs()
var directory=Directory(listOf(did,pad,rdg),Stamp(0))
var manual:Route?=null
var period=Period.NOW
val timetable get()=period!=Period.NOW
val route get()=manual ?: prefs.route(hm(),period)
fun tomorrow():String=bridge.tomorrow()
fun planTime()=if(period==Period.AM) prefs.morning else prefs.evening
var direct=true
var offset=0
var open=""
val boardState=MutableStateFlow<Board?>(null)
val board get()=boardState.value
var busy=false
var next=0L
var retry=REFRESH
var active=""
var error=false
var generation=0
val extras=mutableMapOf<String,Leg>()
val changes=mutableMapOf<String,String>()
fun url():String {
    val r=route
    val via=if(direct || prefs.via.code in listOf(r.from.code,r.to?.code)) "" else "&via=${prefs.via.code}&min=${prefs.minimum}"
    val at=if(timetable) "&at=${tomorrow()}T${planTime()}" else ""
    return (r.to?.let { "journeys?from=${r.from.code}&to=${it.code}$via" }
        ?: "departures?from=${r.from.code}")+"&offset=$offset$at"
}

fun refresh(reset:Boolean=false) {
    val path=url()
    if(reset || active!=path){
        retry=REFRESH;active=path;generation++;boardState.value=null;busy=false;open="";error=false
        changes.clear();extras.clear()
    }
    if(busy)return
    val ticket=generation
    busy=true;render()
    scope.launch {
        val result=try {request<Board>(path)}catch(e:Exception){null}
        if(ticket!=generation)return@launch
        val old=board
        error=result==null
        val current=result ?: old?.takeIf { !it.stamp.expired(now()) && it.end>now() }?.let {
            it.copy(stamp=it.stamp.copy(failed=now()),partial=true,journeys=it.journeys.map { j->
                j.copy(legs=j.legs.map { l-> l.copy(stamp=l.stamp.copy(failed=now())) })
            })
        }
        current?.journeys?.forEach { j->
            val prev=old?.journeys?.find { it.id==j.id }?.first?.from
            val plat=prev?.platform ?: prev?.planned
            if(plat!=null && j.first.from.platform!=null && plat!=j.first.from.platform)changes[j.id]=plat
        }
        boardState.value=current
        busy=false
        val failed=current==null || current.stamp.failed!=null
        next=now()+if(failed) retry else if(timetable) TIMETABLE_REFRESH else REFRESH
        retry=if(failed) minOf(300000L,retry*2) else REFRESH
        render()
        if(open!="")details(open)
    }
}
fun details(id:String){
    if(demo)return
    val legs=board?.journeys?.find { it.id==id }?.legs ?: return
    scope.launch {
        for(l in legs) {
            val detail=request<Leg>("services/${l.id}") ?: continue
            if(id!=open)return@launch
            extras[l.id]=detail
            render()
        }
    }
}
fun choose(r:Route?){
    period=Period.NOW;manual=r;offset=0;direct=prefs.direct;el("modal").close()
    refresh(true)
}
fun save(p:Prefs,after:()->Unit){
    if(!p.valid()){toast("Check your stations, times and connection settings");return}
    scope.launch {
        if(request<Prefs>("preferences",codec.encodeToString(p))!=null){
            prefs=p;after()
        }else toast("Couldn’t save. Check your connection and try again.")
    }
}
fun action(cmd:String){
    val r=route
    val index=cmd.substringAfter(':',"").toIntOrNull() ?: 0
    when(cmd.substringBefore(':')){
        "period"->{
            period=Period.valueOf(cmd.substringAfter(':'))
            manual=null
            offset=0
            refresh(true)
        }
        "refresh"->refresh()
        "home"->choose(null)
        "swap"->r.to?.let { manual=Route(it,r.from);offset=0;refresh(true) }
        "direct","via"->{direct=cmd=="direct";refresh()}
        "later"->{offset++;refresh()}
        "earlier"->{offset--;refresh()}
        "expand"->{
            val j=board?.journeys?.getOrNull(index) ?: return
            open=if(open==j.id) "" else j.id;render();if(open!="")details(open)
        }
        "settings"->settings()
        "saved"->saved()
        "close"->el("modal").close()
        "saveprefs"->saveSettings()
        "bookmark"->edit(r)
        "new"->edit(Route(r.from))
        "edit"->edit(prefs.bookmarks[index],index)
        "pick"->choose(prefs.bookmarks[index])
        "remove","up","down"->{
            val list=prefs.bookmarks.toMutableList()
            val item=list.removeAt(index)
            if(!cmd.startsWith("remove"))list.add(index+if(cmd.startsWith("up"))-1 else 1,item)
            save(prefs.copy(bookmarks=list)){saved();render()}
        }
        "savebookmark"->saveBookmark(index-1)
        "logout"->bridge.logout()
    }
}
fun main(){
    doc.addEventListener("click",{ e:dynamic->
        val btn=e.target.closest("[data-act]")
        if(btn!=null)action(btn.dataset.act as String)
    })
    doc.addEventListener("visibilitychange",{ _:dynamic->if(doc.hidden==false)refresh() })
    win.addEventListener("online",{ _:dynamic->refresh() })
    scope.launch {
        val initial=request<Prefs>("preferences")
        if(initial==null){
            if(win.denied!=true)el("app").innerHTML="""<section class="login">Preferences unavailable. <a href="/">Retry</a></section>"""
            return@launch
        }
        prefs=initial;direct=prefs.direct
        refresh()
        scope.launch { request<Directory>("stations")?.let { directory=it;updateList() } }
        while(true){
            delay(1000)
            if(win.denied==true)break
            if(doc.hidden==false){
                if(now()>=next || url()!=active)refresh()
                else if(board!=null && !busy) {
                    val old=board!!
                    if(old.stamp.expired(now()) || old.end<=now()){refresh(true)}
                    else if(now()/1000%10==0L)render()
                }
            }
        }
    }
}
