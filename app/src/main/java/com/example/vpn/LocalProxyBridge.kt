package com.example.vpn

import android.net.Network
import android.net.VpnService
import android.util.Base64
import com.example.security.LogSanitizer
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Bug Fix #2 & Layers 3, 4, 7:
 * Pure-Kotlin 127.0.0.1:<ephemeralPort> authenticated HTTP/CONNECT bridge.
 * - Supports SOCKS5 (RFC 1928 + RFC 1929 per-socket user/pass, remote DNS via ATYP=0x03)
 * - Supports HTTP upstream (Basic Proxy-Authorization + plain HTTP forwarding)
 * - Supports HTTPS upstream (TLS tunnel to proxy; Chromium BoringSSL runs end-to-end inside!)
 * - Pre-resolves upstream proxy IP via DohResolver on physical non-VPN Network + VpnService.protect()
 * - Strips X-Requested-With on outbound requests and Alt-Svc (HTTP/3 QUIC upgrade) on HTTP responses
 */
class LocalProxyBridge(
    private val dohResolver: DohResolver,
    private val vpnServiceProvider: () -> VpnService? = { null },
    private val physicalNetworkProvider: () -> Network? = { null }
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    @Volatile
    private var activeNode: ProxyNode? = null

    @Volatile
    private var cachedProxyAddress: InetAddress? = null

    @Volatile
    var boundPort: Int = 0
        private set

    val bytesUp = AtomicLong(0L)
    val bytesDown = AtomicLong(0L)

    fun updateProxy(node: ProxyNode?) {
        activeNode = node
        cachedProxyAddress = null
        if (node != null) {
            LogSanitizer.registerSecret(node.decodedPassword())
            LogSanitizer.registerSecret(node.username)
        }
    }

    fun clearCachedDns() {
        cachedProxyAddress = null
        dohResolver.clearCache()
    }

    fun start(node: ProxyNode): Int {
        updateProxy(node)
        if (running.get() && boundPort in 1..65535) {
            return boundPort
        }
        stop()
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress("127.0.0.1", 0), 128)
        serverSocket = ss
        boundPort = ss.localPort
        running.set(true)
        val pool = Executors.newCachedThreadPool()
        executor = pool
        pool.execute { acceptLoop(ss, pool) }
        return boundPort
    }

    fun stop() {
        running.set(false)
        boundPort = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor?.shutdownNow() }
        executor = null
    }

    private fun acceptLoop(ss: ServerSocket, pool: ExecutorService) {
        while (running.get() && !ss.isClosed) {
            val client = runCatching { ss.accept() }.getOrNull() ?: break
            pool.execute {
                handleClient(client)
            }
        }
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 25_000
            val node = activeNode
            if (node == null) {
                sendSimpleResponse(client.getOutputStream(), 503, "No Upstream Proxy")
                return
            }

            val clientIn = BufferedInputStream(client.getInputStream(), 16_384)
            val clientOut = client.getOutputStream()

            val requestHead = readHttpHeaderBlock(clientIn) ?: return
            val lines = requestHead.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                sendSimpleResponse(clientOut, 400, "Bad Request")
                return
            }

            val method = parts[0].uppercase()
            val target = parts[1]
            val httpVersion = if (parts.size >= 3) parts[2] else "HTTP/1.1"

            if (method == "CONNECT") {
                val (dstHost, dstPort) = parseHostPort(target, 443)
                if (dstHost.isBlank() || dstPort !in 1..65535) {
                    sendSimpleResponse(clientOut, 400, "Invalid CONNECT Target")
                    return
                }
                upstream = openUpstreamTunnel(node, dstHost, dstPort)
                clientOut.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: AutoPilot\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                clientOut.flush()
                relayBidirectional(client, clientIn, clientOut, upstream)
            } else {
                val (dstHost, dstPort, path) = parseAbsoluteUrl(target, lines)
                if (dstHost.isBlank() || dstPort !in 1..65535) {
                    sendSimpleResponse(clientOut, 400, "Invalid HTTP Target")
                    return
                }
                upstream = when (node.protocol) {
                    ProxyProtocol.SOCKS5 -> openUpstreamTunnel(node, dstHost, dstPort)
                    ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> openRawProtectedUpstream(node)
                }
                val upstreamOut = upstream.getOutputStream()
                val rebuilt = rebuildPlainHttpRequest(
                    method = method,
                    target = if (node.protocol == ProxyProtocol.SOCKS5) path else target,
                    httpVersion = httpVersion,
                    headers = lines.drop(1),
                    upstreamNode = node
                )
                upstreamOut.write(rebuilt.toByteArray(StandardCharsets.ISO_8859_1))
                upstreamOut.flush()
                relayHttpWithHeaderStrip(client, clientIn, clientOut, upstream)
            }
        } catch (_: Exception) {
            runCatching {
                sendSimpleResponse(client.getOutputStream(), 502, "Upstream Proxy Error")
            }
        } finally {
            runCatching { upstream?.close() }
            runCatching { client.close() }
        }
    }

    private fun openRawProtectedUpstream(node: ProxyNode): Socket {
        val resolvedAddr = cachedProxyAddress ?: run {
            val found = dohResolver.resolveBlocking(node.host).firstOrNull()
                ?: throw IllegalStateException("Proxy DNS resolution failed")
            cachedProxyAddress = found
            found
        }
        val raw = Socket()
        raw.tcpNoDelay = true
        runCatching { physicalNetworkProvider()?.bindSocket(raw) }
        runCatching { vpnServiceProvider()?.protect(raw) }
        raw.connect(InetSocketAddress(resolvedAddr, node.port), 12_000)
        raw.soTimeout = 25_000

        return if (node.protocol == ProxyProtocol.HTTPS) {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = sslFactory.createSocket(raw, node.host, node.port, true) as SSLSocket
            ssl.startHandshake()
            ssl
        } else {
            raw
        }
    }

    private fun openUpstreamTunnel(node: ProxyNode, dstHost: String, dstPort: Int): Socket {
        val socket = openRawProtectedUpstream(node)
        try {
            when (node.protocol) {
                ProxyProtocol.SOCKS5 -> performSocks5Handshake(socket, node, dstHost, dstPort)
                ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> performHttpConnectHandshake(socket, node, dstHost, dstPort)
            }
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    /**
     * RFC 1928 + RFC 1929 SOCKS5 handshake with remote DNS (ATYP = 0x03 domain name).
     * Uses per-socket RFC 1929 auth with no global JVM authenticator.
     */
    private fun performSocks5Handshake(socket: Socket, node: ProxyNode, dstHost: String, dstPort: Int) {
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val user = node.username
        val pass = node.decodedPassword()
        val useAuth = user.isNotEmpty() || pass.isNotEmpty()

        if (useAuth) {
            output.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            output.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        output.flush()

        val ver = input.read()
        val method = input.read()
        if (ver != 0x05 || method == 0xFF) {
            throw IllegalStateException("SOCKS5 greeting rejected")
        }

        if (method == 0x02) {
            val uBytes = user.toByteArray(StandardCharsets.UTF_8)
            val pBytes = pass.toByteArray(StandardCharsets.UTF_8)
            if (uBytes.size > 255 || pBytes.size > 255) {
                throw IllegalStateException("SOCKS5 credentials exceed 255 bytes")
            }
            val authReq = ByteArrayOutputStream()
            authReq.write(0x01)
            authReq.write(uBytes.size)
            authReq.write(uBytes)
            authReq.write(pBytes.size)
            authReq.write(pBytes)
            output.write(authReq.toByteArray())
            output.flush()
            val authVer = input.read()
            val authStatus = input.read()
            if (authVer != 0x01 || authStatus != 0x00) {
                throw IllegalStateException("SOCKS5 auth failed")
            }
        }

        val hostBytes = dstHost.toByteArray(StandardCharsets.UTF_8)
        if (hostBytes.size > 255) {
            throw IllegalStateException("Destination host too long")
        }
        // ATYP = 0x03 forces remote DNS resolution on the residential proxy exit node
        val req = ByteArrayOutputStream()
        req.write(0x05) // VER
        req.write(0x01) // CMD CONNECT
        req.write(0x00) // RSV
        req.write(0x03) // ATYP DOMAINNAME
        req.write(hostBytes.size)
        req.write(hostBytes)
        req.write((dstPort shr 8) and 0xFF)
        req.write(dstPort and 0xFF)
        output.write(req.toByteArray())
        output.flush()

        val rVer = input.read()
        val rep = input.read()
        input.read() // RSV
        val atyp = input.read()
        if (rVer != 0x05 || rep != 0x00) {
            throw IllegalStateException("SOCKS5 CONNECT failed rep=$rep")
        }
        when (atyp) {
            0x01 -> skipExactly(input, 4 + 2)
            0x04 -> skipExactly(input, 16 + 2)
            0x03 -> {
                val len = input.read()
                if (len > 0) skipExactly(input, len + 2)
            }
            else -> throw IllegalStateException("SOCKS5 unknown ATYP=$atyp")
        }
    }

    private fun performHttpConnectHandshake(socket: Socket, node: ProxyNode, dstHost: String, dstPort: Int) {
        val out = socket.getOutputStream()
        val inp = BufferedInputStream(socket.getInputStream(), 4096)
        val sb = StringBuilder()
        sb.append("CONNECT ").append(dstHost).append(":").append(dstPort).append(" HTTP/1.1\r\n")
        sb.append("Host: ").append(dstHost).append(":").append(dstPort).append("\r\n")
        val auth = buildBasicProxyAuth(node)
        if (auth != null) {
            sb.append("Proxy-Authorization: ").append(auth).append("\r\n")
        }
        sb.append("Proxy-Connection: keep-alive\r\n\r\n")
        out.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
        out.flush()

        val respHead = readHttpHeaderBlock(inp) ?: throw IllegalStateException("Empty CONNECT response")
        val statusLine = respHead.substringBefore("\r\n")
        if (!statusLine.contains(" 200")) {
            throw IllegalStateException("Upstream CONNECT rejected: $statusLine")
        }
    }

    private fun buildBasicProxyAuth(node: ProxyNode): String? {
        val user = node.username
        val pass = node.decodedPassword()
        if (user.isEmpty() && pass.isEmpty()) return null
        val encoded = Base64.encodeToString("$user:$pass".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        return "Basic $encoded"
    }

    private fun rebuildPlainHttpRequest(
        method: String,
        target: String,
        httpVersion: String,
        headers: List<String>,
        upstreamNode: ProxyNode
    ): String {
        val sb = StringBuilder()
        sb.append(method).append(' ').append(target).append(' ').append(httpVersion).append("\r\n")
        for (h in headers) {
            if (h.isBlank()) continue
            val lower = h.lowercase()
            // Layer 7: strip X-Requested-With and avoid leaking local Proxy-Authorization
            if (lower.startsWith("x-requested-with:") ||
                lower.startsWith("proxy-authorization:") ||
                lower.startsWith("proxy-connection:")
            ) {
                continue
            }
            sb.append(h).append("\r\n")
        }
        if (upstreamNode.protocol != ProxyProtocol.SOCKS5) {
            buildBasicProxyAuth(upstreamNode)?.let { auth ->
                sb.append("Proxy-Authorization: ").append(auth).append("\r\n")
            }
        }
        sb.append("Connection: close\r\n\r\n")
        return sb.toString()
    }

    private fun relayHttpWithHeaderStrip(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstream: Socket
    ) {
        val upstreamIn = BufferedInputStream(upstream.getInputStream(), 16_384)
        val upstreamOut = upstream.getOutputStream()

        val upThread = Thread {
            copyStream(clientIn, upstreamOut, bytesUp)
        }
        upThread.start()

        val respHead = readHttpHeaderBlock(upstreamIn)
        if (respHead != null) {
            val filtered = respHead.split("\r\n")
                .filterNot { it.lowercase().startsWith("alt-svc:") }
                .joinToString("\r\n") + "\r\n\r\n"
            val hdrBytes = filtered.toByteArray(StandardCharsets.ISO_8859_1)
            clientOut.write(hdrBytes)
            clientOut.flush()
            bytesDown.addAndGet(hdrBytes.size.toLong())
        }
        copyStream(upstreamIn, clientOut, bytesDown)
        runCatching { upThread.join(1500) }
        runCatching { upstream.close() }
        runCatching { client.close() }
    }

    private fun relayBidirectional(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstream: Socket
    ) {
        val upstreamIn = upstream.getInputStream()
        val upstreamOut = upstream.getOutputStream()
        val upThread = Thread {
            copyStream(clientIn, upstreamOut, bytesUp)
            runCatching { upstream.shutdownOutput() }
        }
        upThread.start()
        copyStream(upstreamIn, clientOut, bytesDown)
        runCatching { client.shutdownOutput() }
        runCatching { upThread.join(1500) }
    }

    private fun copyStream(input: InputStream, output: OutputStream, counter: AtomicLong) {
        val buf = ByteArray(16_384)
        try {
            while (running.get()) {
                val read = input.read(buf)
                if (read <= 0) break
                output.write(buf, 0, read)
                output.flush()
                counter.addAndGet(read.toLong())
            }
        } catch (_: Exception) {
            // Normal socket close
        }
    }

    private fun readHttpHeaderBlock(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val limit = 32_768
        while (out.size() < limit) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) {
                val all = out.toByteArray()
                return String(all, 0, all.size - 4, StandardCharsets.ISO_8859_1)
            }
        }
        return null
    }

    private fun skipExactly(input: InputStream, count: Int) {
        var left = count
        while (left > 0) {
            val b = input.read()
            if (b == -1) throw IllegalStateException("Unexpected EOF")
            left--
        }
    }

    private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int> {
        val clean = target.trim()
        return if (clean.startsWith("[") && clean.contains("]:")) {
            clean.substringAfter('[').substringBefore("]:") to (clean.substringAfter("]:").toIntOrNull() ?: defaultPort)
        } else {
            val idx = clean.lastIndexOf(':')
            if (idx > 0) {
                clean.substring(0, idx) to (clean.substring(idx + 1).toIntOrNull() ?: defaultPort)
            } else {
                clean to defaultPort
            }
        }
    }

    private fun parseAbsoluteUrl(target: String, headers: List<String>): Triple<String, Int, String> {
        if (target.startsWith("http://", ignoreCase = true)) {
            val without = target.substring(7)
            val slashIdx = without.indexOf('/')
            val hostPort = if (slashIdx >= 0) without.substring(0, slashIdx) else without
            val path = if (slashIdx >= 0) without.substring(slashIdx) else "/"
            val (h, p) = parseHostPort(hostPort, 80)
            return Triple(h, p, path)
        }
        val hostHeader = headers.firstOrNull { it.lowercase().startsWith("host:") }
            ?.substringAfter(':')?.trim().orEmpty()
        val (h, p) = parseHostPort(hostHeader, 80)
        return Triple(h, p, if (target.startsWith("/")) target else "/$target")
    }

    private fun sendSimpleResponse(out: OutputStream, code: Int, message: String) {
        val body = message.toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }
}
