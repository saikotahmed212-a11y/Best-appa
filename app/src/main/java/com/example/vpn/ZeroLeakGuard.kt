package com.example.vpn

import android.net.Network
import android.webkit.WebResourceResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayInputStream

data class ZeroLeakState(
    val tunnelStatus: TunnelStatus = TunnelStatus.DISCONNECTED,
    val bridgePort: Int = 0,
    val proxyOverrideApplied: Boolean = false,
    val vpnEstablished: Boolean = false,
    val killSwitchEnabled: Boolean = true,
    val blockHomeCountryIp: Boolean = true,
    val homeCountryCode: String = "BD",
    val baselineRealIp: String = "",
    val baselineCountryCode: String = "",
    val verifiedExitIp: String = "",
    val verifiedCountryCode: String = "",
    val verifiedCountryName: String = "",
    val verifiedTimezone: String = "UTC",
    val verifiedCity: String = "",
    val verifiedLat: Double = 0.0,
    val verifiedLon: Double = 0.0,
    val verifiedPingMs: Int = -1,
    val activeProxyLabel: String = "None",
    val activeProxyProtocol: ProxyProtocol = ProxyProtocol.SOCKS5,
    val statusMessage: String = "No residential proxy connected",
    val lastError: String = "",
    val lastDohQueries: Long = 0L,
    val blockedDirectRequests: Long = 0L,
    val droppedDot853Packets: Long = 0L,
    val droppedIpv6Packets: Long = 0L,
    val droppedUdpPackets: Long = 0L,
    val networkHandoffTrips: Long = 0L,
    val rotationCountdownSec: Int = 0,
    val isRotating: Boolean = false,
    val bridgeBytesUp: Long = 0L,
    val bridgeBytesDown: Long = 0L
) {
    val isVerifiedConnected: Boolean
        get() = tunnelStatus == TunnelStatus.CONNECTED_VERIFIED &&
            bridgePort in 1..65535 &&
            proxyOverrideApplied &&
            verifiedExitIp.isNotBlank()

    val isHoldBlocked: Boolean
        get() = killSwitchEnabled && !isVerifiedConnected
}

/**
 * Layers 1–8 fail-closed coordinator.
 * Rule: if ANY required containment layer is unverified or tripped, block WebView & Service Worker loads.
 */
object ZeroLeakGuard {
    private val _state = MutableStateFlow(ZeroLeakState())
    val state: StateFlow<ZeroLeakState> = _state.asStateFlow()

    @Volatile
    var activePhysicalNetwork: Network? = null

    @Volatile
    var allowUnsafeNoProxyPreview: Boolean = false

    fun update(transform: (ZeroLeakState) -> ZeroLeakState) {
        _state.value = transform(_state.value)
    }

    fun canLoadWebView(): Boolean {
        val s = _state.value
        if (s.isVerifiedConnected) return true
        if (!s.killSwitchEnabled && allowUnsafeNoProxyPreview && s.tunnelStatus == TunnelStatus.DISCONNECTED) {
            return true
        }
        return false
    }

    fun tripKillSwitch(reason: String, targetStatus: TunnelStatus = TunnelStatus.ERROR_BLOCKED) {
        _state.value = _state.value.copy(
            tunnelStatus = targetStatus,
            statusMessage = reason,
            lastError = if (targetStatus == TunnelStatus.ERROR_BLOCKED) reason else _state.value.lastError
        )
    }

    fun onPhysicalNetworkChanged(newNetwork: Network?) {
        val prev = activePhysicalNetwork
        activePhysicalNetwork = newNetwork
        val s = _state.value
        if (prev != null && prev != newNetwork && s.tunnelStatus != TunnelStatus.DISCONNECTED) {
            _state.value = s.copy(
                tunnelStatus = TunnelStatus.VERIFYING,
                proxyOverrideApplied = true,
                statusMessage = "Network handoff detected — re-verifying exit IP",
                networkHandoffTrips = s.networkHandoffTrips + 1
            )
        }
    }

    fun incrementBlockedRequest() {
        _state.value = _state.value.copy(blockedDirectRequests = _state.value.blockedDirectRequests + 1)
    }

    fun recordPacketDrops(dot853: Long = 0L, ipv6: Long = 0L, udp: Long = 0L) {
        if (dot853 == 0L && ipv6 == 0L && udp == 0L) return
        val s = _state.value
        _state.value = s.copy(
            droppedDot853Packets = s.droppedDot853Packets + dot853,
            droppedIpv6Packets = s.droppedIpv6Packets + ipv6,
            droppedUdpPackets = s.droppedUdpPackets + udp
        )
    }

    fun createBlocked403Response(reason: String = "ZeroLeakGuard Fail-Closed"): WebResourceResponse {
        incrementBlockedRequest()
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            403,
            "Blocked",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(reason.toByteArray(Charsets.UTF_8))
        )
    }
}
