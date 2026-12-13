package androidx.media3.datasource

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.EOFException
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

class LocalhostZeroCopyDataSourceTest {

    private fun Socket.readRequestHeaders() {
        soTimeout = 5_000
        val reader = getInputStream().bufferedReader(Charsets.US_ASCII)
        while (true) {
            val line = reader.readLine() ?: throw EOFException("Incomplete HTTP request")
            if (line.isEmpty()) return
        }
    }

    @Test
    fun testOpenAndReadZeroCopy() {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort

        val expectedData = "Hello, zero-copy socket loopback data pipeline!"
        val responseHeaders = "HTTP/1.1 200 OK\r\n" +
                "Content-Length: ${expectedData.length}\r\n" +
                "Connection: close\r\n" +
                "\r\n"

        thread {
            serverSocket.accept().use { client ->
                client.readRequestHeaders()
                val out = client.getOutputStream()
                out.write(responseHeaders.toByteArray())
                out.write(expectedData.toByteArray())
                out.flush()
            }
        }

        val mockUri = mockk<Uri>()
        every { mockUri.host } returns "127.0.0.1"
        every { mockUri.port } returns port
        every { mockUri.path } returns "/stream.mp4"
        every { mockUri.query } returns null

        val dataSource = LocalhostZeroCopyDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(mockUri)
            .build()
        
        try {
            val bytesRemaining = dataSource.open(dataSpec)
            assertEquals(expectedData.length.toLong(), bytesRemaining)
            assertTrue(dataSource.supportsByteBufferRead())

            val buffer = ByteBuffer.allocateDirect(100)
            val bytesRead = dataSource.read(buffer, expectedData.length)
            assertEquals(expectedData.length, bytesRead)
            
            buffer.flip()
            val bytes = ByteArray(bytesRead)
            buffer.get(bytes)
            val actualData = String(bytes)
            assertEquals(expectedData, actualData)
        } finally {
            dataSource.close()
            serverSocket.close()
        }
    }

    @Test
    fun testCaseInsensitiveContentLengthAndPartialContent() {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort

        val expectedData = "Partial payload"
        val responseHeaders = "HTTP/1.1 206 Partial Content\r\n" +
                "cOnTeNt-LeNgTh: ${expectedData.length}\r\n" +
                "Connection: close\r\n" +
                "\r\n"

        thread {
            serverSocket.accept().use { client ->
                client.readRequestHeaders()
                val out = client.getOutputStream()
                out.write(responseHeaders.toByteArray())
                out.write(expectedData.toByteArray())
                out.flush()
            }
        }

        val mockUri = mockk<Uri>()
        every { mockUri.host } returns "127.0.0.1"
        every { mockUri.port } returns port
        every { mockUri.path } returns "/stream.mp4"
        every { mockUri.query } returns null

        val dataSource = LocalhostZeroCopyDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(mockUri)
            .build()
        
        try {
            val bytesRemaining = dataSource.open(dataSpec)
            assertEquals(expectedData.length.toLong(), bytesRemaining)

            val buffer = ByteBuffer.allocateDirect(100)
            val bytesRead = dataSource.read(buffer, expectedData.length)
            assertEquals(expectedData.length, bytesRead)
            
            buffer.flip()
            val bytes = ByteArray(bytesRead)
            buffer.get(bytes)
            assertEquals(expectedData, String(bytes))
        } finally {
            dataSource.close()
            serverSocket.close()
        }
    }

    @Test
    fun testExcessBytesHandling() {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort

        // 15 bytes of body
        val expectedData = "BufferLookAhead"
        val responseHeaders = "HTTP/1.1 200 OK\r\n" +
                "Content-Length: ${expectedData.length}\r\n" +
                "\r\n"

        thread {
            serverSocket.accept().use { client ->
                client.readRequestHeaders()
                val out = client.getOutputStream()
                val fullPayload = responseHeaders.toByteArray() + expectedData.toByteArray()
                out.write(fullPayload)
                out.flush()
            }
        }

        val mockUri = mockk<Uri>()
        every { mockUri.host } returns "127.0.0.1"
        every { mockUri.port } returns port
        every { mockUri.path } returns "/stream.mp4"
        every { mockUri.query } returns null

        val dataSource = LocalhostZeroCopyDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(mockUri)
            .build()
        
        try {
            val bytesRemaining = dataSource.open(dataSpec)
            assertEquals(expectedData.length.toLong(), bytesRemaining)

            val buffer = ByteBuffer.allocateDirect(100)
            val bytesRead = dataSource.read(buffer, expectedData.length)
            assertEquals(expectedData.length, bytesRead)
            
            buffer.flip()
            val bytes = ByteArray(bytesRead)
            buffer.get(bytes)
            assertEquals(expectedData, String(bytes))
        } finally {
            dataSource.close()
            serverSocket.close()
        }
    }

    @Test
    fun testHttpError404() {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort

        val responseHeaders = "HTTP/1.1 404 Not Found\r\n" +
                "Content-Length: 0\r\n" +
                "\r\n"

        thread {
            serverSocket.accept().use { client ->
                client.readRequestHeaders()
                val out = client.getOutputStream()
                out.write(responseHeaders.toByteArray())
                out.flush()
            }
        }

        val mockUri = mockk<Uri>()
        every { mockUri.host } returns "127.0.0.1"
        every { mockUri.port } returns port
        every { mockUri.path } returns "/stream.mp4"
        every { mockUri.query } returns null

        val dataSource = LocalhostZeroCopyDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(mockUri)
            .build()
        
        try {
            assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) {
                dataSource.open(dataSpec)
            }
        } finally {
            dataSource.close()
            serverSocket.close()
        }
    }
}
