package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CustomHttpHeadersTest {

    @Test
    fun parsesMultiLineHeadersAllowingCommasInCookieValues() {
        val raw = """
            User-Agent: Mozilla/5.0 (Linux; Android 15)
            Referer: https://example.com/watch?id=1
            Cookie: a=1,b=2; token=xyz
        """.trimIndent()

        assertNull(CustomHttpHeaders.validate(raw))
        assertEquals(
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 15)",
                "Referer" to "https://example.com/watch?id=1",
                "Cookie" to "a=1,b=2; token=xyz",
            ),
            CustomHttpHeaders.parse(raw),
        )
    }

    @Test
    fun rejectsMalformedHeaderLines() {
        assertNotNull(CustomHttpHeaders.validate("NotAHeader"))
        assertNotNull(CustomHttpHeaders.validate("EmptyValue:"))
        assertNotNull(CustomHttpHeaders.validate(":MissingKey"))
        assertNull(CustomHttpHeaders.validate("   \n  "))
    }
}
