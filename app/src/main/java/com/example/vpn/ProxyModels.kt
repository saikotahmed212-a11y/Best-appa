package com.example.vpn

import com.example.security.SecureCredentialVault

enum class ProxyProtocol(val label: String, val defaultPort: Int) {
    SOCKS5("SOCKS5", 1080),
    HTTP("HTTP", 8080),
    HTTPS("HTTPS", 443)
}

enum class TunnelStatus {
    DISCONNECTED,
    CONNECTING,
    VERIFYING,
    RECONNECTING_ROTATION,
    CONNECTED_VERIFIED,
    ERROR_BLOCKED
}

enum class FailoverStrategy(val label: String) {
    LATENCY("Lowest Ping"),
    ROUND_ROBIN("Round Robin"),
    RANDOM("Random Residential")
}

data class ProxyNode(
    val id: Long = 0L,
    val label: String = "",
    val host: String,
    val port: Int,
    val protocol: ProxyProtocol = ProxyProtocol.SOCKS5,
    val username: String = "",
    val passwordEncrypted: String = "",
    val udpOverSocks5: Boolean = false,
    val rotationUrlEncrypted: String = "",
    val lastExitIp: String = "",
    val lastCountryCode: String = "",
    val lastCountryName: String = "",
    val lastPingMs: Int = -1,
    val isHealthy: Boolean = false,
    val lastCheckedMs: Long = 0L,
    val isSelected: Boolean = false
) {
    fun decodedPassword(): String = SecureCredentialVault.decrypt(passwordEncrypted)
    fun decodedRotationUrl(): String = SecureCredentialVault.decrypt(rotationUrlEncrypted)
    fun displayName(): String = label.ifBlank { "${protocol.label} • $host:$port" }
}

data class RotationConfig(
    val urlEncrypted: String = "",
    val method: String = "POST",
    val minIntervalSec: Int = 185,
    val reconnectWaitSec: Int = 10,
    val autoRotateEnabled: Boolean = false,
    val triggerDirectly: Boolean = true
) {
    fun decodedUrl(): String = SecureCredentialVault.decrypt(urlEncrypted)
    fun isConfigured(): Boolean = decodedUrl().isNotBlank()
    fun isCleartextHttp(): Boolean = decodedUrl().trim().lowercase().startsWith("http://")
}

data class ExitIpResult(
    val ip: String,
    val countryCode: String = "",
    val countryName: String = "",
    val timezone: String = "UTC",
    val city: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val pingMs: Int = 0
)

/**
 * Safe bulk proxy parser without java.net.URI crashes.
 * Accepts:
 *  - host:port
 *  - host:port:user:pass
 *  - user:pass@host:port
 *  - socks5://user:pass@host:port (or http:// / https://)
 */
object BulkProxyParser {
    fun parseLines(
        raw: String,
        defaultProtocol: ProxyProtocol,
        groupLabel: String,
        udpOverSocks5: Boolean = false,
        rotationUrlPlain: String = ""
    ): List<ProxyNode> {
        val result = mutableListOf<ProxyNode>()
        val encRot = if (rotationUrlPlain.isNotBlank()) SecureCredentialVault.encrypt(rotationUrlPlain.trim()) else ""
        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }

        for (line in lines) {
            parseSingle(line, defaultProtocol, groupLabel, udpOverSocks5, encRot)?.let { result.add(it) }
        }
        return result
    }

    fun parseSingle(
        rawLine: String,
        defaultProtocol: ProxyProtocol,
        groupLabel: String = "",
        udpOverSocks5: Boolean = false,
        rotationUrlEncrypted: String = ""
    ): ProxyNode? {
        var line = rawLine.trim()
        if (line.isEmpty()) return null

        var protocol = defaultProtocol
        val schemeIdx = line.indexOf("://")
        if (schemeIdx > 0) {
            val scheme = line.substring(0, schemeIdx).lowercase()
            protocol = when {
                scheme.startsWith("socks") -> ProxyProtocol.SOCKS5
                scheme == "https" -> ProxyProtocol.HTTPS
                scheme == "http" -> ProxyProtocol.HTTP
                else -> defaultProtocol
            }
            line = line.substring(schemeIdx + 3)
        }
        line = line.substringBefore('/').substringBefore('?').trim()

        var user = ""
        var pass = ""
        val hostPortPart: String

        if (line.contains('@')) {
            val creds = line.substringBeforeLast('@')
            hostPortPart = line.substringAfterLast('@')
            val colonIdx = creds.indexOf(':')
            if (colonIdx >= 0) {
                user = creds.substring(0, colonIdx)
                pass = creds.substring(colonIdx + 1)
            } else {
                user = creds
            }
        } else {
            val parts = line.split(':')
            when {
                parts.size >= 4 && !line.startsWith("[") -> {
                    hostPortPart = "${parts[0]}:${parts[1]}"
                    user = parts[2]
                    pass = parts.subList(3, parts.size).joinToString(":")
                }
                parts.size == 2 || line.startsWith("[") -> {
                    hostPortPart = line
                }
                else -> return null
            }
        }

        val host: String
        val portStr: String
        if (hostPortPart.startsWith("[") && hostPortPart.contains("]:")) {
            host = hostPortPart.substringAfter('[').substringBefore("]:")
            portStr = hostPortPart.substringAfter("]:")
        } else {
            val lastColon = hostPortPart.lastIndexOf(':')
            if (lastColon <= 0 || lastColon >= hostPortPart.length - 1) return null
            host = hostPortPart.substring(0, lastColon).trim()
            portStr = hostPortPart.substring(lastColon + 1).trim()
        }

        val port = portStr.toIntOrNull() ?: return null
        if (host.isBlank() || host.contains(' ') || port !in 1..65535) return null

        return ProxyNode(
            label = groupLabel.trim(),
            host = host,
            port = port,
            protocol = protocol,
            username = user.trim(),
            passwordEncrypted = if (pass.isNotEmpty()) SecureCredentialVault.encrypt(pass) else "",
            udpOverSocks5 = udpOverSocks5 && protocol == ProxyProtocol.SOCKS5,
            rotationUrlEncrypted = rotationUrlEncrypted
        )
    }
}
