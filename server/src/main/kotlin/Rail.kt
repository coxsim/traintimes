import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private val londonRules=ZoneId.of("Europe/London").rules

// GB train times can be local even when the query metadata carries a UTC offset.
internal fun trainMillis(value:String):Long {
    val parsed=DateTimeFormatter.ISO_DATE_TIME.parse(value)
    val local=LocalDateTime.from(parsed)
    val offset=parsed.query(java.time.temporal.TemporalQueries.offset())
        ?: londonRules.getValidOffsets(local).singleOrNull()
        ?: throw DateTimeParseException("Ambiguous or nonexistent UK local time",value,0)
    return local.toInstant(offset).toEpochMilli()
}

// Preserve usable rows and log at most one malformed timestamp per board.
class TrainTimes(private val endpoint:String) {
    var incomplete=false
        private set

    fun read(data:JsonObject,field:String):Long? {
        val value=data.str(field) ?: return null
        return try { trainMillis(value) } catch(e:DateTimeParseException) {
            if(!incomplete) logFailure("invalid_rail_time","$endpoint/$field",e,warning=true)
            incomplete=true
            null
        }
    }
}

fun JsonObject.station():Station {
    val code=str("shortCode") ?: (get("shortCodes") as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content ?: ""
    return Station(code,str("description") ?: code)
}
fun JsonObject.call(times:TrainTimes,stop:Station=child("location").station()):Call {
    val t=child("temporalData")
    val p=child("locationMetadata").child("platform")
    val a=t.child("arrival")
    val d=t.child("departure")
    fun JsonObject.expected()=times.read(this,"realtimeActual") ?: times.read(this,"realtimeForecast")
        ?: times.read(this,"realtimeEstimate")
    return Call(stop,times.read(a,"scheduleAdvertised"),times.read(d,"scheduleAdvertised"),
        a.expected(),d.expected(),p.str("actual"),p.str("planned"),
        listOf(a,d).any { it.str("isCancelled")=="true" } || t.str("displayAs") in listOf("CANCELLED","DIVERTED"),
        d.str("realtimeActual")!=null)
}
fun JsonObject.operator()=child("scheduleMetadata").child("operator").str("name").orEmpty()
fun JsonObject.identity()=child("scheduleMetadata").str("uniqueIdentity")!!
fun JsonObject.reason()=rows("reasons").joinToString(" · "){ it.str("longText") ?: it.str("shortText").orEmpty() }
fun List<Stamp>.combined()=Stamp(minOf { it.at },mapNotNull{it.failed}.maxOrNull(),any{it.cached},ttl=minOf { it.ttl })

fun window(code:String,other:String?,arrival:Boolean,bucket:Long):Map<String,String> {
    val params=mutableMapOf("code" to code,"timeFrom" to Instant.ofEpochMilli(bucket-60*MIN).toString(),
        "timeTo" to Instant.ofEpochMilli(bucket+(if(arrival) 720 else 240)*MIN).toString())
    if(other!=null) params[if(arrival) "filterFrom" else "filterTo"]=other
    return params
}

// Log only fixed labels and status codes. RTT response bodies may contain credentials.
class RailFailure(val status:Int,val reason:String):Exception()

// RTT also sends HTTP 200 with query metadata but no services field for an empty board.
fun locationResponse(status:Int,body:String):JsonObject {
    val data=if(status==204) JsonObject(emptyMap()) else body.obj()
    if(data["services"] is JsonArray) return data
    if(status==204 || (status==200 && "services" !in data && data["query"] is JsonObject &&
            data["systemStatus"] is JsonObject && "error" !in data && "errors" !in data)){
        println("rail_empty endpoint=gb-nr/location status=$status")
        return JsonObject(data + ("services" to JsonArray(emptyList())))
    }
    throw RailFailure(status,"invalid_services")
}

// The board ID includes the namespace. The gb-nr endpoint already specifies it.
// Keep the origin date even when a later stop is on the next calendar day.
private val gbServiceId=Regex("""(?:gb-nr:)?([A-Za-z0-9._-]+):(\d{4}-\d{2}-\d{2})""")
internal fun serviceParams(id:String):Map<String,String> {
    val match=gbServiceId.matchEntire(id) ?: return mapOf("uniqueIdentity" to id)
    val (identity,date)=match.destructured
    return mapOf("identity" to identity,"departureDate" to date)
}

private fun serviceCacheKey(id:String)="gb-nr/service"+mapOf("uniqueIdentity" to id)

class Rtt(private val cache:RailCache, private val base:String="https://data.rtt.io",
          private val key:String=env("RTT_TOKEN"),private val refresh:Boolean=env("RTT_REFRESH")=="true") {
    private val auth=Mutex()
    @Volatile private var locationTtl=REFRESH
    private var token=key
    private var until=0L
    @Volatile private var retry=0L
    private suspend fun credential()=auth.withLock {
        if(refresh && until<time()+MIN) {
            val response=http.get("$base/api/get_access_token"){ bearerAuth(key) }
            val status=response.status.value
            if(!response.status.isSuccess()) throw RailFailure(status,"token_exchange")
            val data=response.bodyAsText().obj()
            token=data.str("token") ?: throw RailFailure(status,"missing_token")
            until=data.str("validUntil")?.let { Instant.parse(it).toEpochMilli() } ?: throw RailFailure(status,"missing_expiry")
        }
        token
    }
    private suspend fun query(path:String,params:Map<String,String>,field:String,ttl:Long=REFRESH,
                              cacheKey:String=path+params.toString()):Snapshot {
        val result=cache.get(cacheKey,ttl){
            if(time()<retry) throw RailFailure(429,"local_cooldown")
            val response=http.get("$base/$path") {
                bearerAuth(credential())
                params.forEach { (k,v)->parameter(k,v) }
            }
            val status=response.status.value
            // A direct board can require three lookups. Leave quota for other requests.
            response.headers["X-RateLimit-Limit-Hour"]?.toLongOrNull()?.takeIf { it>0 }?.let { hourly ->
                locationTtl=(4*60*MIN/hourly).coerceIn(REFRESH,5*MIN)
            }
            if(status==429 || response.headers.entries().any {
                    it.key.startsWith("X-RateLimit-Remaining-",true) && it.value.contains("0")
                }) retry=time()+(response.headers["Retry-After"]?.toLongOrNull() ?: 60)*1000
            if(!response.status.isSuccess()) throw RailFailure(status,"http")
            if(field=="services") locationResponse(status,response.bodyAsText())
            else response.bodyAsText().obj().also {
                val valid=if(field=="service") it[field] is JsonObject else it[field] is JsonArray
                if(!valid) throw RailFailure(status,"invalid_$field")
            }
        }
        return if(result.value.child("systemStatus").values.any { it.jsonPrimitive.content!="OK" })
            result.copy(stamp=result.stamp.copy(failed=time())) else result
    }
    suspend fun directory():Directory {
        val s=query("data/stops",emptyMap(),"stops",DAY/2)
        return Directory(s.value.rows("stops").filter { it.str("namespace") in listOf(null,"gb-nr") }
            .map { it.station() }.filter { it.code.matches(codePattern) }.distinctBy { it.code },s.stamp)
    }
    suspend fun cachedService(id:String):Leg? {
        val s=cache.fallback(serviceCacheKey(id)) ?: return null
        return parseService(id,s)
    }
    suspend fun detail(id:String):Leg {
        val s=query("gb-nr/service",serviceParams(id),"service",cacheKey=serviceCacheKey(id))
        return parseService(id,s)
    }
    private fun parseService(id:String,s:Snapshot):Leg {
        val train=s.value.child("service")
        val times=TrainTimes("gb-nr/service")
        val calls=train.rows("locations").map { it.call(times) }.filter { it.departure!=null || it.arrival!=null }
        return Leg(id,train.operator(),calls,s.stamp)
    }
    // Fixed overlapping windows let a later refresh reuse earlier results across an hour boundary.
    suspend fun line(code:String,other:String?,arrival:Boolean,hour:Long):Snapshot {
        val tomorrow=tomorrowDate(time()).atStartOfDay(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        val ttl=if(hour>=tomorrow) TIMETABLE_REFRESH else locationTtl
        return try {
            query("gb-nr/location",window(code,other,arrival,hour),"services",ttl)
        } catch(e:Unavailable) {
            // Older overlapping buckets are read-only. Never bill another API call to find a fallback.
            for(hours in 1..3) {
                val params=window(code,other,arrival,hour-hours*60*MIN)
                val old=cache.fallback("gb-nr/location"+params) ?: continue
                return old
            }
            throw e
        }
    }
}

data class Batch(val legs:List<Leg>,val stamp:Stamp,val partial:Boolean=false,val coveredUntil:Long=Long.MAX_VALUE)
fun pair(deps:Snapshot,arrs:Snapshot?,from:String,to:String?,filtered:Boolean=true):Batch {
    val times=TrainTimes("gb-nr/location")
    val origin=deps.value.child("query").child("location").station().copy(code=from)
    val dest=arrs?.value?.child("query")?.child("location")?.station()?.copy(code=to!!)
    val matches=arrs?.value?.rows("services")?.associateBy { it.identity() }
    val stamp=listOfNotNull(deps.stamp,arrs?.stamp).combined()
    var partial=false
    val legs=deps.value.rows("services").mapNotNull { row ->
        val metadata=row.child("scheduleMetadata")
        if(metadata.str("modeType") !in listOf("TRAIN",null) || metadata.str("inPassengerService")=="false") return@mapNotNull null
        val start=row.call(times,origin)
        if(row.child("temporalData").str("scheduledCallType")=="ADVERTISED_SET_DOWN") return@mapNotNull null
        if(start.departure==null || start.departed) return@mapNotNull null
        val id=row.identity()
        val end=if(dest==null) {
            val last=row.rows("destination").firstOrNull()
            Call(last?.child("location")?.station() ?: Station("","Unknown"),
                last?.let { times.read(it.child("temporalData"),"scheduleAdvertised") })
        } else matches?.get(id)?.call(times,dest)
        if(end==null || dest!=null && end.arrival==null) {
            if(filtered) partial=true
            return@mapNotNull null
        }
        if(dest!=null && (end.arrival!!<=start.departure!! ||
            matches?.get(id)?.child("temporalData")?.str("scheduledCallType")=="ADVERTISED_PICK_UP")) return@mapNotNull null
        Leg(id,row.operator(),listOf(start,end),stamp,row.reason())
    }
    val coveredUntil=times.read(deps.value.child("query"),"timeTo") ?: Long.MAX_VALUE
    return Batch(legs,stamp,partial || times.incomplete,coveredUntil)
}
