import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.json.*
import java.time.Instant



fun String.millis()=Instant.parse(this).toEpochMilli()
fun JsonObject.station():Station {
    val code=str("shortCode") ?: (get("shortCodes") as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content ?: ""
    return Station(code,str("description") ?: code)
}
fun JsonObject.call(stop:Station=child("location").station()):Call {
    val t=child("temporalData")
    val p=child("locationMetadata").child("platform")
    val a=t.child("arrival")
    val d=t.child("departure")
    fun JsonObject.expected()=(str("realtimeActual") ?: str("realtimeForecast") ?: str("realtimeEstimate"))?.millis()
    return Call(stop,a.str("scheduleAdvertised")?.millis(),d.str("scheduleAdvertised")?.millis(),
        a.expected(),d.expected(),p.str("actual"),p.str("planned"),
        listOf(a,d).any { it.str("isCancelled")=="true" } || t.str("displayAs") in listOf("CANCELLED","DIVERTED"),
        d.str("realtimeActual")!=null)
}
fun JsonObject.operator()=child("scheduleMetadata").child("operator").str("name").orEmpty()
fun JsonObject.identity()=child("scheduleMetadata").str("uniqueIdentity")!!
fun JsonObject.reason()=rows("reasons").joinToString(" · "){ it.str("longText") ?: it.str("shortText").orEmpty() }
fun List<Stamp>.combined()=Stamp(minOf { it.at },mapNotNull{it.failed}.maxOrNull(),any{it.cached})

fun window(code:String,other:String?,arrival:Boolean,bucket:Long):Map<String,String> {
    val params=mutableMapOf("code" to code,"timeFrom" to Instant.ofEpochMilli(bucket-60*MIN).toString(),
        "timeTo" to Instant.ofEpochMilli(bucket+(if(arrival) 720 else 240)*MIN).toString())
    if(other!=null) params[if(arrival) "filterFrom" else "filterTo"]=other
    return params
}

class Rtt(private val cache:RailCache) {
    private val auth=Mutex()
    private var token=env("RTT_TOKEN")
    private var until=0L
    @Volatile private var retry=0L
    private suspend fun credential()=auth.withLock {
        if(env("RTT_REFRESH")=="true" && until<time()+MIN) {
            val data=http.get("https://data.rtt.io/api/get_access_token"){ bearerAuth(env("RTT_TOKEN")) }.bodyAsText().obj()
            token=data.str("token")!!
            until=data.str("validUntil")!!.millis()
        }
        token
    }
    private suspend fun query(path:String,params:Map<String,String>,field:String,ttl:Long=REFRESH):Snapshot {
        val result=cache.get(path+params.toString(),ttl){
            check(time()>=retry)
            val response=http.get("https://data.rtt.io/$path") {
                bearerAuth(credential())
                params.forEach { (k,v)->parameter(k,v) }
            }
            if(response.status.value==429 || response.headers.entries().any {
                    it.key.startsWith("X-RateLimit-Remaining-",true) && it.value.contains("0")
                }) retry=time()+(response.headers["Retry-After"]?.toLongOrNull() ?: 60)*1000
            check(response.status.isSuccess())
            if(response.status.value==204 && field=="services") buildJsonObject { putJsonArray(field){} }
            else response.bodyAsText().obj().also {
                check(if(field=="service") it[field] is JsonObject else it[field] is JsonArray)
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
        val s=cache.fallback("gb-nr/service"+mapOf("uniqueIdentity" to id)) ?: return null
        return parseService(id,s)
    }
    suspend fun detail(id:String):Leg {
        val s=query("gb-nr/service",mapOf("uniqueIdentity" to id),"service")
        return parseService(id,s)
    }
    private fun parseService(id:String,s:Snapshot):Leg {
        val train=s.value.child("service")
        val calls=train.rows("locations").map { it.call() }.filter { it.departure!=null || it.arrival!=null }
        return Leg(id,train.operator(),calls,s.stamp)
    }
    // Fixed overlapping windows let a later refresh reuse earlier results across an hour boundary.
    suspend fun line(code:String,other:String?,arrival:Boolean,hour:Long):Snapshot {
        return try {
            query("gb-nr/location",window(code,other,arrival,hour),"services")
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
fun pair(deps:Snapshot,arrs:Snapshot?,from:String,to:String?):Batch {
    val origin=deps.value.child("query").child("location").station().copy(code=from)
    val dest=arrs?.value?.child("query")?.child("location")?.station()?.copy(code=to!!)
    val matches=arrs?.value?.rows("services")?.associateBy { it.identity() }
    val stamp=listOfNotNull(deps.stamp,arrs?.stamp).combined()
    var partial=false
    val legs=deps.value.rows("services").mapNotNull { row ->
        val metadata=row.child("scheduleMetadata")
        if(metadata.str("modeType") !in listOf("TRAIN",null) || metadata.str("inPassengerService")=="false") return@mapNotNull null
        val start=row.call(origin)
        if(row.child("temporalData").str("scheduledCallType")=="ADVERTISED_SET_DOWN") return@mapNotNull null
        if(start.departure==null || start.departed) return@mapNotNull null
        val id=row.identity()
        val end=if(dest==null) row.rows("destination").firstOrNull().let { Call(it?.child("location")?.station() ?: Station("","Unknown"),it?.child("temporalData")?.str("scheduleAdvertised")?.millis()) }
            else matches?.get(id)?.call(dest)
        if(end==null || dest!=null && end.arrival==null) { partial=true; return@mapNotNull null }
        Leg(id,row.operator(),listOf(start,end),stamp,row.reason())
    }
    return Batch(legs,stamp,partial,deps.value.child("query").str("timeTo")?.millis() ?: Long.MAX_VALUE)
}
