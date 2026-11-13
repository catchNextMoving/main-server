package wcwdfu.weasel.search.service

import java.util.ArrayList
import java.util.UUID

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.http.HttpStatus
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent
import wcwdfu.weasel.search.api.response.ChartSearchStreamSnapshot
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease
import java.io.IOException
import java.time.Instant
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer
import java.util.function.ToDoubleFunction

@Service
open class ChartSearchStreamService(
    queryService: ChartSearchQueryService,
    eventPublisher: ChartSearchRedisEventPublisher,
    connectionRegistry: ChartSearchStreamConnectionRegistry,
    meterRegistry: MeterRegistry,
    @Value("\${app.chart-search.stream.timeout-millis:1800000}") timeoutMillis: Long,
    @Value("\${app.chart-search.stream.reconnect-millis:3000}") reconnectMillis: Long
) {
    private val queryService: ChartSearchQueryService
    private val eventPublisher: ChartSearchRedisEventPublisher
    private val connectionRegistry: ChartSearchStreamConnectionRegistry
    private val timeoutMillis: Long
    private val reconnectMillis: Long
    private val meterRegistry: MeterRegistry
    private val lifecycleMonitor = Any()
    private val streamSamples: MutableMap<SseEmitter, Timer.Sample> = ConcurrentHashMap<SseEmitter, Timer.Sample>()
    private val connections: MutableMap<StreamKey, MutableMap<UUID, Connection>> =
        ConcurrentHashMap<StreamKey, MutableMap<UUID, Connection>>()
    private var shuttingDown = false

    init {
        require(timeoutMillis > 0) { "SSE timeout must be positive." }
        require(reconnectMillis > 0) { "SSE reconnect delay must be positive." }
        this.queryService = queryService
        this.eventPublisher = eventPublisher
        this.connectionRegistry = connectionRegistry
        this.meterRegistry = meterRegistry
        Gauge.builder<MutableMap<SseEmitter, Timer.Sample>>(
            "weasel.search.sse.connections",
            streamSamples,
            ToDoubleFunction { obj: MutableMap<SseEmitter, Timer.Sample>? -> obj!!.size.toDouble() })
            .description("SSE connections registered on this API instance, not unique users")
            .register(meterRegistry)
        this.timeoutMillis = timeoutMillis
        this.reconnectMillis = reconnectMillis
    }

    fun subscribe(googleSub: String?, threadId: Long, lastEventId: String?): SseEmitter {
        val userId = queryService.threadOwnerId(googleSub, threadId)
        synchronized(lifecycleMonitor) { if (shuttingDown) throw restarting() }
        val lease = connectionRegistry.acquire(userId, lastEventId)
        val connection = ChartSearchStreamService.Connection(StreamKey(userId, threadId), lease, createEmitter()!!)
        connection.emitter.onCompletion(Runnable { close(connection) })
        connection.emitter.onTimeout(Runnable { close(connection) })
        connection.emitter.onError(Consumer { ignored: Throwable -> close(connection) })

        try {
            synchronized(connection) {
                synchronized(lifecycleMonitor) {
                    if (shuttingDown) throw restarting()
                    connections.computeIfAbsent(connection.key) { ignored: StreamKey -> ConcurrentHashMap<java.util.UUID, wcwdfu.weasel.search.service.ChartSearchStreamService.Connection>() }
                        .put(lease.ownerToken!!, connection)
                    streamSamples.put(connection.emitter, Timer.start(meterRegistry))
                }
                val snapshot = queryService.threadSnapshot(googleSub, threadId)
                if (!connectionRegistry.renew(lease)) throw restarting()
                sendConnected(connection, threadId)
                sendSnapshot(connection, threadId, snapshot.requests)
            }
        } catch (exception: IOException) {
            close(connection)
            throw restarting()
        } catch (exception: RuntimeException) {
            close(connection)
            throw exception
        }
        closeSupersededConnections(connection)
        return connection.emitter
    }

    fun publish(userId: Long?, threadId: Long?, event: ChartSearchStreamEvent) {
        val envelope = ChartSearchRedisEventEnvelope(userId, threadId, event)
        if (!eventPublisher.publish(envelope)) deliver(userId, threadId, event)
    }

    fun deliver(userId: Long?, threadId: Long?, event: ChartSearchStreamEvent) {
        val threadConnections = connections.get(StreamKey(userId, threadId))
        if (threadConnections == null) return
        threadConnections.values.forEach({ connection: Connection ->
            synchronized(connection) {
                if (!canSend(connection)) return@forEach
                try {
                    connection.emitter.send(
                        SseEmitter.event()
                            .name(EVENT_NAME)
                            .id(connection.lease.eventId())
                            .data(event)
                    )
                } catch (exception: IOException) {
                    close(connection)
                } catch (exception: RuntimeException) {
                    close(connection)
                }
            }
        })
    }

    @kotlin.Throws(IOException::class)
    private fun sendConnected(connection: Connection, threadId: Long) {
        connection.emitter.send(
            SseEmitter.event()
                .name("connected")
                .id(connection.lease.eventId())
                .reconnectTime(reconnectMillis)
                .data(java.util.Map.of<String, Long>("threadId", threadId))
        )
    }

    @kotlin.Throws(IOException::class)
    private fun sendSnapshot(
        connection: Connection,
        threadId: Long?,
        requests: MutableList<ChartSearchStatusResponse>?
    ) {
        connection.emitter.send(
            SseEmitter.event()
                .name("snapshot")
                .id(connection.lease.eventId())
                .data(ChartSearchStreamSnapshot(threadId, Instant.now().getEpochSecond(), requests))
        )
    }

    @Scheduled(fixedDelayString = "\${app.chart-search.stream.heartbeat-interval-millis:15000}")
    fun heartbeat() {
        snapshotConnections().forEach({ connection: Connection ->
            synchronized(connection) {
                if (!canSend(connection)) return@forEach
                try { connection.emitter.send(SseEmitter.event().comment("keepalive")) } catch (exception: IOException) {
                    close(connection)
                } catch (exception: RuntimeException) {
                    close(connection)
                }
            }
        })
    }

    private fun canSend(connection: Connection): Boolean {
        if (connection.closed) return false
        if (connectionRegistry.renew(connection.lease)) return true
        close(connection)
        return false
    }

    @EventListener(ContextClosedEvent::class)
    fun closeForShutdown() {
        val active: MutableList<Connection>?
        synchronized(lifecycleMonitor) {
            shuttingDown = true
            active = snapshotConnections()
        }
        active!!.forEach({ connection: Connection ->
            synchronized(connection) {
                if (connection.closed) return@forEach
                try {
                    connection.emitter.send(
                        SseEmitter.event()
                            .name("server-restarting")
                            .id(connection.lease.eventId())
                            .reconnectTime(reconnectMillis)
                            .data(java.util.Map.of<String, Long>("retryAfterMillis", reconnectMillis))
                    )
                } catch (ignored: IOException) {
                } catch (ignored: RuntimeException) {
                } finally {
                    close(connection)
                }
            }
        })
    }

    private fun snapshotConnections(): MutableList<Connection> {
        val active: MutableList<Connection> = ArrayList<Connection>()
        connections.values.forEach({ threadConnections: MutableMap<UUID, Connection>? ->
            active.addAll(
                threadConnections!!.values
            )
        })
        return active
    }

    private fun close(connection: Connection) {
        synchronized(connection) {
            if (connection.closed) return
            connection.closed = true
            val sample: Timer.Sample?
            synchronized(lifecycleMonitor) {
                val threadConnections = connections.get(connection.key)
                if (threadConnections != null) {
                    threadConnections.remove(connection.lease.ownerToken, connection)
                    if (threadConnections.isEmpty()) connections.remove(connection.key)
                }
                sample = streamSamples.remove(connection.emitter)
            }

            try { if (sample != null) sample.stop(meterRegistry.timer("weasel.search.sse.duration")) } catch (exception: RuntimeException) {
                log.warn(
                    "Failed to record chart search SSE duration. userId={}, threadId={}",
                    connection.key.userId, connection.key.threadId, exception
                )
            }
            try { connection.emitter.complete() } catch (exception: RuntimeException) {
                log.debug(
                    "Chart search SSE emitter was already unavailable while closing. userId={}, threadId={}",
                    connection.key.userId, connection.key.threadId, exception
                )
            }
            try { connectionRegistry.release(connection.lease) } catch (exception: RuntimeException) {
                log.warn("Failed to release chart search SSE lease. userId={}", connection.key.userId, exception)
            }
        }
    }

    open fun createEmitter(): SseEmitter? { return SseEmitter(timeoutMillis) }

    private fun closeSupersededConnections(replacement: Connection) {
        // Do not hold the replacement lock while waiting for another connection's send to finish.
        snapshotConnections().stream()
            .filter { previous: Connection ->
                previous != replacement && previous.lease.userId == replacement.lease.userId
                        && previous.lease.connectionId == replacement.lease.connectionId
            }
            .forEach { previous: Connection ->
                synchronized(previous) {
                    if (!previous.closed && !connectionRegistry.renew(previous.lease)) close(previous)
                }
            }
    }

    private fun restarting(): ChatApiException {
        return ChatApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "SSE_CONNECTION_UNAVAILABLE",
            "Live search updates are reconnecting. Please try again.",
            java.util.Map.of<String, Any?>("retryAfterSeconds", (reconnectMillis + 999) / 1000)
        )
    }

    @kotlin.jvm.JvmRecord
    private data class StreamKey(val userId: Long?, val threadId: Long?)

    private class Connection(val key: StreamKey, val lease: Lease, val emitter: SseEmitter) { var closed = false }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ChartSearchStreamService::class.java)
        private const val EVENT_NAME = "chart-search"
    }
}
