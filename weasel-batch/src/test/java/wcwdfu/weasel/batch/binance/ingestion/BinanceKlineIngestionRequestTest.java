package wcwdfu.weasel.batch.binance.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceKlineIngestionRequestTest {
    @Test
    void dailyBoundsUseUtcAndCrossTheYearBoundary() {
        var request = request(MarketDataPeriodType.DAILY, "2025-12-31");
        assertThat(request.periodStartTime()).isEqualTo(Instant.parse("2025-12-31T00:00:00Z"));
        assertThat(request.periodEndTime()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void monthlyBoundsNormalizeToFirstDayAndIncludeLeapDay() {
        var request = request(MarketDataPeriodType.MONTHLY, "2024-02-15");
        assertThat(request.periodStartTime()).isEqualTo(Instant.parse("2024-02-01T00:00:00Z"));
        assertThat(request.periodEndTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"));
    }

    private BinanceKlineIngestionRequest request(MarketDataPeriodType periodType, String start) {
        return new BinanceKlineIngestionRequest(MarketType.SPOT, "BTCUSDT", "1h", periodType, LocalDate.parse(start));
    }
}
