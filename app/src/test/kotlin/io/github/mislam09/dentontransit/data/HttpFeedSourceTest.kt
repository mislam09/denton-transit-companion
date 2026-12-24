package io.github.mislam09.dentontransit.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.FileSystemException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Runs the downloader against a real local HTTP server. */
class HttpFeedSourceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var respond: (HttpExchange) -> Unit = {}
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/feed.zip") { exchange -> exchange.use { respond(it) } }
        start()
    }
    private val source = HttpFeedSource("http://${server.address.hostString}:${server.address.port}/feed.zip")
    private val body = ByteArray(100_000) { it.toByte() }

    @After
    fun stop() = server.stop(0)

    @Test
    fun `the whole feed is saved with its validators`() = runTest {
        respond = {
            it.responseHeaders["ETag"] = "\"v1\""
            it.responseHeaders["Last-Modified"] = "Thu, 17 Dec 2026 13:48:28 GMT"
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.write(body)
        }
        val file = folder.newFile()
        assertEquals(
            FetchResult.Downloaded(FeedValidators("\"v1\"", "Thu, 17 Dec 2026 13:48:28 GMT")), source.fetch(null, file),
        )
        assertContentEquals(body, file.readBytes())
    }

    @Test
    fun `known validators are sent and an unchanged feed is not downloaded`() = runTest {
        respond = {
            val unchanged = it.requestHeaders.getFirst("If-None-Match") == "\"v1\"" &&
                it.requestHeaders.getFirst("If-Modified-Since") == "yesterday"
            it.sendResponseHeaders(if (unchanged) 304 else 200, -1)
        }
        assertEquals(FetchResult.NotModified, source.fetch(FeedValidators("\"v1\"", "yesterday"), folder.newFile()))
    }

    @Test
    fun `an error status is told apart from a lost connection`() = runTest {
        respond = { it.sendResponseHeaders(503, -1) }
        assertEquals(503, assertFailsWith<FeedServerException> { source.fetch(null, folder.newFile()) }.status)
        server.stop(0)
        val lost = assertFailsWith<IOException> { source.fetch(null, folder.newFile()) }
        assertEquals(false, lost is FeedServerException)
    }

    @Test
    fun `a file that cannot be opened or written is told apart from a lost connection`() = runTest {
        respond = {
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.write(body)
        }
        assertFailsWith<FileSystemException> { source.fetch(null, File(folder.root, "missing/feed.zip")) }
        val full = File("/dev/full") // Linux has a file that behaves like one on a full disk.
        if (full.exists()) assertFailsWith<FileSystemException> { source.fetch(null, full) }
    }

    @Test
    fun `a connection that drops partway is a failure`() = runTest {
        respond = {
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.write(body, 0, 1000)
            it.responseBody.flush()
        }
        val dropped = assertFailsWith<IOException> { source.fetch(null, folder.newFile()) }
        assertEquals(false, dropped is FileSystemException)
    }
}
