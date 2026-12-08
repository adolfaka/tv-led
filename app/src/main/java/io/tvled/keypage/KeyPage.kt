package io.tvled.keypage

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A temporary page on the local network: the phone scans the QR code and sends a form (the Yandex token, or a new
 * light's code and Wi-Fi), the TV checks it and answers right on the page.
 *
 * The address has a random path, the page lives for [LIFETIME_MS] and closes after the first
 * accepted key. A rejected key can be sent again.
 */
class KeyPage private constructor(
    address: InetAddress,
    /** The page, with an error from the last try or none. */
    private val form: (String?) -> ByteArray,
    /** The sent form's fields, by name ("" when missing). */
    private val check: ((String) -> String) -> Reply,
    private val onClosed: (accepted: Boolean) -> Unit,
) : Closeable {

    data class Reply(val ok: Boolean, val message: String)

    private val path = "/" + randomId()
    private val server = ServerSocket(0, MAX_PENDING, address)
    val url = "http://${address.hostAddress}:${server.localPort}$path"
    val expiresAt = SystemClock.elapsedRealtime() + LIFETIME_MS

    @Volatile private var closed = false
    private val accepted = AtomicBoolean()
    private val active = AtomicInteger()
    private val checking = Any()

    init {
        thread(isDaemon = true, name = "KeyPage") { serve() }
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
    }

    private fun serve() {
        var requests = 0
        try {
            while (!closed) {
                val left = expiresAt - SystemClock.elapsedRealtime()
                if (left <= 0 || requests >= MAX_REQUESTS) break
                server.soTimeout = left.coerceAtMost(30_000).toInt()
                val socket = try {
                    server.accept()
                } catch (e: SocketTimeoutException) {
                    continue
                }
                requests++
                if (active.incrementAndGet() > MAX_ACTIVE) {
                    active.decrementAndGet()
                    socket.close()
                    continue
                }
                thread(isDaemon = true, name = "KeyPage answer") {
                    try {
                        socket.use { answer(it) }
                    } catch (e: Exception) {
                        // Whatever a request holds, it must not take the app down with it.
                        Log.d(TAG, "answer: $e")
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
        } catch (e: IOException) {
            if (!closed) Log.w(TAG, "server: ${e.message}")
        } finally {
            close()
            onClosed(accepted.get())
        }
    }

    private fun answer(socket: Socket) {
        socket.soTimeout = 10_000
        // A whole request within this time: someone sending a byte now and then can't hold the page's few slots.
        val deadline = SystemClock.elapsedRealtime() + REQUEST_MS
        val input = socket.getInputStream()
        val out = socket.getOutputStream()
        val head = readHead(input, deadline) ?: return
        val requestLine = head.substringBefore("\r\n").split(" ")
        val method = requestLine.getOrNull(0).orEmpty()
        val target = requestLine.getOrNull(1).orEmpty().substringBefore('?')

        if (target != path) return respond(out, "404 Not Found", Html.text.notFound.toByteArray(), "text/plain")
        when (method) {
            "GET", "HEAD" -> return respond(out, "200 OK", if (method == "HEAD") ByteArray(0) else form(null))
            "POST" -> Unit
            else -> return respond(out, "405 Method Not Allowed", ByteArray(0), "text/plain")
        }

        val length = Regex("""(?im)^content-length:\s*(\d+)""").find(head)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        if (length !in 0..MAX_BODY) return respond(out, "413 Payload Too Large", ByteArray(0), "text/plain")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            if (SystemClock.elapsedRealtime() > deadline) throw IOException("too slow")
            val n = input.read(body, read, length - read)
            if (n < 0) throw IOException("cut short")
            read += n
        }
        val fields = String(body, Charsets.US_ASCII)

        val reply = synchronized(checking) {
            if (closed || accepted.get()) Reply(false, Html.text.expired)
            else check { formField(fields, it) }.also { if (it.ok) accepted.set(true) }
        }
        respond(out, "200 OK", if (reply.ok) Html.done(reply.message) else form(reply.message))
        if (reply.ok) close()
    }

    private fun readHead(input: InputStream, deadline: Long): String? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        val end = "\r\n\r\n"
        while (buf.size() < MAX_HEAD) {
            if (SystemClock.elapsedRealtime() > deadline) throw IOException("too slow")
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            matched = if (b.toChar() == end[matched]) matched + 1 else if (b == '\r'.code) 1 else 0
            if (matched == end.length) return buf.toString(Charsets.ISO_8859_1.name())
        }
        return null
    }

    private fun respond(out: OutputStream, status: String, body: ByteArray, type: String = "text/html") {
        val head = "HTTP/1.1 $status\r\n" +
            "Content-Type: $type; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            // Only the page's own inline style and script, forms only to itself, never inside another site's frame.
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; " +
            "form-action 'self'; base-uri 'none'; frame-ancestors 'none'\r\n" +
            "X-Frame-Options: DENY\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    companion object {
        /** A field of a form (application/x-www-form-urlencoded); "" when it's missing or not well encoded. */
        internal fun formField(form: String, name: String): String =
            form.split('&').firstNotNullOfOrNull { part ->
                val k = part.substringBefore('=')
                if (k == name) runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
                else null
            }.orEmpty()

        private const val TAG = "KeyPage"
        const val LIFETIME_MS = 5 * 60_000L
        private const val MAX_PENDING = 4
        private const val MAX_ACTIVE = 4
        private const val MAX_REQUESTS = 100
        private const val MAX_HEAD = 8 * 1024
        private const val MAX_BODY = 4 * 1024
        private const val REQUEST_MS = 20_000L

        /** The Yandex token's page; null when the TV has no address on a local network. */
        fun open(context: Context, check: (String) -> Reply, onClosed: (Boolean) -> Unit): KeyPage? =
            open(context, Html::form, { field -> check(field("key")) }, onClosed)

        /** A page with [form] whose answer [check] reads; null when the TV has no address on a local network. */
        fun open(
            context: Context,
            form: (String?) -> ByteArray,
            check: ((String) -> String) -> Reply,
            onClosed: (Boolean) -> Unit,
        ): KeyPage? {
            val address = lanAddress(context) ?: return null
            return runCatching { KeyPage(address, form, check, onClosed) }
                .onFailure { Log.w(TAG, "can't open", it) }
                .getOrNull()
        }

        private fun lanAddress(context: Context): InetAddress? {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val networks = listOfNotNull(cm.activeNetwork) + cm.allNetworks.filter { it != cm.activeNetwork }
            for (n in networks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                ) continue
                cm.getLinkProperties(n)?.linkAddresses
                    ?.map { it.address }
                    ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                    ?.let { return it }
            }
            return null
        }

        private fun randomId(): String {
            val b = ByteArray(12).also { SecureRandom().nextBytes(it) }
            return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
    }
}
