import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import io.ktor.client.*
import io.ktor.client.engine.java.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import java.io.*
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.*

val http=HttpClient(Java) { install(HttpTimeout) { requestTimeoutMillis=6000 } }
fun env(key:String)=System.getenv(key).orEmpty()
fun time()=System.currentTimeMillis()
fun String.obj()=Json.parseToJsonElement(this).jsonObject
fun JsonObject.str(key:String)=this[key]?.jsonPrimitive?.contentOrNull
fun JsonObject.child(key:String)=this[key] as? JsonObject ?: JsonObject(emptyMap())
fun JsonObject.rows(key:String)=(this[key] as? JsonArray)?.map { it.jsonObject }.orEmpty()

data class Entry(val data:String,val at:Long)
interface Store {
    suspend fun read(key:String):Entry?
    suspend fun write(key:String,entry:Entry)
}
class Memory:Store {
    private val entries=ConcurrentHashMap<String,Entry>()
    override suspend fun read(key:String)=entries[key]
    override suspend fun write(key:String,entry:Entry) { entries[key]=entry }
}

// Cloud Run's service identity supplies the OAuth credential. Clients never access Firestore directly.
class Firestore(project:String):Store {
    val root="https://firestore.googleapis.com/v1/projects/$project/databases/(default)/documents"
    private var auth=Entry("",0)
    private val lock=Mutex()
    private suspend fun token()=lock.withLock {
        if(time()-auth.at>45*MIN) {
            val response=http.get("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token") {
                header("Metadata-Flavor","Google")
            }.bodyAsText().obj()
            auth=Entry(response.str("access_token")!!,time())
        }
        auth.data
    }
    private fun path(key:String)=if(key.startsWith("users/")) key else
        "queries/"+Base64.getUrlEncoder().withoutPadding().encodeToString(key.toByteArray())+"/snapshots"
    override suspend fun read(key:String):Entry? {
        val history=!key.startsWith("users/")
        val result=http.get("$root/${path(key)}") {
            bearerAuth(token())
            if(history){ parameter("orderBy","at desc"); parameter("pageSize",1) }
        }
        if(result.status.value==404) return null
        check(result.status.isSuccess())
        val body=result.bodyAsText().obj()
        val fields=(if(history) body.rows("documents").firstOrNull() ?: return null else body).child("fields")
        val bytes=Base64.getDecoder().decode(fields.child("payload").str("bytesValue"))
        return Entry(GZIPInputStream(bytes.inputStream()).bufferedReader().use { it.readText() },
            fields.child("at").str("integerValue")!!.toLong())
    }
    override suspend fun write(key:String,entry:Entry) {
        val bytes=ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(entry.data.toByteArray()) }
        val history=!key.startsWith("users/")
        val body=buildJsonObject {
            putJsonObject("fields") {
                putJsonObject("payload"){ put("bytesValue",Base64.getEncoder().encodeToString(bytes.toByteArray())) }
                putJsonObject("at"){ put("integerValue",entry.at.toString()) }
                if(history) putJsonObject("expires"){ put("timestampValue",Instant.ofEpochMilli(entry.at+DAY).toString()) }
            }
        }
        val url="$root/${path(key)}"+if(history) "/${entry.at}" else ""
        val result=http.patch(url) { bearerAuth(token()); contentType(ContentType.Application.Json); setBody(body.toString()) }
        check(result.status.isSuccess())
    }
}
data class Snapshot(val value:JsonObject,val stamp:Stamp)
class Unavailable(cause:Throwable?=null):Exception(cause)
class RailCache(private val store:Store,private val clock:()->Long=::time) {
    private val locks=Array(64){Mutex()}
    suspend fun fallback(key:String):Snapshot? {
        val entry=store.read(key)?.takeIf { clock()-it.at<DAY } ?: return null
        return Snapshot(entry.data.obj(),Stamp(entry.at,clock(),true))
    }
    suspend fun get(key:String,ttl:Long=REFRESH,fetch:suspend ()->JsonObject):Snapshot =
        locks[key.hashCode().and(63)].withLock {
            val entry=store.read(key)?.takeIf { clock()-it.at<DAY }
            if(entry!=null && clock()-entry.at<ttl)
                return@withLock Snapshot(entry.data.obj(),Stamp(entry.at,cached=true,ttl=ttl))
            val data=try { fetch() } catch(e:Exception) {
                if(e is CancellationException) throw e
                val reason=(e as? RailFailure)?.let { " status=${it.status} reason=${it.reason}" }.orEmpty()
                println("rail_fetch_failed endpoint=${key.substringBefore('{')} type=${e.javaClass.simpleName}$reason")
                if(entry==null || clock()-entry.at>=DAY) throw Unavailable(e)
                return@withLock Snapshot(entry.data.obj(),Stamp(entry.at,clock(),true,ttl=ttl))
            }
            val at=clock()
            store.write(key,Entry(data.toString(),at))
            println("rail_refresh endpoint=${key.substringBefore('{')}")
            Snapshot(data,Stamp(at,ttl=ttl))
        }
}
