package fr.dansmonchat.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

internal class OfflineSpaceException : IOException("Insufficient space for offline reading data")

internal class OfflineImageFiles(
    private val directory: File,
    private val disposableCache: File,
    private val download: suspend (HttpUrl) -> PublicBody,
) {
    private val access = Mutex()

    suspend fun save(source: String, record: suspend (name: String, bytes: Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val url = imageRequestUrl(source) ?: throw IOException("Invalid image URL")
            access.withLock {
                ensureDirectory()
                val name = cacheKey(url)
                val target = File(directory, name)
                val replacing = target.exists()
                if (replacing && validFile(target)) {
                    record(name, target.length())
                    return@withLock
                }
                val cached = try {
                    readCapped(File(disposableCache, name))?.takeIf(::validBytes)
                } catch (_: IOException) {
                    null
                }
                val bytes = cached ?: download(url).let { body ->
                    if (body.status !in 200..299) throw ReaderRequestException(RequestProblem.Service, body.status)
                    if (body.header("Content-Type")?.startsWith("image/", ignoreCase = true) != true ||
                        !validBytes(body.bytes)
                    ) throw ReaderRequestException(RequestProblem.Incomplete)
                    body.bytes
                }
                ensureActive()
                val used = files().filter { it != target && it.isFile }.sumOf(File::length)
                if (used > OFFLINE_LIMIT - bytes.size || directory.usableSpace < SPACE_MARGIN + bytes.size) {
                    throw OfflineSpaceException()
                }
                val temporary = File.createTempFile("$name-", ".part", directory)
                var published = false
                var failure: Throwable? = null
                try {
                    FileOutputStream(temporary).use { output ->
                        output.write(bytes)
                        output.fd.sync()
                    }
                    if (!validFile(temporary)) throw IOException("Invalid written image")
                    ensureActive()
                    withContext(NonCancellable) {
                        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                        published = true
                        record(name, target.length())
                    }
                } catch (error: Throwable) {
                    failure = error
                    // A repaired file can still be used by the ready batch if the new reference fails.
                    if (published && !replacing && target.exists() && !target.delete()) {
                        error.addSuppressed(IOException("Unable to remove unreferenced image"))
                    }
                    throw error
                } finally {
                    if (temporary.exists() && !temporary.delete()) {
                        val cleanup = IOException("Unable to remove temporary image")
                        if (failure != null) failure.addSuppressed(cleanup) else throw cleanup
                    }
                }
            }
        }

    suspend fun load(source: String, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val url = imageRequestUrl(source) ?: return@withContext null
        val file = File(directory, cacheKey(url))
        if (!file.isFile || file.length() !in 1L..MAX_IMAGE_BYTES.toLong()) null
        else decode(ImageDecoder.createSource(file), widthPx.coerceIn(1, 1080))
    }

    suspend fun checkFreeSpace() = withContext(Dispatchers.IO) {
        ensureDirectory()
        if (directory.usableSpace < SPACE_MARGIN) throw OfflineSpaceException()
    }

    suspend fun prune(referencedNames: suspend () -> Set<String>) = withContext(Dispatchers.IO) {
        access.withLock {
            if (!directory.exists()) return@withLock
            val references = referencedNames()
            for (file in files()) {
                if (file.isFile && removable(file.name, references) && !file.delete()
                ) throw IOException("Unable to remove offline image: ${file.name}")
            }
        }
    }

    suspend fun reclaimableBytes(referencedNames: suspend () -> Set<String>): Long = withContext(Dispatchers.IO) {
        access.withLock {
            if (!directory.exists()) return@withLock 0L
            val references = referencedNames()
            files().filter { removable(it.name, references) }
                .sumOf { file ->
                    try {
                        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                        if (attributes.isRegularFile) attributes.size() else 0L
                    } catch (_: NoSuchFileException) {
                        0L
                    }
                }
        }
    }

    private fun removable(name: String, references: Set<String>): Boolean =
        name !in references && (name.endsWith(".part") || name.endsWith(".img"))

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Unable to create image directory")
    }

    private fun files(): Array<File> = directory.listFiles() ?: throw IOException("Unable to list offline images")

    private fun validFile(file: File): Boolean =
        file.isFile && file.length() in 1L..MAX_IMAGE_BYTES.toLong() &&
            (decode(ImageDecoder.createSource(file), 1080)?.let { it.recycle(); true } == true)

    private fun validBytes(bytes: ByteArray): Boolean =
        bytes.size in 1..MAX_IMAGE_BYTES &&
            (decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), 1080)?.let { it.recycle(); true } == true)

    private fun readCapped(file: File): ByteArray? {
        if (!file.isFile || file.length() !in 1L..MAX_IMAGE_BYTES.toLong()) return null
        return file.inputStream().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_IMAGE_BYTES) return null
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    private companion object {
        const val OFFLINE_LIMIT = 64L * 1024 * 1024
        const val SPACE_MARGIN = 16L * 1024 * 1024
    }
}
