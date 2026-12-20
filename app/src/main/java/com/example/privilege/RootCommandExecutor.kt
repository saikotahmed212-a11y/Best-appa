package com.example.privilege

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.example.security.LogSanitizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PrivilegeMode(val badge: String, val uidLabel: String) {
    ROOT("Root", "UID 0"),
    SHIZUKU("Shizuku", "UID 2000"),
    STANDARD("Standard", "App Sandbox")
}

data class PrivilegeState(
    val mode: PrivilegeMode = PrivilegeMode.STANDARD,
    val rootVerified: Boolean = false,
    val rootProof: String = "",
    val shizukuAvailable: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val shizukuVerified: Boolean = false,
    val shizukuProof: String = "",
    val shizukuError: String = "",
    val lastProbeTimestamp: String = "",
    val lastLatencyMs: Long = 0L,
    val rootFirewallActive: Boolean = false,
    val rootOriginalTimezone: String = "",
    val rootTimezoneSynced: String = ""
)

/**
 * Dual-Mode Privilege Engine:
 *  - Mode 1: Root (UID 0, Magisk / KernelSU / APatch) with reversible TZ & atomic UID-scoped iptables
 *  - Mode 2: Shizuku / Sui (UID 2000) via IShizukuProbeService UserService
 *  - Mode 3: Standard Non-Root (all 20 app/WebView isolation layers work fully)
 */
object RootCommandExecutor {
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val IPTABLES_CHAIN = "AUTOPILOT_V7_KILL"

    private val _state = MutableStateFlow(PrivilegeState())
    val state: StateFlow<PrivilegeState> = _state.asStateFlow()

    @Volatile
    private var shizukuService: IShizukuProbeService? = null

