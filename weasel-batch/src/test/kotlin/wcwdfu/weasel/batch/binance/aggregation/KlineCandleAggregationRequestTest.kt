package wcwdfu.weasel.batch.binance.aggregation

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import java.time.LocalDate
import java.time.YearMonth

class KlineCandleAggregationRequestTest {
    @Test
    fun fromShouldParseTargetMonth() {
        val environment = MockEnvironment()
            .withProperty("target-month", "2026-05")

        val request = KlineCandleAggregationRequest.from(environment)

        Assertions.assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5))
        Assertions.assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5))
        Assertions.assertThat<MarketDataPeriodType?>(request.periodType()).isEqualTo(MarketDataPeriodType.MONTHLY)
        Assertions.assertThat(request.rangeStartInclusive()).isEqualTo(LocalDate.parse("2026-05-01"))
        Assertions.assertThat(request.rangeEndExclusive()).isEqualTo(LocalDate.parse("2026-06-01"))
    }

    @Test
    fun fromShouldParseTargetDay() {
        val environment = MockEnvironment()
            .withProperty("target-day", "2026-05-20")
            .withProperty("source-interval", "1d")
            .withProperty("target-intervals", "3d,1w")

        val request = KlineCandleAggregationRequest.from(environment)

        Assertions.assertThat<MarketDataPeriodType?>(request.periodType()).isEqualTo(MarketDataPeriodType.DAILY)
        Assertions.assertThat(request.startDay()).isEqualTo(LocalDate.parse("2026-05-20"))
        Assertions.assertThat(request.endDay()).isEqualTo(LocalDate.parse("2026-05-20"))
        Assertions.assertThat(request.rangeStartInclusive()).isEqualTo(LocalDate.parse("2026-05-20"))
        Assertions.assertThat(request.rangeEndExclusive()).isEqualTo(LocalDate.parse("2026-05-21"))
    }
}
