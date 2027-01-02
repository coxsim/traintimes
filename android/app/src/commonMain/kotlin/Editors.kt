import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp

@Composable private fun StationPicker(label:String,value:Station?,stations:List<Station>,
                                      optional:Boolean=false,choose:(Station?)->Unit){
    var open by remember { mutableStateOf(false) }
    OutlinedButton({open=true},Modifier.fillMaxWidth(),shape=rounded){
        Column(Modifier.weight(1f)){
            Text(label,style=MaterialTheme.typography.labelSmall)
            Text(value?.name ?: "All departures",color=colors.onSurface)
        }
        Icon(Icons.Default.ArrowDropDown,null)
    }
    if(open){
        var query by remember { mutableStateOf("") }
        val matches=remember(query,stations){
            (stations+listOf(did,pad,rdg)).distinctBy { it.code }.filter {
                it.name.contains(query.trim(),true) || it.code.contains(query.trim(),true)
            }.sortedByDescending { it.code.equals(query.trim(),true) }
        }
        AlertDialog(onDismissRequest={open=false},title={Text(label)},text={
            Column{
                OutlinedTextField(query,{query=it},label={Text("Station name or code")},singleLine=true)
                if(optional)TextButton({choose(null);open=false}){Text("All departures")}
                if(matches.isEmpty())Text("No matching stations")
                LazyColumn(Modifier.heightIn(max=320.dp)){
                    items(matches){s->
                        Text("${s.name} · ${s.code}",Modifier.fillMaxWidth().clickable {
                            choose(s);open=false
                        }.padding(vertical=15.dp))
                    }
                }
            }
        },confirmButton={TextButton({open=false}){Text("Close")}})
    }
}

@Composable fun SavedList(p:Prefs,onOpen:(Route)->Unit,onEdit:(Int,Route)->Unit,onChange:(List<Route>)->Unit){
    val routes=p.bookmarks
    var remove by remember { mutableStateOf<Route?>(null) }
    LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){
        item{
            Button({onEdit(-1,Route(p.home))},Modifier.fillMaxWidth(),enabled=routes.size<100){
                Text("Add route or station")
            }
            if(routes.isEmpty())Text("Save a regular journey or a station for all departures.",Modifier.padding(vertical=16.dp))
        }
        itemsIndexed(routes){i,r->
            Surface(shape=rounded){
                Column{
                    Row(Modifier.fillMaxWidth().clickable { onOpen(r) }.padding(16.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(r.label.ifBlank { r.from.name },style=MaterialTheme.typography.titleMedium)
                            Text((if(r.label.isBlank())"" else r.from.name+" · ")+(r.to?.let{"To ${it.name}"} ?: "All departures"))
                        }
                        Icon(Icons.Default.ArrowForward,"Open")
                    }
                    Row{
                        IconButton({onEdit(i,r)}){Icon(Icons.Default.Edit,"Edit")}
                        IconButton({remove=r}){Icon(Icons.Default.Delete,"Remove")}
                        Spacer(Modifier.weight(1f))
                        for(delta in listOf(-1,1)){
                            IconButton({onChange(routes.toMutableList().apply { add(i+delta,removeAt(i)) })},
                                enabled=i+delta in routes.indices){
                                if(delta<0)Icon(Icons.Default.KeyboardArrowUp,"Move up")
                                else Icon(Icons.Default.KeyboardArrowDown,"Move down")
                            }
                        }
                    }
                }
            }
        }
    }
    remove?.let { r->
        AlertDialog(onDismissRequest={remove=null},title={Text("Remove bookmark?")},
            text={Text(r.label.ifBlank {r.from.name})},
            confirmButton={TextButton({onChange(routes-r);remove=null}){Text("Remove")}},
            dismissButton={TextButton({remove=null}){Text("Cancel")}})
    }
}

@Composable fun BookmarkEditor(initial:Route,stations:List<Station>,bookmarks:List<Route>,index:Int,
                               close:()->Unit,saving:Boolean,save:(Route)->Unit){
    var r by remember(initial){mutableStateOf(initial)}
    val duplicate=bookmarks.withIndex().any { (i,b)->i!=index && b.from.code==r.from.code && b.to?.code==r.to?.code }
    val issue=when{
        duplicate->"Already saved"
        r.from.code==r.to?.code->"Choose different stations"
        index<0 && bookmarks.size>=100->"Remove a bookmark to add another"
        else->""
    }
    AlertDialog(onDismissRequest=close,title={Text(if(index<0)"Add bookmark" else "Edit bookmark")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState())){
                StationPicker("From",r.from,stations){r=r.copy(from=requireNotNull(it))}
                StationPicker("To",r.to,stations,true){r=r.copy(to=it)}
                OutlinedTextField(r.label,{r=r.copy(label=it.take(60))},label={Text("Label (optional)")},singleLine=true)
                if(issue.isNotEmpty())Text(issue,color=colors.error)
            }
        },confirmButton={TextButton({save(r)},enabled=!saving && issue.isEmpty()){Text("Save")}},
        dismissButton={TextButton(close){Text("Cancel")}})
}

@Composable fun Settings(p:Prefs,stations:List<Station>,email:String?,logout:(()->Unit)?,save:(Prefs)->Unit){
    var draft by remember(p){mutableStateOf(p)}
    var minimum by remember(p){mutableStateOf(p.minimum.toString())}
    val value=draft.copy(minimum=minimum.toIntOrNull() ?: 0)
    Column(Modifier.verticalScroll(rememberScrollState()).imePadding(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("My commute",style=MaterialTheme.typography.titleLarge)
        StationPicker("Home",draft.home,stations){draft=draft.copy(home=requireNotNull(it))}
        StationPicker("Work",draft.work,stations){draft=draft.copy(work=requireNotNull(it))}
        Text("Switch direction at (24-hour clock)")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(draft.start,{draft=draft.copy(start=it.take(5))},Modifier.weight(1f),label={Text("To work")},singleLine=true)
            OutlinedTextField(draft.back,{draft=draft.copy(back=it.take(5))},Modifier.weight(1f),label={Text("To home")},singleLine=true)
        }
        Text("Tomorrow’s departures from")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(draft.morning,{draft=draft.copy(morning=it.take(5))},Modifier.weight(1f),label={Text("AM")},singleLine=true)
            OutlinedTextField(draft.evening,{draft=draft.copy(evening=it.take(5))},Modifier.weight(1f),label={Text("PM")},singleLine=true)
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Direct only by default",Modifier.weight(1f))
            Switch(draft.direct,{draft=draft.copy(direct=it)})
        }
        StationPicker("Change at",draft.via,stations){draft=draft.copy(via=requireNotNull(it))}
        OutlinedTextField(minimum,{minimum=it.filter(Char::isDigit).take(3)},Modifier.fillMaxWidth(),
            label={Text("Minimum change (1–120 minutes)")},singleLine=true)
        Text("Appearance")
        val modes=listOf("Auto","Light","Dark")
        Options(modes,modes.indexOf(draft.theme)){draft=draft.copy(theme=modes[it])}
        if(!value.valid())Text("Check stations, minutes and AM/PM times (HH:mm).",color=colors.error)
        Button({save(value)},Modifier.fillMaxWidth(),enabled=value.valid()){Text("Save settings")}
        HorizontalDivider()
        Text(email ?: "Demo · Sample trains only. Changes stay on this device.")
        if(logout!=null)TextButton(logout){Text(if(email==null)"Exit demo" else "Sign out")}
        Spacer(Modifier.height(20.dp))
    }
}
