import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class LocationTest {
    private val empty="""{"systemStatus":{"rttCore":"OK"},"query":{"location":{"description":"London Paddington"}}}"""

    @Test fun emptyAndMalformedResponses() {
        val parsed=locationResponse(200,empty)
        assertTrue(parsed.rows("services").isEmpty())
        assertEquals("London Paddington",parsed.child("query").child("location").str("description"))
        assertTrue(locationResponse(204,"").rows("services").isEmpty())
        assertEquals(1,locationResponse(200,"""{"services":[{}]}""").rows("services").size)
        listOf("{}","""{"services":{}}""","""{"systemStatus":{},"query":{},"error":"bad request"}""").forEach {
            assertFailsWith<RailFailure> { locationResponse(200,it) }
        }
    }

    @Test fun crossCheckOnlyMatchesOnwardTrains() {
        fun row(id:String,activity:String,hour:String)="""
            {"scheduleMetadata":{"uniqueIdentity":"$id"},
             "temporalData":{"$activity":{"scheduleAdvertised":"2026-12-30T$hour:00:00Z"}}}
        """
        fun board(vararg rows:String)=Snapshot("""{"services":[${rows.joinToString(",")}]}""".obj(), Stamp(0))
        val origin=board(row("direct","departure","21"),row("reverse","departure","21"),row("other","departure","21"))
        val destination=board(row("direct","arrival","22"),row("reverse","arrival","20"))
        val result=pair(origin,destination,"PAD","DID",filtered=false)
        assertEquals("direct",result.legs.single().id)
        assertFalse(result.partial)
    }

    @Test fun emptyJourneyBoardWithRefreshToken()=runBlocking {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val requests=mutableListOf<String>()
        server.createContext("/") { exchange ->
            val path=exchange.requestURI.path
            requests.add(path)
            val response=when(path to exchange.requestHeaders.getFirst("Authorization")){
                "/api/get_access_token" to "Bearer test-refresh" ->
                    """{"token":"test-access","validUntil":"2099-01-01T00:00:00Z"}"""
                "/gb-nr/location" to "Bearer test-access" -> empty
                else -> "{}"
            }.toByteArray()
            exchange.responseHeaders.set("X-RateLimit-Limit-Hour","100")
            exchange.sendResponseHeaders(200,response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val app=Boards(Rtt(RailCache(Memory()),"http://127.0.0.1:${server.address.port}","test-refresh",true))
            val start=time()
            repeat(2) {
                val board=app.board("PAD","DID",null,10,start)
                assertTrue(board.journeys.isEmpty())
                assertEquals(144000L,board.stamp.ttl)
                assertEquals(it==1,board.stamp.cached)
            }
            assertEquals(1,requests.count { it=="/api/get_access_token" })
            assertEquals(2,requests.count { it=="/gb-nr/location" })
        } finally { server.stop(0) }
    }
}
