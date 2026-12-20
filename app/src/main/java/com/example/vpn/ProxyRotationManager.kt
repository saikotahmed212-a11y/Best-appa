package com.example.vpn

import com.example.security.LogSanitizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RotationEvent(
    val timestampMs: Long = System.currentTimeMillis(),
    val status: String,
    val detail: String,
    val oldIp: String = "",
    val newIp: String = ""
)

/**
 * ProxyStream-compatible Mobile Proxy IP Rotation Link engine.
 * - POST (default) | GET
 * - 1m (60s) with 429 amber notice, 3m+ Safe (185s), or Custom
 * - 10s Reconnect Wait
 * - Respects HTTP 429 Retry-After header or JSON retry_after (+5s buffer)
 * - 2xx enters fail-closed RECONNECTING_ROTATION hold before re-verifying exit IP
 * - 502/504 uses 4x exponential backoff
 */
class ProxyRotationManager(
    private val scope: CoroutineScope,
    private val dohResolver: DohResolver,
    private val onRotationHoldStart: () -> Unit,
    private val onRotationVerify: suspend () -> ExitIpResult?
) {
    private val _countdownSec = MutableStateFlow(0)
    val countdownSec: StateFlow<Int> = _countdownSec.asStateFlow()

    private val _isRotating = MutableStateFlow(false)
    val isRotating: StateFlow<Boolean> = _isRotating.asStateFlow()

    private val _lastEvent = MutableStateFlow<RotationEvent?>(null)
    val lastEvent: StateFlow<RotationEvent?> = _lastEvent.asStateFlow()

    private val _history = MutableStateFlow<List<RotationEvent>>(emptyList())
    val history: StateFlow<List<RotationEvent>> = _history.asStateFlow()

    private var timerJob: Job? = null

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(dohResolver.buildOkHttpDns(loopbackOnly = false))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun startScheduler(config: RotationConfig) {
        stopScheduler()
        if (!config.autoRotateEnabled || !config.isConfigured()) {
            _countdownSec.value = 0
            ZeroLeakGuard.update { it.copy(rotationCountdownSec = 0) }
            return
        }
        val interval = config.minIntervalSec.coerceAtLeast(30)
        timerJob = scope.launch(Dispatchers.IO) {
            var remaining = interval
            while (isActive) {
                _countdownSec.value = remaining
                ZeroLeakGuard.update { it.copy(rotationCountdownSec = remaining) }
                delay(1_000L)
                remaining--
                if (remaining <= 0) {
                    val waitNext = triggerRotationNow(config)
                    remaining = maxOf(interval, waitNext)
                }
            }
        }
    }

    fun stopScheduler() {
        timerJob?.cancel()
        timerJob = null
        _countdownSec.value = 0
        ZeroLeakGuard.update { it.copy(rotationCountdownSec = 0, isRotating = false) }
    }

    /**
     * Triggers rotation immediately and returns suggested extra cooldown seconds (e.g., from 429).
     */
    suspend fun triggerRotationNow(config: RotationConfig): Int {
        val rawUrl = config.decodedUrl().trim()
        if (rawUrl.isEmpty()) {
            pushEvent("Skipped", "Rotation URL not configured")
            return 0
        }
        LogSanitizer.registerSecret(rawUrl)
        if (_isRotating.value) return 0
        _isRotating.value = true
        ZeroLeakGuard.update { it.copy(isRotating = true) }

        val oldIp = ZeroLeakGuard.state.value.verifiedExitIp
        var nextDelaySec = 0

        try {
            val method = config.method.uppercase().takeIf { it == "GET" || it == "POST" } ?: "POST"
            var attempt = 0
            var succeeded = false
            val backoffs = longArrayOf(2_000L, 4_000L, 8_000L, 16_000L)

            while (attempt < 4 && !succeeded) {
                val reqBuilder = Request.Builder()
                    .url(rawUrl)
                    .header("Cache-Control", "no-store")
                if (method == "POST") {
                    reqBuilder.post("{}".toRequestBody("application/json".toMediaType()))
                } else {
                    reqBuilder.get()
                }
                val respResult = runCatching {
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        val code = resp.code
                        val retryHeader = resp.header("Retry-After")?.toIntOrNull()
                        val body = resp.body?.string().orEmpty()
                        Triple(code, retryHeader, body)
                    }
                }
                val (code, retryHeader, body) = respResult.getOrNull() ?: Triple(0, null, "")
                when {
                    code in 200..299 -> {
                        succeeded = true
                        // Enter fail-closed hold during modem reconnect
                        onRotationHoldStart()
                        val waitMs = config.reconnectWaitSec.coerceIn(5, 60) * 1_000L
                        pushEvent("Reconnecting", "2xx received — waiting ${config.reconnectWaitSec}s fail-closed", oldIp)
                        delay(waitMs)
                        val verified = onRotationVerify()
                        if (verified != null) {
                            val changed = if (verified.ip != oldIp) "IP changed" else "IP unchanged"
                            pushEvent("Rotated", "$changed (${verified.countryCode})", oldIp, verified.ip)
                        } else {
                            pushEvent("Verify Failed", "Could not confirm new Exit IP — kill switch held", oldIp)
                        }
                    }
                    code == 429 -> {
                        val jsonRetry = runCatching {
                            JSONObject(body).optInt("retry_after", 0)
                        }.getOrDefault(0)
                        val base = maxOf(retryHeader ?: 0, jsonRetry, 60)
                        nextDelaySec = base + 5
                        pushEvent("Rate Limited (429)", "Cooling down ${nextDelaySec}s per Retry-After + 5s", oldIp)
                        break
                    }
                    code == 502 || code == 504 -> {
                        val pause = backoffs.getOrElse(attempt) { 16_000L }
                        pushEvent("Gateway $code", "Retry ${attempt + 1}/4 in ${pause / 1000}s", oldIp)
                        delay(pause)
                    }
                    else -> {
                        pushEvent("Error HTTP $code", "Rotation endpoint returned $code", oldIp)
                        break
                    }
                }
                attempt++
            }
        } catch (e: Exception) {
            pushEvent("Failed", LogSanitizer.sanitize(e.message ?: "Rotation failed"), oldIp)
        } finally {
            _isRotating.value = false
            ZeroLeakGuard.update { it.copy(isRotating = false) }
        }
        return nextDelaySec
    }

    private fun pushEvent(status: String, detail: String, oldIp: String = "", newIp: String = "") {
        val ev = RotationEvent(
            status = status,
            detail = LogSanitizer.sanitize(detail),
            oldIp = oldIp,
            newIp = newIp
        )
        _lastEvent.value = ev
        _history.value = (listOf(ev) + _history.value).take(25)
    }
}
