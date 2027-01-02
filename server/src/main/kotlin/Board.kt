import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

private val london=ZoneId.of("Europe/London")
fun tomorrowDate(now:Long)=Instant.ofEpochMilli(now).atZone(london).toLocalDate().plusDays(1)

// Calendar arithmetic keeps the same UK clock time across 23- and 25-hour days.
fun boardStart(now:Long,at:String?,offset:Int):Long {
    require(offset in 0..10)
    if(at==null) return now+offset*120*MIN
    val tomorrow=tomorrowDate(now)
    require(at.matches(Regex("${tomorrow}T([01][0-9]|2[0-3]):[0-5][0-9]")))
    val start=tomorrow.atTime(LocalTime.parse(at.substringAfter('T'))).atZone(london).plusHours(offset*2L)
    require(start.toLocalDate()==tomorrow)
    return start.toInstant().toEpochMilli()
}

class Boards(val rail:Rtt?) {
    fun sample(from:String,to:String?,start:Long):Batch {
        val stamp=Stamp(time())
        return Batch(demoLegs(from,to,start,stamp),stamp)
    }
    suspend fun batch(from:String,to:String?,start:Long):Batch {
        if(rail==null) return sample(from,to,start)
        val hour=start/(60*MIN)*(60*MIN)
        val deps=rail.line(from,to,false,hour)
        if(to==null) return pair(deps,null,from,null)
        if(deps.value.rows("services").isEmpty()) {
            // A destination filter can be empty even when the station is busy.
            // Only show through trains verified by both boards, in the right order.
            val empty=pair(deps,null,from,null)
            return try {
                val all=rail.line(from,null,false,hour)
                if(all.value.rows("services").isEmpty()) return pair(all,null,from,null)
                val ends=rail.line(to,null,true,hour)
                val result=pair(all,ends,from,to,filtered=false)
                println("rail_crosscheck matched=${result.legs.size}")
                result
            } catch(e:Unavailable) {
                empty.copy(partial=true)
            }
        }
        val arrivals=try { rail.line(to,from,true,hour) } catch(e:Unavailable) { null }
        val result=arrivals?.let { pair(deps,it,from,to) }
        if(result!=null && !result.partial) return result
        val matched=result?.legs.orEmpty()
        val missing=pair(deps,null,from,null).legs.filter { leg->
            leg.dep in start until start+240*MIN && matched.none { it.id==leg.id }
        }
        val recovered=missing.take(16).mapNotNull { leg->
            val cached=rail.cachedService(leg.id) ?: return@mapNotNull null
            val end=cached.calls.firstOrNull { it.station.code==to && (it.arrival ?: 0)>leg.from.departure!! }
                ?: return@mapNotNull null
            leg.copy(calls=listOf(leg.from,end),stamp=listOf(leg.stamp,cached.stamp).combined())
        }
        if(result==null && recovered.isEmpty()) throw Unavailable()
        val stamps=listOfNotNull(deps.stamp,arrivals?.stamp)+recovered.map { it.stamp }
        return Batch(matched+recovered,stamps.combined(),true)
    }
    suspend fun board(from:String,to:String?,via:String?,min:Int,start:Long,timetable:Boolean=false):Board {
        val end=start+120*MIN
        val batches=mutableListOf<Batch>()
        var partial=false
        suspend fun load(a:String,b:String?):List<Leg> = try {
            val batch=batch(a,b,start)
            batches+=batch
            if(timetable) batch.legs.map { leg ->
                leg.copy(calls=leg.calls.map { call -> call.scheduled() },
                    reason=if(leg.cancelled) leg.reason else "")
            } else batch.legs
        } catch(e:Unavailable) { partial=true; emptyList() }
        val results=load(from,to).map { Journey(listOf(it)) }.toMutableList()
        if(via!=null && to!=null) results+=connections(load(from,via),load(via,to),min)
        if(batches.isEmpty()) throw Unavailable()
        val stamp=batches.map { it.stamp }.combined()
        val visible=results.filter { it.first.dep in start until end }.sortedBy { it.first.dep }
        return Board(visible,stamp,start,end,partial || batches.any{it.partial || it.coveredUntil<end},rail==null)
    }
}
