import kotlinx.serialization.Serializable

const val DAY = 86400000L
const val MIN = 60000L
const val REFRESH = 30000L
const val TIMETABLE_REFRESH = 15*MIN
enum class Period { NOW, AM, PM }
val codePattern = Regex("[A-Z]{3}")
@Serializable data class Station(val code:String, val name:String)
val did = Station("DID","Didcot Parkway")
val pad = Station("PAD","London Paddington")
val rdg = Station("RDG","Reading")
@Serializable data class Route(val from:Station, val to:Station?=null, val label:String="")
@Serializable data class Prefs(
    val home:Station=did, val work:Station=pad, val via:Station=rdg,
    val start:String="04:00", val back:String="12:00", val minimum:Int=10,
    val direct:Boolean=true, val bookmarks:List<Route> = emptyList(), val theme:String="Auto",
    val morning:String="07:00", val evening:String="17:00"
) {
    fun route(time:String,period:Period=Period.NOW):Route {
        if(period==Period.AM) return Route(home,work)
        if(period==Period.PM) return Route(work,home)
        val outbound = if(start<back) time>=start && time<back else time>=start || time<back
        return if(outbound) Route(home,work) else Route(work,home)
    }
    fun valid() = minimum in 1..120 && start!=back && morning<"12:00" && evening>="12:00" && listOf(start,back,morning,evening).all {
        it.matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]"))
    } && bookmarks.size<=100 && bookmarks.all { it.label.length<=60 && it.from.code!=it.to?.code } &&
        home.code!=work.code && (listOf(home,work,via)+bookmarks.flatMap { listOfNotNull(it.from,it.to) }).all {
            it.code.matches(codePattern) && it.name.length in 1..120
        } && theme in listOf("Light","Dark","Auto")
}
@Serializable data class Stamp(val at:Long, val failed:Long?=null, val cached:Boolean=false,
                                val expires:Long=at+DAY, val ttl:Long=REFRESH) {
    fun expired(now:Long) = now>=expires
    fun stale(now:Long) = failed!=null || now-at>=ttl
    fun severity(now:Long) = when {
        expired(now)->4
        !stale(now)->0
        now-at>=30*MIN->3
        now-at>=5*MIN->2
        else->1
    }
}
@Serializable data class Call(val station:Station, val arrival:Long?=null, val departure:Long?=null,
    val eta:Long?=null, val etd:Long?=null, val platform:String?=null, val planned:String?=null,
    val cancelled:Boolean=false, val departed:Boolean=false)
fun Call.scheduled()=copy(eta=null,etd=null,platform=null,departed=false)
@Serializable data class Leg(val id:String, val operator:String, val calls:List<Call>, val stamp:Stamp,
    val reason:String="") {
    val from get()=calls.first()
    val to get()=calls.last()
    val dep get()=from.etd ?: from.departure!!
    val arr get()=to.eta ?: to.arrival!!
    val cancelled get()=from.cancelled || to.cancelled
}
@Serializable data class Journey(val legs:List<Leg>,val risk:Boolean=false) {
    val first get()=legs.first()
    val last get()=legs.last()
    val id get()=legs.joinToString("|"){it.id}
}
fun connections(a:List<Leg>,b:List<Leg>,minimum:Int):List<Journey> = a.filterNot { it.cancelled }.mapNotNull { first ->
    val candidates=b.filter { !it.cancelled && it.id!=first.id &&
        it.from.departure!!-first.to.arrival!!>=minimum*MIN }
    val next=candidates.minByOrNull { it.dep } ?: return@mapNotNull null
    Journey(listOf(first,next),next.dep-first.arr<minimum*MIN)
}
@Serializable data class Board(val journeys:List<Journey>,val stamp:Stamp,val start:Long,val end:Long,
    val partial:Boolean=false,val demo:Boolean=false)
@Serializable data class Directory(val stations:List<Station>,val stamp:Stamp)
