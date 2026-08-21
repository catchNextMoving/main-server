package wcwdfu.weasel.batch.binance.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalMonthRecoveryRequestTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void shouldUseSafeHistoricalRecoveryDefaults() {
        HistoricalMonthRecoveryRequest request = HistoricalMonthRecoveryRequest.from(
            new MockEnvironment().withProperty("target-month", "2023-07"),
            CLOCK
        );

        assertThat(request.targetMonth()).isEqualTo(YearMonth.parse("2023-07"));
        assertThat(request.marketTypes()).containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES);
        assertThat(request.quoteAssets()).containsExactly("USDT");
        assertThat(request.sourceCheckWorkerCount()).isEqualTo(16);
        assertThat(request.symbolWorkerCount()).isEqualTo(2);
    }

    @Test
    void shouldRejectCurrentMonthBeforeMonthlyArchiveIsFinal() {
        assertThatThrownBy(() -> HistoricalMonthRecoveryRequest.from(
            new MockEnvironment().withProperty("target-month", "2026-08"),
            CLOCK
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("target-month must be earlier than the current UTC month.");
    }
}
