package wcwdfu.weasel.binance.ratelimit

import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ClassPathResource
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.*

/** Shared by API/batch instances using the same Redis and outbound-IP group.  */
@Component
class BinanceRequestWeightLimiter(
    redis: StringRedisTemplate,
    @Value("\${app.binance.rate-limit.egress-group:default}") egressGroup: String,
    @Value("\${app.binance.rate-limit.futures-budget:2160}") futuresBudget: Int,
    @Value("\${app.binance.rate-limit.spot-budget:5400}") spotBudget: Int,
    @Value("\${app.binance.rate-limit.request-lease:60s}") lease: Duration
) {
    private val redis: StringRedisTemplate
    private val prefix: String
    private val futuresBudget: Int
    private val spotBudget: Int
    private val lease: Duration

    init {
        require(!(egressGroup == null || !egressGroup.matches("[a-zA-Z0-9_-]{1,80}".toRegex()))) { "Invalid Binance outbound-IP group." }
        require(!(futuresBudget < 1000 || futuresBudget > 2400 || spotBudget < 20 || spotBudget > 6000)) { "Binance budgets must fit documented IP limits." }
        require(!(lease.compareTo(Duration.ofSeconds(30)) < 0 || lease.compareTo(Duration.ofMinutes(5)) > 0)) { "Binance request lease must be between 30 seconds and 5 minutes." }
        this.redis = redis
        this.prefix = "weasel:binance:{" + egressGroup + "}:"
        this.futuresBudget = futuresBudget
        this.spotBudget = spotBudget
        this.lease = lease
    }

    fun requestLease(): Duration { return lease }

    fun reserve(path: String): Permit { return reserve(path, rule(path)) }

    fun reserve(path: String?, rule: Rule): Permit {
        val id: String? = UUID.randomUUID().toString()
        val result = execute("reserve", rule, id, -1, 0)
        if (result.get(0) == 0L) {
            log.info(
                "Binance request delayed. scope={} path={} weight={} used={} budget={} retryAt={}",
                rule.scope, path, rule.weight, result.get(3), rule.budget, Instant.ofEpochMilli(result.get(2))
            )
            throw BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", Instant.ofEpochMilli(result.get(2)))
        }
        return Permit(id, path, rule)
    }

    /** Call for every HTTP response, including errors, before parsing its body.  */
    fun observe(permit: Permit, status: Int, usedWeight: String?, retryAfter: String?) {
        val observed = parseWeight(usedWeight)
        val pause = if (status == 429 || status == 418) retryAfterMillis(retryAfter, status) else 0
        val result = execute("complete", permit.rule!!, permit.id, observed, pause)
        log.info(
            "Binance request weight observed. scope={} path={} status={} weight={} observed={} reservedUpperBound={}",
            permit.rule.scope, permit.path, status, permit.rule.weight, observed, result.get(3)
        )
        if (pause > 0) {
            throw BinanceRateLimitException(
                if (status == 418) "BINANCE_IP_BANNED" else "BINANCE_RATE_LIMIT_WAIT",
                Instant.ofEpochMilli(result.get(2))
            )
        }
    }

    /** Only for a local callback failure BEFORE HTTP dispatch, never for a timeout.  */
    fun cancelUnsent(permit: Permit) { execute("cancel", permit.rule!!, permit.id, -1, 0) }

    private fun execute(operation: String, rule: Rule, id: String?, observed: Long, pause: Long): MutableList<Long> {
        val key = prefix + rule.scope
        try {
            val result = redis.execute<MutableList<*>>(
                SCRIPT,
                java.util.List.of<String>(key + ":state", key + ":reservations", key + ":observations", prefix + "cooldown"),
                operation, id!!, rule.weight.toString(), rule.budget.toString(),
                rule.window!!.toMillis().toString(), lease.toMillis().toString(),
                observed.toString(), pause.toString()
            )
            check(!(result == null || result.size != 4)) { "No Binance limiter result." }
            return result.map { (it as Number).toLong() }.toMutableList()
        } catch (exception: DataAccessException) {
            // Never fall back to a private per-process counter when coordination is unavailable.
            log.warn("Binance rate-limit coordination unavailable. scope={}", rule.scope)
            throw BinanceRateLimitException(
                "BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE",
                Instant.now().plusSeconds(10), "complete" != operation
            )
        } catch (exception: IllegalStateException) {
            log.warn("Binance rate-limit coordination unavailable. scope={}", rule.scope)
            throw BinanceRateLimitException(
                "BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE",
                Instant.now().plusSeconds(10), "complete" != operation
            )
        }
    }

    fun rule(path: String): Rule {
        val minute = Duration.ofMinutes(1)
        return when (path) {
            "/fapi/v1/trade/asyn", "/fapi/v1/income/asyn" -> futures(1000)
            "/fapi/v1/trade/asyn/id", "/fapi/v1/income/asyn/id" -> futures(10)
            "/fapi/v3/account", "/fapi/v3/balance", "/fapi/v1/userTrades", "/fapi/v1/allOrders" -> futures(5)
            "/fapi/v1/income" -> futures(30)
            "/fapi/v1/exchangeInfo" -> futures(1)
            "/api/v3/exchangeInfo" -> Rule("spot", 20, spotBudget, minute, "X-MBX-USED-WEIGHT-1M")
            "/sapi/v1/account/apiRestrictions", "/sapi/v1/capital/deposit/hisrec" -> Rule(
                "sapi-ip-" + path.substring(
                    path.lastIndexOf('/') + 1
                ), 1, 10800, minute, "X-SAPI-USED-IP-WEIGHT-1M"
            )

            "/sapi/v1/capital/withdraw/history" -> Rule(
                "sapi-withdraw-all-accounts",
                18000,
                162000,
                minute,
                "X-SAPI-USED-UID-WEIGHT-1M"
            )

            else -> throw IllegalArgumentException("Unregistered Binance request-weight route: " + path)
        }
    }

    private fun futures(weight: Int): Rule {
        return Rule("fapi", weight, futuresBudget, Duration.ofMinutes(1), "X-MBX-USED-WEIGHT-1M")
    }

    private fun parseWeight(value: String?): Long {
        try {
            val parsed: Long = (if (value == null) "-1" else value).toLong()
            return if (parsed >= 0) parsed else -1
        } catch (exception: NumberFormatException) {
            return -1
        }
    }

    private fun retryAfterMillis(value: String?, status: Int): Long {
        // Missing 418 expiry is unknown: wait the documented maximum ban duration,
        // not an optimistic two-minute retry that could extend the ban.
        val fallback = if (status == 418) Duration.ofDays(3).toMillis() else Duration.ofMinutes(1).toMillis()
        try {
            if (value == null) return fallback
            val seconds: Long = value.trim { it <= ' ' }.toLong()
            return if (seconds > 0) Math.multiplyExact(seconds, 1000) else fallback
        } catch (exception: NumberFormatException) {
            try {
                val remaining = Duration.between(
                    Instant.now(), ZonedDateTime.parse(
                        value,
                        DateTimeFormatter.RFC_1123_DATE_TIME
                    ).toInstant()
                ).toMillis()
                return if (remaining > 0) remaining else fallback
            } catch (invalidDate: RuntimeException) {
                return fallback
            }
        } catch (exception: ArithmeticException) {
            return fallback
        }
    }

    @kotlin.jvm.JvmRecord
    data class Rule(val scope: String, val weight: Int, val budget: Int, val window: Duration?, val header: String?)

    @kotlin.jvm.JvmRecord
    data class Permit(val id: String?, val path: String?, val rule: Rule?)
    companion object {
        private val log: Logger = LoggerFactory.getLogger(BinanceRequestWeightLimiter::class.java)
        private val SCRIPT: RedisScript<MutableList<*>> = RedisScript.of<MutableList<*>>(
            ClassPathResource("binance/request-weight.lua"), MutableList::class.java
        )
    }
}
