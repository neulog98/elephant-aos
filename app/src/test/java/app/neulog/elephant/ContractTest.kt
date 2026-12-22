package app.neulog.elephant

import org.json.JSONObject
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
        assertTrue(EndpointPolicy.imagePath("post-1", "/posts/post-1/image", 0))
        assertTrue(EndpointPolicy.imagePath("post-1", "/posts/post-1/images/2", 2))
        listOf(null, "//example.test/image", "https://example.test/image", "/posts/someone-else/image",
            "/posts/post-1/images/0?token=x", "/posts/post-1/images/0#x", "/posts/post-1/images/1",
            "/posts/post-1/images/00", "/posts/post-1/images/%30", "/posts/post-1/../post-1/images/0").forEach {
            assertFalse(EndpointPolicy.imagePath("post-1", it, 0))
        }
        assertFalse(EndpointPolicy.imagePath("post-1", "/posts/post-1/image", 1))
        assertFalse(EndpointPolicy.imagePath("post-1", "/posts/post-1/images/3", 3))
    }

    @Test fun galleryPrefersOrderedArrayAndFallsBackOnlyWhenMissing() {
        val legacy = "/posts/p1/image"
        val paths = (0..2).map { "/posts/p1/images/$it" }
        assertEquals(listOf(legacy), decodeImagePaths(JSONObject().put("image_path", legacy), "p1"))
        val obj = JSONObject().put("image_path", legacy).put("image_paths", org.json.JSONArray(paths))
        assertEquals(paths, decodeImagePaths(obj, "p1"))
        obj.put("image_paths", org.json.JSONArray())
        assertTrue(decodeImagePaths(obj, "p1").isEmpty())
        obj.put("image_paths", org.json.JSONArray(paths.reversed()))
        assertTrue(decodeImagePaths(obj, "p1").isEmpty())
        obj.put("image_paths", org.json.JSONArray(paths + "/posts/p1/images/3"))
        assertTrue(decodeImagePaths(obj, "p1").isEmpty())
        obj.put("image_paths", JSONObject.NULL)
        assertTrue(decodeImagePaths(obj, "p1").isEmpty())
    }

    @Test fun multipartRepeatsImagesInDraftOrderAndEnforcesCountAndSize() {
        val boundary = "unit-boundary"
        val photos = listOf("first-photo", "second-photo", "third-photo").map { it.toByteArray() }
        val request = encodeMultipart(boundary, Area.SILLIM, "테스트를 위한 게시글입니다", photos).toString(Charsets.UTF_8)
        assertEquals(3, Regex("name=\"images\"").findAll(request).count())
        assertTrue(request.indexOf("first-photo") < request.indexOf("second-photo"))
        assertTrue(request.indexOf("second-photo") < request.indexOf("third-photo"))
        assertTrue(request.endsWith("\r\n--unit-boundary--\r\n"))
        val tooMany = assertThrows(PostsFailure::class.java) {
            encodeMultipart(boundary, Area.SILLIM, "테스트를 위한 게시글입니다", photos + listOf(photos[0]))
        }
        assertEquals(422 as Int?, tooMany.status)
        val oversized = assertThrows(PostsFailure::class.java) {
            encodeMultipart(boundary, Area.SILLIM, "테스트를 위한 게시글입니다", listOf(ByteArray(MAX_PHOTO_BYTES + 1)))
        }
        assertEquals(413 as Int?, oversized.status)
    }
}
