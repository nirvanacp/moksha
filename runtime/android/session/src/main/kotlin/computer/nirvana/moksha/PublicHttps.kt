package computer.nirvana.moksha

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.Arrays
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.min

/** A single HTTP/1.1 exchange. No proxy, cookie jar, cache, authentication callbacks or redirects. */
class PublicHttps {
    class Refused : IOException()
    class TooLarge : IOException()

    private var connection: Socket? = null
    private var closed = false
    var status: Int = 0
        private set
    var type: String? = null
    var length: Long = -1

    @Synchronized
    fun close() {
        closed = true
        if (connection == null) return
        try {
            connection?.close()
        } catch (ignored: IOException) {
        }
    }

    // Cancellation or the caller's deadline must also prevent a later address attempt.
    @Synchronized
    @Throws(IOException::class)
    private fun nextSocket(): Socket {
        if (closed) throw IOException()
        return Socket(Proxy.NO_PROXY).also { connection = it }
    }

    @Throws(IOException::class)
    private fun connect(addresses: Array<InetAddress>, port: Int): Socket {
        for (i in addresses.indices) {
            val socket = nextSocket()
            try {
                socket.connect(InetSocketAddress(addresses[i], port), 30000)
                return socket
            } catch (failure: IOException) {
                socket.close()
                if (i == addresses.size - 1) throw failure
            }
        }
        throw Refused()
    }

    @Throws(Exception::class)
    fun open(
        origin: URI,
        method: String,
        path: String,
        headers: Map<String, String>,
        body: ByteArray?,
        cap: Long
    ): InputStream? {
        val host = origin.getHost()
        if (("https" != origin.getScheme()) || host == null || origin.getUserInfo() != null || host.contains(
                "%"
            ) || host.endsWith(".") || !path.startsWith("/") || path.contains("\r") || path.contains(
                "\n"
            )
        ) throw Refused()
        val addresses = InetAddress.getAllByName(host)
        for (ip in addresses) if (!isPublic(ip)) throw Refused()
        val port = if (origin.getPort() < 0) 443 else origin.getPort()
        val socket = connect(addresses, port)
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val tls = factory.createSocket(socket, host, port, true) as SSLSocket
        tls.setSoTimeout(60000)
        val params = tls.getSSLParameters()
        params.setEndpointIdentificationAlgorithm("HTTPS")
        tls.setSSLParameters(params)
        tls.startHandshake()

        val head = StringBuilder(method).append(' ').append(path).append(" HTTP/1.1\r\nHost: ")
            .append(origin.getRawAuthority())
            .append("\r\nConnection: close\r\nAccept-Encoding: identity\r\n")
        for (field in headers.entries) {
            if (!field.key.matches("[a-zA-Z][a-zA-Z0-9-]*".toRegex()) || field.value.any { it.isISOControl() }
            ) throw Refused()
            head.append(field.key).append(": ").append(field.value).append("\r\n")
        }
        if (body != null) head.append("Content-Length: ").append(body.size).append("\r\n")
        val out = tls.getOutputStream()
        out.write(head.append("\r\n").toString().toByteArray(StandardCharsets.UTF_8))
        if (body != null) out.write(body)
        out.flush()

        val input = BufferedInputStream(tls.getInputStream())
        val first: String = line(input)
        if (!first.matches("HTTP/1\\.[01] [1-5][0-9]{2}( .*)?".toRegex())) throw IOException()
        status = first.substring(9, 12).toInt()
        if (status < 200 || status >= 300) return null
        val fields: MutableMap<String?, String?> = HashMap<String?, String?>()
        var count = 0
        while (true) {
            val line: String = line(input)
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0 || count >= 128) throw IOException()
            val name = line.substring(0, colon).lowercase()
            if (name != name.trim { it <= ' ' }) throw IOException()
            if (fields.put(name, line.substring(colon + 1).trim { it <= ' ' }) != null
                && (name == "content-length" || name == "transfer-encoding" || name == "content-type" || name == "content-encoding")
            ) throw IOException()
            count++
        }
        type = fields.getOrDefault("content-type", "")!!.split(";".toRegex(), limit = 2)
            .toTypedArray()[0].trim { it <= ' ' }.lowercase()
        if (!fields.getOrDefault("content-encoding", "identity")
                .equals("identity", ignoreCase = true)
        ) throw IOException()
        val chunks = fields.containsKey("transfer-encoding")
        if (chunks && (!"chunked".equals(
                fields.get("transfer-encoding"),
                ignoreCase = true
            ) || fields.containsKey("content-length"))
        ) throw IOException()
        if (fields.containsKey("content-length")) {
            length = fields.get("content-length")!!.toLong()
            if (length < 0 || length > cap) throw TooLarge()
        }
        return Body(input, chunks, if (status == 204) 0 else length, cap)
    }

    private class Body(
        val input: InputStream,
        val chunks: Boolean,
        length: Long,
        var budget: Long
    ) : InputStream() {
        var remaining: Long
        var end: Boolean = false

        init {
            remaining = if (chunks) 0 else length
        }

        @Throws(IOException::class)
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
        }

        @Throws(IOException::class)
        override fun read(buffer: ByteArray?, offset: Int, count: Int): Int {
            if (count == 0) return 0
            if (end) return -1
            if (chunks && remaining == 0L) {
                val hex = line(input).split(";".toRegex(), limit = 2).toTypedArray()[0]
                if (!hex.matches("[0-9a-fA-F]{1,15}".toRegex())) throw IOException()
                remaining = hex.toLong(16)
                if (remaining > budget) throw TooLarge()
                if (remaining == 0L) end = true
            }
            if (remaining == 0L) return -1
            val n = input.read(
                buffer,
                offset,
                if (remaining < 0) count else min(count.toLong(), remaining).toInt()
            )
            if (n < 0) {
                if (remaining > 0) throw EOFException()
                return -1
            }
            budget -= n.toLong()
            if (budget < 0) throw TooLarge()
            if (remaining > 0) remaining -= n.toLong()
            if (chunks && remaining == 0L && !line(input).isEmpty()) throw IOException()
            return n
        }
    }

    companion object {
        @Throws(UnknownHostException::class)
        private fun isPublic(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()
            ) return false
            val ip = address.getAddress()
            val a = ip[0].toInt() and 255
            val b = ip[1].toInt() and 255
            val c = ip[2].toInt() and 255
            if (ip.size == 4) {
                return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127) && !(a == 192 && ((b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99))) && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) && !(a == 203 && b == 0 && c == 113)
            }
            // DNS64 well-known prefix 64:ff9b::/96. Apply every IPv4 check to its target.
            if (a == 0 && b == 0x64 && c == 0xff && ip[3] == 0x9b.toByte()) {
                for (i in 4..11) if (ip[i].toInt() != 0) return false
                return isPublic(InetAddress.getByAddress(Arrays.copyOfRange(ip, 12, 16)))
            }
            // Global unicast only. Exclude special-use, documentation and 6to4 transition space.
            return (a and 0xe0) == 0x20 && !(a == 0x20 && (b == 2 || (b == 1 && (c < 2 || (c == 13 && ip[3] == 184.toByte()))))) && !(a == 0x3f && b == 0xff && c < 16)
        }

        @Throws(IOException::class)
        private fun line(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            while (bytes.size() <= 8192) {
                val b = input.read()
                if (b == '\r'.code && input.read() == '\n'.code) return bytes.toString("ISO-8859-1")
                if (b < 0 || b == '\r'.code || b == '\n'.code) throw IOException()
                bytes.write(b)
            }
            throw IOException()
        }
    }
}
