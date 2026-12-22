package app.neulog.elephant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.time.Instant
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

private const val MAX_JSON_BYTES = 131_072
internal const val MAX_PHOTO_BYTES = 2 * 1024 * 1024

interface Posts {
    suspend fun list(area: Area): List<Post>
    suspend fun create(area: Area, body: String, attachments: List<ByteArray>): Post
    suspend fun photo(post: Post, index: Int): ByteArray?
}

class PostsFailure(val status: Int? = null, val ambiguousWrite: Boolean = false) : Exception()

class DemoPosts : Posts {
    private val posts = mutableListOf(
        Post("demo-003", Area.SILLIM, "도림천집", "도림천 산책길에 물웅덩이가 있어요. 자전거는 내려서 지나가면 좋아요.", Instant.now().minusSeconds(480)),
        Post("demo-002", Area.SILLIM, "시장앞", "신림역 근처에 아침 일찍 문 여는 카페가 있을까요?", Instant.now().minusSeconds(1_920)),
        Post("demo-001", Area.BONGCHEON, "파란우산", "봉천역 근처에 우산 수리 맡길 만한 곳을 찾고 있어요.", Instant.now().minusSeconds(3_600)),
    )
    private val photos = mutableMapOf<String, List<ByteArray>>()

    override suspend fun list(area: Area): List<Post> =
        posts.filter { it.area == area }.sortedByDescending { it.createdAt }.take(20)

    override suspend fun create(area: Area, body: String, attachments: List<ByteArray>): Post {
        val normalized = PostBody.normalize(body)
        if (!PostBody.valid(normalized)) throw PostsFailure(422)
        val id = UUID.randomUUID().toString()
        validateAttachments(attachments)
        if (attachments.isNotEmpty()) photos[id] = attachments.toList()
        return Post(id, area, "동네 이웃", normalized, Instant.now(),
            attachments.indices.map { "/posts/$id/images/$it" }).also { posts.add(it) }
    }

    override suspend fun photo(post: Post, index: Int): ByteArray? = photos[post.id]?.getOrNull(index)
}

class HttpsPosts private constructor(private val base: URI, private val token: String) : Posts {
    companion object {
        fun connect(origin: String, token: String): HttpsPosts? =
            EndpointPolicy.base(origin)?.takeIf { EndpointPolicy.validToken(token) }?.let {
                HttpsPosts(it, token)
            }
    }

    override suspend fun list(area: Area): List<Post> = withContext(Dispatchers.IO) {
        val response = request("/posts?area=" + area.code)
        val items = JSONObject(response.toString(Charsets.UTF_8)).getJSONArray("items")
        List(minOf(items.length(), 20)) { index -> decode(items.getJSONObject(index)) }
            .filter { it.area == area }
    }

    override suspend fun create(area: Area, body: String, attachments: List<ByteArray>): Post =
        withContext(Dispatchers.IO) {
            val normalized = PostBody.normalize(body)
            if (!PostBody.valid(normalized)) throw PostsFailure(422)
            validateAttachments(attachments)
            val boundary = "Elephant-" + UUID.randomUUID().toString()
            val type = if (attachments.isEmpty()) "application/json; charset=utf-8" else
                "multipart/form-data; boundary=" + boundary
            val bytes = if (attachments.isEmpty())
                JSONObject().put("area", area.code).put("body", normalized).toString().toByteArray(Charsets.UTF_8)
            else encodeMultipart(boundary, area, normalized, attachments)
            val response = request("/posts", bytes, type)
            val saved = try {
                decode(JSONObject(response.toString(Charsets.UTF_8)))
            } catch (_: Exception) {
                throw PostsFailure(ambiguousWrite = true)
            }
            if (saved.area != area) throw PostsFailure(ambiguousWrite = true)
            saved
        }

    override suspend fun photo(post: Post, index: Int): ByteArray? = withContext(Dispatchers.IO) {
        val path = post.imagePaths.getOrNull(index)
        if (path == null || !EndpointPolicy.imagePath(post.id, path, index)) return@withContext null
        request(path, image = true)
    }

    private fun request(
        path: String, body: ByteArray? = null, mime: String? = null, image: Boolean = false,
    ): ByteArray {
        val connection = base.resolve(path).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Authorization", "Bearer " + token)
            connection.setRequestProperty("Accept", if (image) "image/jpeg" else "application/json")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", requireNotNull(mime))
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            if (status != if (body == null) 200 else 201) {
                throw PostsFailure(status, ambiguousWrite = body != null && (status !in 400..499 || status == 408))
            }
            val expectedMime = if (image) "image/jpeg" else "application/json"
            if (!expectedMime.equals(connection.contentType?.substringBefore(';')?.trim(), ignoreCase = true)) {
                throw PostsFailure(ambiguousWrite = body != null)
            }
            val limit = if (image) MAX_PHOTO_BYTES else MAX_JSON_BYTES
            return connection.inputStream.use { it.readBounded(limit) }
        } catch (_: IOException) {
            throw PostsFailure(ambiguousWrite = body != null)
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(obj: JSONObject): Post {
        val id = obj.getString("id")
        val area = Area.fromCode(obj.getString("area")) ?: error("Invalid area")
        val paths = decodeImagePaths(obj, id)
        return Post(id, area, obj.getString("authorName"), obj.getString("body"),
            Instant.parse(obj.getString("createdAt")), paths)
    }

    private fun InputStream.readBounded(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            if (output.size() + read > limit) throw IOException("Response limit exceeded")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}

private fun validateAttachments(attachments: List<ByteArray>) {
    if (attachments.size > MAX_PHOTOS) throw PostsFailure(422)
    if (attachments.any { it.size !in 1..MAX_PHOTO_BYTES }) throw PostsFailure(413)
}

internal fun decodeImagePaths(obj: JSONObject, id: String): List<String> {
    if (!obj.has("image_paths")) {
        val legacy = obj.optString("image_path")
        return listOfNotNull(legacy.takeIf { EndpointPolicy.legacyImagePath(id, it) })
    }
    val array = obj.optJSONArray("image_paths") ?: return emptyList()
    if (array.length() > MAX_PHOTOS) return emptyList()
    // Ignore malformed gallery metadata; the text of the post is still usable.
    return List(array.length()) { index ->
        val path = array.opt(index) as? String ?: return emptyList()
        if (!EndpointPolicy.imagePath(id, path, index)) return emptyList()
        path
    }
}

internal fun encodeMultipart(
    boundary: String, area: Area, body: String, attachments: List<ByteArray>,
): ByteArray = ByteArrayOutputStream().apply {
    validateAttachments(attachments)
    fun part(s: String) { write(s.toByteArray(Charsets.UTF_8)) }
    fun field(name: String, value: String) {
        part("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
    }
    field("area", area.code)
    field("body", body)
    attachments.forEachIndexed { index, photo ->
        part("--$boundary\r\nContent-Disposition: form-data; name=\"images\"; filename=\"photo-$index.jpg\"\r\n" +
            "Content-Type: image/jpeg\r\n\r\n")
        write(photo)
        part("\r\n")
    }
    part("--$boundary--\r\n")
}.toByteArray()
