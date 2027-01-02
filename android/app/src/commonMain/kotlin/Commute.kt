import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.datetime.Clock

val pine=Color(0xFF006650)
val ink=Color(0xFF142E36)
val mint=Color(0xFFE1F2F0)
val rounded=RoundedCornerShape(18.dp)
val colors @Composable get()=MaterialTheme.colorScheme
fun nowMs()=Clock.System.now().toEpochMilliseconds()

@Composable fun Theme(mode:String,content:@Composable ()->Unit){
    val dark=mode=="Dark" || (mode=="Auto" && isSystemInDarkTheme())
    MaterialTheme(colorScheme=if(dark) darkColorScheme(primary=Color(0xFF89E2C6),
        background=Color(0xFF102024),surface=Color(0xFF192C30),primaryContainer=Color(0xFF20463E),
        onPrimaryContainer=Color(0xFFE1F2F0),onPrimary=ink)
    else lightColorScheme(primary=pine,background=Color(0xFFF6F8F8),surface=Color.White,
        onBackground=ink,onSurface=ink,primaryContainer=mint,onPrimaryContainer=pine,
        surfaceVariant=Color(0xFFEDF2F2),onSurfaceVariant=Color(0xFF51646B)),content=content)
}

@Composable fun Login(scene:Painter,busy:Boolean,issue:String,onSignIn:()->Unit,onDemo:()->Unit){
    Theme("Auto"){
        Surface(Modifier.fillMaxSize(),color=colors.background){
            Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(16.dp,Alignment.CenterVertically)){
                Icon(trainIcon,null,tint=colors.primary,modifier=Modifier.size(48.dp))
                Text("Commute",fontSize=36.sp,fontWeight=FontWeight.Bold)
                Text("Live departures for your journey to work and back.")
                Image(scene,null,Modifier.fillMaxWidth().background(mint),contentScale=ContentScale.FillWidth)
                Button(onClick=onSignIn,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){
                    Text(if(busy)"Signing in…" else "Sign in with Google")
                }
                if(issue.isNotEmpty()) Text(issue,color=colors.error)
                TextButton(onClick=onDemo,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Explore demo data")}
            }
        }
    }
}

@Composable fun Commute(client:CommuteClient,scene:Painter,email:String?,demo:Boolean,active:Boolean,
                        onLogout:((Boolean)->Unit)?){
    var saved by remember { mutableStateOf<Prefs?>(null) }
    var directory by remember { mutableStateOf<Directory?>(null) }
    var selection by remember { mutableStateOf(Selection()) }
    var page by rememberSaveable { mutableStateOf(0) }
    var failure by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var edit by remember { mutableStateOf<Pair<Int,Route>?>(null) }
    var now by remember { mutableStateOf(nowMs()) }
    val snack=remember { SnackbarHostState() }
    val scope=rememberCoroutineScope()
    fun choose(value:Selection){
        selection=value
        page=0
        edit=null
    }
    fun save(value:Prefs,after:()->Unit){
        if(saving)return
        if(!value.valid()){scope.launch { snack.showSnackbar("Check your stations and times") };return}
        saving=true
        scope.launch {
            try { saved=client.save(value);after() }
            catch(e:CancellationException){throw e}
            catch(_:AccessDenied){onLogout?.invoke(true)}
            catch(_:Exception){failure="Couldn’t save changes. Check your connection."}
            finally{saving=false}
        }
    }
    LaunchedEffect(active,reload){
        if(!active)return@LaunchedEffect
        now=nowMs()
        try{
            val pref=client.preferences()
            if(saved==null) selection=Selection(direct=pref.direct)
            saved=pref
            directory=client.stations()
        }catch(e:CancellationException){throw e}
        catch(_:AccessDenied){onLogout?.invoke(true)}
        catch(_:Exception){failure=if(saved==null)"Unable to load your profile." else "Station search unavailable."}
    }
    LaunchedEffect(active){
        while(active){now=nowMs();delay(5000)}
    }
    val p=saved ?: Prefs()
    Theme(p.theme){
        Scaffold(containerColor=colors.background,snackbarHost={SnackbarHost(snack)},
            bottomBar={
                NavigationBar(containerColor=colors.surface){
                    listOf("Commute","Saved","Settings").forEachIndexed { i,label->
                        NavigationBarItem(selected=page==i,onClick={
                            if(i==0)choose(Selection(direct=p.direct)) else page=i
                        },icon={Icon(listOf(trainIcon,bookmarkIcon,Icons.Default.Settings)[i],null)},
                        label={Text(label)})
                    }
                }
            }
        ){ pad->
            Column(Modifier.padding(pad).fillMaxSize().widthIn(max=680.dp).padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().height(58.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(trainIcon,null,Modifier.size(34.dp).background(pine,RoundedCornerShape(10.dp)).padding(5.dp),Color.White)
                    Text(listOf("Commute","Saved","Settings")[page],Modifier.padding(start=10.dp).weight(1f),fontSize=22.sp,fontWeight=FontWeight.Bold)
                    if(demo)Text("Demo data",Modifier.background(colors.surfaceVariant,rounded).padding(10.dp,5.dp),fontSize=12.sp)
                }
                if(saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                val stations=directory?.takeUnless{it.stamp.expired(now)}?.stations.orEmpty()
                when{
                    saved==null->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                        if(failure.isEmpty())CircularProgressIndicator() else TextButton({reload++}){Text("Retry")}
                    }
                    page==1->SavedList(p,onOpen={choose(Selection(manual=it,direct=p.direct))},
                        onEdit={i,r->edit=i to r},onChange={save(p.copy(bookmarks=it)){} })
                    page==2->Settings(p,stations,email,onLogout?.let { exit->{exit(false)} }) {
                        value->save(value){choose(Selection(direct=value.direct))}
                    }
                    else->Departures(client,scene,demo,active,now,p,selection,::choose,
                        onBookmark={r->edit=p.bookmarks.indexOfFirst { it.from.code==r.from.code && it.to?.code==r.to?.code } to r},
                        denied={onLogout?.invoke(true)})
                }
                edit?.let { (index,r)->
                    BookmarkEditor(if(index<0)r else p.bookmarks.getOrNull(index) ?: r,stations,p.bookmarks,index,
                        close={edit=null},saving=saving){ route->
                        val list=p.bookmarks.toMutableList()
                        if(index<0)list.add(route) else list[index]=route
                        save(p.copy(bookmarks=list)){edit=null}
                    }
                }
            }
        }
        if(failure.isNotEmpty())AlertDialog(onDismissRequest={failure=""},text={Text(failure)},
            confirmButton={TextButton({failure="";reload++}){Text("Retry loading")}},
            dismissButton={TextButton({failure=""}){Text("Close")}})
    }
}
