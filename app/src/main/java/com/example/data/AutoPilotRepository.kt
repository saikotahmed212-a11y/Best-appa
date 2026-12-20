package com.example.data

import com.example.security.LogSanitizer
import com.example.vpn.ProxyNode
import com.example.vpn.ProxyProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AutoPilotRepository(private val dao: AutoPilotDao) {

    val proxies: Flow<List<ProxyNode>> = dao.observeProxies().map { list ->
        list.map { it.toDomain() }
    }

    val sessions: Flow<List<SessionEntity>> = dao.observeSessions()
    val schedules: Flow<List<ScheduleEntity>> = dao.observeSchedules()
    val logs: Flow<List<ActivityLogEntity>> = dao.observeLogs()

    suspend fun addProxies(nodes: List<ProxyNode>) {
        if (nodes.isEmpty()) return
        dao.insertProxies(nodes.map { it.toEntity() })
    }

    suspend fun updateProxy(node: ProxyNode) {
        dao.updateProxy(node.toEntity())
    }

    suspend fun selectProxy(id: Long) {
        dao.clearProxySelection()
        dao.selectProxy(id)
    }

    suspend fun deleteProxy(id: Long) {
        dao.deleteProxyById(id)
    }

    suspend fun clearAllProxies() {
        dao.clearAllProxies()
    }

    suspend fun insertSession(session: SessionEntity): Long = dao.insertSession(session)
    suspend fun updateSession(session: SessionEntity) = dao.updateSession(session)
    suspend fun deleteSession(id: Long) = dao.deleteSessionById(id)

    suspend fun insertSchedule(schedule: ScheduleEntity): Long = dao.insertSchedule(schedule)
    suspend fun updateSchedule(schedule: ScheduleEntity) = dao.updateSchedule(schedule)
    suspend fun deleteSchedule(id: Long) = dao.deleteScheduleById(id)

    suspend fun log(tag: String, message: String) {
        dao.insertLog(
            ActivityLogEntity(
                tag = tag,
                message = LogSanitizer.sanitize(message)
            )
        )
    }

    suspend fun resetVault() {
        dao.clearAllProxies()
        dao.clearAllSessions()
        dao.clearAllSchedules()
        dao.clearLogs()
        LogSanitizer.clearDynamicSecrets()
    }

    private fun ProxyEntity.toDomain(): ProxyNode = ProxyNode(
        id = id,
        label = label,
        host = host,
        port = port,
        protocol = runCatching { ProxyProtocol.valueOf(protocol) }.getOrDefault(ProxyProtocol.SOCKS5),
        username = username,
        passwordEncrypted = passwordEncrypted,
        udpOverSocks5 = udpOverSocks5,
        rotationUrlEncrypted = rotationUrlEncrypted,
        lastExitIp = lastExitIp,
        lastCountryCode = lastCountryCode,
        lastCountryName = lastCountryName,
        lastPingMs = lastPingMs,
        isHealthy = isHealthy,
        lastCheckedMs = lastCheckedMs,
        isSelected = isSelected
    )

    private fun ProxyNode.toEntity(): ProxyEntity = ProxyEntity(
        id = id,
        label = label,
        host = host,
        port = port,
        protocol = protocol.name,
        username = username,
        passwordEncrypted = passwordEncrypted,
        udpOverSocks5 = udpOverSocks5,
        rotationUrlEncrypted = rotationUrlEncrypted,
        lastExitIp = lastExitIp,
        lastCountryCode = lastCountryCode,
        lastCountryName = lastCountryName,
        lastPingMs = lastPingMs,
        isHealthy = isHealthy,
        lastCheckedMs = lastCheckedMs,
        isSelected = isSelected
    )
}
