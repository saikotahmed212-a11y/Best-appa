package com.example.vpn

import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bug Fix #1 & Layers 3, 4, 5:
 * Real TUN packet reader + FileOutputStream reply writer.
 * - Answers IPv4 UDP:53 DNS queries via DohResolver with valid IPv4 + UDP checksums
 * - Hard-drops ALL TCP/UDP port 853 (Android Private DNS DoT/DoQ)
 * - Hard-drops ALL IPv6 packets (version == 6)
 * - Hard-drops ALL non-loopback UDP (STUN 3478/5349/19302, TURN, mDNS 5353, SSDP 1900, QUIC 443)
 * - Hard-drops stray direct TCP that bypassed LocalProxyBridge
 */
class PacketTunnelEngine(
    private val tunFd: ParcelFileDescriptor,
    private val dohResolver: DohResolver,
    private val scope: CoroutineScope
) {
    private val running = AtomicBoolean(false)
    private var readerJob: Job? = null
    private val writeLock = Any()

    fun start() {
        if (running.getAndSet(true)) return
        readerJob = scope.launch(Dispatchers.IO) {
            val input = FileInputStream(tunFd.fileDescriptor)
            val output = FileOutputStream(tunFd.fileDescriptor)
            val buffer = ByteArray(32_767)
            try {
                while (isActive && running.get()) {
                    val length = input.read(buffer)
                    if (length <= 0) continue
                    val packet = buffer.copyOf(length)
                    processPacket(packet, output)
                }
            } catch (_: Exception) {
                // TUN closed cleanly
            }
        }
    }

    fun stop() {
        running.set(false)
        readerJob?.cancel()
        readerJob = null
    }

    private fun processPacket(packet: ByteArray, output: FileOutputStream) {
        if (packet.isEmpty()) return
        val version = (packet[0].toInt() ushr 4) and 0x0F

        // Layer 5: Drop 100% of IPv6 packets
        if (version == 6) {
            ZeroLeakGuard.recordPacketDrops(ipv6 = 1L)
            return
        }
        if (version != 4 || packet.size < 20) return

        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || packet.size < ihl) return
        val protocol = packet[9].toInt() and 0xFF

        when (protocol) {
            17 -> handleUdp(packet, ihl, output)
            6 -> handleTcp(packet, ihl)
            else -> {
                // Drop ICMP / other raw protocols
            }
        }
    }

    private fun handleTcp(packet: ByteArray, ihl: Int) {
        if (packet.size < ihl + 4) return
        val dstPort = readU16(packet, ihl + 2)
        if (dstPort == 853) {
            // Layer 3: Hard-drop DoT (Private DNS)
            ZeroLeakGuard.recordPacketDrops(dot853 = 1L)
        }
        // Stray direct TCP inside TUN is dropped (LocalProxyBridge handles protected TCP)
    }

    private fun handleUdp(packet: ByteArray, ihl: Int, output: FileOutputStream) {
        if (packet.size < ihl + 8) return
        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)
        val udpLen = readU16(packet, ihl + 4)

        if (dstPort == 853) {
            // Layer 3: Hard-drop DoQ (Private DNS over QUIC)
            ZeroLeakGuard.recordPacketDrops(dot853 = 1L)
            return
        }

        if (dstPort == 53) {
            val payloadOffset = ihl + 8
            val payloadLen = minOf(udpLen - 8, packet.size - payloadOffset)
            if (payloadLen < 12) return
            val dnsQuery = packet.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            val srcIp = packet.copyOfRange(12, 16)
            val dstIp = packet.copyOfRange(16, 20)

            scope.launch(Dispatchers.IO) {
                val dnsResp = buildDohDnsReply(dnsQuery) ?: return@launch
                val replyPacket = buildIpv4UdpPacket(
                    srcIp = dstIp,
                    dstIp = srcIp,
                    srcPort = 53,
                    dstPort = srcPort,
                    payload = dnsResp
                )
                synchronized(writeLock) {
                    runCatching {
                        output.write(replyPacket)
                        output.flush()
                    }
                }
            }
            return
        }

        // Layer 4: Drop all non-DNS UDP (STUN/TURN/mDNS/SSDP/QUIC 443)
        ZeroLeakGuard.recordPacketDrops(udp = 1L)
    }

    private fun buildDohDnsReply(query: ByteArray): ByteArray? {
        if (query.size < 12) return null
        val qdCount = readU16(query, 4)
        if (qdCount < 1) return null

        val labels = mutableListOf<String>()
        var idx = 12
        while (idx < query.size) {
            val len = query[idx].toInt() and 0xFF
            if (len == 0) {
                idx++
                break
            }
            if ((len and 0xC0) == 0xC0) return null
            if (idx + 1 + len > query.size) return null
            labels.add(String(query, idx + 1, len, Charsets.US_ASCII))
            idx += 1 + len
        }
        if (idx + 4 > query.size) return null
        val qType = readU16(query, idx)
        val qClass = readU16(query, idx + 2)
        val questionEnd = idx + 4
        val domain = labels.joinToString(".")

        // For AAAA (28) queries, return empty NOERROR to prevent IPv6 leakage
        val answers: List<InetAddress> = if (qType == 1 && qClass == 1 && domain.isNotBlank()) {
            dohResolver.resolveBlocking(domain)
        } else {
            emptyList()
        }

        val resp = ByteBuffer.allocate(questionEnd + answers.size * 16 + 16)
        // Header
        resp.put(query[0])
        resp.put(query[1])
        resp.put(0x81.toByte()) // QR=1, RD=1
        resp.put(0x80.toByte()) // RA=1, RCODE=0
        resp.putShort(1) // QDCOUNT
        resp.putShort(answers.size.toShort()) // ANCOUNT
        resp.putShort(0) // NSCOUNT
        resp.putShort(0) // ARCOUNT
        // Original question
        resp.put(query, 12, questionEnd - 12)
        // Answer records (type A)
        for (addr in answers) {
            val ipBytes = addr.address
            if (ipBytes.size != 4) continue
            resp.putShort(0xC00C.toShort()) // Name pointer
            resp.putShort(1) // Type A
            resp.putShort(1) // Class IN
            resp.putInt(60) // TTL 60s
            resp.putShort(4) // RDLENGTH
            resp.put(ipBytes)
        }
        val out = ByteArray(resp.position())
        resp.flip()
        resp.get(out)
        return out
    }

    private fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val udpLen = 8 + payload.size
        val totalLen = 20 + udpLen
        val pkt = ByteArray(totalLen)

        pkt[0] = 0x45.toByte() // IPv4, IHL=5
        pkt[1] = 0x00
        writeU16(pkt, 2, totalLen)
        writeU16(pkt, 4, 0)
        writeU16(pkt, 6, 0x4000) // Don't fragment
        pkt[8] = 64.toByte() // TTL
        pkt[9] = 17.toByte() // UDP
        System.arraycopy(srcIp, 0, pkt, 12, 4)
        System.arraycopy(dstIp, 0, pkt, 16, 4)
        writeU16(pkt, 10, ipv4HeaderChecksum(pkt))

        // UDP header
        writeU16(pkt, 20, srcPort)
        writeU16(pkt, 22, dstPort)
        writeU16(pkt, 24, udpLen)
        writeU16(pkt, 26, 0)
        System.arraycopy(payload, 0, pkt, 28, payload.size)
        val udpSum = udpChecksum(srcIp, dstIp, pkt, 20, udpLen)
        writeU16(pkt, 26, if (udpSum == 0) 0xFFFF else udpSum)
        return pkt
    }

    private fun ipv4HeaderChecksum(hdr: ByteArray): Int {
        var sum = 0
        var i = 0
        while (i < 20) {
            if (i != 10) {
                sum += readU16(hdr, i)
            }
            i += 2
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun udpChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        pkt: ByteArray,
        udpOffset: Int,
        udpLen: Int
    ): Int {
        var sum = 0
        sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
        sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
        sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
        sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
        sum += 17
        sum += udpLen

        var i = 0
        while (i + 1 < udpLen) {
            sum += readU16(pkt, udpOffset + i)
            i += 2
        }
        if ((udpLen and 1) == 1) {
            sum += (pkt[udpOffset + udpLen - 1].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun readU16(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 8) or (b[offset + 1].toInt() and 0xFF)

    private fun writeU16(b: ByteArray, offset: Int, value: Int) {
        b[offset] = ((value ushr 8) and 0xFF).toByte()
        b[offset + 1] = (value and 0xFF).toByte()
    }
}
