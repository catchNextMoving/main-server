package wcwdfu.weasel.batch.binance.ingestion

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant
import java.time.LocalDate

class BinanceKlineIngestionRequestTest {
    @Test
    fun dailyBoundsUseUtcAndCrossTheYearBoundary() {
        val request = request(MarketDataPeriodType.DAILY, "2025-12-31")
        Assertions.assertThat(request.periodStartTime()).isEqualTo(Instant.parse("2025-12-31T00:00:00Z"))
        Assertions.assertThat(request.periodEndTime()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"))
    }

    @Test
    fun monthlyBoundsNormalizeToFirstDayAndIncludeLeapDay() {
        val request = request(MarketDataPeriodType.MONTHLY, "2024-02-15")
        Assertions.assertThat(request.periodStartTime()).isEqualTo(Instant.parse("2024-02-01T00:00:00Z"))
        Assertions.assertThat(request.periodEndTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"))
    }

    private fun request(periodType: MarketDataPeriodType?, start: String): BinanceKlineIngestionRequest {
        return BinanceKlineIngestionRequest(MarketType.SPOT, "BTCUSDT", "1h", periodType, LocalDate.parse(start))
    }
}
