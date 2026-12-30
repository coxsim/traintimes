import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ServiceTest {
    @Test fun serviceIdentifiers() {
        val expected=mapOf("identity" to "L01525","departureDate" to "2025-10-26")
        assertEquals(expected,serviceParams("gb-nr:L01525:2025-10-26"))
        assertEquals(expected,serviceParams("L01525:2025-10-26"))
        assertEquals(mapOf("uniqueIdentity" to "other:123:2025-10-26"),serviceParams("other:123:2025-10-26"))
    }

    @Test fun serviceLookupPreservesBoardIdAndCacheAcrossMidnight()=runBlocking {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val requests=mutableListOf<String>()
        server.createContext("/gb-nr/service") { exchange ->
            val query=exchange.requestURI.rawQuery
            requests.add(query)
            val valid=query=="identity=L01525&departureDate=2025-10-26"
            val body=if(valid) """{"service":{"locations":[
                {"location":{"shortCodes":["PAD"]},"temporalData":{"departure":{"scheduleAdvertised":"2025-10-26T23:45:00"}}},
                {"location":{"shortCodes":["DID"]},"temporalData":{"arrival":{"scheduleAdvertised":"2025-10-27T00:24:00"}}}
            ]}}""" else "{}"
            val bytes=body.toByteArray()
            exchange.sendResponseHeaders(if(valid) 200 else 400,bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val id="gb-nr:L01525:2025-10-26"
            val rtt=Rtt(RailCache(Memory()),"http://127.0.0.1:${server.address.port}","test",false)
            val leg=rtt.detail(id)
            assertEquals(id,leg.id)
            assertEquals(39*MIN,leg.arr-leg.dep)
            assertTrue(rtt.detail(id).stamp.cached)
            assertEquals(leg.calls,rtt.cachedService(id)?.calls)
            assertNull(rtt.cachedService("gb-nr:L01525:2025-10-27"))
            assertEquals(1,requests.size)
        } finally { server.stop(0) }
    }
}
