package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.SecureCredentialVault
import com.example.vpn.FailoverStrategy
import com.example.vpn.RotationConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.autoPilotDataStore by preferencesDataStore(name = "autopilot_v7_prefs")

enum class ThemeMode(val label: String) {
    AUTO("Auto"),
    LIGHT("Light"),
    DARK("Dark")
}

data class UserPrefs(
    val ownerName: String = "Rajuyan Ahmed Saikot",
    val ownerEmail: String = "saikot@local.vault",
    val telegramUrl: String = "https://t.me/autopilotapp",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val flagSecureEnabled: Boolean = false,
    val defaultTabs: Int = 5,
    val defaultConcurrent: Int = 4,
    val defaultRefreshSec: Int = 30,
    val defaultScrollSec: Int = 10,
    val keepAlive: Boolean = true,
    val autoResume: Boolean = true,
    val killSwitchEnabled: Boolean = true,
    val blockHomeCountryIp: Boolean = true,
    val autoFailover: Boolean = true,
    val failoverStrategy: FailoverStrategy = FailoverStrategy.LATENCY,
    val rotationConfig: RotationConfig = RotationConfig(),
    val permissionGateDismissed: Boolean = false
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val OWNER_NAME = stringPreferencesKey("owner_name")
        val OWNER_EMAIL = stringPreferencesKey("owner_email")
        val TELEGRAM_URL = stringPreferencesKey("telegram_url")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FLAG_SECURE = booleanPreferencesKey("flag_secure")
        val DEFAULT_TABS = intPreferencesKey("default_tabs")
        val DEFAULT_CONCURRENT = intPreferencesKey("default_concurrent")
        val DEFAULT_REFRESH_SEC = intPreferencesKey("default_refresh_sec")
        val DEFAULT_SCROLL_SEC = intPreferencesKey("default_scroll_sec")
        val KEEP_ALIVE = booleanPreferencesKey("keep_alive")
        val AUTO_RESUME = booleanPreferencesKey("auto_resume")
        val KILL_SWITCH = booleanPreferencesKey("kill_switch")
        val BLOCK_HOME_COUNTRY = booleanPreferencesKey("block_home_country")
        val AUTO_FAILOVER = booleanPreferencesKey("auto_failover")
        val FAILOVER_STRATEGY = stringPreferencesKey("failover_strategy")
        val ROTATION_URL_ENC = stringPreferencesKey("rotation_url_enc")
        val ROTATION_METHOD = stringPreferencesKey("rotation_method")
        val ROTATION_INTERVAL_SEC = intPreferencesKey("rotation_interval_sec")
        val ROTATION_WAIT_SEC = intPreferencesKey("rotation_wait_sec")
        val ROTATION_AUTO = booleanPreferencesKey("rotation_auto")
        val ROTATION_DIRECT = booleanPreferencesKey("rotation_direct")
        val PERMISSION_GATE_DONE = booleanPreferencesKey("permission_gate_done")
    }

    val prefsFlow: Flow<UserPrefs> = context.autoPilotDataStore.data.map { p ->
        val theme = runCatching {
            ThemeMode.valueOf(p[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
        }.getOrDefault(ThemeMode.DARK)
        val strat = runCatching {
            FailoverStrategy.valueOf(p[Keys.FAILOVER_STRATEGY] ?: FailoverStrategy.LATENCY.name)
        }.getOrDefault(FailoverStrategy.LATENCY)
        UserPrefs(
            ownerName = p[Keys.OWNER_NAME] ?: "Rajuyan Ahmed Saikot",
            ownerEmail = p[Keys.OWNER_EMAIL] ?: "saikot@local.vault",
            telegramUrl = p[Keys.TELEGRAM_URL] ?: "https://t.me/autopilotapp",
            themeMode = theme,
            flagSecureEnabled = p[Keys.FLAG_SECURE] ?: false,
            defaultTabs = (p[Keys.DEFAULT_TABS] ?: 5).coerceIn(1, 100),
            defaultConcurrent = (p[Keys.DEFAULT_CONCURRENT] ?: 4).coerceIn(1, 12),
            defaultRefreshSec = (p[Keys.DEFAULT_REFRESH_SEC] ?: 30).coerceIn(10, 300),
            defaultScrollSec = (p[Keys.DEFAULT_SCROLL_SEC] ?: 10).coerceIn(3, 60),
            keepAlive = p[Keys.KEEP_ALIVE] ?: true,
            autoResume = p[Keys.AUTO_RESUME] ?: true,
            killSwitchEnabled = p[Keys.KILL_SWITCH] ?: true,
            blockHomeCountryIp = p[Keys.BLOCK_HOME_COUNTRY] ?: true,
            autoFailover = p[Keys.AUTO_FAILOVER] ?: true,
            failoverStrategy = strat,
            rotationConfig = RotationConfig(
                urlEncrypted = p[Keys.ROTATION_URL_ENC].orEmpty(),
                method = p[Keys.ROTATION_METHOD] ?: "POST",
                minIntervalSec = (p[Keys.ROTATION_INTERVAL_SEC] ?: 185).coerceAtLeast(30),
                reconnectWaitSec = (p[Keys.ROTATION_WAIT_SEC] ?: 10).coerceIn(5, 60),
                autoRotateEnabled = p[Keys.ROTATION_AUTO] ?: false,
                triggerDirectly = p[Keys.ROTATION_DIRECT] ?: true
            ),
            permissionGateDismissed = p[Keys.PERMISSION_GATE_DONE] ?: false
        )
    }

    suspend fun updateProfile(name: String, email: String, telegram: String) {
        context.autoPilotDataStore.edit { p ->
            p[Keys.OWNER_NAME] = name.trim().ifBlank { "Rajuyan Ahmed Saikot" }
            p[Keys.OWNER_EMAIL] = email.trim().ifBlank { "saikot@local.vault" }
            p[Keys.TELEGRAM_URL] = telegram.trim().ifBlank { "https://t.me/autopilotapp" }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.autoPilotDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setFlagSecure(enabled: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.FLAG_SECURE] = enabled }
    }

    suspend fun updateDefaults(tabs: Int, concurrent: Int, refreshSec: Int, scrollSec: Int) {
        context.autoPilotDataStore.edit { p ->
            p[Keys.DEFAULT_TABS] = tabs.coerceIn(1, 100)
            p[Keys.DEFAULT_CONCURRENT] = concurrent.coerceIn(1, 12)
            p[Keys.DEFAULT_REFRESH_SEC] = refreshSec.coerceIn(10, 300)
            p[Keys.DEFAULT_SCROLL_SEC] = scrollSec.coerceIn(3, 60)
        }
    }

    suspend fun setKeepAlive(enabled: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.KEEP_ALIVE] = enabled }
    }

    suspend fun setAutoResume(enabled: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.AUTO_RESUME] = enabled }
    }

    suspend fun setKillSwitch(enabled: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.KILL_SWITCH] = enabled }
    }

    suspend fun setBlockHomeCountry(enabled: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.BLOCK_HOME_COUNTRY] = enabled }
    }

    suspend fun setAutoFailover(enabled: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.AUTO_FAILOVER] = enabled }
    }

    suspend fun setFailoverStrategy(strategy: FailoverStrategy) {
        context.autoPilotDataStore.edit { it[Keys.FAILOVER_STRATEGY] = strategy.name }
    }

    suspend fun updateRotationConfig(
        rawUrl: String?,
        method: String,
        intervalSec: Int,
        waitSec: Int,
        autoRotate: Boolean,
        triggerDirectly: Boolean
    ) {
        context.autoPilotDataStore.edit { p ->
            if (rawUrl != null) {
                val trimmed = rawUrl.trim()
                p[Keys.ROTATION_URL_ENC] = if (trimmed.isEmpty()) "" else SecureCredentialVault.encrypt(trimmed)
            }
            p[Keys.ROTATION_METHOD] = if (method.equals("GET", true)) "GET" else "POST"
            p[Keys.ROTATION_INTERVAL_SEC] = intervalSec.coerceAtLeast(30)
            p[Keys.ROTATION_WAIT_SEC] = waitSec.coerceIn(5, 60)
            p[Keys.ROTATION_AUTO] = autoRotate
            p[Keys.ROTATION_DIRECT] = triggerDirectly
        }
    }

    suspend fun setPermissionGateDismissed(dismissed: Boolean) {
        context.autoPilotDataStore.edit { it[Keys.PERMISSION_GATE_DONE] = dismissed }
    }

    suspend fun resetAll() {
        context.autoPilotDataStore.edit { it.clear() }
    }
}
