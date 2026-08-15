package wcwdfu.weasel.batch.binance.ingestion;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceKlineCandleValidatorTest {

    private final BinanceKlineCandleValidator validator = new BinanceKlineCandleValidator();

    @Test
    void shouldAllowContinuousPartialDayForNewlyListedSymbol() {
        List<ParsedKlineCandle> candles = List.of(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T13:00:00Z", "2026-08-13T13:59:59.999Z")
        );

        assertThatCode(() -> validator.validate(request(), 60, candles)).doesNotThrowAnyException();
    }

    @Test
    void shouldRejectCandleOutsideRequestedUtcDay() {
        List<ParsedKlineCandle> candles = List.of(
            candle("2026-08-14T00:00:00Z", "2026-08-14T00:59:59.999Z")
        );

        assertThatThrownBy(() -> validator.validate(request(), 60, candles))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("outside the requested period");
    }

    @Test
    void shouldRejectDuplicateOrMissingIntervalInsideFile() {
        List<ParsedKlineCandle> candles = List.of(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T14:00:00Z", "2026-08-13T14:59:59.999Z")
        );

        assertThatThrownBy(() -> validator.validate(request(), 60, candles))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("discontinuous");
    }

    private BinanceKlineIngestionRequest request() {
        return new BinanceKlineIngestionRequest(
            MarketType.SPOT,
            "BTCUSDT",
            "1h",
            MarketDataPeriodType.DAILY,
            LocalDate.parse("2026-08-13")
        );
    }

    private ParsedKlineCandle candle(String openTime, String closeTime) {
        Instant open = Instant.parse(openTime);
        Instant close = Instant.parse(closeTime);
        return new ParsedKlineCandle(
            open,
            close,
            open.toEpochMilli(),
            close.toEpochMilli(),
            SourceTimeUnit.MILLISECONDS,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            1,
            BigDecimal.ONE,
            BigDecimal.ONE
        );
    }
}
