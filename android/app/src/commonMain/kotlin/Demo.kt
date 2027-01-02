import kotlinx.datetime.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// No API calls or live account data in demo mode.
class Demo(private val files:DeviceStore):RailTransport {
    private val codec=Json { encodeDefaults=true }
    override suspend fun fetch(path:String,body:String?):String {
        val now=Clock.System.now().toEpochMilliseconds()
        if(path=="preferences")return body ?: files.read(path) ?: "{}"
        if(path=="stations")return codec.encodeToString(Directory(demoStations,Stamp(now,ttl=DAY/2)))
        val args=path.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val at=args["at"]?.let { LocalDateTime.parse(it).toInstant(TimeZone.of("Europe/London")).toEpochMilliseconds() }
        val start=(at ?: now)+(args["offset"]?.toInt() ?: 0)*120*MIN
        val from=args.getValue("from")
        val to=args["to"]
        val stamp=Stamp(now,ttl=if(at==null) REFRESH else TIMETABLE_REFRESH)
        fun legs(a:String,b:String?)=demoLegs(a,b,start,stamp).map { leg ->
            if(at==null) leg else leg.copy(calls=leg.calls.map { it.scheduled() },reason=if(leg.cancelled) leg.reason else "")
        }
        val list=legs(from,to).map { Journey(listOf(it)) }.toMutableList()
        args["via"]?.let { via->list+=connections(legs(from,via),legs(via,to),args.getValue("min").toInt()) }
        val end=start+120*MIN
        return codec.encodeToString(Board(list.filter { it.first.dep in start until end }.sortedBy { it.first.dep },stamp,start,end,demo=true))
    }
}
