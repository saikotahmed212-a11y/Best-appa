package com.example.vpn

import android.net.Network
import android.net.VpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

/**
 * Bug Fix #3 & Layer 3:
 * Real DNS-over-HTTPS (DoH) resolver with bootstrap IP (1.1.1.1), VpnService-protected sockets,
 * OkHttp Dns integration, and accurate counter incrementing ONLY on real resolved answers.
 * No global JVM authenticator is used.
 */
class DohResolver(
    private val dohUrl: String = DEFAULT_DOH_URL,
    private val vpnServiceProvider: () -> VpnService? = { null },
    private val physicalNetworkProvider: () -> Network? = { null }
) {
    companion object {
        const val DEFAULT_DOH_URL = "https://cloudflare-dns.com/dns-query"
        const val FALLBACK_DOH_URL = "https://dns.google/resolve"
        private val BOOTSTRAP_IPS = listOf("1.1.1.1", "1.0.0.1", "8.8.8.8")
    }

    val dohQueriesResolved = AtomicLong(0L)
    val lastDohError = AtomicLong(0L)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return when {
                hostname == "127.0.0.1" || hostname.equals("localhost", ignoreCase = true) ->
                    listOf(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)))
                isIpv4Literal(hostname) ->
                    listOf(InetAddress.getByName(hostname))
                hostname.contains("cloudflare-dns.com", ignoreCase = true) ->
                    listOf(
                        InetAddress.getByAddress(hostname, byteArrayOf(1, 1, 1, 1)),
                        InetAddress.getByAddress(hostname, byteArrayOf(1, 0, 0, 1))
                    )
                hostname.contains("dns.google", ignoreCase = true) ->
                    listOf(
                        InetAddress.getByAddress(hostname, byteArrayOf(8, 8, 8, 8)),
                        InetAddress.getByAddress(hostname, byteArrayOf(8, 8, 4, 4))
                    )
                else -> BOOTSTRAP_IPS.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
                    .ifEmpty { throw IOException("No bootstrap DNS available for $hostname") }
            }
        }
    }

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(bootstrapDns)
            .socketFactory(ProtectingSocketFactory(vpnServiceProvider, physicalNetworkProvider))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    fun clearCache() {
        cache.clear()
    }

    /**
     * Resolves an IPv4 address via DoH JSON API using protected bootstrap socket.
     * Increments [dohQueriesResolved] strictly when at least one valid answer returns.
     */
    fun resolveBlocking(host: String): List<InetAddress> {
        val clean = host.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean == "127.0.0.1" || clean.equals("localhost", ignoreCase = true)) {
            return listOf(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)))
        }
        if (isIpv4Literal(clean)) {
            return listOf(InetAddress.getByName(clean))
        }
        val now = System.currentTimeMillis()
        cache[clean]?.let { entry ->
            if (entry.expiresAtMs > now && entry.addresses.isNotEmpty()) {
                return entry.addresses
            }
        }

        val endpoints = listOf(dohUrl, FALLBACK_DOH_URL).distinct()
        for (endpoint in endpoints) {
            val resolved = queryEndpoint(endpoint, clean)
            if (resolved.isNotEmpty()) {
                dohQueriesResolved.incrementAndGet()
                cache[clean] = CacheEntry(resolved, now + 60_000L)
                return resolved
            }
        }
        lastDohError.set(now)
        return emptyList()
    }

    suspend fun resolve(host: String): List<InetAddress> = withContext(Dispatchers.IO) {
        resolveBlocking(host)
    }

    private fun queryEndpoint(endpoint: String, hostname: String): List<InetAddress> {
        val url = if (endpoint.contains("?")) {
            "$endpoint&name=$hostname&type=A"
        } else {
            "$endpoint?name=$hostname&type=A"
        }
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .header("Cache-Control", "no-cache")
            .build()
        return runCatching {
            dohClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use emptyList()
                val json = JSONObject(body)
                val answers = json.optJSONArray("Answer") ?: return@use emptyList()
                val out = mutableListOf<InetAddress>()
                for (i in 0 until answers.length()) {
                    val rec = answers.optJSONObject(i) ?: continue
                    if (rec.optInt("type", 0) == 1) {
                        val ip = rec.optString("data", "").trim()
                        if (isIpv4Literal(ip)) {
                            val bytes = ip.split('.').map { it.toInt().toByte() }.toByteArray()
                            out.add(InetAddress.getByAddress(hostname, bytes))
                        }
                    }
                }
                out
            }
        }.getOrDefault(emptyList())
    }

    /**
     * OkHttp Dns lock: when [loopbackOnly] is true, blocks every host except 127.0.0.1 / localhost
     * so traffic cannot resolve outside LocalProxyBridge.
     */
    fun buildOkHttpDns(loopbackOnly: Boolean = false): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val clean = hostname.trim()
            if (clean == "127.0.0.1" || clean.equals("localhost", ignoreCase = true)) {
                return listOf(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)))
            }
            if (loopbackOnly) {
                throw IOException("ZeroLeakGuard: Direct DNS blocked for $clean (loopback-only lock)")
            }
            val result = resolveBlocking(clean)
            if (result.isEmpty()) {
                throw IOException("DoH resolution failed for $clean")
            }
            return result
        }
    }

    fun isIpv4Literal(input: String): Boolean {
        val parts = input.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val n = part.toIntOrNull() ?: return false
            n in 0..255
        }
    }
}

/**
 * SocketFactory that binds to the active physical non-VPN Network (when available) and
 * calls VpnService.protect(socket) so DoH / proxy sockets bypass the local TUN without looping.
 */
class ProtectingSocketFactory(
    private val vpnServiceProvider: () -> VpnService?,
    private val physicalNetworkProvider: () -> Network?
) : SocketFactory() {
    private fun prepareSocket(socket: Socket): Socket {
        runCatching { physicalNetworkProvider()?.bindSocket(socket) }
        runCatching { vpnServiceProvider()?.protect(socket) }
        return socket
    }

    override fun createSocket(): Socket = prepareSocket(Socket())

    override fun createSocket(host: String?, port: Int): Socket {
        val s = prepareSocket(Socket())
        s.connect(InetSocketAddress(host, port), 10_000)
        return s
    }

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket {
        val s = prepareSocket(Socket())
        s.bind(InetSocketAddress(localHost, localPort))
        s.connect(InetSocketAddress(host, port), 10_000)
        return s
    }

    override fun createSocket(host: InetAddress?, port: Int): Socket {
        val s = prepareSocket(Socket())
        s.connect(InetSocketAddress(host, port), 10_000)
        return s
    }

    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket {
        val s = prepareSocket(Socket())
        s.bind(InetSocketAddress(localAddress, localPort))
        s.connect(InetSocketAddress(address, port), 10_000)
        return s
    }
}
