package wcwdfu.weasel.binance.ratelimit;

import java.time.Instant;

/** Admission refused before sending, or an explicit HTTP 429/418 response. */
public class BinanceRateLimitException extends RuntimeException {

    private final String code;
    private final Instant retryAt;
    private final boolean definitelyNotExecuted;

    public BinanceRateLimitException(String code, Instant retryAt) {
        this(code, retryAt, true);
    }

    public BinanceRateLimitException(String code, Instant retryAt, boolean definitelyNotExecuted) {
        super(code);
        this.code = code;
        this.retryAt = retryAt;
        this.definitelyNotExecuted = definitelyNotExecuted;
    }

    public String getCode() { return code; }
    public Instant getRetryAt() { return retryAt; }
    public boolean isDefinitelyNotExecuted() { return definitelyNotExecuted; }
}
