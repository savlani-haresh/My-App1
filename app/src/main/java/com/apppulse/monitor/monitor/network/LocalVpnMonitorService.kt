package com.apppulse.monitor.monitor.network

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.core.app.NotificationCompat
import com.apppulse.monitor.MainActivity
import com.apppulse.monitor.R
import com.apppulse.monitor.data.AppDatabase
import com.apppulse.monitor.data.BufferedEventWriter
import com.apppulse.monitor.data.PendingNetworkEvent
import com.apppulse.monitor.monitor.permission.PermissionMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Non-root local VpnService that intercepts ONLY user-selected applications via
 * VpnService.Builder.addAllowedApplication().
 *
 * Extracts DNS queries, TLS ClientHello SNI hostnames, and HTTP Host/Path
 * without storing full payloads, keeping CPU/RAM/storage overhead minimal.
 */
class LocalVpnMonitorService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var readerJob: Job? = null

    private lateinit var db: AppDatabase
    private lateinit var writer: BufferedEventWriter
    private lateinit var permissionMonitor: PermissionMonitor
    private lateinit var connectivityManager: ConnectivityManager

    private val ipToDomainCache = LruCache<String, String>(512)
    private val uidPackageCache = ConcurrentHashMap<Int, String>()

    override fun onCreate() {
        super.onCreate()
        db = AppDatabase.getInstance(applicationContext)
        writer = BufferedEventWriter(db).apply { start() }
        permissionMonitor = PermissionMonitor(applicationContext, writer)
        connectivityManager = getSystemService(ConnectivityManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())
        scope.launch {
            startVpnTunnel()
        }
        return START_STICKY
    }

    private suspend fun startVpnTunnel() {
        val selectedApps = db.monitoredAppDao().getSelectedApps()
        if (selectedApps.isEmpty()) {
            _isVpnRunning.value = false
            stopSelf()
            return
        }

        selectedApps.forEach { uidPackageCache[it.uid] = it.packageName }

        val builder = Builder()
            .setSession("AppPulse Monitor")
            .setMtu(1500)
            .addAddress("10.88.0.1", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8")

        // Only route traffic for selected apps (zero overhead on unselected apps)
        for (app in selectedApps) {
            try {
                builder.addAllowedApplication(app.packageName)
            } catch (_: PackageManager.NameNotFoundException) {
            }
        }

        vpnInterface?.close()
        vpnInterface = builder.establish() ?: run {
            _isVpnRunning.value = false
            stopSelf()
            return
        }

        _isVpnRunning.value = true
        readerJob?.cancel()
        readerJob = scope.launch {
            runPacketLoop(vpnInterface!!)
        }
    }

    private fun runPacketLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val rawBytes = ByteArray(32767)
        val buffer = ByteBuffer.wrap(rawBytes)

        while (scope.isActive) {
            val len = try {
                input.read(rawBytes)
            } catch (_: Exception) {
                break
            }
            if (len <= 0) continue

            buffer.clear()
            buffer.limit(len)

            val header = PacketParser.parseIpPacket(buffer, len) ?: continue
            val uid = resolveUid(header)

            var hostname: String? = null
            var apiHint: String? = null

            if (header.protocol == PacketParser.PROTO_UDP && header.dstPort == 53 && header.payloadLength > 0) {
                val qName = PacketParser.extractDnsQueryName(rawBytes, header.payloadOffset, header.payloadLength)
                if (qName != null) {
                    hostname = qName
                    apiHint = "DNS"
                }
                // Forward UDP DNS query using protected socket and write response back to TUN
                forwardUdpPacket(rawBytes, len, header, output, qName)
            } else if (header.protocol == PacketParser.PROTO_TCP && header.payloadLength > 0) {
                if (header.dstPort == 443) {
                    val sni = PacketParser.extractTlsSni(rawBytes, header.payloadOffset, header.payloadLength)
                    if (sni != null) {
                        hostname = sni
                        apiHint = "TLS-SNI"
                        header.dstIp.hostAddress?.let { ipToDomainCache.put(it, sni) }
                    }
                } else if (header.dstPort == 80) {
                    val http = PacketParser.extractHttpInfo(rawBytes, header.payloadOffset, header.payloadLength)
                    if (http != null) {
                        hostname = http.first
                        apiHint = http.second
                    }
                }
            }

            val resolvedHost = hostname
                ?: header.dstIp.hostAddress?.let { ipToDomainCache.get(it) }
                ?: header.dstIp.hostAddress
                ?: "unknown"

            // Record only when we have a new API/TLS/DNS/HTTP metadata hit or meaningful payload
            if (apiHint != null || header.payloadLength > 0) {
                val pkgName = uidPackageCache[uid]
                val isBg = pkgName?.let { permissionMonitor.isPackageInBackground(it) } ?: false
                writer.enqueueNetwork(
                    PendingNetworkEvent(
                        uid = uid,
                        hostname = resolvedHost,
                        timestampMs = System.currentTimeMillis(),
                        bytesTx = len.toLong(),
                        bytesRx = 0L,
                        protocol = header.protocol,
                        port = header.dstPort,
                        isBackground = isBg,
                        apiHint = apiHint
                    )
                )
            }
        }
    }

    private fun resolveUid(header: ParsedPacketHeader): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val uid = connectivityManager.getConnectionOwnerUid(
                    header.protocol,
                    InetSocketAddress(header.srcIp, header.srcPort),
                    InetSocketAddress(header.dstIp, header.dstPort)
                )
                if (uid > 0) return uid
            } catch (_: Exception) {
            }
        }
        return -1
    }

    private fun forwardUdpPacket(
        raw: ByteArray,
        len: Int,
        header: ParsedPacketHeader,
        tunOut: FileOutputStream,
        queriedDomain: String?
    ) {
        val payload = raw.copyOfRange(header.payloadOffset, len)
        scope.launch {
            try {
                DatagramSocket().use { socket ->
                    protect(socket)
                    socket.soTimeout = 3000
                    val outPkt = DatagramPacket(payload, payload.size, header.dstIp, header.dstPort)
                    socket.send(outPkt)

                    val respBuf = ByteArray(4096)
                    val inPkt = DatagramPacket(respBuf, respBuf.size)
                    socket.receive(inPkt)

                    // Cache A record IP -> queriedDomain if DNS response
                    if (queriedDomain != null && inPkt.length > 12) {
                        cacheDnsResponseIp(respBuf, inPkt.length, queriedDomain)
                    }

                    val ipResp = buildUdpIpv4Response(
                        srcIp = header.dstIp,
                        dstIp = header.srcIp,
                        srcPort = header.dstPort,
                        dstPort = header.srcPort,
                        payload = respBuf,
                        payloadLen = inPkt.length
                    )
                    synchronized(tunOut) {
                        tunOut.write(ipResp)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun cacheDnsResponseIp(dnsBytes: ByteArray, len: Int, domain: String) {
        // Lightweight scan for trailing IPv4 A record (type 0x0001, class 0x0001, rdlength 0x0004)
        var i = 12
        while (i + 14 < len) {
            if (dnsBytes[i] == 0x00.toByte() && dnsBytes[i + 1] == 0x01.toByte() &&
                dnsBytes[i + 2] == 0x00.toByte() && dnsBytes[i + 3] == 0x01.toByte() &&
                dnsBytes[i + 8] == 0x00.toByte() && dnsBytes[i + 9] == 0x04.toByte() &&
                i + 14 <= len
            ) {
                val ip = InetAddress.getByAddress(dnsBytes.copyOfRange(i + 10, i + 14)).hostAddress
                if (ip != null) ipToDomainCache.put(ip, domain)
                return
            }
            i++
        }
    }

    private fun buildUdpIpv4Response(
        srcIp: InetAddress,
        dstIp: InetAddress,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
        payloadLen: Int
    ): ByteArray {
        val totalLen = 20 + 8 + payloadLen
        val pkt = ByteArray(totalLen)
        pkt[0] = 0x45.toByte()
        pkt[2] = ((totalLen ushr 8) and 0xFF).toByte()
        pkt[3] = (totalLen and 0xFF).toByte()
        pkt[8] = 64.toByte() // TTL
        pkt[9] = 17.toByte() // UDP
        System.arraycopy(srcIp.address, 0, pkt, 12, 4)
        System.arraycopy(dstIp.address, 0, pkt, 16, 4)

        val ipSum = computeChecksum(pkt, 0, 20)
        pkt[10] = ((ipSum ushr 8) and 0xFF).toByte()
        pkt[11] = (ipSum and 0xFF).toByte()

        val udpLen = 8 + payloadLen
        pkt[20] = ((srcPort ushr 8) and 0xFF).toByte()
        pkt[21] = (srcPort and 0xFF).toByte()
        pkt[22] = ((dstPort ushr 8) and 0xFF).toByte()
        pkt[23] = (dstPort and 0xFF).toByte()
        pkt[24] = ((udpLen ushr 8) and 0xFF).toByte()
        pkt[25] = (udpLen and 0xFF).toByte()
        System.arraycopy(payload, 0, pkt, 28, payloadLen)
        return pkt
    }

    private fun computeChecksum(buf: ByteArray, offset: Int, len: Int): Int {
        var sum = 0L
        var i = offset
        while (i < offset + len - 1) {
            sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            i += 2
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    private fun stopVpn() {
        _isVpnRunning.value = false
        readerJob?.cancel()
        vpnInterface?.close()
        vpnInterface = null
    }

    override fun onDestroy() {
        stopVpn()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setContentTitle("AppPulse Traffic Monitor")
            .setContentText("Recording selected app network & API calls (non-root)")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.apppulse.monitor.STOP_VPN"
        private const val NOTIFICATION_ID = 1002

        private val _isVpnRunning = MutableStateFlow(false)
        val isVpnRunning: StateFlow<Boolean> = _isVpnRunning
    }
}
