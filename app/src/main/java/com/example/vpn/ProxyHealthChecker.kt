package com.example.vpn

import android.net.Network
import android.net.VpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Bug Fix #3:
 * Per-client OkHttp proxy health checker & Exit IP verifier.
 * - Uses DohResolver.buildOkHttpDns(...)
 * - Isolated per-client proxy authentication only (no global JVM authenticator!)
 * - Supports verifying via LocalProxyBridge (127.0.0.1:<port>) OR direct per-node proxy test
 */
class ProxyHealthChecker(
    private val dohResolver: DohResolver,
    private val vpnServiceProvider: () -> VpnService? = { null },
    private val physicalNetworkProvider: () -> Network? = { null }
) {
    private val geoEndpoints = listOf(
        "https://ipwho.is/",
        "https://ipinfo.io/json"
    )

    /**
     * Fetches baseline real IP via physical non-VPN network strictly to compare against tunnel Exit IP
     * (never logged, registered in LogSanitizer).
     */
    suspend fun fetchBaselineExitIp(): ExitIpResult? = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .dns(dohResolver.buildOkHttpDns(loopbackOnly = false))
            .socketFactory(ProtectingSocketFactory(vpnServiceProvider, physicalNetworkProvider))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        queryGeoEndpoints(client)
    }

    /**
     * Verifies Exit IP strictly through the local loopback bridge (127.0.0.1:<port>).
     */
    suspend fun verifyThroughLocalBridge(bridgePort: Int): ExitIpResult? = withContext(Dispatchers.IO) {
        if (bridgePort !in 1..65535) return@withContext null
        val localProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", bridgePort))
        val client = OkHttpClient.Builder()
            .proxy(localProxy)
            .dns(dohResolver.buildOkHttpDns(loopbackOnly = true))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        queryGeoEndpoints(client)
    }

    /**
     * Tests an individual ProxyNode using a temporary isolated bridge OR per-client OkHttp proxy.
     */
    suspend fun testNode(node: ProxyNode): ExitIpResult? = withContext(Dispatchers.IO) {
        val bridge = LocalProxyBridge(dohResolver, vpnServiceProvider, physicalNetworkProvider)
        try {
            val port = bridge.start(node)
            verifyThroughLocalBridge(port)
        } catch (_: Exception) {
            null
        } finally {
            bridge.stop()
        }
    }

    /**
     * Alternative per-client OkHttp authenticator helper (for HTTP/HTTPS nodes without global side effects).
     */
    @Suppress("unused")
    private fun buildPerClientAuthenticator(node: ProxyNode): Authenticator {
        val user = node.username
        val pass = node.decodedPassword()
        return Authenticator { _, response ->
            if (user.isEmpty() && pass.isEmpty()) return@Authenticator null
            if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
            response.request.newBuilder()
                .header("Proxy-Authorization", Credentials.basic(user, pass))
                .build()
        }
    }

    private fun queryGeoEndpoints(client: OkHttpClient): ExitIpResult? {
        for (url in geoEndpoints) {
            val startMs = System.currentTimeMillis()
            val result = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use null
                    val ping = (System.currentTimeMillis() - startMs).toInt().coerceAtLeast(1)
                    parseGeoJson(body, ping)
                }
            }.getOrNull()
            if (result != null && result.ip.isNotBlank()) return result
        }
        return null
    }

    private fun parseGeoJson(raw: String, pingMs: Int): ExitIpResult? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val ip = json.optString("ip", "").trim()
        if (ip.isBlank()) return null
        val countryCode = json.optString("country_code", json.optString("country", "")).trim().uppercase()
        val countryName = json.optString("country_name", json.optString("country", countryCode)).trim()
        val tzObj = json.opt("timezone")
        val tz = when (tzObj) {
            is JSONObject -> tzObj.optString("id", "UTC")
            is String -> tzObj
            else -> "UTC"
        }.ifBlank { "UTC" }
        val city = json.optString("city", "").trim()
        var lat = json.optDouble("latitude", Double.NaN)
        var lon = json.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) {
            val loc = json.optString("loc", "")
            if (loc.contains(',')) {
                val parts = loc.split(',')
                lat = parts.getOrNull(0)?.toDoubleOrNull() ?: 0.0
                lon = parts.getOrNull(1)?.toDoubleOrNull() ?: 0.0
            } else {
                lat = 0.0
                lon = 0.0
            }
        }
        return ExitIpResult(
            ip = ip,
            countryCode = countryCode,
            countryName = countryName,
            timezone = tz,
            city = city,
            lat = lat,
            lon = lon,
            pingMs = pingMs
        )
    }
}
