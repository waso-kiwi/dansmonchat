package fr.dansmonchat

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.storage.StorageManager
import androidx.room.Room
import fr.dansmonchat.data.CachedQuoteImages
import fr.dansmonchat.data.DansTonChatApi
import fr.dansmonchat.data.HttpPublicTransport
import fr.dansmonchat.data.IMAGE_CACHE_BYTES
import fr.dansmonchat.data.MAX_IMAGE_BYTES
import fr.dansmonchat.data.OfflineBatchStore
import fr.dansmonchat.data.OfflineDownloadManager
import fr.dansmonchat.data.OfflineDownloads
import fr.dansmonchat.data.OfflineImageFiles
import fr.dansmonchat.data.OfflineWaiting
import fr.dansmonchat.data.QuoteImageCache
import fr.dansmonchat.data.QuoteImageLoader
import fr.dansmonchat.data.ReaderDatabase
import fr.dansmonchat.data.ReaderRepository
import fr.dansmonchat.data.ReaderRequests
import fr.dansmonchat.data.ReadingPositionWriter
import fr.dansmonchat.data.RequestCooldown
import fr.dansmonchat.data.RoomReaderRepository
import fr.dansmonchat.data.requirePublicSuccess
import fr.dansmonchat.model.OfflinePhase
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient

open class ReaderApplication : Application() {
    private val storageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal val readingPositionWriter by lazy {
        ReadingPositionWriter(storageScope, readerRepository::savePosition)
    }

    private val database by lazy { Room.databaseBuilder(this, ReaderDatabase::class.java, "reader.db").build() }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    internal fun isOnline(): Boolean = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
    private val transport by lazy { HttpPublicTransport(client) }
    private val requests by lazy {
        val dao = database.readerDao()
        ReaderRequests(
            online = ::isOnline,
            loadRetryDeadline = dao::retryDeadline,
            saveRetryDeadline = { dao.putRetryDeadline(RequestCooldown(retryAt = it)) },
        )
    }

    internal open val readerRepository: ReaderRepository by lazy {
        RoomReaderRepository(database, api)
    }

    private val api by lazy { DansTonChatApi(transport, requests) }

    private val offlineFiles by lazy {
        OfflineImageFiles(File(noBackupFilesDir, "offline-images"), File(cacheDir, "quote-images")) { url ->
            requests.request { rateLimit ->
                transport.getBytes(url, "image/*", MAX_IMAGE_BYTES, rateLimit).also {
                    requirePublicSuccess(it.status, it.header("Retry-After"), rateLimit)
                }
            }
        }
    }

    private val transfers by lazy {
        OfflineDownloadManager(OfflineBatchStore(database), offlineFiles, api, AndroidOfflineSchedule(this))
    }

    internal open val offlineDownloads: OfflineDownloads get() = transfers

    internal open suspend fun prepareOffline(
        id: Long,
        networks: StateFlow<Network?>,
        allowMetered: Boolean,
        stopped: () -> OfflinePhase,
    ): Boolean {
        var previous: Network? = null
        var bound: OkHttpClient? = null
        return transfers.prepare(id, connection = {
            val network = networks.value
            val capabilities = network?.let(connectivity::getNetworkCapabilities)
            if (network == null || capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
                throw OfflineWaiting(OfflinePhase.WaitingNetwork)
            }
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                if (!allowMetered) throw OfflineWaiting(OfflinePhase.Metered)
                if (connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
                    throw OfflineWaiting(OfflinePhase.DataSaver)
                }
            }
            if (network != previous) {
                bound = client.newBuilder().socketFactory(network.socketFactory)
                    .dns { host -> network.getAllByName(host).toList() }.build()
                previous = network
            }
            bound
        }, stopped = stopped)
    }

    private val quoteImages by lazy {
        CachedQuoteImages(
            File(cacheDir, "quote-images"),
            requests,
            consentRequired = {
                connectivity.isActiveNetworkMetered &&
                    connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            },
            cacheQuota = ::imageCacheQuota,
            offlineImage = offlineFiles::load,
        ) { url, rateLimit ->
            transport.getBytes(url, "image/*", MAX_IMAGE_BYTES, rateLimit)
        }
    }

    internal open val quoteImageLoader: QuoteImageLoader get() = quoteImages

    internal open val quoteImageCache: QuoteImageCache get() = quoteImages

    private fun imageCacheQuota(): Long = try {
        val storage = getSystemService(StorageManager::class.java)
        storage.getCacheQuotaBytes(storage.getUuidForPath(cacheDir))
    } catch (_: IOException) {
        IMAGE_CACHE_BYTES
    } catch (_: SecurityException) {
        IMAGE_CACHE_BYTES
    }
}
