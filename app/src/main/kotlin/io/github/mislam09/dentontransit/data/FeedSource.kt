package io.github.mislam09.dentontransit.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.FileSystemException
import kotlin.coroutines.coroutineContext

/** What the server said about the copy of the feed it last sent, returned to it to ask for changes only. */
data class FeedValidators(val etag: String?, val lastModified: String?)

sealed interface FetchResult {
    data object NotModified : FetchResult

    data class Downloaded(val validators: FeedValidators) : FetchResult
}

/** The server answered, but not with a feed. */
class FeedServerException(val status: Int) : IOException("The server answered with status $status")

fun interface FeedSource {
    /**
     * Writes the current feed to [destination], unless it is still the one described by [known].
     * @throws FileSystemException when [destination] cannot be written.
     * @throws IOException when the feed cannot be fetched whole.
     */
    suspend fun fetch(known: FeedValidators?, destination: File): FetchResult
}

class HttpFeedSource(private val url: String) : FeedSource {
    override suspend fun fetch(known: FeedValidators?, destination: File): FetchResult = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            known?.etag?.let { connection.setRequestProperty("If-None-Match", it) }
            known?.lastModified?.let { connection.setRequestProperty("If-Modified-Since", it) }
            when (val status = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> FetchResult.NotModified
                HttpURLConnection.HTTP_OK -> {
                    save(connection, destination)
                    FetchResult.Downloaded(
                        FeedValidators(connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified")),
                    )
                }
                else -> throw FeedServerException(status)
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun save(connection: HttpURLConnection, destination: File) {
        val expected = connection.contentLengthLong
        var received = 0L
        connection.inputStream.use { input ->
            storing(destination) { destination.outputStream() }.use { output ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    received += count
                    if (received > MAXIMUM_BYTES) throw IOException("The feed is larger than $MAXIMUM_BYTES bytes")
                    storing(destination) { output.write(buffer, 0, count) }
                }
            }
        }
        if (expected >= 0 && received != expected) throw IOException("Received $received of $expected bytes")
    }

    /** Runs a [step] that only touches storage. A full phone gives a plain [IOException], as a lost connection does. */
    private inline fun <T> storing(file: File, step: () -> T): T = try {
        step()
    } catch (e: IOException) {
        throw FileSystemException(file.path, null, e.message).apply { initCause(e) }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_BYTES = 16 * 1024
        const val MAXIMUM_BYTES = 64L * 1024 * 1024
    }
}
