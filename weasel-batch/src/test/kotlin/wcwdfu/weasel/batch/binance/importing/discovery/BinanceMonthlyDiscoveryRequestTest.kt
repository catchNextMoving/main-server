package wcwdfu.weasel.batch.binance.importing.discovery

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import java.time.LocalDate
import java.time.YearMonth

class BinanceMonthlyDiscoveryRequestTest {
    @Test
    fun fromShouldParseTargetMonth() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", "BTCUSDT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-month", "2026-05")

        val request = BinanceMonthlyDiscoveryRequest.from(environment)

        Assertions.assertThat<MarketDataPeriodType?>(request.periodType()).isEqualTo(MarketDataPeriodType.MONTHLY)
        Assertions.assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5))
        Assertions.assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5))
    }

    @Test
    fun fromShouldParseTargetDayAsDailyPeriod() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", "BTCUSDT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-day", "2026-05-17")

        val request = BinanceMonthlyDiscoveryRequest.from(environment)

        Assertions.assertThat<MarketDataPeriodType?>(request.periodType()).isEqualTo(MarketDataPeriodType.DAILY)
        Assertions.assertThat(request.startDay()).isEqualTo(LocalDate.parse("2026-05-17"))
        Assertions.assertThat(request.endDay()).isEqualTo(LocalDate.parse("2026-05-17"))
    }

    @Test
    fun fromShouldRejectPartialMonthRange() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", "BTCUSDT")
            .withProperty("intervals", "TARGET")
            .withProperty("start-month", "2026-05")

        Assertions.assertThatThrownBy(ThrowingCallable { BinanceMonthlyDiscoveryRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("start-month and end-month must be provided together.")
    }
}
