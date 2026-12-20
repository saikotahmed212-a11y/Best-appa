package com.example.stealth

import java.security.SecureRandom
import java.util.ArrayDeque

enum class DevicePoolFilter(val label: String) {
    MIXED_AUTO("Mixed Auto (∞)"),
    WINDOWS("Windows"),
    MAC("Mac"),
    IPHONE("iPhone (iOS)"),
    ANDROID("Android")
}

enum class OsFamily {
    WINDOWS, MACOS, IOS, ANDROID
}

enum class BrowserFamily {
    CHROME, EDGE, FIREFOX, SAFARI, CRIOS, EDGIOS
}

data class DeviceProfile(
    val signature: String,
    val label: String,
    val osFamily: OsFamily,
    val browserFamily: BrowserFamily,
    val osVersionLabel: String,
    val browserVersion: String,
    val userAgent: String,
    val platform: String,
    val maxTouchPoints: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    val dpr: Double,
    val hardwareConcurrency: Int,
    val deviceMemoryGb: Int,
    val webglVendor: String,
    val webglRenderer: String,
    val webgpuVendor: String,
    val webgpuArch: String,
    val webgpuDescription: String,
    val secChUa: String?,
    val secChUaFullVersionList: String?,
    val secChUaPlatform: String?,
    val secChUaPlatformVersion: String?,
    val secChUaMobile: String?,
    val includeWindowChrome: Boolean,
    val includePerformanceMemory: Boolean,
    val isDesktop: Boolean,
    val isMobile: Boolean,
    val orientationType: String,
    val seed: Long
) {
    fun clientHintsHeaders(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (secChUa != null) map["Sec-CH-UA"] = secChUa
        if (secChUaFullVersionList != null) map["Sec-CH-UA-Full-Version-List"] = secChUaFullVersionList
        if (secChUaPlatform != null) map["Sec-CH-UA-Platform"] = secChUaPlatform
        if (secChUaPlatformVersion != null) map["Sec-CH-UA-Platform-Version"] = secChUaPlatformVersion
        if (secChUaMobile != null) map["Sec-CH-UA-Mobile"] = secChUaMobile
        return map
    }
}

/**
 * Unlimited December 2026 Device Profile Generator (NO 500 cap!).
 * Uses SecureRandom ephemeral seed per round + rolling 500-signature dedupe.
 * Weights in MIXED_AUTO:
 *  - ~40% Windows Desktop (Win 10/11 + occasional Win 8.1 capped at Chrome/Edge 109 / Firefox ESR 115)
 *  - ~25% macOS Desktop (Sequoia 15 / Tahoe 26 / Golden Gate 27 Apple Silicon ONLY; Safari 18/26/27 frozen 10_15_7 token!)
 *  - ~25% iOS / iPhone (iPhone 12–17; iOS 18/26/27; Safari 26/27 frozen CPU iPhone OS 18_7 token!)
 *  - ~10% Android (STRICT NON-CONSECUTIVE — never back-to-back!)
 */
object UnlimitedDeviceProfileGenerator {
    private val rng = SecureRandom()
    private val recentSignatures = ArrayDeque<String>()
    private const val DEDUPE_LIMIT = 500
    private var lastOsFamily: OsFamily? = null
    private var generatedCount: Long = 0L

    fun totalGenerated(): Long = generatedCount

    @Synchronized
    fun generate(filter: DevicePoolFilter = DevicePoolFilter.MIXED_AUTO): DeviceProfile {
        var attempt = 0
        while (attempt < 20) {
            val targetOs = pickOs(filter)
            val profile = when (targetOs) {
                OsFamily.WINDOWS -> buildWindowsProfile()
                OsFamily.MACOS -> buildMacProfile()
                OsFamily.IOS -> buildIosProfile()
                OsFamily.ANDROID -> buildAndroidProfile()
            }
            if (!recentSignatures.contains(profile.signature) || attempt >= 15) {
                lastOsFamily = profile.osFamily
                recentSignatures.addLast(profile.signature)
                while (recentSignatures.size > DEDUPE_LIMIT) {
                    recentSignatures.removeFirst()
                }
                generatedCount++
                return profile
            }
            attempt++
        }
        return buildWindowsProfile().also {
            lastOsFamily = OsFamily.WINDOWS
            generatedCount++
        }
    }

