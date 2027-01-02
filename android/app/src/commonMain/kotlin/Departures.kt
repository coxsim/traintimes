import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

private fun date(t:Long)=ukTime(t).date.let {
    "${it.dayOfWeek.name.lowercase().replaceFirstChar { c->c.uppercase() }} ${it.dayOfMonth} ${it.month.name.lowercase().replaceFirstChar { c->c.uppercase() }}"
}

@Composable private fun Banner(route:Route,start:Long,scene:Painter,saved:Boolean,swap:()->Unit,bookmark:()->Unit){
    Surface(shape=rounded,color=mint,contentColor=ink){
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start=16.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Default.DateRange,null,Modifier.size(17.dp),pine)
                Text(date(start),Modifier.padding(start=8.dp).weight(1f),fontSize=13.sp,color=pine)
                IconButton(bookmark){Icon(if(saved)bookmarkIcon else bookmarkOutline,
                    if(saved)"Edit bookmark" else "Save",tint=pine)}
            }
            Row(Modifier.padding(start=16.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    listOfNotNull(route.from,route.to).forEachIndexed { i,s->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(if(i==0)"○" else "●",fontSize=15.sp,color=pine)
                            Text(s.name,Modifier.padding(horizontal=7.dp).weight(1f,false),fontSize=19.sp,fontWeight=FontWeight.Bold)
                            Text(s.code,fontSize=11.sp,color=pine)
                        }
                    }
                }
                if(route.to!=null)IconButton(swap){Icon(swapIcon,"Reverse direction",tint=pine)}
            }
            Image(scene,null,Modifier.fillMaxWidth().heightIn(max=125.dp),contentScale=ContentScale.FillWidth,alignment=Alignment.BottomEnd)
        }
    }
}
@Composable fun Options(names:List<String>,index:Int,choose:(Int)->Unit){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        names.forEachIndexed { i,label->
            val selected=i==index
            Surface(selected=selected,onClick={choose(i)},modifier=Modifier.weight(if(names.size==3 && label=="Now") .65f else 1f),
                color=if(selected)colors.primary else colors.surface,shape=RoundedCornerShape(12.dp),
                border=BorderStroke(1.dp,if(selected)colors.primary else colors.outlineVariant)){
                Box(Modifier.heightIn(min=46.dp).padding(horizontal=2.dp),contentAlignment=Alignment.Center){
                    Text(label,fontSize=12.sp,fontWeight=FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable fun Departures(client:CommuteClient,scene:Painter,demo:Boolean,active:Boolean,now:Long,p:Prefs,
                           selection:Selection,select:(Selection)->Unit,onBookmark:(Route)->Unit,denied:()->Unit){
    val route=selection.route(p,now)
    val path=selection.path(p,now)
    val tomorrow=selection.period!=Period.NOW
    var board by remember(path){mutableStateOf<Board?>(null)}
    var issue by remember(path){mutableStateOf(false)}
    var refreshing by remember(path){mutableStateOf(false)}
    var reload by remember(path){mutableStateOf(0)}
    var expanded by remember(path){mutableStateOf("")}
    val previous=remember(path){mutableStateMapOf<String,String>()}
    LaunchedEffect(path,active,reload){
        var pause=REFRESH
        while(active){
            refreshing=true
            try {
                val next=client.board(path)
                val prior=board?.journeys.orEmpty().associateBy { it.id }
                next.journeys.forEach { j->
                    val old=prior[j.id]?.first?.from?.platform
                    val actual=j.first.from.platform
                    if(old!=null && actual!=null && old!=actual)previous[j.id]=old
                }
                board=next
                issue=false
                pause=if(tomorrow) TIMETABLE_REFRESH else REFRESH
            }catch(e:CancellationException){throw e}
            catch(_:AccessDenied){denied();return@LaunchedEffect}
            catch(_:Exception){issue=true;board=board?.offline(nowMs())}
            finally{refreshing=false}
            delay(pause)
            if(issue || board?.stamp?.failed!=null)pause=(pause*2).coerceAtMost(5*MIN)
        }
    }
    val data=board?.takeUnless { it.stamp.expired(now) || it.end<=now }
    val start=selection.start(p,now)
    val stale=data?.stamp?.stale(now)==true
    val rows=data?.journeys.orEmpty().filter { it.first.dep>=now && it.legs.none { l->l.stamp.expired(now) } }
    val state=rememberLazyListState()
    LaunchedEffect(path){state.scrollToItem(0)}
    LazyColumn(Modifier.fillMaxSize(),state=state,contentPadding=PaddingValues(bottom=24.dp)){
        item {
            Banner(route,start,scene,p.bookmarks.any { it.from.code==route.from.code && it.to?.code==route.to?.code },
                {route.to?.let {select(selection.copy(manual=Route(it,route.from),offset=0))}},{onBookmark(route)})
            Spacer(Modifier.height(12.dp))
            if(setOf(route.from.code,route.to?.code)==setOf(p.home.code,p.work.code)){
                Options(listOf("Now","Tomorrow AM","Tomorrow PM"),selection.period.ordinal){
                    select(Selection(Period.entries[it],direct=selection.direct))
                }
            }
            Row(Modifier.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                Text("Departures",Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
                Text(when {
                    refreshing->"Updating…"
                    data==null->"Unavailable"
                    stale->"Cached"
                    tomorrow->"Timetable"
                    else->"Updated ${clockTime(data.stamp.at)}"
                },fontSize=12.sp,color=if(stale)colors.error else colors.onSurfaceVariant)
                IconButton({reload++},enabled=!refreshing){Icon(Icons.Default.Refresh,"Refresh departures",tint=colors.primary)}
            }
            if(route.to!=null && p.via.code !in setOf(route.from.code,route.to?.code)){
                Options(listOf("Direct","Via ${p.via.name}"),if(selection.direct)0 else 1){
                    select(selection.copy(direct=it==0))
                }
            }
            if(selection.offset>0)TextButton({select(selection.copy(offset=selection.offset-1))}){
                Text("↑ Earlier trains    ${clockTime(start)} – ${clockTime(start+120*MIN)}")
            }
            if(stale && data!=null){
                val mins=((now-data.stamp.at)/MIN).coerceAtLeast(0)
                val color=when(data.stamp.severity(now)){
                    1->colors.surfaceVariant
                    2->Color(0xFFFFE6AC)
                    else->colors.errorContainer
                }
                Text("Cached ${if(mins<1)"just now" else "$mins min ago"} · Times and platforms may change.",
                    Modifier.padding(top=8.dp).fillMaxWidth().background(color,rounded).padding(12.dp),
                    color=if(mins in 5..29)ink else contentColorFor(color),fontSize=13.sp)
            }
            if(data?.partial==true)Text("Partial results · Some trains may be missing",Modifier.padding(top=8.dp),color=colors.onSurfaceVariant,fontSize=12.sp)
            Spacer(Modifier.height(12.dp))
            if(data==null && refreshing)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(rows.isEmpty() && !refreshing)Text(if(data==null)"No recent data available. Tap refresh to retry." else "No departures in this window.",Modifier.padding(vertical=20.dp))
            if(rows.isNotEmpty())Row(Modifier.fillMaxWidth().background(colors.surfaceVariant,RoundedCornerShape(topStart=14.dp,topEnd=14.dp)).padding(10.dp)){
                listOf("Departs","Arrives","Plat.","Status").forEachIndexed { i,name->
                    Text(name,Modifier.weight(listOf(1f,1f,.82f,1.38f)[i]),fontSize=12.sp)
                }
            }
        }
        items(rows){ j->
            val isOpen=expanded==j.id
            ServiceRow(j,now,isOpen,previous[j.id]){expanded=if(isOpen)"" else j.id}
            if(isOpen)key(j.id){
                j.legs.forEach { leg->CallList(client,leg,active,demo,tomorrow,now,denied) }
            }
            HorizontalDivider(color=colors.outlineVariant)
        }
        item{
            if(selection.offset<10 && (!tomorrow || ukTime(start+120*MIN).date==ukTime(start).date))
                TextButton({select(selection.copy(offset=selection.offset+1))},Modifier.fillMaxWidth()){Text("Later trains ↓")}
            Text(if(demo)"Illustrative departures · Demo mode" else "Realtime Trains · UK local time",
                Modifier.padding(vertical=10.dp),fontSize=12.sp,color=colors.onSurfaceVariant)
        }
    }
}

@Composable private fun Time(value:Long?,estimate:Long?,cancelled:Boolean){
    val changed=estimate!=null && value!=null && estimate/MIN!=value/MIN && !cancelled
    Text((if(changed)estimate else value)?.let(::clockTime) ?: "—",fontSize=18.sp,fontWeight=FontWeight.Bold,
        textDecoration=if(cancelled)TextDecoration.LineThrough else null)
    if(changed)Text(clockTime(value!!),fontSize=12.sp,textDecoration=TextDecoration.LineThrough)
}

@Composable private fun ServiceRow(j:Journey,now:Long,opened:Boolean,old:String?,expand:()->Unit){
    val a=j.first.from
    val b=j.last.to
    val stale=j.legs.any { it.stamp.stale(now) }
    val cancel=j.first.cancelled
    val delay=maxOf(j.first.dep-a.departure!!,(b.eta ?: 0)-(b.arrival ?: 0))/MIN
    val label=when {
        cancel->"Cancelled"
        j.risk->"At risk"
        stale->"Cached"
        delay>0->"+$delay min"
        a.etd==null->"Scheduled"
        else->"On time"
    }
    val changed=old ?: a.planned?.takeIf { a.platform!=null && a.platform!=it }
    Column(Modifier.fillMaxWidth().background(colors.surface).clickable(onClick=expand).padding(horizontal=10.dp,vertical=13.dp)){
        Row{
            Column(Modifier.weight(1f)){
                Time(a.departure,a.etd,cancel)
                if(b.arrival!=null)Text("${(j.last.arr-j.first.dep)/MIN} min",fontSize=11.sp,color=colors.onSurfaceVariant)
            }
            Column(Modifier.weight(1f)){Time(b.arrival,b.eta,cancel)}
            Column(Modifier.weight(.82f)){
                Text(a.platform ?: a.planned ?: "—",Modifier.background(colors.surfaceVariant,RoundedCornerShape(6.dp)).padding(7.dp,2.dp),fontWeight=FontWeight.Bold)
                if(changed!=null)Text("Was $changed",fontSize=11.sp,color=colors.error)
                else if(a.platform==null && a.planned!=null)Text("Planned",fontSize=11.sp)
            }
            Row(Modifier.weight(1.38f),verticalAlignment=Alignment.CenterVertically){
                Text(label,Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=12.sp,
                    color=if(cancel || j.risk || delay>0 || stale) colors.error else colors.primary)
                Icon(if(opened) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,"Calling points",Modifier.size(16.dp))
            }
        }
        if(stale)Text("Last known times and platform",fontSize=12.sp,color=colors.error)
        if(j.legs.size>1)Text("Change at ${j.first.to.station.name}",fontSize=12.sp)
        if(b.arrival==null)Text(b.station.name,fontSize=12.sp)
    }
}

@Composable private fun CallList(client:CommuteClient,leg:Leg,active:Boolean,demo:Boolean,tomorrow:Boolean,now:Long,denied:()->Unit){
    var detail by remember(leg.id){mutableStateOf<Leg?>(null)}
    var failed by remember(leg.id){mutableStateOf(false)}
    LaunchedEffect(leg.id,active,leg.stamp.at){
        if(active && !demo)try{detail=client.detail(leg.id);failed=false}
        catch(e:CancellationException){throw e}
        catch(_:AccessDenied){denied()}
        catch(_:Exception){failed=true}
    }
    val current=detail?.takeUnless { it.stamp.expired(now) }
    val calls=current?.calls ?: leg.calls
    val first=calls.indexOfFirst { it.station.code==leg.from.station.code }
    val last=calls.indexOfLast { it.station.code==leg.to.station.code }
    val section=if(first>=0 && last>first)calls.subList(first,last+1) else leg.calls
    Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text(leg.operator,fontWeight=FontWeight.Bold)
        if(leg.reason.isNotBlank())Text(leg.reason)
        if(failed || current?.stamp?.stale(now)==true || leg.stamp.stale(now))Text("Live calling points unavailable · Last known details",color=colors.error,fontSize=12.sp)
        section.forEach { raw->
            val c=if(tomorrow)raw.scheduled() else raw
            Row {
                Text((c.etd ?: c.eta ?: c.departure ?: c.arrival)?.let(::clockTime) ?: "—")
                Text(c.station.name,Modifier.padding(horizontal=10.dp).weight(1f))
                Text(if(c.cancelled)"Cancelled" else c.platform?.let{"Plat. $it"} ?: c.planned?.let{"Planned $it"}.orEmpty())
            }
        }
    }
}
