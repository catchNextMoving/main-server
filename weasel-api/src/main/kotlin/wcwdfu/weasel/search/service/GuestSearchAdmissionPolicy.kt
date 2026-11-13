package wcwdfu.weasel.search.service

import kotlin.math.min
import kotlin.math.max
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
import wcwdfu.weasel.search.config.GuestSearchProperties
import java.util.*

@Component
class GuestSearchAdmissionPolicy(
    private val redis: StringRedisTemplate,
    private val properties: GuestSearchProperties
) {
    fun acquire(identity: GuestSearchIdentity.Identity?): Permit {
        val permit = Permit("guest-" + UUID.randomUUID(), identity)
        val result: MutableList<*>?
        try { result = execute("acquire", permit) } catch (exception: DataAccessException) {
            throw ChatApiException(
                HttpStatus.SERVICE_UNAVAILABLE, "GUEST_SEARCH_LIMITER_UNAVAILABLE",
                "Guest search is temporarily unavailable.", java.util.Map.of<String, Any?>("retryAfterSeconds", 3)
            )
        }
        val code = (result.get(0) as Number).toInt()
        val retry: Long = max(1, ((result.get(1) as Number).toLong() + 999) / 1000)
        if (code == 1) {
            throw ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS, "GUEST_SEARCH_RATE_LIMIT_EXCEEDED",
                "Guest search request limit exceeded.", java.util.Map.of<String, Any?>(
                    "retryAfterSeconds", retry,
                    "windowSeconds", properties.windowSeconds, "cookieMaxRequests", properties.cookieMaxRequests,
                    "ipMaxRequests", properties.ipMaxRequests
                )
            )
        }
        if (code == 2) {
            throw ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS, "GUEST_SEARCH_ALREADY_RUNNING",
                "A guest search is already running.", java.util.Map.of<String, Any?>("retryAfterSeconds", retry)
            )
        }
        if (code == 3) {
            throw ChatApiException(
                HttpStatus.SERVICE_UNAVAILABLE, "SEARCH_CAPACITY_EXCEEDED",
                "Search capacity is temporarily full.", java.util.Map.of<String, Any?>("retryAfterSeconds", min(retry, 5))
            )
        }
        check(code == 0) { "Unexpected guest admission response." }
        return permit
    }

    fun finish(permit: Permit, refund: Boolean) {
        try { execute(if (refund) "refund" else "release", permit) } catch (exception: DataAccessException) {
            log.warn(
                "Guest search admission cleanup failed; keys will expire. requestId={}",
                permit.requestId,
                exception
            )
        }
    }

    private fun execute(operation: String, permit: Permit): MutableList<*> {
        val result: MutableList<*>? = redis.execute<MutableList<*>>(
            SCRIPT, keys(permit.identity!!), operation, requireNotNull(permit.requestId),
            properties.cookieMaxRequests.toString(), properties.ipMaxRequests.toString(),
            (properties.windowSeconds * 1000).toString(), properties.leaseMillis().toString(),
            properties.maxConcurrent.toString()
        )
        if (result == null || result.size != 2) throw DataAccessResourceFailureException("Invalid guest admission response.")
        return result
    }

    fun keys(identity: GuestSearchIdentity.Identity): MutableList<String> {
        val prefix = properties.namespace + ":{guest-search}:"
        return java.util.List.of<String>(
            prefix + "cookie:" + identity.cookieId, prefix + "ip:" + identity.ipHash,
            prefix + "active:" + identity.cookieId, prefix + "active"
        )
    }

    @kotlin.jvm.JvmRecord
    data class Permit(val requestId: String?, val identity: GuestSearchIdentity.Identity?)
    companion object {
        private val log: Logger = LoggerFactory.getLogger(GuestSearchAdmissionPolicy::class.java)
        private val SCRIPT: RedisScript<MutableList<*>> = RedisScript.of<MutableList<*>>(
            ClassPathResource("redis/guest-search-admission.lua"),
            MutableList::class.java
        )
    }
}