    private fun pickOs(filter: DevicePoolFilter): OsFamily {
        return when (filter) {
            DevicePoolFilter.WINDOWS -> OsFamily.WINDOWS
            DevicePoolFilter.MAC -> OsFamily.MACOS
            DevicePoolFilter.IPHONE -> OsFamily.IOS
            DevicePoolFilter.ANDROID -> OsFamily.ANDROID
            DevicePoolFilter.MIXED_AUTO -> {
                val roll = rng.nextInt(100)
                val pick = when {
                    roll < 40 -> OsFamily.WINDOWS
                    roll < 65 -> OsFamily.MACOS
                    roll < 90 -> OsFamily.IOS
                    else -> OsFamily.ANDROID
                }
                // Strict non-consecutive Android rule!
                if (pick == OsFamily.ANDROID && lastOsFamily == OsFamily.ANDROID) {
                    OsFamily.WINDOWS
                } else {
                    pick
                }
            }
        }
    }

    private fun buildWindowsProfile(): DeviceProfile {
        val isWin81 = rng.nextInt(100) < 7
        val winVer = if (isWin81) "6.3" else "10.0"
        val osLabel = if (isWin81) "Windows 8.1" else if (rng.nextBoolean()) "Windows 11" else "Windows 10"
        val browserPick = rng.nextInt(100)
        val browser = when {
            browserPick < 55 -> BrowserFamily.CHROME
            browserPick < 80 -> BrowserFamily.EDGE
            else -> BrowserFamily.FIREFOX
        }

        val major = when {
            isWin81 && (browser == BrowserFamily.CHROME || browser == BrowserFamily.EDGE) -> 109
            isWin81 && browser == BrowserFamily.FIREFOX -> 115
            browser == BrowserFamily.FIREFOX -> 158 + rng.nextInt(5) // 158–162
            else -> 154 + rng.nextInt(6) // 154–159
        }
        val minorBuild = rng.nextInt(999) + 100
        val patch = rng.nextInt(140)
        val fullVer = if (browser == BrowserFamily.FIREFOX) "$major.0" else "$major.0.$minorBuild.$patch"

        val ua = when (browser) {
            BrowserFamily.CHROME ->
                "Mozilla/5.0 (Windows NT $winVer; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
            BrowserFamily.EDGE ->
                "Mozilla/5.0 (Windows NT $winVer; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36 Edg/$major.0.0.0"
            else ->
                "Mozilla/5.0 (Windows NT $winVer; Win64; x64; rv:$major.0) Gecko/20100101 Firefox/$major.0"
        }

        val screens = listOf(1920 to 1080, 1536 to 864, 1440 to 900, 1366 to 768, 1280 to 720, 2560 to 1440)
        val (sw, sh) = screens[rng.nextInt(screens.size)]
        val dprs = listOf(1.0, 1.25, 1.5)
        val dpr = dprs[rng.nextInt(dprs.size)]
        val cores = listOf(4, 6, 8, 12, 16)[rng.nextInt(5)]
        val ram = listOf(8, 16, 32)[rng.nextInt(3)]

        val gpus = listOf(
            Triple("Google Inc. (NVIDIA)", "ANGLE (NVIDIA, NVIDIA GeForce RTX 4070 Direct3D11 vs_5_0 ps_5_0)", Triple("nvidia", "ada", "NVIDIA GeForce RTX 4070")),
            Triple("Google Inc. (NVIDIA)", "ANGLE (NVIDIA, NVIDIA GeForce RTX 5070 Direct3D11 vs_5_0 ps_5_0)", Triple("nvidia", "blackwell", "NVIDIA GeForce RTX 5070")),
            Triple("Google Inc. (Intel)", "ANGLE (Intel, Intel(R) Iris(R) Xe Graphics Direct3D11 vs_5_0 ps_5_0)", Triple("intel", "gen-12lp", "Intel Iris Xe Graphics")),
            Triple("Google Inc. (Intel)", "ANGLE (Intel, Intel(R) Arc(TM) A750 Graphics Direct3D11 vs_5_0 ps_5_0)", Triple("intel", "xe-hpg", "Intel Arc A750")),
            Triple("Google Inc. (AMD)", "ANGLE (AMD, AMD Radeon RX 7800 XT Direct3D11 vs_5_0 ps_5_0)", Triple("amd", "rdna-3", "AMD Radeon RX 7800 XT"))
        )
        val (glVendor, glRenderer, gpuInfo) = gpus[rng.nextInt(gpus.size)]

        val isChromium = browser == BrowserFamily.CHROME || browser == BrowserFamily.EDGE
        val brandName = if (browser == BrowserFamily.EDGE) "Microsoft Edge" else "Google Chrome"
        val chUa = if (isChromium) """"Not(A:Brand";v="99", "$brandName";v="$major", "Chromium";v="$major"""" else null
        val chFull = if (isChromium) """"Not(A:Brand";v="99.0.0.0", "$brandName";v="$fullVer", "Chromium";v="$fullVer"""" else null
        val platVer = if (osLabel == "Windows 11") "\"15.0.0\"" else if (isWin81) "\"0.3.0\"" else "\"10.0.0\""

        val seed = rng.nextLong()
        val browserName = when (browser) {
            BrowserFamily.CHROME -> "Chrome $major"
            BrowserFamily.EDGE -> "Edge $major"
            else -> "Firefox $major"
        }
        return DeviceProfile(
            signature = "WIN|$osLabel|$browser|$fullVer|${sw}x$sh|$dpr|$cores|$ram|${gpuInfo.third}",
            label = "$osLabel • $browserName",
            osFamily = OsFamily.WINDOWS,
            browserFamily = browser,
            osVersionLabel = osLabel,
            browserVersion = fullVer,
            userAgent = ua,
            platform = "Win32",
            maxTouchPoints = 0,
            screenWidth = sw,
            screenHeight = sh,
            dpr = dpr,
            hardwareConcurrency = cores,
            deviceMemoryGb = ram,
            webglVendor = glVendor,
            webglRenderer = glRenderer,
            webgpuVendor = gpuInfo.first,
            webgpuArch = gpuInfo.second,
            webgpuDescription = gpuInfo.third,
            secChUa = chUa,
            secChUaFullVersionList = chFull,
            secChUaPlatform = if (isChromium) "\"Windows\"" else null,
            secChUaPlatformVersion = if (isChromium) platVer else null,
            secChUaMobile = if (isChromium) "?0" else null,
            includeWindowChrome = isChromium,
            includePerformanceMemory = isChromium,
            isDesktop = true,
            isMobile = false,
            orientationType = "landscape-primary",
            seed = seed
        )
    }

