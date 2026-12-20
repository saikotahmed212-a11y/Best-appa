package com.example

import android.app.Application
import android.webkit.WebView
import com.example.automation.AutomationEngine
import com.example.automation.WebViewPoolManager
import com.example.data.AutoPilotDatabase
import com.example.data.AutoPilotRepository
import com.example.data.PreferencesStore
import com.example.privilege.RootCommandExecutor
import com.example.security.LogSanitizer
import com.example.vpn.DohResolver
import com.example.vpn.ProxyHealthChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class AutoPilotApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: AutoPilotDatabase
        private set
    lateinit var repository: AutoPilotRepository
        private set
    lateinit var preferences: PreferencesStore
        private set
    lateinit var poolManager: WebViewPoolManager
        private set
    lateinit var engine: AutomationEngine
        private set
    lateinit var dohResolver: DohResolver
        private set
    lateinit var healthChecker: ProxyHealthChecker
        private set

    override fun onCreate() {
        super.onCreate()
        // Layer 10: WebContentsDebugging strictly DEBUG builds only
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        // Install sanitized crash log handler (never stores secrets!)
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val crashFile = File(filesDir, "last_crash.txt")
                val safeMsg = LogSanitizer.sanitize(throwable.stackTraceToString().take(4000))
                crashFile.writeText(safeMsg)
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }

        database = AutoPilotDatabase.getInstance(this)
        repository = AutoPilotRepository(database.dao())
        preferences = PreferencesStore(this)
        dohResolver = DohResolver()
        healthChecker = ProxyHealthChecker(dohResolver)

        poolManager = WebViewPoolManager(
            context = this,
            onWarning = { msg ->
                appScope.launch { repository.log("Guard", msg) }
            }
        )
        engine = AutomationEngine(
            context = this,
            poolManager = poolManager,
            onLog = { tag, msg ->
                appScope.launch { repository.log(tag, msg) }
            }
        )

        RootCommandExecutor.refreshShizukuAvailability()
    }
}
