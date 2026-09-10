package wcwdfu.weasel.batch.binance.ingestion.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle;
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
    void shouldAcceptAlignedSourceGapAndReturnWarningMetadata() {
        List<ParsedKlineCandle> candles = List.of(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T14:00:00Z", "2026-08-13T14:59:59.999Z")
        );

        BinanceKlineValidationResult result = validator.validate(request(), 60, candles);

        assertThat(result.candles()).containsExactlyElementsOf(candles);
        assertThat(result.missingIntervalCount()).isEqualTo(1);
        assertThat(result.continuityGaps()).containsExactly(new BinanceKlineContinuityGap(
            Instant.parse("2026-08-13T13:00:00Z"),
            Instant.parse("2026-08-13T14:00:00Z"),
            1
        ));
    }

    @Test
    void shouldRejectOutOfOrderRows() {
        List<ParsedKlineCandle> candles = List.of(
            candle("2026-08-13T14:00:00Z", "2026-08-13T14:59:59.999Z"),
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z")
        );

        assertThatThrownBy(() -> validator.validate(request(), 60, candles))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("out of order");
    }

    @Test
    void shouldRejectOpenTimeThatIsNotAlignedToInterval() {
        List<ParsedKlineCandle> candles = List.of(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T13:30:00Z", "2026-08-13T14:29:59.999Z")
        );

        assertThatThrownBy(() -> validator.validate(request(), 60, candles))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("not aligned");
    }

    @Test
    void shouldCollapseExactDuplicateRowsAndReturnWarningMetadata() {
        ParsedKlineCandle candle = candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z");

        BinanceKlineValidationResult result = validator.validate(request(), 60, List.of(candle, candle));

        assertThat(result.candles()).containsExactly(candle);
        assertThat(result.deduplicatedRowCount()).isEqualTo(1);
        assertThat(result.duplicateOpenTimes()).containsExactly(candle.openTime());
    }

    @Test
    void shouldRejectConflictingRowsWithTheSameOpenTime() {
        ParsedKlineCandle first = candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z");
        ParsedKlineCandle conflicting = new ParsedKlineCandle(
            first.openTime(),
            first.closeTime(),
            first.sourceOpenTime(),
            first.sourceCloseTime(),
            first.sourceTimeUnit(),
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.TWO,
            BigDecimal.ONE,
            BigDecimal.ONE,
            1L,
            BigDecimal.ONE,
            BigDecimal.ONE
        );

        assertThatThrownBy(() -> validator.validate(request(), 60, List.of(first, conflicting)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("conflicting rows");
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
            1L,
            BigDecimal.ONE,
            BigDecimal.ONE
        );
    }
}
