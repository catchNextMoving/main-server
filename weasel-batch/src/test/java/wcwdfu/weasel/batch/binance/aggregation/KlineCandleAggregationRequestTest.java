package wcwdfu.weasel.batch.binance.aggregation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

class KlineCandleAggregationRequestTest {

    @Test
    void fromShouldParseTargetMonth() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-month", "2026-05");

        KlineCandleAggregationRequest request = KlineCandleAggregationRequest.from(environment);

        assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.periodType()).isEqualTo(MarketDataPeriodType.MONTHLY);
        assertThat(request.rangeStartInclusive()).isEqualTo(LocalDate.parse("2026-05-01"));
        assertThat(request.rangeEndExclusive()).isEqualTo(LocalDate.parse("2026-06-01"));
    }

    @Test
    void fromShouldParseTargetDay() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-day", "2026-05-20")
            .withProperty("source-interval", "1d")
            .withProperty("target-intervals", "3d,1w");

        KlineCandleAggregationRequest request = KlineCandleAggregationRequest.from(environment);

        assertThat(request.periodType()).isEqualTo(MarketDataPeriodType.DAILY);
        assertThat(request.startDay()).isEqualTo(LocalDate.parse("2026-05-20"));
        assertThat(request.endDay()).isEqualTo(LocalDate.parse("2026-05-20"));
        assertThat(request.rangeStartInclusive()).isEqualTo(LocalDate.parse("2026-05-20"));
        assertThat(request.rangeEndExclusive()).isEqualTo(LocalDate.parse("2026-05-21"));
    }
}
