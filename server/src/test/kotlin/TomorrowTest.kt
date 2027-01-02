import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class TomorrowTest {
    private fun ms(s:String)=Instant.parse(s).toEpochMilli()

    @Test fun ukCalendarBoundaries(){
        assertEquals(ms("2026-03-29T06:00:00Z"), boardStart(ms("2026-03-28T23:35:00Z"),"2026-03-29T07:00",0))
        assertEquals(ms("2026-10-25T17:00:00Z"), boardStart(ms("2026-10-23T23:35:00Z"),"2026-10-25T17:00",0))
        val now=ms("2026-12-31T23:35:00Z")
        assertEquals(ms("2027-01-01T09:30:00Z"),boardStart(now,"2027-01-01T07:30",1))
        assertEquals(now,boardStart(now,null,0))
        assertFailsWith<IllegalArgumentException>{ boardStart(now,"2026-12-31T07:00",0) }
        assertFailsWith<IllegalArgumentException>{ boardStart(now,"2027-01-01T23:00",1) }
    }

    @Test fun defaultsAndDirections(){
        val prefs=json.decodeFromString<Prefs>("""{"minimum":12}""")
        assertEquals("07:00",prefs.morning)
        assertEquals("17:00",prefs.evening)
        assertEquals(Route(did,pad),prefs.route("18:00",Period.AM))
        assertEquals(Route(pad,did),prefs.route("08:00",Period.PM))
        assertEquals(Route(did,pad),prefs.route("08:00"))
        assertFalse(prefs.copy(morning="17:30").valid())
        assertFalse(prefs.copy(evening="11:00").valid())
    }

    @Test fun planningUsesScheduledTimesEvenForConnections()=runBlocking {
        val start=ms("2027-01-01T07:00:00Z")
        val board=Boards(null).board("DID","PAD","RDG",10,start,timetable=true)
        assertTrue(board.journeys.any { it.legs.size==2 })
        assertTrue(board.journeys.all { it.first.dep in start until start+120*MIN })
        assertTrue(board.journeys.flatMap { it.legs }.flatMap { it.calls }.all {
            it.eta==null && it.etd==null && it.platform==null
        })
        assertTrue(board.journeys.any { it.first.from.planned!=null })
    }
}
