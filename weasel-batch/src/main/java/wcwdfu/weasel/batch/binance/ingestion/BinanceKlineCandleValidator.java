package wcwdfu.weasel.batch.binance.ingestion;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

@Component
public class BinanceKlineCandleValidator {

    public void validate(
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

        ParsedKlineCandle previous = null;
        for (ParsedKlineCandle candle : candles) {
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
                        "Binance kline candles are duplicated, out of order, or discontinuous. expectedOpenTime="
                            + expectedOpenTime + ", actualOpenTime=" + candle.openTime()
                    );
                }
            }
            previous = candle;
        }
    }
}
