import kotlin.test.*
import kotlinx.datetime.*

class ModelsTest {
    @Test fun direction() {
        val p=Prefs()
        listOf("03:59" to pad,"04:00" to did,"11:59" to did,"12:00" to pad).forEach { (time,origin)->
            assertEquals(origin,p.route(time).from)
        }
        val zone=TimeZone.of("Europe/London")
        for(day in listOf("2026-03-29","2026-10-25")){
            val t=Instant.parse(day+"T01:30:00Z").toLocalDateTime(zone).time.toString()
            assertEquals(pad,p.route(t).from)
        }
        assertEquals(did,p.copy(start="19:00",back="02:00").route("01:45").from)
    }
    @Test fun thresholds(){
        val ok=Stamp(0)
        assertEquals(0,ok.severity(REFRESH-1))
        assertEquals(1,ok.copy(failed=1).severity(1))
        assertEquals(2,ok.severity(5*MIN))
        assertEquals(3,ok.severity(30*MIN))
        assertEquals(4,ok.severity(DAY))
    }
    @Test fun transfers(){
        val a=Leg("one","GWR",listOf(Call(did,departure=0),Call(rdg,arrival=20*MIN,eta=25*MIN)),Stamp(0))
        val b=Leg("two","GWR",listOf(Call(rdg,departure=30*MIN),Call(pad,arrival=60*MIN)),Stamp(0))
        assertTrue(connections(listOf(a),listOf(b),10).single().risk)
        assertFalse(connections(listOf(a),listOf(b),5).single().risk)
        assertTrue(connections(listOf(a),listOf(b),11).isEmpty())
        assertTrue(connections(listOf(a),listOf(b.copy(id="one")),5).isEmpty())
        assertTrue(connections(listOf(a),listOf(b.copy(calls=listOf(b.from.copy(cancelled=true),b.to))),5).isEmpty())
    }
}
