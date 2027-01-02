val icons=mapOf(
"sun" to "M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5",
"moon" to "M21 14A9 9 0 1 1 10 3a9 9 0 0 0 11 11Z",
"train" to "M5 16V6Q5 3 12 3T19 6V16Q19 19 16 19H8Q5 19 5 16ZM5 11H19M8 15h1m6 0h1M9 19l-3 3m9-3 3 3M12 4v7",
"bookmark" to "M6 4Q6 3 8 3H16Q18 3 18 5V21L12 17L6 21Z",
"settings" to "M10 3h4l.6 2.3 2 .9L19 5.4l2 3.5-1.8 1.8v2.6l1.8 1.8-2 3.5-2.4-.8-2 .9L14 21h-4l-.6-2.3-2-.9-2.4.8-2-3.5 1.8-1.8v-2.6L3 8.9l2-3.5 2.4.8 2-.9ZM15.2 12a3.2 3.2 0 1 0-6.4 0a3.2 3.2 0 1 0 6.4 0",
"swap" to "M7 20V4L3 8m4-4 4 4m6-4v16l-4-4m4 4 4-4",
"refresh" to "M20 10a8.1 8.1 0 1 0-.6 6M20 4v6h-6",
"down" to "m6 9 6 6 6-6","up" to "m6 15 6-6 6 6","close" to "m6 6 12 12M6 18 18 6",
"plus" to "M5 12h14M12 5v14","calendar" to "M4 5h16v16H4ZM8 3v4m8-4v4M4 10h16",
"arrow" to "M4 12h16m-6-6 6 6-6 6",
"check" to "m5 12 4 4L19 6","clock" to "M21 12a9 9 0 1 0-18 0 9 9 0 1 0 18 0M12 7v5l3 2",
"edit" to "M4 20l1-5L17 3l4 4L9 19ZM14 6l4 4",
"remove" to "M4 6h16M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7m4-7v7")
fun icon(name:String)="""<svg class="i $name" aria-hidden="true" viewBox="0 0 24 24"><path d="${icons[name]}"/></svg>"""
fun button(cmd:String,text:String,image:String="",cls:String="",title:String=text)="""<button data-act="$cmd" class="$cls" title="$title" aria-label="$title">${if(image=="")"" else icon(image)}$text</button>"""
fun tool(cmd:String,image:String,title:String,cls:String="")=button(cmd,"",image,"tool $cls",title)
fun age(stamp:Stamp):String {
    val m=(now()-stamp.at)/MIN
    return when { m<1->"just now";m<60->"$m min ago";else->"${m/60}h ${m%60}m ago" }
}
fun Station.heading()="""<div class="station"><span>${name.safe()}</span><small>$code</small></div>"""
fun periodSwitches():String {
    fun option(value:Period,label:String,symbol:String)=
        """<button data-act="period:$value" aria-pressed="${period==value}">${icon(symbol)}$label</button>"""
    return """<div class="quick" role="group" aria-label="Commute time">
        ${option(Period.NOW,"Now","clock")}
        ${option(Period.AM,"Tomorrow AM","sun")}
        ${option(Period.PM,"Tomorrow PM","moon")}
    </div>"""
}

