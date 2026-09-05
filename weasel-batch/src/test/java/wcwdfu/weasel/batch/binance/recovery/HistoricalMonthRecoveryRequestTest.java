package wcwdfu.weasel.batch.binance.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import java.util.List;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalMonthRecoveryRequestTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void manualScopeOverridesHostScopeAndDoesNotRequireTargetMonthArgument() {
        var request = DailyMarketDataManualRequest.monthly(
            YearMonth.of(2023, 7), List.of("SPOT"), DailyMarketDataManualSymbolSelectionMode.ALL,
            List.of(), 1L, "admin@example.com", "repair", CLOCK.instant()
        );
        var resolved = HistoricalMonthRecoveryRequest.manual(request, new MockEnvironment()
            .withProperty("market-types", "USD_M_FUTURES")
            .withProperty("symbols", "ETHUSDT")
            .withProperty("quote-assets", "BTC")
            .withProperty("max-symbols", "1")
            .withProperty("worker-count", "3"), CLOCK);

        assertThat(resolved.targetMonth()).isEqualTo(YearMonth.of(2023, 7));
        assertThat(resolved.marketTypes()).containsExactly(MarketType.SPOT);
        assertThat(resolved.symbols()).isEmpty();
        assertThat(resolved.quoteAssets()).containsExactly("USDT");
        assertThat(resolved.maxSymbols()).isNull();
        assertThat(resolved.symbolWorkerCount()).isEqualTo(3);
    }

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
