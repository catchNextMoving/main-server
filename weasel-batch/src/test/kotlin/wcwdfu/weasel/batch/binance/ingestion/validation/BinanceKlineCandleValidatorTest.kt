package wcwdfu.weasel.batch.binance.ingestion.validation

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class BinanceKlineCandleValidatorTest {
    private val validator = BinanceKlineCandleValidator()

    @Test
    fun shouldAllowContinuousPartialDayForNewlyListedSymbol() {
        val candles = java.util.List.of<ParsedKlineCandle>(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T13:00:00Z", "2026-08-13T13:59:59.999Z")
        )

        Assertions.assertThatCode(ThrowingCallable { validator.validate(request(), 60, candles) })
            .doesNotThrowAnyException()
    }

    @Test
    fun shouldRejectCandleOutsideRequestedUtcDay() {
        val candles = java.util.List.of<ParsedKlineCandle>(
            candle("2026-08-14T00:00:00Z", "2026-08-14T00:59:59.999Z")
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate(request(), 60, candles) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("outside the requested period")
    }

    @Test
    fun shouldAcceptAlignedSourceGapAndReturnWarningMetadata() {
        val candles = java.util.List.of<ParsedKlineCandle>(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T14:00:00Z", "2026-08-13T14:59:59.999Z")
        )

        val result = validator.validate(request(), 60, candles)

        Assertions.assertThat<ParsedKlineCandle?>(result.candles).containsExactlyElementsOf(candles)
        Assertions.assertThat(result.missingIntervalCount()).isEqualTo(1)
        Assertions.assertThat<BinanceKlineContinuityGap?>(result.continuityGaps).containsExactly(
            BinanceKlineContinuityGap(
                Instant.parse("2026-08-13T13:00:00Z"),
                Instant.parse("2026-08-13T14:00:00Z"),
                1
            )
        )
    }

    @Test
    fun shouldRejectOutOfOrderRows() {
        val candles = java.util.List.of<ParsedKlineCandle>(
            candle("2026-08-13T14:00:00Z", "2026-08-13T14:59:59.999Z"),
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z")
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate(request(), 60, candles) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("out of order")
    }

    @Test
    fun shouldRejectOpenTimeThatIsNotAlignedToInterval() {
        val candles = java.util.List.of<ParsedKlineCandle>(
            candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z"),
            candle("2026-08-13T13:30:00Z", "2026-08-13T14:29:59.999Z")
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate(request(), 60, candles) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("not aligned")
    }

    @Test
    fun shouldCollapseExactDuplicateRowsAndReturnWarningMetadata() {
        val candle = candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z")

        val result = validator.validate(request(), 60, java.util.List.of<ParsedKlineCandle>(candle, candle))

        Assertions.assertThat<ParsedKlineCandle?>(result.candles).containsExactly(candle)
        Assertions.assertThat(result.deduplicatedRowCount).isEqualTo(1)
        Assertions.assertThat<Instant?>(result.duplicateOpenTimes).containsExactly(candle.openTime)
    }

    @Test
    fun shouldRejectConflictingRowsWithTheSameOpenTime() {
        val first = candle("2026-08-13T12:00:00Z", "2026-08-13T12:59:59.999Z")
        val conflicting = ParsedKlineCandle(
            first.openTime,
            first.closeTime,
            first.sourceOpenTime,
            first.sourceCloseTime,
            first.sourceTimeUnit,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.TWO,
            BigDecimal.ONE,
            BigDecimal.ONE,
            1L,
            BigDecimal.ONE,
            BigDecimal.ONE
        )

        Assertions.assertThatThrownBy(ThrowingCallable {
            validator.validate(
                request(),
                60,
                java.util.List.of<ParsedKlineCandle>(first, conflicting)
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("conflicting rows")
    }

    private fun request(): BinanceKlineIngestionRequest {
        return BinanceKlineIngestionRequest(
            MarketType.SPOT,
            "BTCUSDT",
            "1h",
            MarketDataPeriodType.DAILY,
            LocalDate.parse("2026-08-13")
        )
    }

    private fun candle(openTime: String, closeTime: String): ParsedKlineCandle {
        val open = Instant.parse(openTime)
        val close = Instant.parse(closeTime)
        return ParsedKlineCandle(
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
        )
    }
}