fun render(){
    if(win.denied==true)return
    val r=route
    val data=board
    val saved=prefs.bookmarks.indexOfFirst { it.from.code==r.from.code && it.to?.code==r.to?.code }
    val stamp=data?.stamp
    val level=stamp?.severity(now()) ?: 0
    val directOnly=r.to==null || prefs.via.code in listOf(r.from.code,r.to?.code)
    val start=if(timetable) data?.start ?: kotlin.js.Date.parse(tomorrow()+"T12:00:00Z").toLong()
        else now()+offset*120*MIN
    val commute=setOf(r.from.code,r.to?.code)==setOf(prefs.home.code,prefs.work.code)
    val focused=doc.activeElement?.dataset?.act as? String
    doc.documentElement.dataset.theme=if(prefs.theme=="Auto" && win.matchMedia("(prefers-color-scheme: dark)").matches==true) "Dark" else prefs.theme
    el("app").innerHTML="""
    <header><div class="wrap bar">
      <button class="brand" data-act="home"><img src="/icon.svg" alt="">Commute</button>
      <nav>${button("home","Commute","train","active")}${button("saved","Saved","bookmark")}${button("settings","Settings","settings")}</nav>
      <div class="mode">${if(demo)"Demo data" else "Signed in"}</div>
    </div></header>
    <div class="wrap content">
     <section class="hero">
      <div class="date">${icon("calendar")} ${day(start)}</div>
      <div class="journey">
       <div class="endpoints ${if(r.to==null)"single" else ""}">${r.from.heading()}${r.to?.heading().orEmpty()}</div>
       ${if(r.to!=null)tool("swap","swap","Reverse direction","swapbtn") else ""}
      </div>
      ${if(saved<0)tool("bookmark","bookmark","Save route or station","star") else tool("edit:$saved","bookmark","Edit bookmark","star filled")}
     </section>
     ${if(commute) periodSwitches() else ""}
     <section class="controls">
      <h1>Departures</h1>
      ${if(directOnly)"" else """<div class="toggle">${button("direct","Direct",cls=if(direct)"selected" else "")}${button("via","Via ${prefs.via.name.safe()}",cls=if(!direct)"selected" else "")}</div>"""}
      <div class="update ${if(level>0)"stale" else ""}">${when{
        busy->"Updating…"
        stamp==null->"Unavailable"
        level>0->"Cached · ${age(stamp)}"
        timetable->"""${icon("calendar")} Timetable"""
        else->"""<i></i> Updated ${hm(stamp.at)}"""
      }}${if(timetable && !busy && level==0 && data!=null) "" else tool("refresh","refresh","Refresh departures",if(busy)"spin" else "")}</div>
     </section>
     ${if(offset>0 && (!timetable || data!=null))"""<div class="range">${button("earlier","Earlier trains","up")} ${hm(start)} – ${hm(start+120*MIN)}</div>""" else ""}
     <section id="board">${when{
        data==null && busy->"""<div class="empty">Checking departures…</div>"""
        data==null || level==4->"""<div class="empty">No recent data available. ${button("refresh","Retry","refresh")}</div>"""
        else->boardView(data,level,start)
     }}</section>
     <footer>${if(demo)"Illustrative services · Demo mode" else "Data from Realtime Trains"} · UK local time</footer>
    </div>"""
    if(focused!=null)doc.querySelector("[data-act='$focused']")?.focus(js("({preventScroll:true})"))
}
fun boardView(data:Board,level:Int,start:Long):String=buildString {
    if(level>0)append("""<div role="alert" class="notice ${if(level==3)"red" else ""}">${if(timetable)"Timetable update unavailable" else "Live updates unavailable"} · Last data ${hm(data.stamp.at)} (${age(data.stamp)}). Times and platforms may change. ${button("refresh","Retry")}</div>""")
    if(data.partial)append("""<div class="notice">Partial results · Some services may be missing.</div>""")
    append("""<div class="table"><div class="grid head"><span>Departure</span><span>Arrival</span><span>Platform</span><span>Status</span></div>""")
    var count=0
    data.journeys.forEachIndexed { i,j->
        if(j.first.dep>=start && j.first.dep<start+120*MIN && j.legs.none { it.stamp.expired(now()) }){
            append(row(i,j));count++
        }
    }
    if(count==0)append("""<div class="empty">No ${if(level>0)"cached" else "upcoming"} departures in this window.</div>""")
    if(offset<10 && (!timetable || day(start)==day(start+120*MIN)))append(button("later","Later trains","down","later"))
    append("</div>")
}
fun times(t:Long?,estimate:Long?,cancel:Boolean):String {
    if(t==null)return "—"
    val revised=estimate!=null && estimate/MIN!=t/MIN && !cancel
    return """<span class="time ${if(cancel)"cancel" else ""}">${if(revised)"<s>${hm(t)}</s>" else ""}${hm(if(revised)estimate!! else t)}</span>"""
}
fun row(i:Int,j:Journey):String {
    val first=j.first
    val a=first.from
    val b=j.last.to
    val stamp=j.legs.map { it.stamp }.filter { it.stale(now()) }.minByOrNull { it.at }
    val stale=stamp!=null
    val delay=maxOf(first.dep-a.departure!!,(b.eta ?: 0)-(b.arrival ?: 0))/MIN
    val platform=a.platform ?: a.planned
    val changed=changes[j.id] ?: a.planned?.takeIf { a.platform!=null && it!=a.platform }
    val duration=b.arrival?.let { (j.last.arr-first.dep)/MIN }
    val length=if(duration==null || duration<0)"" else if(duration>=60)"${duration/60}h ${duration%60}m" else "$duration min"
    val expanded=open==j.id
    val (color,label)=when {
        first.cancelled->"red" to "Cancelled"
        j.risk->"amber" to "At risk"
        delay>0->"amber" to "+$delay min"
        stale->"amber" to "Cached"
        timetable || a.etd==null->"neutral" to "Scheduled"
        else->"green" to "On time"
    }
    val sub=when{
        stale && timetable->"Saved · ${age(stamp!!)}"
        stale->"Last known estimate · ${age(stamp!!)}"
        route.to==null->b.station.name.safe()
        j.legs.size>1->"Change at ${first.to.station.name.safe()}"
        else->""
    }
    return """<article>
    <button data-act="expand:$i" class="grid service" aria-expanded="$expanded">
      <span class="departure">${times(a.departure,a.etd,first.cancelled)}<span class="track">$length</span></span>
      <span>${times(b.arrival,b.eta,first.cancelled)}</span>
      <span class="platform"><b>${platform?.safe() ?: "—"}</b>${when {
        platform==null->""
        stale->"<small>Last known</small>"
        changed!=null->"<small>Was ${changed.safe()}</small>"
        a.platform==null->"<small>Planned</small>"
        else->""
      }}</span>
      <span><span class="pill $color"><i></i>$label</span>${if(sub!="")"<small>$sub</small>" else ""}</span>
      ${icon(if(expanded)"up" else "down")}
    </button>
    ${if(expanded)expanded(j) else ""}</article>"""
}
fun expanded(j:Journey)=j.legs.joinToString(""){ leg->
    val extra=extras[leg.id]?.takeUnless { it.stamp.expired(now()) }
    val all=if(timetable) extra?.calls?.map { it.scheduled() } ?: leg.calls else extra?.calls ?: leg.calls
    val start=all.indexOfFirst { it.station.code==leg.from.station.code }
    val end=all.indexOfLast { it.station.code==leg.to.station.code }
    val calls=if(start>=0 && end>start)all.subList(start,end+1) else leg.calls
    val warning=when {
        timetable && (leg.stamp.stale(now()) || extra?.stamp?.stale(now())==true)->"Cached timetable"
        leg.stamp.stale(now()) || extra?.stamp?.stale(now())==true->"Last known estimates and platforms"
        j.risk->"Connection at risk"
        else->""
    }
    """<div class="detail"><strong>${leg.operator.safe()}</strong> ${leg.reason.safe()} $warning
    ${calls.joinToString(""){ c->
        val t=c.etd ?: c.eta ?: c.departure ?: c.arrival
        """<div>${t?.let {hm(it)} ?: "—"} &nbsp; ${c.station.name.safe()} ${if(c.cancelled)" · Cancelled" else ""}
        <span>${c.platform?.let {"Platform ${it.safe()}"} ?: c.planned?.let {"Planned ${it.safe()}"}.orEmpty()}</span></div>"""
    }}</div>"""
}
