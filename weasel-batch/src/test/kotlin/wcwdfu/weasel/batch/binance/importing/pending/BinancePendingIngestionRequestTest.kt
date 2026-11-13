package wcwdfu.weasel.batch.binance.importing.pending

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import java.time.LocalDate
import java.time.YearMonth

class BinancePendingIngestionRequestTest {
    @Test
    fun fromShouldParseTargetMonth() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-month", "2026-05")

        val request = BinancePendingIngestionRequest.from(environment)

        Assertions.assertThat<MarketDataPeriodType?>(request.periodType()).isEqualTo(MarketDataPeriodType.MONTHLY)
        Assertions.assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5))
        Assertions.assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5))
        Assertions.assertThat<MarketDataFileStatus?>(request.statuses).containsExactly(
            MarketDataFileStatus.DISCOVERED,
            MarketDataFileStatus.FAILED
        )
        Assertions.assertThat(request.claimSize).isEqualTo(1)
        Assertions.assertThat(request.maxAttempts).isEqualTo(3)
        Assertions.assertThat(request.leaseDuration).hasMinutes(10)
        Assertions.assertThat(request.retryDelay).hasMinutes(30)
    }

    @Test
    fun fromShouldParseTargetDayAsDailyPeriod() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-day", "2026-05-17")

        val request = BinancePendingIngestionRequest.from(environment)

        Assertions.assertThat<MarketDataPeriodType?>(request.periodType()).isEqualTo(MarketDataPeriodType.DAILY)
        Assertions.assertThat(request.startDay()).isEqualTo(LocalDate.parse("2026-05-17"))
        Assertions.assertThat(request.endDay()).isEqualTo(LocalDate.parse("2026-05-17"))
    }

    @Test
    fun fromShouldRejectReversedMonthRange() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("intervals", "TARGET")
            .withProperty("start-month", "2026-06")
            .withProperty("end-month", "2026-05")

        Assertions.assertThatThrownBy(ThrowingCallable { BinancePendingIngestionRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("start-month must be earlier than or equal to its end value.")
    }

    @Test
    fun fromShouldRejectImportingStatusBecauseStaleLeasesAreRecoveredAutomatically() {
        val environment = MockEnvironment()
            .withProperty("statuses", "IMPORTING")

        Assertions.assertThatThrownBy(ThrowingCallable { BinancePendingIngestionRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("stale IMPORTING is recovered automatically")
    }
}
