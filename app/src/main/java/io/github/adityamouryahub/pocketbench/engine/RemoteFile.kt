package io.github.adityamouryahub.pocketbench.engine

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

/**
 * Finds out how large a download is. The SDK refuses to download a file of unknown size, and its own
 * check comes back empty for some servers, so the app looks first and tells it.
 */
object RemoteFile {
    /** Blocking. Throws with a message fit to show when the file cannot be reached. */
    fun size(url: String): Long {
        try {
            open(url, "HEAD").use { connection ->
                if (connection.responseCode in 200..299) connection.contentLengthLong.takeIf { it > 0 }?.let { return it }
            }
            open(url, "GET", range = "bytes=0-0").use { connection ->
                val code = connection.responseCode
                if (code !in 200..299) throw IOException(explain(code))
                val total = connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                return total ?: throw IOException("The server does not say how large the file is.")
            }
        } catch (_: UnknownHostException) {
            throw IOException("No connection to ${URL(url).host}. Is the phone online?")
        }
    }

    private fun explain(code: Int) =
        when (code) {
            401, 403 -> "The server denied access ($code). The model may require an account."
            404 -> "There is no file at that address (404)."
            else -> "The server answered with an error ($code)."
        }

    private fun open(url: String, method: String, range: String? = null): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            // Compression would hide the real length.
            setRequestProperty("Accept-Encoding", "identity")
            range?.let { setRequestProperty("Range", it) }
        }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T =
        try {
            block(this)
        } finally {
            disconnect()
        }

    private const val TIMEOUT_MS = 20_000
}