    fun isShizukuInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    }.getOrDefault(false)

    fun refreshShizukuAvailability() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = alive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val current = _state.value
        val nextMode = when {
            current.rootVerified -> PrivilegeMode.ROOT
            granted && current.shizukuVerified -> PrivilegeMode.SHIZUKU
            else -> PrivilegeMode.STANDARD
        }
        _state.value = current.copy(
            mode = nextMode,
            shizukuAvailable = alive,
            shizukuPermissionGranted = granted
        )
    }

    fun requestShizukuPermission(requestCode: Int = 7002): Boolean {
        return runCatching {
            if (!Shizuku.pingBinder()) return@runCatching false
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return@runCatching true
            if (Shizuku.shouldShowRequestPermissionRationale()) return@runCatching false
            Shizuku.requestPermission(requestCode)
            true
        }.getOrDefault(false)
    }

    fun getShizukuStarterGuide(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "Android 11+: Open Shizuku → Wireless Debugging → Pairing code → Start service."
        } else {
            "Android 7–10: Wireless Debugging is unavailable on this OS. Start Shizuku via Root (Magisk/Sui) OR PC ADB command (adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh)."
        }
    }

    /**
     * Mode 1: Real Root probe (`su -c`). Never claims Root unless AUTOPILOT_ROOT_OK returns!
     */
    suspend fun verifyRoot(): Result<String> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val result = execSu("id; getprop ro.build.version.release; echo AUTOPILOT_ROOT_OK")
        val latency = System.currentTimeMillis() - start
        val ts = nowStamp()
        if (result.contains("AUTOPILOT_ROOT_OK") && result.contains("uid=0")) {
            val proof = "${LogSanitizer.sanitize(result)}\nLatency: ${latency}ms • $ts"
            _state.value = _state.value.copy(
                mode = PrivilegeMode.ROOT,
                rootVerified = true,
                rootProof = proof,
                lastProbeTimestamp = ts,
                lastLatencyMs = latency
            )
            Result.success(proof)
        } else {
            _state.value = _state.value.copy(
                rootVerified = false,
                rootProof = "",
                mode = if (_state.value.shizukuVerified) PrivilegeMode.SHIZUKU else PrivilegeMode.STANDARD
            )
            Result.failure(IllegalStateException("Root not available or denied"))
        }
    }

    /**
     * Mode 2: Real Shizuku UID 2000 IPC probe via bound UserService.
     */
    suspend fun verifyShizuku(context: Context): Result<String> = withContext(Dispatchers.IO) {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            val msg = "Shizuku service is not running. ${getShizukuStarterGuide()}"
            _state.value = _state.value.copy(shizukuAvailable = false, shizukuVerified = false, shizukuError = msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!granted) {
            val msg = "Shizuku permission not granted yet. Tap Grant Shizuku first."
            _state.value = _state.value.copy(shizukuAvailable = true, shizukuPermissionGranted = false, shizukuError = msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val start = System.currentTimeMillis()
        val binder = shizukuService ?: bindShizukuUserService(context)
        if (binder == null) {
            val msg = "Failed to bind Shizuku shell UserService."
            _state.value = _state.value.copy(shizukuVerified = false, shizukuError = msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val output = runCatching { binder.runVerificationProbe() }.getOrElse { e ->
            "IPC_FAIL: ${e.message}"
        }
        val latency = System.currentTimeMillis() - start
        val ts = nowStamp()
        if (output.contains("AUTOPILOT_IPC_OK")) {
            val proof = "${LogSanitizer.sanitize(output)}\nLatency: ${latency}ms • $ts"
            _state.value = _state.value.copy(
                mode = if (_state.value.rootVerified) PrivilegeMode.ROOT else PrivilegeMode.SHIZUKU,
                shizukuAvailable = true,
                shizukuPermissionGranted = true,
                shizukuVerified = true,
                shizukuProof = proof,
                shizukuError = "",
                lastProbeTimestamp = ts,
                lastLatencyMs = latency
            )
            Result.success(proof)
        } else {
            val msg = LogSanitizer.sanitize(output)
            _state.value = _state.value.copy(shizukuVerified = false, shizukuError = msg)
            Result.failure(IllegalStateException(msg))
        }
    }

    private suspend fun bindShizukuUserService(context: Context): IShizukuProbeService? {
        val deferred = CompletableDeferred<IShizukuProbeService?>()
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuProbeUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("autopilot_shizuku")
            .debuggable(false)
            .version(700)

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val stub = IShizukuProbeService.Stub.asInterface(service)
                shizukuService = stub
                if (!deferred.isCompleted) deferred.complete(stub)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                shizukuService = null
                if (!deferred.isCompleted) deferred.complete(null)
            }
        }
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure {
            if (!deferred.isCompleted) deferred.complete(null)
        }
        return withTimeoutOrNull(6_000L) { deferred.await() }
    }

    /**
     * Layer 9: Optional Root UID-scoped iptables/ip6tables kill switch (only app UID!).
     */
    suspend fun applyRootFirewall(context: Context, proxyIp: String, proxyPort: Int): Boolean =
        withContext(Dispatchers.IO) {
            if (!_state.value.rootVerified) return@withContext false
            val uid = context.applicationInfo.uid
            val safeIp = proxyIp.trim()
            if (safeIp.isBlank() || proxyPort !in 1..65535) return@withContext false

            val cmds = buildString {
                append("iptables -N $IPTABLES_CHAIN 2>/dev/null || true; ")
                append("iptables -F $IPTABLES_CHAIN; ")
                append("iptables -A $IPTABLES_CHAIN -o lo -j ACCEPT; ")
                append("iptables -A $IPTABLES_CHAIN -d $safeIp -p tcp --dport $proxyPort -j ACCEPT; ")
                append("iptables -A $IPTABLES_CHAIN -d 1.1.1.1 -p tcp --dport 443 -j ACCEPT; ")
                append("iptables -A $IPTABLES_CHAIN -d 8.8.8.8 -p tcp --dport 443 -j ACCEPT; ")
                append("iptables -A $IPTABLES_CHAIN -j DROP; ")
                append("iptables -D OUTPUT -m owner --uid-owner $uid -j $IPTABLES_CHAIN 2>/dev/null || true; ")
                append("iptables -I OUTPUT 1 -m owner --uid-owner $uid -j $IPTABLES_CHAIN; ")
                append("ip6tables -D OUTPUT -m owner --uid-owner $uid -j DROP 2>/dev/null || true; ")
                append("ip6tables -I OUTPUT 1 -m owner --uid-owner $uid -j DROP; ")
                append("echo FW_OK")
            }
            val out = execSu(cmds)
            val ok = out.contains("FW_OK")
            _state.value = _state.value.copy(rootFirewallActive = ok)
            ok
        }

    suspend fun clearRootFirewall(context: Context) = withContext(Dispatchers.IO) {
        if (!_state.value.rootVerified) {
            _state.value = _state.value.copy(rootFirewallActive = false)
            return@withContext
        }
        val uid = context.applicationInfo.uid
        execSu(
            "iptables -D OUTPUT -m owner --uid-owner $uid -j $IPTABLES_CHAIN 2>/dev/null || true; " +
                "iptables -F $IPTABLES_CHAIN 2>/dev/null || true; " +
                "iptables -X $IPTABLES_CHAIN 2>/dev/null || true; " +
                "ip6tables -D OUTPUT -m owner --uid-owner $uid -j DROP 2>/dev/null || true"
        )
        _state.value = _state.value.copy(rootFirewallActive = false)
    }

    suspend fun syncRootTimezone(tzId: String): Boolean = withContext(Dispatchers.IO) {
        if (!_state.value.rootVerified || tzId.isBlank()) return@withContext false
        val safeTz = tzId.replace(Regex("[^A-Za-z0-9_/+\\-]"), "")
        if (_state.value.rootOriginalTimezone.isBlank()) {
            val orig = execSu("getprop persist.sys.timezone").trim()
            if (orig.isNotBlank()) {
                _state.value = _state.value.copy(rootOriginalTimezone = orig)
            }
        }
        val out = execSu("setprop persist.sys.timezone '$safeTz'; am broadcast -a android.intent.action.TIMEZONE_CHANGED --es time-zone '$safeTz' 2>/dev/null || true; echo TZ_OK")
        val ok = out.contains("TZ_OK")
        if (ok) _state.value = _state.value.copy(rootTimezoneSynced = safeTz)
        ok
    }

    suspend fun restoreOriginalSystemSettings(context: Context): String = withContext(Dispatchers.IO) {
        val actions = mutableListOf<String>()
        if (_state.value.rootFirewallActive) {
            clearRootFirewall(context)
            actions.add("Firewall cleared")
        }
        val origTz = _state.value.rootOriginalTimezone
        if (_state.value.rootVerified && origTz.isNotBlank()) {
            execSu("setprop persist.sys.timezone '$origTz'")
            _state.value = _state.value.copy(rootTimezoneSynced = "", rootOriginalTimezone = "")
            actions.add("Timezone restored to $origTz")
        }
        if (actions.isEmpty()) "No temporary system overrides active" else actions.joinToString(" • ")
    }

    suspend fun whitelistDoze(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val cmd = "dumpsys deviceidle whitelist +$packageName; cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow"
        val out = when {
            _state.value.rootVerified -> execSu(cmd)
            shizukuService != null -> runCatching { shizukuService?.runCommand(cmd).orEmpty() }.getOrDefault("")
            else -> ""
        }
        out.isNotBlank()
    }

    suspend fun runDiagnosticCommand(command: String): String = withContext(Dispatchers.IO) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return@withContext "Enter a read-only diagnostic command"
        val forbidden = listOf("rm -rf", "mkfs", "dd if=", "reboot", "mount -o rw", "build.prop")
        if (forbidden.any { cmd.contains(it, ignoreCase = true) }) {
            return@withContext "Blocked destructive command for safety"
        }
        val out = when {
            _state.value.rootVerified -> execSu(cmd)
            shizukuService != null -> runCatching { shizukuService?.runCommand(cmd).orEmpty() }.getOrDefault("Shizuku error")
            else -> "Requires verified Root (UID 0) or Shizuku (UID 2000)"
        }
        LogSanitizer.sanitize(out)
    }

    suspend fun deepCleanWebCacheViaRoot(packageName: String): Boolean = withContext(Dispatchers.IO) {
        if (!_state.value.rootVerified) return@withContext false
        val safePkg = packageName.replace(Regex("[^A-Za-z0-9._]"), "")
        // Never touch databases/ or datastore/! Only ephemeral cache folders.
        execSu(
            "rm -rf /data/data/$safePkg/cache/WebView/* " +
                "/data/data/$safePkg/app_webview/Default/Cache/* " +
                "/data/data/$safePkg/app_webview/Default/GPUCache/* 2>/dev/null || true; echo OK"
        ).contains("OK")
    }

    private fun execSu(cmd: String): String {
        return runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
            proc.waitFor()
            out.trim()
        }.getOrDefault("")
    }

    private fun nowStamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
