package fr.dansmonchat.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val IMAGE_CACHE_BYTES = 32L * 1024 * 1024
internal const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
private const val READING_IMAGE_WIDTH = 1080
private const val MAX_DECODED_PIXELS = 3_200_000.0
private const val MAX_DECODED_EDGE = 4096.0
private const val SOURCE_HOST = "danstonchat.com"
private val sourceHosts = setOf(SOURCE_HOST, "www.danstonchat.com")
private val cdnHosts = setOf("i0.wp.com", "i1.wp.com", "i2.wp.com", "i3.wp.com")

internal sealed interface QuoteImageResult {
    data class Ready(val bitmap: Bitmap) : QuoteImageResult
    data class Failed(val problem: RequestProblem) : QuoteImageResult
    data object ConsentRequired : QuoteImageResult
    data object Unavailable : QuoteImageResult
}

internal fun interface QuoteImageLoader {
    suspend fun load(source: String, widthPx: Int, explicit: Boolean): QuoteImageResult
}

internal interface QuoteImageCache {
    suspend fun byteCount(): Long
    suspend fun resetWith(resetReadingData: suspend () -> Unit): Boolean
    suspend fun finishReset(): Boolean
}

internal class CachedQuoteImages(
    private val directory: File,
    private val requests: ReaderRequests,
    private val consentRequired: () -> Boolean,
    private val cacheQuota: () -> Long,
    private val offlineImage: suspend (String, Int) -> Bitmap? = { _, _ -> null },
    private val readImage: suspend (HttpUrl, suspend (String?) -> Unit) -> PublicBody,
) : QuoteImageLoader, QuoteImageCache {
    private val access = Mutex()
    private val discarded = File(directory.parentFile, "${directory.name}.discarded")
    @Volatile
    private var generation = 0L

    override suspend fun load(source: String, widthPx: Int, explicit: Boolean): QuoteImageResult {
        val startedAt = generation
        return withContext(Dispatchers.IO) {
            offlineImage(source, widthPx)?.let { return@withContext QuoteImageResult.Ready(it) }
            val url = imageRequestUrl(source) ?: return@withContext QuoteImageResult.Unavailable
            access.withLock {
                if (startedAt != generation) return@withLock QuoteImageResult.Unavailable
                val targetWidth = widthPx.coerceIn(1, READING_IMAGE_WIDTH)
                val file = File(directory, cacheKey(url))
                if (file.isFile) {
                    val bitmap = if (file.length() in 1L..MAX_IMAGE_BYTES.toLong()) {
                        decode(ImageDecoder.createSource(file), targetWidth)
                    } else null
                    if (bitmap != null) {
                        file.setLastModified(System.currentTimeMillis())
                        return@withLock QuoteImageResult.Ready(bitmap)
                    }
                    file.delete()
                }
                try {
                    val body = requests.request { rateLimit ->
                        if (!explicit && consentRequired()) return@request null
                        readImage(url, rateLimit).also {
                            requirePublicSuccess(it.status, it.header("Retry-After"), rateLimit)
                        }
                    } ?: return@withLock QuoteImageResult.ConsentRequired
                    if (body.header("Content-Type")?.startsWith("image/", ignoreCase = true) != true ||
                        body.bytes.size !in 1..MAX_IMAGE_BYTES
                    ) return@withLock QuoteImageResult.Failed(RequestProblem.Incomplete)
                    val bitmap = decode(ImageDecoder.createSource(ByteBuffer.wrap(body.bytes)), targetWidth)
                        ?: return@withLock QuoteImageResult.Failed(RequestProblem.Incomplete)
                    ensureActive()
                    save(file, body.bytes)
                    QuoteImageResult.Ready(bitmap)
                } catch (error: ReaderRequestException) {
                    QuoteImageResult.Failed(error.problem)
                } catch (_: IOException) {
                    QuoteImageResult.Failed(RequestProblem.Service)
                }
            }
        }
    }

    override suspend fun byteCount(): Long = withContext(Dispatchers.IO) {
        access.withLock {
            listOf(directory, discarded).sumOf { folder ->
                if (!folder.exists()) 0L
                else (folder.listFiles() ?: throw IOException("Unable to read the image cache"))
                    .filter { it.isFile }.sumOf(File::length)
            }
        }
    }

    override suspend fun resetWith(resetReadingData: suspend () -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            access.withLock {
                if (!deleteDiscarded()) throw IOException("Unable to remove the previous reset's image files")
                val staged = directory.exists()
                if (staged && !directory.renameTo(discarded)) throw IOException("Unable to stage the image cache")
                try {
                    resetReadingData()
                } catch (failure: Exception) {
                    if (staged && !discarded.renameTo(directory)) {
                        failure.addSuppressed(IOException("Unable to restore the image cache"))
                    }
                    throw failure
                }
                generation++
                deleteDiscarded()
            }
        }

    override suspend fun finishReset(): Boolean = withContext(Dispatchers.IO) {
        access.withLock { deleteDiscarded() }
    }

    private fun save(file: File, bytes: ByteArray) {
        if (!deleteDiscarded()) return
        val limit = cacheQuota().coerceIn(0, IMAGE_CACHE_BYTES)
        if (bytes.size > limit || (!directory.isDirectory && !directory.mkdirs())) return
        val files = directory.listFiles() ?: return
        files.filter { it.name.endsWith(".part") }.forEach { it.delete() }
        val entries = files.filter { it.name.endsWith(".img") && it.isFile }
        var used = entries.sumOf(File::length)
        for (entry in entries.sortedBy(File::lastModified)) {
            if (used + bytes.size <= limit) break
            val size = entry.length()
            if (entry.delete()) used -= size
        }
        if (used + bytes.size > limit) return

        val temporary = File(directory, "${file.name}.part")
        try {
            temporary.writeBytes(bytes)
            temporary.renameTo(file)
        } catch (_: IOException) {
            // The current bitmap is still usable if Android cannot cache its source.
        } finally {
            temporary.delete()
        }
    }

    private fun deleteDiscarded(): Boolean = try {
        !discarded.exists() || discarded.deleteRecursively()
    } catch (_: SecurityException) {
        false
    }
}

