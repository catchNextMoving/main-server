package wcwdfu.weasel.batch.binance.ingestion;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

@Component
public class BinanceKlineCandleValidator {

    public BinanceKlineValidationResult validate(
        BinanceKlineIngestionRequest request,
        int intervalDurationMinutes,
        List<ParsedKlineCandle> candles
    ) {
        if (candles.isEmpty()) {
            throw new IllegalStateException("Binance kline file contains no candle rows.");
        }

        LocalDate normalizedPeriodStart = request.periodType() == MarketDataPeriodType.DAILY
            ? request.periodStart()
            : request.periodStart().withDayOfMonth(1);
        Instant periodStart = normalizedPeriodStart.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant periodEnd = request.periodType() == MarketDataPeriodType.DAILY
            ? request.periodStart().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
            : normalizedPeriodStart
                .plusMonths(1)
                .atStartOfDay()
                .toInstant(ZoneOffset.UTC);
        Duration intervalDuration = Duration.ofMinutes(intervalDurationMinutes);

        List<Instant> duplicateOpenTimes = new ArrayList<>();
        List<ParsedKlineCandle> normalizedCandles = removeExactDuplicates(candles, duplicateOpenTimes);
        ParsedKlineCandle previous = null;
        for (ParsedKlineCandle candle : normalizedCandles) {
            if (candle.openTime().isBefore(periodStart) || !candle.openTime().isBefore(periodEnd)) {
                throw new IllegalStateException(
                    "Binance kline candle is outside the requested period. openTime=" + candle.openTime()
                );
            }
            if (!candle.closeTime().isAfter(candle.openTime())
                || candle.closeTime().isAfter(candle.openTime().plus(intervalDuration))) {
                throw new IllegalStateException(
                    "Binance kline candle has an invalid close time. openTime=" + candle.openTime()
                );
            }
            if (previous != null) {
                Instant expectedOpenTime = previous.openTime().plus(intervalDuration);
                if (!candle.openTime().equals(expectedOpenTime)) {
                    throw new IllegalStateException(
                        "Binance kline candles are out of order or discontinuous. expectedOpenTime="
                            + expectedOpenTime + ", actualOpenTime=" + candle.openTime()
                    );
                }
            }
            previous = candle;
        }
        return new BinanceKlineValidationResult(
            normalizedCandles,
            duplicateOpenTimes.size(),
            duplicateOpenTimes
        );
    }

    private List<ParsedKlineCandle> removeExactDuplicates(
        List<ParsedKlineCandle> candles,
        List<Instant> duplicateOpenTimes
    ) {
        Map<Instant, ParsedKlineCandle> candleByOpenTime = new HashMap<>();
        List<ParsedKlineCandle> normalizedCandles = new ArrayList<>(candles.size());
        for (ParsedKlineCandle candle : candles) {
            ParsedKlineCandle existing = candleByOpenTime.putIfAbsent(candle.openTime(), candle);
            if (existing == null) {
                normalizedCandles.add(candle);
                continue;
            }
            if (!existing.equals(candle)) {
                throw new IllegalStateException(
                    "Binance kline file contains conflicting rows for the same open time. openTime="
                        + candle.openTime()
                );
            }
            duplicateOpenTimes.add(candle.openTime());
        }
        return normalizedCandles;
    }
}