    private fun buildMacProfile(): DeviceProfile {
        val macOsChoices = listOf(
            "macOS 15 Sequoia" to "15.5.0",
            "macOS 26 Tahoe" to "26.2.0",
            "macOS 27 Golden Gate" to "27.1.0"
        )
        val (osLabel, platVer) = macOsChoices[rng.nextInt(macOsChoices.size)]
        val isSafari = rng.nextBoolean()
        val chips = listOf("Apple M1", "Apple M2", "Apple M3", "Apple M4", "Apple M4 Pro")
        val chip = chips[rng.nextInt(chips.size)]

        val safariVer = when {
            osLabel.contains("27") -> "27.${rng.nextInt(4)}"
            osLabel.contains("26") -> "26.${rng.nextInt(5)}"
            else -> "18.${3 + rng.nextInt(4)}"
        }
        val chromeMajor = 154 + rng.nextInt(6)
        val chromeFull = "$chromeMajor.0.${rng.nextInt(800) + 100}.${rng.nextInt(120)}"

        // Authentic 2026 Safari frozen Macintosh token
        val ua = if (isSafari) {
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/$safariVer Safari/605.1.15"
        } else {
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeMajor.0.0.0 Safari/537.36"
        }

        val screens = listOf(1440 to 900, 1512 to 982, 1728 to 1117, 1920 to 1080, 2560 to 1440)
        val (sw, sh) = screens[rng.nextInt(screens.size)]
        val cores = listOf(8, 10, 12, 14)[rng.nextInt(4)]
        val ram = listOf(8, 16, 24, 32)[rng.nextInt(4)]
        val browserName = if (isSafari) "Safari $safariVer" else "Chrome $chromeMajor"
        val chUa = if (!isSafari) """"Not(A:Brand";v="99", "Google Chrome";v="$chromeMajor", "Chromium";v="$chromeMajor"""" else null
        val chFull = if (!isSafari) """"Not(A:Brand";v="99.0.0.0", "Google Chrome";v="$chromeFull", "Chromium";v="$chromeFull"""" else null

        return DeviceProfile(
            signature = "MAC|$osLabel|$browserName|$chip|${sw}x$sh|$cores|$ram",
            label = "$osLabel ($chip) • $browserName",
            osFamily = OsFamily.MACOS,
            browserFamily = if (isSafari) BrowserFamily.SAFARI else BrowserFamily.CHROME,
            osVersionLabel = osLabel,
            browserVersion = if (isSafari) safariVer else chromeFull,
            userAgent = ua,
            platform = "MacIntel",
            maxTouchPoints = 0,
            screenWidth = sw,
            screenHeight = sh,
            dpr = 2.0,
            hardwareConcurrency = cores,
            deviceMemoryGb = ram,
            webglVendor = "Apple Inc.",
            webglRenderer = "Apple GPU ($chip)",
            webgpuVendor = "apple",
            webgpuArch = "common-3",
            webgpuDescription = chip,
            secChUa = chUa,
            secChUaFullVersionList = chFull,
            secChUaPlatform = if (!isSafari) "\"macOS\"" else null,
            secChUaPlatformVersion = if (!isSafari) "\"$platVer\"" else null,
            secChUaMobile = if (!isSafari) "?0" else null,
            includeWindowChrome = !isSafari,
            includePerformanceMemory = !isSafari,
            isDesktop = true,
            isMobile = false,
            orientationType = "landscape-primary",
            seed = rng.nextLong()
        )
    }

