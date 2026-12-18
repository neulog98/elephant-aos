package app.neulog.elephant

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.ColorSpace
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max

internal suspend fun importPhoto(resolver: ContentResolver, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(w > 0 && h > 0 && w.toLong() * h <= 64_000_000L)
            val scale = minOf(1.0, 1600.0 / max(w, h))
            decoder.setTargetSize(max(1, (w * scale).toInt()), max(1, (h * scale).toInt()))
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
            val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            try {
                android.graphics.Canvas(flat).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(bitmap, 0f, 0f, null)
                }
                for (quality in listOf(88, 76, 62, 48, 32)) {
                    val bytes = ByteArrayOutputStream().use { out ->
                        check(flat.compress(Bitmap.CompressFormat.JPEG, quality, out))
                        out.toByteArray()
                    }
                    if (bytes.size in 1..MAX_PHOTO_BYTES) return@withContext bytes
                }
                error("Photo cannot fit the byte limit")
            } finally {
                flat.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

@SuppressLint("MissingPermission")
internal suspend fun suggestArea(context: Context): Area? {
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val provider = LocationManager.NETWORK_PROVIDER
    if (!manager.isProviderEnabled(provider)) return null
    return try {
        val location = if (Build.VERSION.SDK_INT >= 30) {
            withTimeoutOrNull(4_000) {
                suspendCancellableCoroutine<Location?> { continuation ->
                    val signal = CancellationSignal()
                    continuation.invokeOnCancellation { signal.cancel() }
                    try {
                        manager.getCurrentLocation(provider, signal, context.mainExecutor) {
                            if (continuation.isActive) continuation.resume(it)
                        }
                    } catch (_: SecurityException) {
                        if (continuation.isActive) continuation.resume(null)
                    } catch (_: IllegalArgumentException) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
        } else null
        location?.let(::matchDemoArea)
    } catch (_: SecurityException) {
        null
    }
}

private fun matchDemoArea(loc: Location): Area? {
    // Public landmark centers approximating demo areas, not user locations or administrative boundaries.
    fun distance(lat: Double, lon: Double): Float =
        FloatArray(1).also { Location.distanceBetween(loc.latitude, loc.longitude, lat, lon, it) }[0]
    if (!loc.hasAccuracy() || loc.accuracy !in 0f..1_000f) return null
    val sillim = distance(37.4842, 126.9297)
    val bongcheon = distance(37.4825, 126.9438)
    if (minOf(sillim, bongcheon) > 900f || kotlin.math.abs(sillim - bongcheon) < max(250f, loc.accuracy)) return null
    return if (sillim < bongcheon) Area.SILLIM else Area.BONGCHEON
}
