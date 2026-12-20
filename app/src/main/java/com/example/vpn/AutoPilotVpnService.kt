package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.MainActivity
import com.example.R
import com.example.security.LogSanitizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

/**
 * Bug Fixes #1, #2, #7 & Layers 1–8:
 * - Strictly scoped via .addAllowedApplication(packageName) — NEVER traps other apps!
 * - Routes fd00:8::2/128 + ::/0 into TUN and drops 100% of IPv6 packets.
 * - Starts LocalProxyBridge (127.0.0.1:<ephemeralPort>) with SOCKS5 remote DNS / HTTP / HTTPS.
 * - Applies ProxyController.setProxyOverride strictly on Dispatchers.Main.immediate + .removeImplicitRules().
 * - Holds START_STICKY + PARTIAL_WAKE_LOCK + WifiLock (API 29+ LOW_LATENCY / HIGH_PERF fallback).
 * - Monitors physical Network handoff (Wi-Fi <-> Mobile) to trip ZeroLeakGuard and re-verify Exit IP.
 */
class AutoPilotVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.example.vpn.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.example.vpn.ACTION_DISCONNECT"
        const val ACTION_ROTATE_NOW = "com.example.vpn.ACTION_ROTATE_NOW"
        const val ACTION_REVERIFY = "com.example.vpn.ACTION_REVERIFY"

        private const val CHANNEL_ID = "autopilot_vpn_tunnel_v7"
        private const val NOTIFICATION_ID = 7001

        @Volatile
        var instance: AutoPilotVpnService? = null
            private set

        @Volatile
        var pendingNode: ProxyNode? = null

        @Volatile
        var pendingRotationConfig: RotationConfig = RotationConfig()

        fun startConnect(context: Context, node: ProxyNode, rotationConfig: RotationConfig) {
            pendingNode = node
            pendingRotationConfig = rotationConfig
            val intent = Intent(context, AutoPilotVpnService::class.java).apply {
                action = ACTION_CONNECT
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, AutoPilotVpnService::class.java).apply {
                this.action = action
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunInterface: ParcelFileDescriptor? = null
    private var packetEngine: PacketTunnelEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    val dohResolver: DohResolver by lazy {
        DohResolver(
            vpnServiceProvider = { this },
            physicalNetworkProvider = { ZeroLeakGuard.activePhysicalNetwork }
        )
    }

    val localBridge: LocalProxyBridge by lazy {
        LocalProxyBridge(
            dohResolver = dohResolver,
            vpnServiceProvider = { this },
            physicalNetworkProvider = { ZeroLeakGuard.activePhysicalNetwork }
        )
    }

    val healthChecker: ProxyHealthChecker by lazy {
        ProxyHealthChecker(
            dohResolver = dohResolver,
            vpnServiceProvider = { this },
            physicalNetworkProvider = { ZeroLeakGuard.activePhysicalNetwork }
        )
    }

    val rotationManager: ProxyRotationManager by lazy {
        ProxyRotationManager(
            scope = serviceScope,
            dohResolver = dohResolver,
            onRotationHoldStart = {
                ZeroLeakGuard.tripKillSwitch(
                    "Rotating mobile proxy IP — fail-closed hold",
                    TunnelStatus.RECONNECTING_ROTATION
                )
                updateNotification("Rotating IP • Fail-closed hold")
            },
            onRotationVerify = {
                reverifyActiveTunnel()
            }
        )
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureNotificationChannel()
        acquireLocks()
        registerNetworkHandoffCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Initializing zero-leak tunnel…"))
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                serviceScope.launch {
                    disconnectAndStop()
                }
            }
            ACTION_ROTATE_NOW -> {
                serviceScope.launch {
                    rotationManager.triggerRotationNow(pendingRotationConfig)
                }
            }
            ACTION_REVERIFY -> {
                serviceScope.launch {
                    reverifyActiveTunnel()
                }
            }
            else -> {
                val node = pendingNode
                if (node != null) {
                    serviceScope.launch { connectTunnel(node, pendingRotationConfig) }
                } else {
                    ZeroLeakGuard.tripKillSwitch("No residential/mobile proxy selected")
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep proxy tunnel alive across app swipe/minimize when active
        super.onTaskRemoved(rootIntent)
    }

    override fun onRevoke() {
        serviceScope.launch { disconnectAndStop() }
        super.onRevoke()
    }

    override fun onDestroy() {
        rotationManager.stopScheduler()
        packetEngine?.stop()
        localBridge.stop()
        runCatching { tunInterface?.close() }
        tunInterface = null
        unregisterNetworkHandoffCallback()
        releaseLocks()
        instance = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun connectTunnel(node: ProxyNode, rotationConfig: RotationConfig) {
        ZeroLeakGuard.update {
            it.copy(
                tunnelStatus = TunnelStatus.CONNECTING,
                activeProxyLabel = node.displayName(),
                activeProxyProtocol = node.protocol,
                statusMessage = "Starting authenticated local bridge…",
                lastError = ""
            )
        }
        updateNotification("Connecting to ${node.displayName()}")

        // Step A: Baseline real IP on physical non-VPN network (before TUN starts)
        val baseline = healthChecker.fetchBaselineExitIp()
        if (baseline != null) {
            LogSanitizer.registerSecret(baseline.ip)
            ZeroLeakGuard.update {
                it.copy(
                    baselineRealIp = baseline.ip,
                    baselineCountryCode = baseline.countryCode
                )
            }
        }

        // Step B: Start LocalProxyBridge on 127.0.0.1:<ephemeralPort>
        val port = runCatching { localBridge.start(node) }.getOrDefault(0)
        if (port !in 1..65535) {
            ZeroLeakGuard.tripKillSwitch("Failed to bind LocalProxyBridge on 127.0.0.1")
            updateNotification("Error: LocalProxyBridge bind failed")
            return
        }
        ZeroLeakGuard.update { it.copy(bridgePort = port) }

        // Step C: Apply WebView ProxyController override strictly on Main.immediate
        val overrideOk = applyProxyOverrideOnMain(port)
        ZeroLeakGuard.update { it.copy(proxyOverrideApplied = overrideOk) }
        if (!overrideOk && ZeroLeakGuard.state.value.killSwitchEnabled) {
            ZeroLeakGuard.tripKillSwitch("WebView PROXY_OVERRIDE unavailable — blocking loads")
            return
        }

        // Step D: Establish scoped VpnService TUN (.addAllowedApplication ONLY!)
        val tunOk = establishScopedTun()
        ZeroLeakGuard.update { it.copy(vpnEstablished = tunOk) }
        if (!tunOk) {
            ZeroLeakGuard.tripKillSwitch("Failed to establish scoped AutoPilot TUN")
            updateNotification("Error: VPN TUN establish failed")
            return
        }

        // Step E: Verify real Exit IP through tunnel-bound LocalProxyBridge
        val verified = reverifyActiveTunnel()
        if (verified != null) {
            rotationManager.startScheduler(rotationConfig)
        }
    }

    private fun establishScopedTun(): Boolean {
        return runCatching {
            packetEngine?.stop()
            runCatching { tunInterface?.close() }
            val builder = Builder()
                .setSession("AutoPilot v7")
                .setMtu(1500)
                // Strictly scope VPN to AutoPilot itself — never trap WhatsApp/Chrome/YouTube!
                .addAllowedApplication(packageName)
                .addAddress("10.8.0.2", 32)
                .addDnsServer("10.8.0.1")
                .addRoute("10.8.0.1", 32)
                // Layer 5: Route IPv6 into TUN so PacketTunnelEngine drops 100% of IPv6 packets
                .addAddress("fd00:8::2", 128)
                .addRoute("::", 0)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            val fd = builder.establish() ?: return@runCatching false
            tunInterface = fd
            packetEngine = PacketTunnelEngine(fd, dohResolver, serviceScope).also { it.start() }
            true
        }.getOrDefault(false)
    }

    private suspend fun reverifyActiveTunnel(): ExitIpResult? {
        val port = localBridge.boundPort
        if (port !in 1..65535) {
            ZeroLeakGuard.tripKillSwitch("LocalProxyBridge stopped")
            return null
        }
        ZeroLeakGuard.update {
            it.copy(
                tunnelStatus = TunnelStatus.VERIFYING,
                statusMessage = "Verifying Exit IP through tunnel…"
            )
        }
        val result = healthChecker.verifyThroughLocalBridge(port)
        val guard = ZeroLeakGuard.state.value

        if (result == null) {
            ZeroLeakGuard.tripKillSwitch("DNS/HTTPS unreachable over proxy tunnel")
            updateNotification("Blocked • Proxy verification failed")
            return null
        }

        // Layer 1 leak check: Exit IP must differ from baseline real IP
        if (guard.baselineRealIp.isNotBlank() && result.ip == guard.baselineRealIp) {
            ZeroLeakGuard.tripKillSwitch("LEAK BLOCKED: Exit IP matched real baseline IP")
            updateNotification("LEAK BLOCKED • Real IP match")
            return null
        }

        // Home Country block check
        if (guard.blockHomeCountryIp &&
            guard.homeCountryCode.isNotBlank() &&
            result.countryCode.equals(guard.homeCountryCode, ignoreCase = true)
        ) {
            ZeroLeakGuard.tripKillSwitch("Blocked: Exit IP country (${result.countryCode}) matches home block")
            updateNotification("Blocked • Home country IP")
            return null
        }

        ZeroLeakGuard.update {
            it.copy(
                tunnelStatus = TunnelStatus.CONNECTED_VERIFIED,
                verifiedExitIp = result.ip,
                verifiedCountryCode = result.countryCode,
                verifiedCountryName = result.countryName,
                verifiedTimezone = result.timezone,
                verifiedCity = result.city,
                verifiedLat = result.lat,
                verifiedLon = result.lon,
                verifiedPingMs = result.pingMs,
                lastDohQueries = dohResolver.dohQueriesResolved.get(),
                bridgeBytesUp = localBridge.bytesUp.get(),
                bridgeBytesDown = localBridge.bytesDown.get(),
                statusMessage = "Verified ${result.countryCode} • ${result.ip}",
                lastError = ""
            )
        }
        updateNotification("Verified • ${result.countryCode} (${result.pingMs}ms)")
        return result
    }

    /**
     * Bug Fix #7: Every ProxyController call MUST run on Dispatchers.Main.immediate.
     * Uses .removeImplicitRules() so no direct fallback rules exist.
     */
    private suspend fun applyProxyOverrideOnMain(port: Int): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            return false
        }
        return withContext(Dispatchers.Main.immediate) {
            val done = CompletableDeferred<Boolean>()
            runCatching {
                val config = ProxyConfig.Builder()
                    .addProxyRule("http://127.0.0.1:$port")
                    .removeImplicitRules()
                    .build()
                val mainExecutor = Executor { runnable -> runnable.run() }
                ProxyController.getInstance().setProxyOverride(config, mainExecutor) {
                    done.complete(true)
                }
            }.onFailure {
                done.complete(false)
            }
            withTimeoutOrNull(4_000L) { done.await() } ?: false
        }
    }

    private suspend fun disconnectAndStop() {
        rotationManager.stopScheduler()
        packetEngine?.stop()
        localBridge.stop()
        runCatching { tunInterface?.close() }
        tunInterface = null
        ZeroLeakGuard.update {
            it.copy(
                tunnelStatus = TunnelStatus.DISCONNECTED,
                bridgePort = 0,
                vpnEstablished = false,
                verifiedExitIp = "",
                verifiedCountryCode = "",
                verifiedCountryName = "",
                verifiedPingMs = -1,
                statusMessage = "Tunnel disconnected — fail-closed active",
                isRotating = false
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun registerNetworkHandoffCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val wasConnected = ZeroLeakGuard.state.value.isVerifiedConnected
                ZeroLeakGuard.onPhysicalNetworkChanged(network)
                localBridge.clearCachedDns()
                if (wasConnected) {
                    serviceScope.launch { reverifyActiveTunnel() }
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterNetworkHandoffCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoPilot:VpnWakeLock")?.apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L)
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "AutoPilot:VpnWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }
}
