import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

val json=Json { encodeDefaults=true; ignoreUnknownKeys=true }
suspend inline fun <reified T> ApplicationCall.send(value:T) =
    respondText(json.encodeToString(value),ContentType.Application.Json)

suspend fun ApplicationCall.account():String? {
    val token=request.headers["Authorization"]?.substringAfter("Bearer ","")?.takeIf{it.isNotEmpty()} ?: return null
    val response=http.post("https://identitytoolkit.googleapis.com/v1/accounts:lookup"){
        parameter("key",env("FIREBASE_KEY"))
        contentType(ContentType.Application.Json)
        setBody(buildJsonObject { put("idToken",token) }.toString())
    }
    if(!response.status.isSuccess()) return null
    val user=response.bodyAsText().obj().rows("users").singleOrNull() ?: return null
    if(user.str("emailVerified")!="true" || user.str("disabled")=="true" ||
        user.rows("providerUserInfo").none { it.str("providerId")=="google.com" } ||
        user.str("email")?.lowercase() !in env("ALLOWED_EMAILS").lowercase().split(",").map{it.trim()}) return null
    return user.str("localId")
}

fun main() {
    val demo=env("MODE")=="demo"
    check(!demo || env("K_SERVICE").isEmpty()) { "Demo is local only" }
    if(!demo) listOf("PROJECT_ID","RTT_TOKEN","FIREBASE_KEY","FIREBASE_APP_ID","ALLOWED_EMAILS").forEach {
        check(env(it).isNotBlank()) { "Missing $it. Use MODE=demo locally." }
    }
    val store:Store=if(demo) Memory() else Firestore(env("PROJECT_ID"))
    val rail=if(demo) null else Rtt(RailCache(store))
    val boards=Boards(rail)
    embeddedServer(CIO,host=if(demo) "127.0.0.1" else "0.0.0.0",port=env("PORT").toIntOrNull() ?: if(demo) 3000 else 8080) {
        routing {
            get("/health") { call.respondText("OK") }
            get("/config") {
                call.send(mapOf("mode" to if(demo) "demo" else "live","apiKey" to env("FIREBASE_KEY"),
                    "appId" to env("FIREBASE_APP_ID"),"projectId" to env("PROJECT_ID")))
            }
            route("/api/{action}/{id?}") {
                handle {
                    call.response.header("Cache-Control","private, no-store")
                    val action=call.parameters["action"]
                    try {
                        val uid=if(demo) "demo" else call.account() ?: return@handle call.respond(HttpStatusCode.Forbidden)
                        val p=call.request.queryParameters
                        fun station(key:String)=p[key]?.also { require(it.matches(codePattern)) }
                        if(call.request.httpMethod==HttpMethod.Put && action=="preferences") {
                            val prefs=json.decodeFromString<Prefs>(call.receiveText())
                            require(prefs.valid())
                            store.write("users/$uid", Entry(json.encodeToString(prefs),time()))
                            return@handle call.send(prefs)
                        }
                        require(call.request.httpMethod==HttpMethod.Get)
                        when(action) {
                            "preferences"->call.send(store.read("users/$uid")?.let { json.decodeFromString<Prefs>(it.data) } ?: Prefs())
                            "stations"->{
                                val directory=rail?.directory() ?: Directory(demoStations,Stamp(time(),ttl=DAY/2))
                                val q=p["q"].orEmpty()
                                call.send(directory.copy(stations=directory.stations.filter {
                                    it.code.contains(q,true) || it.name.contains(q,true)
                                }))
                            }
                            "departures","journeys"->{
                                val from=requireNotNull(station("from"))
                                val to=if(action=="journeys") requireNotNull(station("to")) else null
                                val via=station("via")
                                val min=p["min"]?.toInt() ?: 10
                                val offset=p["offset"]?.toInt() ?: 0
                                require(min in 1..120 && offset in 0..10 && from!=to && (via==null || via!=from && via!=to))
                                val at=p["at"]
                                val board=boards.board(from,to,via,min,boardStart(time(),at,offset),timetable=at!=null)
                                println("board stale=${board.stamp.failed!=null} cached=${board.stamp.cached} partial=${board.partial}")
                                call.send(board)
                            }
                            "services"->{
                                val id=requireNotNull(call.parameters["id"])
                                require(id.matches(Regex("[a-zA-Z0-9:._-]{1,120}")))
                                if(rail!=null) call.send(rail.detail(id)) else {
                                    val (a,b,t)=id.split("-")
                                    call.send(boards.sample(a,b,t.toLong()).legs.first { it.id==id })
                                }
                            }
                            else->call.respond(HttpStatusCode.NotFound)
                        }
                    } catch(e:CancellationException) { throw e }
                    catch(e:IllegalArgumentException) { call.respond(HttpStatusCode.BadRequest) }
                    catch(e:Exception) {
                        val endpoint=when(action) {
                            "preferences","stations","journeys","departures","services" -> "/api/$action"
                            else -> "/api/unknown"
                        }
                        logFailure("request_failed",endpoint,e)
                        call.respond(HttpStatusCode.ServiceUnavailable)
                    }
                }
            }
            get("/{asset?}") {
                val file=call.parameters["asset"]?.takeIf { it.isNotEmpty() } ?: "index.html"
                require(file.matches(Regex("[a-zA-Z0-9._-]+")))
                val data=object {}.javaClass.getResourceAsStream("/public/$file")?.use { it.readBytes() }
                    ?: return@get call.respond(HttpStatusCode.NotFound)
                val type=when(file.substringAfterLast('.')){
                    "js","mjs"->ContentType.parse("text/javascript")
                    "webmanifest"->ContentType.parse("application/manifest+json")
                    else->ContentType.defaultForFilePath(file)
                }
                call.respondBytes(data,type)
            }
        }
    }.start(wait=true)
}