    private fun buildIosProfile(): DeviceProfile {
        val models = listOf(
            Triple("iPhone 12", 390 to 844, 3.0),
            Triple("iPhone 13", 390 to 844, 3.0),
            Triple("iPhone 14 Pro", 393 to 852, 3.0),
            Triple("iPhone 15", 393 to 852, 3.0),
            Triple("iPhone 16 Pro", 402 to 874, 3.0),
            Triple("iPhone 17 Pro Max", 440 to 956, 3.0),
            Triple("iPhone SE", 375 to 667, 2.0)
        )
        val (model, sizePair, dpr) = models[rng.nextInt(models.size)]
        val iosChoices = listOf(
            Triple("iOS 18.7", "18_7", "18.7"),
            Triple("iOS 26.2", "26_2", "26.2"),
            Triple("iOS 27.3", "27_3", "27.3")
        )
        val (osLabel, realToken, versionNum) = iosChoices[rng.nextInt(iosChoices.size)]
        val bPick = rng.nextInt(100)
        val browser = when {
            bPick < 70 -> BrowserFamily.SAFARI
            bPick < 88 -> BrowserFamily.CRIOS
            else -> BrowserFamily.EDGIOS
        }
        val chromeMajor = 154 + rng.nextInt(6)

        // CRITICAL 2026 SAFARI UA RULE:
        // On iOS 26/27 Safari, Apple freezes OS token to CPU iPhone OS 18_7 like Mac OS X
        // while incrementing Version/26.x or Version/27.x!
        val ua = when (browser) {
            BrowserFamily.SAFARI ->
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/$versionNum Mobile/15E148 Safari/604.1"
            BrowserFamily.CRIOS ->
                "Mozilla/5.0 (iPhone; CPU iPhone OS $realToken like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/$chromeMajor.0.0.0 Mobile/15E148 Safari/604.1"
            else ->
                "Mozilla/5.0 (iPhone; CPU iPhone OS $realToken like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) EdgiOS/$chromeMajor.0.0.0 Mobile/15E148 Safari/604.1"
        }

        val browserName = when (browser) {
            BrowserFamily.SAFARI -> "Safari $versionNum"
            BrowserFamily.CRIOS -> "CriOS $chromeMajor"
            else -> "EdgiOS $chromeMajor"
        }
        return DeviceProfile(
            signature = "IOS|$model|$osLabel|$browserName|${sizePair.first}x${sizePair.second}",
            label = "$model ($osLabel) • $browserName",
            osFamily = OsFamily.IOS,
            browserFamily = browser,
            osVersionLabel = osLabel,
            browserVersion = if (browser == BrowserFamily.SAFARI) versionNum else "$chromeMajor.0",
            userAgent = ua,
            platform = "iPhone",
            maxTouchPoints = 5,
            screenWidth = sizePair.first,
            screenHeight = sizePair.second,
            dpr = dpr,
            hardwareConcurrency = 6,
            deviceMemoryGb = 8,
            webglVendor = "Apple Inc.",
            webglRenderer = "Apple GPU",
            webgpuVendor = "apple",
            webgpuArch = "common-3",
            webgpuDescription = "Apple GPU",
            secChUa = null,
            secChUaFullVersionList = null,
            secChUaPlatform = null,
            secChUaPlatformVersion = null,
            secChUaMobile = null,
            includeWindowChrome = false,
            includePerformanceMemory = false,
            isDesktop = false,
            isMobile = true,
            orientationType = "portrait-primary",
            seed = rng.nextLong()
        )
    }

