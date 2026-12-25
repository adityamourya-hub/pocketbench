package io.github.adityamouryahub.pocketbench.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class RemoteFileTest {
    /** Answers each request with whatever [answer] returns for its first line, then closes. */
    private fun <T> withServer(answer: (String) -> String, use: (String) -> T): T =
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        server.accept().use { socket ->
                            val reader = socket.getInputStream().bufferedReader()
                            val request = reader.readLine()
                            while (reader.readLine().isNotEmpty()) Unit
                            socket.getOutputStream().write(answer(request).replace("\n", "\r\n").toByteArray())
                        }
                    }
                }
            }
            use("http://127.0.0.1:${server.localPort}")
        }

    @Test
    fun `the size comes from the final address after redirects`() {
        val size =
            withServer({ request ->
                if ("/a.gguf" in request) {
                    "HTTP/1.1 302 Found\nLocation: /cdn\nContent-Length: 17\nConnection: close\n\n"
                } else {
                    "HTTP/1.1 200 OK\nContent-Length: 153406304\nConnection: close\n\n"
                }
            }) { RemoteFile.size("$it/a.gguf") }
        assertEquals(153_406_304L, size)
    }

    @Test
    fun `a server that hides the length is asked for one byte instead`() {
        val size =
            withServer({ request ->
                if (request.startsWith("HEAD")) {
                    "HTTP/1.1 200 OK\nConnection: close\n\n"
                } else {
                    "HTTP/1.1 206 Partial Content\nContent-Range: bytes 0-0/5000000000\nContent-Length: 1\nConnection: close\n\nx"
                }
            }) { RemoteFile.size("$it/a.gguf") }
        assertEquals(5_000_000_000L, size)
    }

    @Test
    fun `a missing file is explained`() {
        val error =
            withServer({ "HTTP/1.1 404 Not Found\nContent-Length: 0\nConnection: close\n\n" }) { url ->
                runCatching { RemoteFile.size("$url/a.gguf") }.exceptionOrNull()
            }
        assertTrue("$error", error is IOException && "404" in error.message.orEmpty())
    }
}
