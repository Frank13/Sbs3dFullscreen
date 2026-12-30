import kotlin.test.Test
import kotlin.test.assertEquals

class AnalyticsJsonTest {
    @Test
    fun payloadJson() {
        val body = mapOf(
            "client_id" to "a\"b\\é",
            "events" to listOf(mapOf("name" to "x", "params" to mapOf("i" to 1, "l" to 2L, "d" to 1.5, "nan" to Double.NaN, "b" to true, "n" to null))),
            "empty" to emptyMap<String, Any?>(),
        )
        assertEquals(
            """{"client_id":"a\"b\\é","events":[{"name":"x","params":{"i":1,"l":2,"d":1.5,"nan":"NaN","b":true,"n":null}}],"empty":{}}""",
            body.toJsonElement().toString(),
        )
    }
}
