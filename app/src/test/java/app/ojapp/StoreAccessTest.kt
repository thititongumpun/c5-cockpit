package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoreAccessTest {
    @Test fun acceptsOnlySuccessfulOpenWithValidStoreKey() {
        val key = "c5k_" + "A".repeat(43)
        val valid = StoreAccess.parseResponse(200, """{"status":"open","key":"$key"}""")
        assertEquals(StoreAccess.State.OPEN, valid.state)
        assertEquals(key, valid.key)

        for ((code, body) in listOf(
            200 to """{"status":"open","key":"bad"}""",
            200 to """{"status":"other","key":"$key"}""",
            403 to """{"status":"open","key":"$key"}""",
            503 to null,
        )) {
            val invalid = StoreAccess.parseResponse(code, body)
            assertEquals(StoreAccess.State.RETRY, invalid.state)
            assertNull(invalid.key)
        }
    }

    @Test fun distinguishesServerRevocationFromOtherFailures() {
        val response = StoreAccess.parseResponse(403, """{"status":"revoked"}""")
        assertEquals(StoreAccess.State.REVOKED, response.state)
        assertNull(response.key)
        assertEquals(StoreAccess.State.RETRY, StoreAccess.parseResponse(403, "unavailable").state)
    }
}
