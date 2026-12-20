package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.stealth.DeviceProfile
import com.example.stealth.StealthOptions
import com.example.stealth.StealthScriptBuilder
import com.example.vpn.ZeroLeakGuard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Bug Fixes #2, #4, #7 & Layers 2, 6, 7, 11, 15, 19:
 * Manages RAM-safe pooled WebViews (1–12 active concurrent slots supporting 1..100 tabs)
 * with complete document_start stealth injection, Service Worker 403 kill switch,
 * DownloadManager / external scheme blocks, Camera/Mic/GPS/DRM deny, and full Barrier Wipe.
 */
class WebViewPoolManager(
    private val context: Context,
    private val onWarning: (String) -> Unit
) {
    private val activeWebViews = ConcurrentHashMap<Int, WebView>()
    private val pageLoadDeferreds = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val blockedSchemes = listOf(
        "intent://", "market://", "tel:", "sms:", "mailto:", "geo:", "whatsapp:", "tg:", "javascript:"
    )

    @Volatile
    private var serviceWorkerHooked = false

    fun isWebViewOutdated(): Boolean {
        return !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }

    fun installServiceWorkerKillSwitch() {
        if (serviceWorkerHooked) return
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
        ) {
            runCatching {
                ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                    object : ServiceWorkerClientCompat() {
                        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                            return if (!ZeroLeakGuard.canLoadWebView()) {
                                ZeroLeakGuard.createBlocked403Response("ServiceWorker blocked by ZeroLeakGuard")
                            } else null
                        }
                    }
                )
                serviceWorkerHooked = true
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun getOrCreateWebView(
        tabIndex: Int,
        profile: DeviceProfile,
        options: StealthOptions,
        blockMixedContent: Boolean,
        onPageStarted: (Int, String) -> Unit = { _, _ -> },
        onPageFinished: (Int, String) -> Unit = { _, _ -> }
    ): WebView = withContext(Dispatchers.Main.immediate) {
        installServiceWorkerKillSwitch()
        val existing = activeWebViews[tabIndex]
        if (existing != null) {
            applyRuntimeKillSwitchState(existing)
            return@withContext existing
        }

        val wv = WebView(context).apply {
            // Layer 19: disable Android Autofill
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                saveFormData = false
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                userAgentString = profile.userAgent
                useWideViewPort = profile.isDesktop
                loadWithOverviewMode = profile.isDesktop
                textZoom = 100
                mixedContentMode = if (blockMixedContent) {
                    WebSettings.MIXED_CONTENT_NEVER_ALLOW
                } else {
                    WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                }
                cacheMode = WebSettings.LOAD_DEFAULT
                if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                    WebSettingsCompat.setSafeBrowsingEnabled(this, false)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                    WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
                    WebSettingsCompat.setPaymentRequestEnabled(this, false)
                }
            }

            // Layer 6: Cancel direct DownloadManager downloads (leaks real IP!)
            setDownloadListener { _, _, _, _, _ ->
                onWarning("Direct download blocked: DownloadManager bypasses proxy and leaks real IP.")
            }

            // Layer 15: Deny ALL native hardware/DRM/GPS requests
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest?) {
                    request?.deny()
                }

                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?
                ) {
                    callback?.invoke(origin, false, false)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    if (!ZeroLeakGuard.canLoadWebView()) {
                        return ZeroLeakGuard.createBlocked403Response("Tab blocked by ZeroLeakGuard")
                    }
                    return null
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString()?.trim().orEmpty()
                    val lower = url.lowercase(Locale.US)
                    if (blockedSchemes.any { lower.startsWith(it) }) {
                        onWarning("Blocked external app scheme to prevent out-of-tunnel IP leak.")
                        return true
                    }
                    if (!ZeroLeakGuard.canLoadWebView()) {
                        ZeroLeakGuard.incrementBlockedRequest()
                        return true
                    }
                    return false
                }

                override fun onReceivedHttpAuthRequest(
                    view: WebView?,
                    handler: HttpAuthHandler?,
                    host: String?,
                    realm: String?
                ) {
                    // LocalProxyBridge authenticates upstream without exposing credentials to WebView
                    if (host == "127.0.0.1" || host == "localhost") {
                        handler?.cancel()
                    } else {
                        handler?.cancel()
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank()) {
                        onPageStarted(tabIndex, url)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) {
                        onPageFinished(tabIndex, url)
                    }
                    pageLoadDeferreds[tabIndex]?.let { def ->
                        if (!def.isCompleted) def.complete(true)
                    }
                }
            }

            // Bug Fix #4: Inject stealth fortress at document_start!
            val stealthScript = StealthScriptBuilder.build(profile, options)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching {
                    WebViewCompat.addDocumentStartJavaScript(this, stealthScript, setOf("*"))
                }
            }
            if (profile.isDesktop) {
                setInitialScale(70)
            }
            applyRuntimeKillSwitchState(this)
        }
        activeWebViews[tabIndex] = wv
        wv
    }

    fun getExisting(tabIndex: Int): WebView? = activeWebViews[tabIndex]

    fun preparePageLoadAwait(tabIndex: Int): CompletableDeferred<Boolean> {
        val def = CompletableDeferred<Boolean>()
        pageLoadDeferreds[tabIndex] = def
        return def
    }

    fun applyRuntimeKillSwitchState(webView: WebView) {
        val allowed = ZeroLeakGuard.canLoadWebView()
        webView.settings.blockNetworkLoads = !allowed
        webView.setNetworkAvailable(allowed)
        if (!allowed) {
            webView.stopLoading()
        }
    }

    suspend fun applyKillSwitchToAll() = withContext(Dispatchers.Main.immediate) {
        activeWebViews.values.forEach { applyRuntimeKillSwitchState(it) }
    }

    suspend fun destroyTab(tabIndex: Int) = withContext(Dispatchers.Main.immediate) {
        val wv = activeWebViews.remove(tabIndex)
        pageLoadDeferreds.remove(tabIndex)?.cancel()
        if (wv != null) {
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.destroy()
            }
        }
    }

    /**
     * Layer 11: Deep Multi-Store Barrier Wipe reporting exact MB cleared.
     */
    suspend fun performDeepBarrierWipe(): Double {
        var bytesCleared = 0L
        withContext(Dispatchers.Main.immediate) {
            val allTabs = activeWebViews.values.toList()
            allTabs.forEach { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearCache(true)
                    wv.clearHistory()
                    wv.clearFormData()
                }
            }
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.removeSessionCookies(null)
                cm.flush()
            }
            runCatching { WebStorage.getInstance().deleteAllData() }
        }

        withContext(Dispatchers.IO) {
            val targets = listOf(
                File(context.cacheDir, "WebView"),
                File(context.dataDir, "app_webview/Default/Cache"),
                File(context.dataDir, "app_webview/Default/Code Cache"),
                File(context.dataDir, "app_webview/Default/Service Worker"),
                File(context.dataDir, "app_webview/Default/GPUCache"),
                File(context.dataDir, "app_webview/Default/IndexedDB")
            )
            for (dir in targets) {
                if (dir.exists()) {
                    bytesCleared += deleteRecursivelyCount(dir)
                }
            }
        }
        return bytesCleared / (1024.0 * 1024.0)
    }

    fun calculateWebCacheSizeBytes(): Long {
        val targets = listOf(
            File(context.cacheDir, "WebView"),
            File(context.dataDir, "app_webview/Default/Cache"),
            File(context.dataDir, "app_webview/Default/Code Cache"),
            File(context.dataDir, "app_webview/Default/GPUCache"),
            File(context.dataDir, "app_webview/Default/Service Worker")
        )
        return targets.sumOf { folderSize(it) }
    }

    private fun deleteRecursivelyCount(file: File): Long {
        var freed = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { freed += deleteRecursivelyCount(it) }
        } else {
            freed += file.length()
            runCatching { file.delete() }
        }
        return freed
    }

    private fun folderSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { folderSize(it) } ?: 0L
    }
}
