import kotlinx.coroutines.CancellationException
import kotlinx.datetime.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json

// All dates attached to board requests refer to the railway's time zone.
private val uk by lazy { TimeZone.of("Europe/London") }
fun ukTime(epoch:Long)=Instant.fromEpochMilliseconds(epoch).toLocalDateTime(uk)
fun clockTime(epoch:Long)=ukTime(epoch).time.toString().take(5)
fun nextDate(epoch:Long)=ukTime(epoch).date.plus(1,DateTimeUnit.DAY)

data class Selection(val period:Period=Period.NOW, val manual:Route?=null,
                     val direct:Boolean=true, val offset:Int=0) {
    fun route(p:Prefs,now:Long)=manual ?: p.route(clockTime(now),period)
    fun path(p:Prefs,now:Long):String {
        val r=route(p,now)
        val base=if(r.to==null) "departures?from=${r.from.code}"
            else "journeys?from=${r.from.code}&to=${r.to.code}"
        val via=if(!direct && r.to!=null && p.via.code !in listOf(r.from.code,r.to.code))
            "&via=${p.via.code}&min=${p.minimum}" else ""
        val at=if(period==Period.NOW) "" else
            "&at=${nextDate(now)}T${if(period==Period.AM)p.morning else p.evening}"
        return "$base$via&offset=$offset$at"
    }
    fun start(p:Prefs,now:Long):Long {
        val base=if(period==Period.NOW) now else {
            val time=if(period==Period.AM) p.morning else p.evening
            nextDate(now).atTime(LocalTime.parse(time)).toInstant(uk).toEpochMilliseconds()
        }
        return base+offset*120*MIN
    }
}

class AccessDenied:Exception()
class Offline:Exception()
interface RailTransport {
    suspend fun fetch(path:String,body:String?=null):String
}
interface DeviceStore {
    suspend fun read(key:String):String?
    suspend fun write(key:String,body:String,expires:Long)
}

fun Leg.staleAt(now:Long)=copy(stamp=stamp.copy(failed=now,cached=true))
fun Board.offline(now:Long):Board? {
    if(end<=now || stamp.expired(now))return null
    return copy(stamp=stamp.copy(failed=now,cached=true),partial=true,
        journeys=journeys.filter { j->j.legs.none { it.stamp.expired(now) } && j.first.dep>=now }
            .map { j->j.copy(legs=j.legs.map { it.staleAt(now) }) })
}

class CommuteClient(private val network:RailTransport, private val local:DeviceStore,
                    private val now:()->Long={Clock.System.now().toEpochMilliseconds()}) {
    private val codec=Json { ignoreUnknownKeys=true; encodeDefaults=true }

    private suspend inline fun <reified T> load(key:String, expiry:(T)->Long,
                                               offline:(T,Long)->T?):T {
        val response=try {
            network.fetch(key)
        } catch(e:Offline) {
            val data=local.read(key) ?: throw e
            return offline(codec.decodeFromString<T>(data),now()) ?: throw e
        }
        val value=codec.decodeFromString<T>(response)
        try { local.write(key,response,expiry(value)) }
        catch(e:CancellationException){throw e}
        catch(_:Exception){ /* A full disk must not hide a valid network response. */ }
        return value
    }
    suspend fun preferences()=load<Prefs>("preferences",{Long.MAX_VALUE}) { p,_->p }
    suspend fun save(p:Prefs):Prefs {
        require(p.valid())
        val result=network.fetch("preferences",codec.encodeToString(p))
        val updated=codec.decodeFromString<Prefs>(result)
        local.write("preferences",result,Long.MAX_VALUE)
        return updated
    }
    suspend fun stations()=load<Directory>("stations",{it.stamp.expires}) { d,n->
        if(d.stamp.expired(n)) null else d.copy(stamp=d.stamp.copy(failed=n,cached=true))
    }
    suspend fun board(path:String)=load<Board>(path,{it.stamp.expires}) { b,n->b.offline(n) }
    suspend fun detail(id:String):Leg {
        require(id.matches(Regex("[a-zA-Z0-9:._-]{1,120}")))
        return load<Leg>("services/$id",{it.stamp.expires}) { l,n->
            if(l.stamp.expired(n)) null else l.staleAt(n)
        }
    }
}
