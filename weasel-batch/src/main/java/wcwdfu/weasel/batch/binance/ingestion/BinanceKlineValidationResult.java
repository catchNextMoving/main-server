package wcwdfu.weasel.batch.binance.ingestion;

import java.time.Instant;
import java.util.List;

public record BinanceKlineValidationResult(
    List<ParsedKlineCandle> candles,
    int deduplicatedRowCount,
    List<Instant> duplicateOpenTimes
) {

    public BinanceKlineValidationResult {
        candles = List.copyOf(candles);
        duplicateOpenTimes = List.copyOf(duplicateOpenTimes);
        if (deduplicatedRowCount < 0) throw new IllegalArgumentException("deduplicatedRowCount must not be negative.");
        if (deduplicatedRowCount != duplicateOpenTimes.size()) {
            throw new IllegalArgumentException("deduplicatedRowCount must match duplicateOpenTimes size.");
        }
    }
}
