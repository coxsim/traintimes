import java.time.format.DateTimeParseException
import kotlinx.serialization.json.*

// Exception messages from HTTP clients and parsers can include tokens, URLs or entire payloads.
// Preserve the JVM frames and cause chain without serializing arbitrary exception messages.
internal fun diagnostic(event:String, endpoint:String, error:Throwable, warning:Boolean=false):JsonObject {
    val trace=buildString {
        val seen=mutableSetOf<Throwable>()
        fun appendError(t:Throwable,prefix:String) {
            if(!seen.add(t)) return
            append(prefix).append(t.javaClass.name)
            when(t) {
                is RailFailure -> append(" status=${t.status} reason=${t.reason}")
                is DateTimeParseException -> append(" errorIndex=${t.errorIndex}")
            }
            appendLine()
            t.stackTrace.forEach { appendLine("\tat $it") }
            t.suppressed.forEach { appendError(it,"Suppressed: ") }
            t.cause?.let { appendError(it,"Caused by: ") }
        }
        appendError(error,"")
    }
    return buildJsonObject {
        put("severity",if(warning) "WARNING" else "ERROR")
        put("event",event)
        put("endpoint",endpoint)
        put("exception",error.javaClass.name)
        put("message","$event endpoint=$endpoint type=${error.javaClass.simpleName}\n$trace")
    }
}

fun logFailure(event:String, endpoint:String, error:Throwable, warning:Boolean=false) {
    // A single physical line keeps each trace together in Cloud Run.
    System.err.println(diagnostic(event,endpoint,error,warning))
}
