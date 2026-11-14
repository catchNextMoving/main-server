package wcwdfu.weasel.search.service

import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.core.io.ClassPathResource
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.ChartSearchStreamConnectionProperties
import java.util.*

@Component
class ChartSearchStreamConnectionRegistry(
    private val redis: StringRedisTemplate,
    private val properties: ChartSearchStreamConnectionProperties
) {
    fun acquire(userId: Long?, lastEventId: String?): Lease {
        val lease = Lease(userId, connectionId(lastEventId), UUID.randomUUID())
        val retryMillis: Long
        try { retryMillis = execute("acquire", lease) } catch (exception: DataAccessException) {
            log.warn("Cannot acquire SSE connection lease. userId={}", userId, exception)
            throw unavailable()
        }
        if (retryMillis > 0) {
            throw ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED",
                "Too many live search connections. Close another tab and try again.",
                java.util.Map.of<String, Any?>(
                    "maxConnections", properties.maxConnections(),
                    "retryAfterSeconds", (retryMillis + 999) / 1000
                )
            )
        }
        return lease
    }

    fun renew(lease: Lease): Boolean {
        try { return execute("renew", lease) == 1L } catch (exception: DataAccessException) {
            log.warn("Cannot renew SSE connection lease. userId={}", lease.userId, exception)
            return false
        }
    }

    fun release(lease: Lease) {
        try { execute("release", lease) } catch (exception: DataAccessException) {
            log.warn("Cannot release SSE connection lease; it will expire. userId={}", lease.userId, exception)
        }
    }

    private fun execute(operation: String, lease: Lease): Long {
        val result = redis.execute<Long>(
            SCRIPT, java.util.List.of<String>(properties.namespace() + ":{" + lease.userId + "}"),
            operation, lease.connectionId.toString(), lease.ownerToken.toString(),
            properties.maxConnections().toString(), properties.leaseMillis().toString()
        )
        if (result == null) throw DataAccessResourceFailureException("Redis returned no SSE lease result.")
        return result
    }

    private fun connectionId(lastEventId: String?): UUID {
        if (lastEventId != null && lastEventId.startsWith(EVENT_ID_PREFIX) && lastEventId.length == 40) {
            try { return UUID.fromString(lastEventId.substring(EVENT_ID_PREFIX.length)) } catch (ignored: IllegalArgumentException) {
                // Older or malformed event IDs start a new subscription, subject to the same quota.
            }
        }
        return UUID.randomUUID()
    }

    private fun unavailable(): ChatApiException {
        return ChatApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "SSE_CONNECTION_REGISTRY_UNAVAILABLE",
            "Live search updates are temporarily unavailable.",
            java.util.Map.of<String, Any?>("retryAfterSeconds", 3L)
        )
    }

    @kotlin.jvm.JvmRecord
    data class Lease(val userId: Long?, val connectionId: UUID?, val ownerToken: UUID?) {
        fun eventId(): String { return EVENT_ID_PREFIX + connectionId }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ChartSearchStreamConnectionRegistry::class.java)
        private const val EVENT_ID_PREFIX = "sse:"
        private val SCRIPT: RedisScript<Long> = RedisScript.of<Long>(
            ClassPathResource("redis/chart-search-stream-lease.lua"), Long::class.java
        )
    }
}
