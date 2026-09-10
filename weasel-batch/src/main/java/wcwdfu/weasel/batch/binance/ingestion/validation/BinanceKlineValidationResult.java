package wcwdfu.weasel.batch.binance.ingestion.validation;

import java.time.Instant;
import java.util.List;
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle;

public record BinanceKlineValidationResult(
    List<ParsedKlineCandle> candles,
    int deduplicatedRowCount,
    List<Instant> duplicateOpenTimes,
    List<BinanceKlineContinuityGap> continuityGaps
) {

    public BinanceKlineValidationResult {
        candles = List.copyOf(candles);
        duplicateOpenTimes = List.copyOf(duplicateOpenTimes);
        continuityGaps = List.copyOf(continuityGaps);
        if (deduplicatedRowCount < 0) throw new IllegalArgumentException("deduplicatedRowCount must not be negative.");
        if (deduplicatedRowCount != duplicateOpenTimes.size()) {
            throw new IllegalArgumentException("deduplicatedRowCount must match duplicateOpenTimes size.");
        }
    }

    public BinanceKlineValidationResult(
        List<ParsedKlineCandle> candles,
        int deduplicatedRowCount,
        List<Instant> duplicateOpenTimes
    ) {
        this(candles, deduplicatedRowCount, duplicateOpenTimes, List.of());
    }

    public long missingIntervalCount() {
        return continuityGaps.stream()
            .mapToLong(BinanceKlineContinuityGap::missingIntervalCount)
            .sum();
    }
}
