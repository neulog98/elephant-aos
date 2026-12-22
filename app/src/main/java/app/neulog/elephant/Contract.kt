package app.neulog.elephant

import java.net.URI
import java.text.Normalizer
import java.time.Instant

enum class Area(val code: String, val displayName: String, val detail: String) {
    SILLIM("sillim", "신림권", "신림역·도림천 주변"),
    BONGCHEON("bongcheon", "봉천권", "봉천역·서울대입구역 주변");

    companion object {
        fun fromCode(code: String?) = entries.firstOrNull { it.code == code }
    }
}

data class Post(
    val id: String, val area: Area, val authorName: String, val body: String,
    val createdAt: Instant, val imagePaths: List<String> = emptyList(),
)

object PostBody {
    const val MIN = 10
    const val MAX = 140

    fun normalize(input: String): String =
        Normalizer.normalize(input, Normalizer.Form.NFC).trim(::edgeSpace)

    fun count(input: String): Int = normalize(input).let { it.codePointCount(0, it.length) }
    fun valid(input: String) = count(input) in MIN..MAX

    private fun edgeSpace(c: Char): Boolean =
        c in '\u0009'..'\u000D' || c == '\u0020' || c == '\u0085' || c == '\u00A0' ||
        c == '\u1680' || c in '\u2000'..'\u200A' || c == '\u2028' || c == '\u2029' ||
        c == '\u202F' || c == '\u205F' || c == '\u3000'
}

internal const val MAX_PHOTOS = 3

internal object EndpointPolicy {
    private val safeId = Regex("[A-Za-z0-9_-]{1,128}")
    private val bearer = Regex("[A-Za-z0-9._~+/=-]{1,2048}")

    fun base(input: String): URI? = runCatching { URI(input.trim()) }.getOrNull()?.takeIf {
        it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() &&
            it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null &&
            (it.rawPath.isEmpty() || it.rawPath == "/") && (it.port == -1 || it.port in 1..65535)
    }

    fun validToken(token: String) = bearer.matches(token)
    fun legacyImagePath(id: String, path: String?) =
        safeId.matches(id) && path == "/posts/$id/image"

    fun imagePath(id: String, path: String?, index: Int) =
        safeId.matches(id) && index in 0 until MAX_PHOTOS &&
            (path == "/posts/$id/images/$index" || (index == 0 && legacyImagePath(id, path)))
}
