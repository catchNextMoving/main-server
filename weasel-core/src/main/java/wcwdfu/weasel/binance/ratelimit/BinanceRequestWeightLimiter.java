package wcwdfu.weasel.binance.ratelimit;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Shared by API/batch instances using the same Redis and outbound-IP group. */
@Component
public class BinanceRequestWeightLimiter {

    private static final Logger log = LoggerFactory.getLogger(BinanceRequestWeightLimiter.class);
    private static final RedisScript<List> SCRIPT = RedisScript.of(
        new ClassPathResource("binance/request-weight.lua"), List.class);
    private final StringRedisTemplate redis;
    private final String prefix;
    private final int futuresBudget;
    private final int spotBudget;
    private final Duration lease;

    public BinanceRequestWeightLimiter(
        StringRedisTemplate redis,
        @Value("${app.binance.rate-limit.egress-group:default}") String egressGroup,
        @Value("${app.binance.rate-limit.futures-budget:2160}") int futuresBudget,
        @Value("${app.binance.rate-limit.spot-budget:5400}") int spotBudget,
        @Value("${app.binance.rate-limit.request-lease:60s}") Duration lease
    ) {
        if (egressGroup == null || !egressGroup.matches("[a-zA-Z0-9_-]{1,80}")) {
            throw new IllegalArgumentException("Invalid Binance outbound-IP group.");
        }
        if (futuresBudget < 1000 || futuresBudget > 2400 || spotBudget < 20 || spotBudget > 6000) {
            throw new IllegalArgumentException("Binance budgets must fit documented IP limits.");
        }
        if (lease.compareTo(Duration.ofSeconds(30)) < 0 || lease.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("Binance request lease must be between 30 seconds and 5 minutes.");
        }
        this.redis = redis;
        this.prefix = "weasel:binance:{" + egressGroup + "}:";
        this.futuresBudget = futuresBudget;
        this.spotBudget = spotBudget;
        this.lease = lease;
    }

    public Duration requestLease() { return lease; }

    public Permit reserve(String path) {
        return reserve(path, rule(path));
    }

    Permit reserve(String path, Rule rule) {
        String id = UUID.randomUUID().toString();
        List<Long> result = execute("reserve", rule, id, -1, 0);
        if (result.get(0) == 0) {
            log.info("Binance request delayed. scope={} path={} weight={} used={} budget={} retryAt={}",
                rule.scope(), path, rule.weight(), result.get(3), rule.budget(), Instant.ofEpochMilli(result.get(2)));
            throw new BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", Instant.ofEpochMilli(result.get(2)));
        }
        return new Permit(id, path, rule);
    }

    /** Call for every HTTP response, including errors, before parsing its body. */
    public void observe(Permit permit, int status, String usedWeight, String retryAfter) {
        long observed = parseWeight(usedWeight);
        long pause = status == 429 || status == 418 ? retryAfterMillis(retryAfter, status) : 0;
        List<Long> result = execute("complete", permit.rule(), permit.id(), observed, pause);
        log.info("Binance request weight observed. scope={} path={} status={} weight={} observed={} reservedUpperBound={}",
            permit.rule().scope(), permit.path(), status, permit.rule().weight(), observed, result.get(3));
        if (pause > 0) {
            throw new BinanceRateLimitException(status == 418 ? "BINANCE_IP_BANNED" : "BINANCE_RATE_LIMIT_WAIT",
                Instant.ofEpochMilli(result.get(2)));
        }
    }

    /** Only for a local callback failure BEFORE HTTP dispatch, never for a timeout. */
    public void cancelUnsent(Permit permit) {
        execute("cancel", permit.rule(), permit.id(), -1, 0);
    }

    private List<Long> execute(String operation, Rule rule, String id, long observed, long pause) {
        String key = prefix + rule.scope();
        try {
            List<?> result = redis.execute(SCRIPT,
                List.of(key + ":state", key + ":reservations", key + ":observations", prefix + "cooldown"),
                operation, id, Integer.toString(rule.weight()), Integer.toString(rule.budget()),
                Long.toString(rule.window().toMillis()), Long.toString(lease.toMillis()),
                Long.toString(observed), Long.toString(pause));
            if (result == null || result.size() != 4) throw new IllegalStateException("No Binance limiter result.");
            return result.stream().map(value -> ((Number) value).longValue()).toList();
        } catch (DataAccessException | IllegalStateException exception) {
            // Never fall back to a private per-process counter when coordination is unavailable.
            log.warn("Binance rate-limit coordination unavailable. scope={}", rule.scope());
            throw new BinanceRateLimitException("BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE",
                Instant.now().plusSeconds(10), !"complete".equals(operation));
        }
    }

    Rule rule(String path) {
        Duration minute = Duration.ofMinutes(1);
        return switch (path) {
            case "/fapi/v1/trade/asyn", "/fapi/v1/income/asyn" -> futures(1000);
            case "/fapi/v1/trade/asyn/id", "/fapi/v1/income/asyn/id" -> futures(10);
            case "/fapi/v3/account", "/fapi/v3/balance", "/fapi/v1/userTrades", "/fapi/v1/allOrders" -> futures(5);
            case "/fapi/v1/income" -> futures(30);
            case "/fapi/v1/exchangeInfo" -> futures(1);
            case "/api/v3/exchangeInfo" -> new Rule("spot", 20, spotBudget, minute, "X-MBX-USED-WEIGHT-1M");
            case "/sapi/v1/account/apiRestrictions", "/sapi/v1/capital/deposit/hisrec" ->
                new Rule("sapi-ip-" + path.substring(path.lastIndexOf('/') + 1), 1, 10800, minute, "X-SAPI-USED-IP-WEIGHT-1M");
            // SAPI UID limits are endpoint-specific. Conservatively share this budget
            // across ALL accounts, avoiding raw keys or imperfect key-to-UID mapping.
            case "/sapi/v1/capital/withdraw/history" ->
                new Rule("sapi-withdraw-all-accounts", 18000, 162000, minute, "X-SAPI-USED-UID-WEIGHT-1M");
            default -> throw new IllegalArgumentException("Unregistered Binance request-weight route: " + path);
        };
    }

    private Rule futures(int weight) {
        return new Rule("fapi", weight, futuresBudget, Duration.ofMinutes(1), "X-MBX-USED-WEIGHT-1M");
    }

    private long parseWeight(String value) {
        try {
            long parsed = Long.parseLong(value == null ? "-1" : value);
            return parsed >= 0 ? parsed : -1;
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private long retryAfterMillis(String value, int status) {
        // Missing 418 expiry is unknown: wait the documented maximum ban duration,
        // not an optimistic two-minute retry that could extend the ban.
        long fallback = status == 418 ? Duration.ofDays(3).toMillis() : Duration.ofMinutes(1).toMillis();
        try {
            if (value == null) return fallback;
            long seconds = Long.parseLong(value.trim());
            return seconds > 0 ? Math.multiplyExact(seconds, 1000) : fallback;
        } catch (NumberFormatException exception) {
            try {
                long remaining = Duration.between(Instant.now(), ZonedDateTime.parse(value,
                    DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toMillis();
                return remaining > 0 ? remaining : fallback;
            } catch (RuntimeException invalidDate) {
                return fallback;
            }
        } catch (ArithmeticException exception) {
            return fallback;
        }
    }

    public record Rule(String scope, int weight, int budget, Duration window, String header) { }
    public record Permit(String id, String path, Rule rule) { }
}
