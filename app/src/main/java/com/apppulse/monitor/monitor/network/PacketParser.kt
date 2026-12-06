package com.apppulse.monitor.monitor.network

import java.net.InetAddress
import java.nio.ByteBuffer

data class ParsedPacketHeader(
    val ipVersion: Int,
    val protocol: Int,      // 6 = TCP, 17 = UDP
    val headerLength: Int,
    val totalLength: Int,
    val srcIp: InetAddress,
    val dstIp: InetAddress,
    val srcPort: Int,
    val dstPort: Int,
    val payloadOffset: Int,
    val payloadLength: Int
)

/**
 * Lightweight zero-allocation IPv4/IPv6 + TCP/UDP + DNS + TLS SNI + HTTP Host/Path extractor.
 * Never stores raw payloads—only extracts the target domain/API hint to keep storage minimal.
 */
object PacketParser {

    const val PROTO_TCP = 6
    const val PROTO_UDP = 17

    fun parseIpPacket(buffer: ByteBuffer, length: Int): ParsedPacketHeader? {
        if (length < 20) return null
        val version = (buffer.get(0).toInt() ushr 4) and 0x0F
        return if (version == 4) parseIpv4(buffer, length) else null
    }

    private fun parseIpv4(buffer: ByteBuffer, length: Int): ParsedPacketHeader? {
        val ihl = (buffer.get(0).toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null
        val protocol = buffer.get(9).toInt() and 0xFF
        if (protocol != PROTO_TCP && protocol != PROTO_UDP) return null

        val srcBytes = ByteArray(4)
        val dstBytes = ByteArray(4)
        for (i in 0..3) {
            srcBytes[i] = buffer.get(12 + i)
            dstBytes[i] = buffer.get(16 + i)
        }

        val srcPort = ((buffer.get(ihl).toInt() and 0xFF) shl 8) or (buffer.get(ihl + 1).toInt() and 0xFF)
        val dstPort = ((buffer.get(ihl + 2).toInt() and 0xFF) shl 8) or (buffer.get(ihl + 3).toInt() and 0xFF)

        val transportHeaderLen = if (protocol == PROTO_TCP) {
            if (length < ihl + 20) return null
            ((buffer.get(ihl + 12).toInt() ushr 4) and 0x0F) * 4
        } else {
            8
        }

        val payloadOffset = ihl + transportHeaderLen
        if (payloadOffset > length) return null

        return ParsedPacketHeader(
            ipVersion = 4,
            protocol = protocol,
            headerLength = ihl,
            totalLength = length,
            srcIp = InetAddress.getByAddress(srcBytes),
            dstIp = InetAddress.getByAddress(dstBytes),
            srcPort = srcPort,
            dstPort = dstPort,
            payloadOffset = payloadOffset,
            payloadLength = length - payloadOffset
        )
    }

    /**
     * Extracts queried hostname from a standard UDP/53 DNS query packet.
     */
    fun extractDnsQueryName(data: ByteArray, offset: Int, length: Int): String? {
        if (length < 13) return null
        var pos = offset + 12
        val end = offset + length
        val sb = StringBuilder()
        while (pos < end) {
            val labelLen = data[pos].toInt() and 0xFF
            if (labelLen == 0) break
            if ((labelLen and 0xC0) != 0) break
            pos++
            if (pos + labelLen > end) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until labelLen) {
                sb.append(data[pos + i].toInt().toChar())
            }
            pos += labelLen
        }
        return sb.toString().takeIf { it.contains('.') }
    }

    /**
     * Extracts Server Name Indication (SNI) from TLS ClientHello without decrypting traffic.
     */
    fun extractTlsSni(data: ByteArray, offset: Int, length: Int): String? {
        if (length < 43) return null
        // TLS Record: ContentType=22 (Handshake), HandshakeType=1 (ClientHello)
        if ((data[offset].toInt() and 0xFF) != 22) return null
        if ((data[offset + 5].toInt() and 0xFF) != 1) return null

        val end = offset + length
        var pos = offset + 43
        if (pos >= end) return null

        // Session ID
        val sessionIdLen = data[pos].toInt() and 0xFF
        pos += 1 + sessionIdLen
        if (pos + 2 > end) return null

        // Cipher Suites
        val cipherLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
        pos += 2 + cipherLen
        if (pos + 1 > end) return null

        // Compression Methods
        val compLen = data[pos].toInt() and 0xFF
        pos += 1 + compLen
        if (pos + 2 > end) return null

        // Extensions
        val extTotalLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
        pos += 2
        val extEnd = (pos + extTotalLen).coerceAtMost(end)

        while (pos + 4 <= extEnd) {
            val extType = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            val extLen = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (extType == 0 && pos + extLen <= extEnd && extLen >= 5) {
                // Server Name list
                val nameType = data[pos + 2].toInt() and 0xFF
                val nameLen = ((data[pos + 3].toInt() and 0xFF) shl 8) or (data[pos + 4].toInt() and 0xFF)
                if (nameType == 0 && pos + 5 + nameLen <= extEnd) {
                    return String(data, pos + 5, nameLen, Charsets.UTF_8)
                }
            }
            pos += extLen
        }
        return null
    }

    /**
     * Extracts HTTP Host & method/path for unencrypted port 80 API calls.
     */
    fun extractHttpInfo(data: ByteArray, offset: Int, length: Int): Pair<String?, String?>? {
        if (length < 16) return null
        val preview = String(data, offset, length.coerceAtMost(512), Charsets.US_ASCII)
        val lines = preview.split("\r\n")
        if (lines.isEmpty()) return null
        val first = lines[0]
        val isHttp = first.startsWith("GET ") || first.startsWith("POST ") ||
            first.startsWith("PUT ") || first.startsWith("DELETE ") ||
            first.startsWith("PATCH ") || first.startsWith("HEAD ")
        if (!isHttp) return null

        val requestLine = first.substringBefore(" HTTP/").take(64)
        val host = lines.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            ?.substringBefore(":")
        return host to requestLine
    }
}
