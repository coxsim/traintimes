import java.time.Instant
import kotlin.test.*

class TrainTimeTest {
    private fun utc(s:String)=Instant.parse(s).toEpochMilli()

    @Test fun londonLocalTimeAndExplicitOffsets() {
        assertEquals(utc("2026-12-30T21:34:00Z"),trainMillis("2026-12-30T21:34:00"))
        assertEquals(utc("2026-06-30T20:34:00Z"),trainMillis("2026-06-30T21:34:00"))
        assertEquals(utc("2026-06-30T21:34:00Z"),trainMillis("2026-06-30T21:34:00+00:00"))
        assertEquals(utc("2026-10-25T00:15:00Z"),trainMillis("2026-10-25T01:15:00+01:00"))
        assertEquals(utc("2026-10-25T01:15:00Z"),trainMillis("2026-10-25T01:15:00Z"))
    }

    @Test fun noGuessForAmbiguousOrMissingHour() {
        for (local in listOf("2026-10-25T01:15:00","2026-03-29T01:15:00")) {
            assertFailsWith<java.time.format.DateTimeParseException> { trainMillis(local) }
        }
    }

    @Test fun mixedBoardRetainsGoodRowsAndKnownTimes(){
        val deps=Snapshot("""{"query":{"timeTo":"2026-12-31T01:00:00+00:00"},"services":[
          {"scheduleMetadata":{"uniqueIdentity":"one"},"temporalData":{"departure":{
          "scheduleInternal":"2026-12-30T21:34:00","scheduleAdvertised":"2026-12-30T21:34:00",
          "realtimeForecast":"2026-12-30T21:34:00","isCancelled":false}}},
          {"scheduleMetadata":{"uniqueIdentity":"bad"},"temporalData":{"departure":{"scheduleAdvertised":"unknown"}}}
        ]}""".obj(),Stamp(0))
        val arrs=Snapshot("""{"services":[{"scheduleMetadata":{"uniqueIdentity":"one"},
          "temporalData":{"arrival":{"scheduleAdvertised":"2026-12-30T22:13:00","realtimeForecast":"invalid"}}}]}""".obj(),Stamp(0))
        val batch=pair(deps,arrs,"PAD","DID")
        val leg=batch.legs.single()
        assertTrue(batch.partial)
        assertEquals(utc("2026-12-30T21:34:00Z"),leg.from.etd)
        assertEquals(39*MIN,leg.arr-leg.dep)
        assertNull(leg.to.eta)
        assertEquals(utc("2026-12-31T01:00:00Z"),batch.coveredUntil)
    }
}
