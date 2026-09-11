package wcwdfu.weasel.batch.binance.daily.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

class DailyMarketDataRunStateServiceTest {

    @Test
    void summarizeAndResultShouldLoadSymbolRunsOnlyOnce() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.parse("2026-08-16"),
            "scope",
            3,
            6,
            3,
            3
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        DailyMarketDataSymbolRun symbolRun = mock(DailyMarketDataSymbolRun.class);
        when(symbolRun.getStatus()).thenReturn(DailyMarketDataRunStatus.COMPLETED);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(symbolRunRepository.findAllByDailyRunIdOrderByIdAsc(1L)).thenReturn(List.of(symbolRun));
        when(runRepository.saveAndFlush(run)).thenReturn(run);
        DailyMarketDataRunStateService service = new DailyMarketDataRunStateService(
            runRepository,
            symbolRunRepository,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        );

        var result = service.summarizeAndResult(1L);

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.COMPLETED);
        assertThat(result.expectedSymbolCount()).isEqualTo(1);
        assertThat(run.getCompletedAt()).isEqualTo(Instant.parse("2026-08-17T00:00:00Z"));
        verify(symbolRunRepository, times(1)).findAllByDailyRunIdOrderByIdAsc(1L);
    }
}