internal fun imageRequestUrl(source: String): HttpUrl? {
    val url = source.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.pathSegments.any { it == "." || it == ".." || '/' in it || '\\' in it }
    ) return null
    val path = url.encodedPath
    val builder = url.newBuilder().fragment(null)
    if (url.host in sourceHosts && path.startsWith("/wp-content/uploads/")) return builder.host(SOURCE_HOST).build()
    if (url.host !in cdnHosts || sourceHosts.none { path.startsWith("/$it/wp-content/uploads/") }) return null
    if (url.queryParameterNames.all { it == "w" || it == "ssl" }) {
        val width = url.queryParameter("w")?.toIntOrNull()?.coerceIn(1, READING_IMAGE_WIDTH)
        builder.setQueryParameter("w", (width ?: READING_IMAGE_WIDTH).toString())
    }
    return builder.build()
}

internal fun cacheKey(url: HttpUrl): String =
    MessageDigest.getInstance("SHA-256").digest(url.toString().toByteArray()).toHexString() + ".img"

internal fun decode(source: ImageDecoder.Source, width: Int): Bitmap? = try {
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val size = info.size
        val scale = minOf(
            1.0,
            width.toDouble() / size.width,
            MAX_DECODED_EDGE / size.height,
            sqrt(MAX_DECODED_PIXELS / (size.width.toDouble() * size.height)),
        )
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(
            (size.width * scale).roundToInt().coerceAtLeast(1),
            (size.height * scale).roundToInt().coerceAtLeast(1),
        )
    }
} catch (_: IOException) {
    null
}
