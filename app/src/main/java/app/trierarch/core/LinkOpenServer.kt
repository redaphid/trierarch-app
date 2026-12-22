package app.trierarch.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Lets the guest open a web link in Android's browser: `POST /open` with the
 * URL as the body, on loopback only (the guest shares it). Requests carrying an
 * Origin header come from a web page and are refused. Android only lets this
 * start the browser while Trierarch is on screen.
 */
class LinkOpenServer(private val context: Context) {
    private var socket: ServerSocket? = null

    fun start() {
        if (socket != null) return
        val server = try {
            ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"))
        } catch (error: Exception) {
            Log.w(TAG, "port $PORT unavailable", error)
            return
        }
        socket = server
        thread(name = "link-open", isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use(::serve)
                } catch (error: Exception) {
                    if (!server.isClosed) Log.w(TAG, "request failed", error)
                }
            }
        }
    }

    fun stop() {
        socket?.close()
        socket = null
    }

    private fun serve(client: Socket) {
        client.soTimeout = 2000
        val status = handle(client.getInputStream())
        client.getOutputStream().write(
            "HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
        )
    }

    private fun handle(input: InputStream): String {
        if (readLine(input)?.startsWith("POST /open ") != true) return "404 Not Found"
        var length = 0
        while (true) {
            val line = readLine(input) ?: return "400 Bad Request"
            if (line.isEmpty()) break
            val name = line.substringBefore(':').trim().lowercase()
            if (name == "origin") return "403 Forbidden"
            if (name == "content-length") length = line.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        if (length !in 1..MAX_URL) return "400 Bad Request"
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(body, read, length - read)
            if (count < 0) return "400 Bad Request"
            read += count
        }
        val uri = Uri.parse(String(body, Charsets.UTF_8).trim())
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return "400 Bad Request"
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            "200 OK"
        } catch (error: Exception) {
            Log.w(TAG, "no app opened the link", error)
            "500 Internal Server Error"
        }
    }

    /** One CRLF-terminated header line, or null at end of stream or when too long. */
    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (line.length <= MAX_URL) {
            val byte = input.read()
            if (byte < 0) return null
            if (byte == '\n'.code) return line.toString().trimEnd('\r')
            line.append(byte.toChar())
        }
        return null
    }

    private companion object {
        const val TAG = "TrierarchLinks"
        const val PORT = 8767
        const val MAX_URL = 8192
    }
}
