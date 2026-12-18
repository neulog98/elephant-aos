package app.neulog.elephant

import org.junit.Assert.*
import org.junit.Test

class ContractTest {
    @Test fun textUsesNormalizedCodePointsAndExactTrimming() {
        val hangul = "가".repeat(139)
        val fixtures = listOf(
            "\t \u3000" to 0, "가".repeat(9) to 9, "가".repeat(10) to 10,
            "가".repeat(140) to 140, "가".repeat(141) to 141,
            ("\t\u00a0" + "가".repeat(8) + " 가\u3000") to 10,
            (hangul + "🙂") to 140, (hangul + "👍🏽") to 141, (hangul + "\u1100\u1161") to 140,
        )
        for ((input, count) in fixtures) {
            assertEquals(count, PostBody.count(input))
            assertEquals(count in 10..140, PostBody.valid(input))
        }
        assertEquals("가 나", PostBody.normalize(" 가 나 "))
    }

    @Test fun remoteSessionRejectsUnsafeOriginsAndHeaders() {
        assertNotNull(EndpointPolicy.base("https://example.test:8443"))
        listOf("http://example.test", "https://x@example.test", "https://example.test/api",
            "https://example.test?q=x", "https://example.test/#x", "//example.test").forEach {
            assertNull(EndpointPolicy.base(it))
        }
        assertFalse(EndpointPolicy.validToken("test\r\nHeader: injected"))
        assertFalse(EndpointPolicy.validToken(" "))
    }

    @Test fun photosCannotRedirectCredentialsToAnotherOriginOrPath() {
        assertTrue(EndpointPolicy.imagePath("post-1", "/posts/post-1/image"))
        listOf(null, "//example.test/image", "https://example.test/image", "/posts/someone-else/image",
            "/posts/post-1/image?token=x", "/posts/post-1/image#x").forEach {
            assertFalse(EndpointPolicy.imagePath("post-1", it))
        }
    }
}
