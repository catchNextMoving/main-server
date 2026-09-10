package wcwdfu.weasel.batch.binance.ingestion.validation;

import java.time.Instant;

public record BinanceKlineContinuityGap(
    Instant expectedOpenTime,
    Instant actualOpenTime,
    long missingIntervalCount
) {

    public BinanceKlineContinuityGap {
        if (expectedOpenTime == null || actualOpenTime == null) {
            throw new IllegalArgumentException("Gap open times must not be null.");
        }
        if (!actualOpenTime.isAfter(expectedOpenTime)) {
            throw new IllegalArgumentException("Gap actualOpenTime must be after expectedOpenTime.");
        }
        if (missingIntervalCount < 1) {
            throw new IllegalArgumentException("missingIntervalCount must be greater than zero.");
        }
    }
}
