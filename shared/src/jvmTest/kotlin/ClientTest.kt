import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.*

class ClientTest {
    @Test fun londonDateAndDirection(){
        val t=Instant.parse("2026-06-30T23:30:00Z").toEpochMilliseconds()
        val p=Prefs()
        assertEquals("journeys?from=PAD&to=DID&offset=0",Selection().path(p,t))
        assertEquals("journeys?from=DID&to=PAD&via=RDG&min=10&offset=0&at=2026-07-02T07:00",
            Selection(Period.AM,direct=false).path(p,t))
        assertEquals("journeys?from=PAD&to=DID&offset=0&at=2026-07-02T17:00",Selection(Period.PM).path(p,t))
        assertEquals("departures?from=RDG&offset=1",Selection(manual=Route(rdg),offset=1).path(p,t))
    }

    @Test fun daylightSaving(){
        val t=Instant.parse("2026-03-28T19:00:00Z").toEpochMilliseconds()
        assertEquals(Instant.parse("2026-03-29T06:00:00Z").toEpochMilliseconds(),Selection(Period.AM).start(Prefs(),t))
    }

    @Test fun cachePolicy()=runBlocking {
        var time=0L
        var failure:Exception?=null
        val store=object:DeviceStore {
            val data=mutableMapOf<String,String>()
            override suspend fun read(key:String)=data[key]
            override suspend fun write(key:String,body:String,expires:Long){data[key]=body}
        }
        val stamp=Stamp(0)
        val board=Board(demoLegs("DID","PAD",0,stamp).map {Journey(listOf(it))},stamp,0,2*DAY)
        val transport=object:RailTransport {
            override suspend fun fetch(path:String,body:String?):String {
                failure?.let { throw it }
                return if(path=="stations")Json.encodeToString(Directory(demoStations,stamp)) else Json.encodeToString(board)
            }
        }
        val client=CommuteClient(transport,store){time}
        assertEquals(board,client.board("outbound"))
        client.stations()
        failure=Offline()
        time=10*MIN
        val cached=client.board("outbound")
        assertTrue(cached.partial && cached.stamp.cached && cached.stamp.stale(time))
        assertTrue(cached.journeys.size in 1 until board.journeys.size)
        assertTrue(cached.journeys.all { it.first.dep>=time && it.first.stamp.cached })
        assertTrue(client.stations().stamp.cached)
        assertFailsWith<Offline>{client.board("return")}
        failure=AccessDenied()
        assertFailsWith<AccessDenied>{client.board("outbound")}
        failure=Offline()
        time=DAY
        assertFailsWith<Offline>{client.stations()}
        assertFailsWith<Offline>{client.board("outbound")}
        Unit
    }
}
