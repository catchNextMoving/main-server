package wcwdfu.weasel.batch.binance.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalDayAuditRequestTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void shouldUseBothMarketsAndUsdtByDefault() {
        HistoricalDayAuditRequest request = HistoricalDayAuditRequest.from(
            new MockEnvironment().withProperty("target-day", "2023-08-15"),
            CLOCK
        );

        assertThat(request.targetDay()).isEqualTo(java.time.LocalDate.parse("2023-08-15"));
        assertThat(request.marketTypes()).containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES);
        assertThat(request.quoteAssets()).isEqualTo(List.of("USDT"));
        assertThat(request.workerCount()).isEqualTo(16);
    }

    @Test
    void shouldRequireAnExplicitHistoricalDay() {
        assertThatThrownBy(() -> HistoricalDayAuditRequest.from(new MockEnvironment(), CLOCK))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("target-day is required for historical day audit.");
    }
}
