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
    suspend fun create(area: Area, body: String, photo: ByteArray?): Post
    suspend fun photo(post: Post): ByteArray?
}

class PostsFailure(val status: Int? = null, val ambiguousWrite: Boolean = false) : Exception()

class DemoPosts : Posts {
    private val posts = mutableListOf(
        Post("demo-003", Area.SILLIM, "도림천집", "도림천 산책길에 물웅덩이가 있어요. 자전거는 내려서 지나가면 좋아요.", Instant.now().minusSeconds(480)),
        Post("demo-002", Area.SILLIM, "시장앞", "신림역 근처에 아침 일찍 문 여는 카페가 있을까요?", Instant.now().minusSeconds(1_920)),
        Post("demo-001", Area.BONGCHEON, "파란우산", "봉천역 근처에 우산 수리 맡길 만한 곳을 찾고 있어요.", Instant.now().minusSeconds(3_600)),
    )
    private val photos = mutableMapOf<String, ByteArray>()

    override suspend fun list(area: Area): List<Post> =
        posts.filter { it.area == area }.sortedByDescending { it.createdAt }.take(20)

    override suspend fun create(area: Area, body: String, photo: ByteArray?): Post {
        val normalized = PostBody.normalize(body)
        if (!PostBody.valid(normalized)) throw PostsFailure(422)
        val id = UUID.randomUUID().toString()
        if (photo != null) photos[id] = photo
        return Post(id, area, "동네 이웃", normalized, Instant.now(),
            if (photo == null) null else "/posts/" + id + "/image").also { posts.add(it) }
    }

    override suspend fun photo(post: Post): ByteArray? = photos[post.id]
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

    override suspend fun create(area: Area, body: String, photo: ByteArray?): Post =
        withContext(Dispatchers.IO) {
            val normalized = PostBody.normalize(body)
            if (!PostBody.valid(normalized)) throw PostsFailure(422)
            if (photo != null && photo.size !in 1..MAX_PHOTO_BYTES) throw PostsFailure(413)
            val boundary = "Elephant-" + UUID.randomUUID().toString()
            val type = if (photo == null) "application/json; charset=utf-8" else
                "multipart/form-data; boundary=" + boundary
            val bytes = if (photo == null)
                JSONObject().put("area", area.code).put("body", normalized).toString().toByteArray(Charsets.UTF_8)
            else multipart(boundary, area, normalized, photo)
            val response = request("/posts", bytes, type)
            val saved = try {
                decode(JSONObject(response.toString(Charsets.UTF_8)))
            } catch (_: Exception) {
                throw PostsFailure(ambiguousWrite = true)
            }
            if (saved.area != area) throw PostsFailure(ambiguousWrite = true)
            saved
        }

    override suspend fun photo(post: Post): ByteArray? = withContext(Dispatchers.IO) {
        val path = post.imagePath
        if (path == null || !EndpointPolicy.imagePath(post.id, path)) return@withContext null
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
        val path = obj.optString("image_path").takeIf { EndpointPolicy.imagePath(id, it) }
        return Post(id, area, obj.getString("authorName"), obj.getString("body"),
            Instant.parse(obj.getString("createdAt")), path)
    }

    private fun multipart(boundary: String, area: Area, body: String, photo: ByteArray): ByteArray =
        ByteArrayOutputStream().apply {
            fun part(s: String) { write(s.toByteArray(Charsets.UTF_8)) }
            fun field(name: String, value: String) {
                part("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name +
                    "\"\r\n\r\n" + value + "\r\n")
            }
            field("area", area.code)
            field("body", body)
            part("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"photo.jpg\"\r\n" +
                "Content-Type: image/jpeg\r\n\r\n")
            write(photo)
            part("\r\n--" + boundary + "--\r\n")
        }.toByteArray()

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
