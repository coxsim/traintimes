fun modal(title:String,body:String){
    val dialog=el("modal")
    dialog.innerHTML="""<div class="dialogtitle"><h2>$title</h2>${tool("close","close","Close")}</div>$body<datalist id="stations"></datalist>"""
    updateList()
    if(dialog.open!=true)dialog.showModal()
}
fun Station.option()="$name ($code)"
fun updateList(){
    if(el("stations")!=null)el("stations").innerHTML=directory.stations.joinToString("") { """<option value="${it.option().safe()}"></option>""" }
}
fun input(id:String,label:String,text:String,attrs:String="")="""<label>$label<input id="$id" value="${text.safe()}" $attrs></label>"""
fun stationField(id:String,label:String,s:Station?)=input(id,label,s?.option().orEmpty(),"""list="stations" placeholder="Station or code" autocomplete="off" onfocus="this.select()" """)
fun value(id:String)=(el(id).value as String).trim()
fun station(id:String):Station? {
    val s=value(id)
    val result=(directory.stations+listOf(prefs.home,prefs.work,prefs.via)).find {
        s.equals(it.option(),true) || s.equals(it.name,true) || s.equals(it.code,true)
    }
    if(result==null)toast("Choose a station from the list")
    return result
}
fun directoryWarning()=if(directory.stamp.expired(now()))"<p>Showing a limited list of stations.</p>" else if(directory.stamp.stale(now()))"<p>Cached stations · ${age(directory.stamp)}</p>" else ""
fun settings(){
    modal("Settings","""
        ${directoryWarning()}
        ${stationField("home","Home station",prefs.home)}
        ${stationField("work","Work station",prefs.work)}
        <div class="pair">${input("start","To work from",prefs.start,"type=time")}${input("back","To home from",prefs.back,"type=time")}</div>
        <div class="pair">${input("morning","Tomorrow AM from",prefs.morning,"type=time max=11:59")}${input("evening","Tomorrow PM from",prefs.evening,"type=time min=12:00")}</div>
        <label class="check"><input type="checkbox" id="direct" ${if(prefs.direct)"checked" else ""}>Direct only by default</label>
        ${stationField("via","Change at",prefs.via)}
        <div class="pair">${input("minimum","Connection (min)",prefs.minimum.toString(),"type=number min=1 max=120")}
        <label>Theme<select id="theme">${listOf("Auto","Light","Dark").joinToString(""){ "<option ${if(it==prefs.theme)"selected" else ""}>$it</option>" }}</select></label></div>
        ${button("saveprefs","Save changes",cls="primary")}
        ${if(!demo)"<p>${(bridge.email as String).safe()} ${button("logout","Sign out")}</p>" else "<p>Demo settings are saved on this device.</p>"}
    """)
}
fun saveSettings(){
    if(value("morning") !in "00:00".."11:59" || value("evening") !in "12:00".."23:59"){
        toast("Choose a morning time before noon and an evening time from noon")
        return
    }
    val p=prefs.copy(home=station("home") ?: return,work=station("work") ?: return,via=station("via") ?: return,
        minimum=value("minimum").toIntOrNull() ?: 0,start=value("start"),back=value("back"),
        morning=value("morning"),evening=value("evening"),
        direct=el("direct").checked as Boolean,theme=value("theme"))
    save(p){ choose(null);toast("Settings saved") }
}
fun saved(){
    modal("Saved","""
    ${if(prefs.bookmarks.isEmpty())"<p>Save a route or station for quick access to its departures.</p>" else ""}
    ${prefs.bookmarks.mapIndexed { i,r->
        val name=r.from.name+(r.to?.let {" → ${it.name}"} ?: "")
        """<div class="savedrow">${button("pick:$i",r.label.ifEmpty { name }.safe(),cls="pick")}
        ${if(i>0)tool("up:$i","up","Move up") else ""}${if(i<prefs.bookmarks.lastIndex)tool("down:$i","down","Move down") else ""}
        ${tool("edit:$i","edit","Edit")}${tool("remove:$i","remove","Remove")}</div>"""
    }.joinToString("")}
    ${button("new","Add route or station","plus","primary")}""")
}
fun edit(r:Route,index:Int=-1){
    modal(if(index<0)"Save route or station" else "Edit bookmark","""
        ${directoryWarning()}
        ${stationField("origin","From",r.from)}${stationField("dest","To (leave blank for all departures)",r.to)}
        ${input("label","Name (optional)",r.label,"maxlength=60")}
        ${button("savebookmark:${index+1}","Save bookmark","bookmark","primary")}
    """)
}
fun saveBookmark(index:Int){
    val r=Route(station("origin") ?: return,if(value("dest")=="")null else station("dest") ?: return,value("label"))
    val list=prefs.bookmarks.toMutableList()
    if(list.withIndex().any{ (i,item)->i!=index && item.from.code==r.from.code && item.to?.code==r.to?.code }){
        toast("Already saved");return
    }
    if(index<0)list.add(r) else list[index]=r
    save(prefs.copy(bookmarks=list)){choose(r);toast("Bookmark saved")}
}
