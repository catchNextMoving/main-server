package wcwdfu.weasel.batch.binance.importing.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

class BinanceMonthlyDiscoveryRequestTest {

    @Test
    void fromShouldParseTargetMonth() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", "BTCUSDT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-month", "2026-05");

        BinanceMonthlyDiscoveryRequest request = BinanceMonthlyDiscoveryRequest.from(environment);

        assertThat(request.periodType()).isEqualTo(MarketDataPeriodType.MONTHLY);
        assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5));
    }

    @Test
    void fromShouldParseTargetDayAsDailyPeriod() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", "BTCUSDT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-day", "2026-05-17");

        BinanceMonthlyDiscoveryRequest request = BinanceMonthlyDiscoveryRequest.from(environment);

        assertThat(request.periodType()).isEqualTo(MarketDataPeriodType.DAILY);
        assertThat(request.startDay()).isEqualTo(LocalDate.parse("2026-05-17"));
        assertThat(request.endDay()).isEqualTo(LocalDate.parse("2026-05-17"));
    }

    @Test
    void fromShouldRejectPartialMonthRange() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", "BTCUSDT")
            .withProperty("intervals", "TARGET")
            .withProperty("start-month", "2026-05");

        assertThatThrownBy(() -> BinanceMonthlyDiscoveryRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("start-month and end-month must be provided together.");
    }
}
