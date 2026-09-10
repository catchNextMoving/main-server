package wcwdfu.weasel.batch.binance.importing.pending;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

class BinancePendingIngestionRequestTest {

    @Test
    void fromShouldParseTargetMonth() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-month", "2026-05");

        BinancePendingIngestionRequest request = BinancePendingIngestionRequest.from(environment);

        assertThat(request.periodType()).isEqualTo(MarketDataPeriodType.MONTHLY);
        assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.statuses()).containsExactly(
            MarketDataFileStatus.DISCOVERED,
            MarketDataFileStatus.FAILED
        );
        assertThat(request.claimSize()).isEqualTo(1);
        assertThat(request.maxAttempts()).isEqualTo(3);
        assertThat(request.leaseDuration()).hasMinutes(10);
        assertThat(request.retryDelay()).hasMinutes(30);
    }

    @Test
    void fromShouldParseTargetDayAsDailyPeriod() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("intervals", "TARGET")
            .withProperty("target-day", "2026-05-17");

        BinancePendingIngestionRequest request = BinancePendingIngestionRequest.from(environment);

        assertThat(request.periodType()).isEqualTo(MarketDataPeriodType.DAILY);
        assertThat(request.startDay()).isEqualTo(LocalDate.parse("2026-05-17"));
        assertThat(request.endDay()).isEqualTo(LocalDate.parse("2026-05-17"));
    }

    @Test
    void fromShouldRejectReversedMonthRange() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("intervals", "TARGET")
            .withProperty("start-month", "2026-06")
            .withProperty("end-month", "2026-05");

        assertThatThrownBy(() -> BinancePendingIngestionRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("start-month must be earlier than or equal to its end value.");
    }

    @Test
    void fromShouldRejectImportingStatusBecauseStaleLeasesAreRecoveredAutomatically() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("statuses", "IMPORTING");

        assertThatThrownBy(() -> BinancePendingIngestionRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("stale IMPORTING is recovered automatically");
    }
}