    private fun buildAndroidProfile(): DeviceProfile {
        val devices = listOf(
            Triple("Samsung Galaxy S25", "SM-S931B", Triple(384, 832, 2.8125)),
            Triple("Samsung Galaxy S24", "SM-S921B", Triple(384, 832, 2.8125)),
            Triple("Samsung Galaxy A56", "SM-A566B", Triple(412, 915, 2.625)),
            Triple("Google Pixel 10", "Pixel 10", Triple(412, 924, 2.625)),
            Triple("Google Pixel 9", "Pixel 9", Triple(412, 915, 2.625)),
            Triple("OnePlus 13", "CPH2653", Triple(412, 919, 3.0)),
            Triple("Xiaomi 15", "24129PN74G", Triple(400, 890, 3.0)),
            Triple("Redmi Note 14", "24094RAD4G", Triple(393, 873, 2.75))
        )
        val (name, model, screen) = devices[rng.nextInt(devices.size)]
        val androidVer = 12 + rng.nextInt(5) // 12–16
        val chromeMajor = 154 + rng.nextInt(6) // 154–159
        val chromeFull = "$chromeMajor.0.${rng.nextInt(800) + 100}.${rng.nextInt(120)}"
        val ua = "Mozilla/5.0 (Linux; Android $androidVer; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeMajor.0.0.0 Mobile Safari/537.36"

        val isMali = name.contains("Pixel") || name.contains("A56") || name.contains("Redmi")
        val glVendor = if (isMali) "ARM" else "Qualcomm"
        val glRenderer = if (isMali) "Mali-G715" else "Adreno (TM) 750"

        return DeviceProfile(
            signature = "AND|$model|$androidVer|$chromeFull",
            label = "$name (Android $androidVer) • Chrome $chromeMajor",
            osFamily = OsFamily.ANDROID,
            browserFamily = BrowserFamily.CHROME,
            osVersionLabel = "Android $androidVer",
            browserVersion = chromeFull,
            userAgent = ua,
            platform = "Linux armv8l",
            maxTouchPoints = 5,
            screenWidth = screen.first,
            screenHeight = screen.second,
            dpr = screen.third,
            hardwareConcurrency = 8,
            deviceMemoryGb = 8,
            webglVendor = glVendor,
            webglRenderer = glRenderer,
            webgpuVendor = if (isMali) "arm" else "qualcomm",
            webgpuArch = if (isMali) "valhall" else "adreno",
            webgpuDescription = glRenderer,
            secChUa = """"Not(A:Brand";v="99", "Google Chrome";v="$chromeMajor", "Chromium";v="$chromeMajor"""",
            secChUaFullVersionList = """"Not(A:Brand";v="99.0.0.0", "Google Chrome";v="$chromeFull", "Chromium";v="$chromeFull"""",
            secChUaPlatform = "\"Android\"",
            secChUaPlatformVersion = "\"$androidVer.0.0\"",
            secChUaMobile = "?1",
            includeWindowChrome = true,
            includePerformanceMemory = true,
            isDesktop = false,
            isMobile = true,
            orientationType = "portrait-primary",
            seed = rng.nextLong()
        )
    }
}
