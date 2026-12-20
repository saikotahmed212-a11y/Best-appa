package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "proxies")
data class ProxyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String = "",
    val host: String,
    val port: Int,
    val protocol: String = "SOCKS5",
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
)

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val urlsCsv: String,
    val mode: String,
    val tabCount: Int,
    val concurrentPool: Int,
    val refreshIntervalSec: Int,
    val scrollIntervalSec: Int,
    val refreshes: Int = 0,
    val scrolls: Int = 0,
    val roundsCompleted: Int = 0,
    val runtimeSec: Long = 0L,
    val status: String = "Stopped",
    val devicePool: String = "Mixed Auto (∞)",
    val startedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String,
    val urlsCsv: String,
    val mode: String,
    val tabCount: Int = 5,
    val concurrentPool: Int = 4,
    val timeHour: Int = 9,
    val timeMinute: Int = 0,
    val repeatDaily: Boolean = true,
    val enabled: Boolean = true
)

@Entity(tableName = "activity_logs")
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val tag: String,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)
