import kotlin.test.*
import java.time.format.DateTimeParseException

class DiagnosticsTest {
    @Test fun structuredTraceKeepsFramesAndCausesWithoutSensitiveValues() {
        val cause=DateTimeParseException("secret-response","secret-value",7)
        val error=IllegalStateException("Bearer secret-key",cause)
        error.addSuppressed(Exception("secret-url"))
        val line=diagnostic("request_failed","/api/journeys",error).toString()
        assertFalse(line.contains("secret"))
        assertFalse(line.contains('\n'))
        val parsed=line.obj()
        assertEquals("ERROR",parsed.str("severity"))
        assertEquals("request_failed",parsed.str("event"))
        val text=parsed.str("message")!!
        assertContains(text,"DiagnosticsTest.kt:")
        assertContains(text,"Caused by: java.time.format.DateTimeParseException errorIndex=7")
        assertContains(text,"Suppressed: java.lang.Exception")
    }

    @Test fun cacheFallbackHasWarningAndHttpStatus() {
        val event=diagnostic("rail_fetch_failed","gb-nr/location",RailFailure(429,"http"),true)
        assertEquals("WARNING",event.str("severity"))
        assertContains(event.str("message")!!,"status=429 reason=http")
    }
}
