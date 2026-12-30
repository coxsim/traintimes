import kotlin.test.*
import kotlinx.coroutines.*
class RailTest {
    @Test fun retention()=runBlocking {
        var clock=0L
        val store=Memory()
        val cache=RailCache(store){clock}
        var calls=0
        coroutineScope {
            repeat(10){launch {cache.get("DID"){calls++;delay(2);"{}".obj()} } }
        }
        assertEquals(1,calls)
        clock=REFRESH
        val restarted=RailCache(store){clock}
        val snapshot=restarted.get("DID"){error("offline")}
        assertEquals(REFRESH,snapshot.stamp.failed)
        assertEquals(0,snapshot.stamp.at)
        clock=DAY-1
        assertEquals(0,restarted.get("DID"){error("offline")}.stamp.at)
        clock=DAY
        assertFailsWith<Unavailable>{restarted.get("DID"){error("offline")}}
        val recovered=restarted.get("DID"){"{}".obj()}
        assertNull(recovered.stamp.failed)
        assertEquals(DAY,recovered.stamp.at)
    }
    @Test fun previousHour()=runBlocking {
        val cache=RailCache(Memory()){120*MIN}
        val key="gb-nr/location"+window("DID","PAD",false,60*MIN)
        cache.get(key){"""{"services":[]}""".obj()}
        val old=cache.fallback(key)!!
        assertTrue(old.stamp.stale(120*MIN))
        assertNull(cache.fallback("gb-nr/location"+window("DID","PAD",false,60*MIN+DAY)))
    }
    @Test fun match(){
        fun board(code:String,activity:String,time:String,id:String="one")=Snapshot("""
        {"query":{"location":{"description":"$code"}},"services":[{
          "scheduleMetadata":{"uniqueIdentity":"$id","operator":{"name":"GWR"}},
          "locationMetadata":{"platform":{"planned":"5","actual":"3"}},
          "temporalData":{"$activity":{"scheduleAdvertised":"2026-03-31T$time:00+01:00"}},
          "destination":[{"location":{"description":"Oxford"}}]
        }]}""".obj(), Stamp(0))
        val a=board("PAD","departure","08:00")
        val b=board("DID","arrival","08:39")
        val leg=pair(a,b,"PAD","DID").legs.single()
        assertEquals(39*MIN,leg.arr-leg.dep)
        assertEquals("3",leg.from.platform)
        assertEquals("5",leg.from.planned)
        assertEquals("Oxford",pair(a,null,"PAD",null).legs.single().to.station.name)
        assertTrue(pair(a,board("DID","arrival","08:39","other"),"PAD","DID").partial)
    }
}
