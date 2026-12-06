package com.apppulse.monitor.data

import android.util.LruCache
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

data class PendingNetworkEvent(
    val uid: Int,
    val hostname: String,
    val timestampMs: Long,
    val bytesTx: Long,
    val bytesRx: Long,
    val protocol: Int,
    val port: Int,
    val isBackground: Boolean,
    val apiHint: String? = null
)

/**
 * Low-load buffered writer: batches network, permission, and system metric writes
 * into single SQLite transactions every 15 seconds (or at 50 queued items)
 * to avoid frequent flash I/O and CPU wakeups.
 */
class BufferedEventWriter(private val db: AppDatabase) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val domainIdCache = LruCache<String, Long>(512)

    private val networkQueue = ConcurrentLinkedQueue<PendingNetworkEvent>()
    private val permissionQueue = ConcurrentLinkedQueue<PermissionEventEntity>()
    private val metricQueue = ConcurrentLinkedQueue<SystemMetricEntity>()

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            while (isActive) {
                delay(FLUSH_INTERVAL_MS)
                flushNow()
            }
        }
    }

    fun enqueueNetwork(event: PendingNetworkEvent) {
        networkQueue.add(event)
        if (networkQueue.size >= MAX_BATCH_SIZE) {
            scope.launch { flushNow() }
        }
    }

    fun enqueuePermission(event: PermissionEventEntity) {
        permissionQueue.add(event)
        if (permissionQueue.size >= MAX_BATCH_SIZE) {
            scope.launch { flushNow() }
        }
    }

    fun enqueueMetric(metric: SystemMetricEntity) {
        metricQueue.add(metric)
    }

    suspend fun flushNow() {
        val netBatch = drainQueue(networkQueue, MAX_BATCH_SIZE * 2)
        val permBatch = drainQueue(permissionQueue, MAX_BATCH_SIZE * 2)
        val metricBatch = drainQueue(metricQueue, MAX_BATCH_SIZE)

        if (netBatch.isEmpty() && permBatch.isEmpty() && metricBatch.isEmpty()) return

        db.withTransaction {
            if (netBatch.isNotEmpty()) {
                val entities = netBatch.map { pending ->
                    val domainId = resolveDomainId(pending.hostname)
                    NetworkEventEntity(
                        uid = pending.uid,
                        domainId = domainId,
                        timestampMs = pending.timestampMs,
                        bytesTx = pending.bytesTx,
                        bytesRx = pending.bytesRx,
                        protocol = pending.protocol,
                        port = pending.port,
                        isBackground = pending.isBackground,
                        apiHint = pending.apiHint
                    )
                }
                db.networkEventDao().insertAll(entities)
            }
            if (permBatch.isNotEmpty()) {
                db.permissionEventDao().insertAll(permBatch)
            }
            if (metricBatch.isNotEmpty()) {
                db.systemMetricDao().insertAll(metricBatch)
            }
        }
    }

    private suspend fun resolveDomainId(hostname: String): Long {
        val clean = hostname.lowercase().take(128).ifBlank { "unknown" }
        domainIdCache.get(clean)?.let { return it }
        val id = db.domainDao().getOrCreateDomainId(clean)
        domainIdCache.put(clean, id)
        return id
    }

    private fun <T> drainQueue(queue: ConcurrentLinkedQueue<T>, limit: Int): List<T> {
        val result = ArrayList<T>()
        while (result.size < limit) {
            val item = queue.poll() ?: break
            result.add(item)
        }
        return result
    }

    companion object {
        private const val FLUSH_INTERVAL_MS = 15_000L
        private const val MAX_BATCH_SIZE = 50
    }
}
