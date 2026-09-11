package wcwdfu.weasel.batch.binance.daily.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class ManualDailyBatchRequestFactoryTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC);
    private final ManualBatchRequestService requestService = mock(ManualBatchRequestService.class);
    private final ManualDailyBatchRequestFactory factory = new ManualDailyBatchRequestFactory(
        requestService,
        new MockEnvironment().withProperty("target-day", "2020-01-01")
            .withProperty("market-types", "USD_M_FUTURES").withProperty("symbols", "ETHUSDT"),
        CLOCK
    );

    @Test
    void storedDailyScopeOverridesHostDefaults() {
        when(requestService.require(1L)).thenReturn(new DailyMarketDataManualRequest(
            LocalDate.parse("2026-08-13"), List.of("SPOT"), List.of("BTCUSDT"), List.of("1h"),
            List.of("USDT"), 1L, "admin@example.com", null, CLOCK.instant()
        ));

        var request = factory.coordinatorRequest(1L).pipelineRequest().sourceCheckRequest();

        assertThat(request.targetDay()).isEqualTo(LocalDate.parse("2026-08-13"));
        assertThat(request.marketTypes()).containsExactly(MarketType.SPOT);
        assertThat(request.symbols()).containsExactly("BTCUSDT");
        assertThat(request.intervals()).containsExactly("1h");
    }

    @Test
    void monthlyRequestCannotEnterDailyPipeline() {
        when(requestService.require(2L)).thenReturn(DailyMarketDataManualRequest.monthly(
            YearMonth.of(2023, 7), List.of("SPOT"), DailyMarketDataManualSymbolSelectionMode.ALL,
            List.of(), 1L, "admin@example.com", null, CLOCK.instant()
        ));

        assertThatThrownBy(() -> factory.coordinatorRequest(2L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Only DAILY requests can run the daily pipeline.");
    }
}
