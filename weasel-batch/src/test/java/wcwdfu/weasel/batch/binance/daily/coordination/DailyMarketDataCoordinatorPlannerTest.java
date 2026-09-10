package wcwdfu.weasel.batch.binance.daily.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataCoordinatorPlannerTest {

    @Test
    void plansDueBacklogBeforeMissingCurrentTargetDay() {
        DailyMarketDataRunRepository repository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataCoordinatorPlanner planner = new DailyMarketDataCoordinatorPlanner(repository);
        DailyMarketDataCoordinatorRequest request = request(3);
        DailyMarketDataRun backlog = run(LocalDate.parse("2026-08-11"), DailyMarketDataRunStatus.WAITING_SOURCE);
        when(repository.findIncompleteRuns(
            request.pipelineRequest().sourceCheckRequest().scopeKey(),
            LocalDate.parse("2026-08-13"),
            DailyMarketDataRunStatus.COMPLETED
        )).thenReturn(List.of(backlog));
        when(repository.findByTargetDayAndScopeKey(
            LocalDate.parse("2026-08-13"),
            request.pipelineRequest().sourceCheckRequest().scopeKey()
        )).thenReturn(Optional.empty());

        List<LocalDate> result = planner.plan(request, Instant.parse("2026-08-14T12:00:00Z"));

        assertThat(result).containsExactly(
            LocalDate.parse("2026-08-11"),
            LocalDate.parse("2026-08-13")
        );
    }

    @Test
    void excludesSourceStaleRunFromAutomaticRetry() {
        DailyMarketDataRunRepository repository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataCoordinatorPlanner planner = new DailyMarketDataCoordinatorPlanner(repository);
        DailyMarketDataCoordinatorRequest request = request(3);
        DailyMarketDataRun stale = run(LocalDate.parse("2026-08-10"), DailyMarketDataRunStatus.STALE);
        DailyMarketDataRun current = run(LocalDate.parse("2026-08-13"), DailyMarketDataRunStatus.WAITING_SOURCE);
        when(repository.findIncompleteRuns(
            request.pipelineRequest().sourceCheckRequest().scopeKey(),
            LocalDate.parse("2026-08-13"),
            DailyMarketDataRunStatus.COMPLETED
        )).thenReturn(List.of(stale, current));

        List<LocalDate> result = planner.plan(request, Instant.parse("2026-08-14T12:00:00Z"));

        assertThat(result).containsExactly(LocalDate.parse("2026-08-13"));
    }

    @Test
    void excludesRetryExhaustedRunFromAutomaticRetry() {
        DailyMarketDataRunRepository repository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataCoordinatorPlanner planner = new DailyMarketDataCoordinatorPlanner(repository);
        DailyMarketDataCoordinatorRequest request = request(3);
        DailyMarketDataRun exhausted = run(
            LocalDate.parse("2026-08-10"),
            DailyMarketDataRunStatus.RETRY_EXHAUSTED
        );
        DailyMarketDataRun current = run(LocalDate.parse("2026-08-13"), DailyMarketDataRunStatus.WAITING_SOURCE);
        when(repository.findIncompleteRuns(
            request.pipelineRequest().sourceCheckRequest().scopeKey(),
            LocalDate.parse("2026-08-13"),
            DailyMarketDataRunStatus.COMPLETED
        )).thenReturn(List.of(exhausted, current));

        List<LocalDate> result = planner.plan(request, Instant.parse("2026-08-14T12:00:00Z"));

        assertThat(result).containsExactly(LocalDate.parse("2026-08-13"));
    }

    private DailyMarketDataRun run(LocalDate targetDay, DailyMarketDataRunStatus status) {
        DailyMarketDataRun run = mock(DailyMarketDataRun.class);
        when(run.getTargetDay()).thenReturn(targetDay);
        when(run.getStatus()).thenReturn(status);
        when(run.getNextSourceCheckAt()).thenReturn(Instant.parse("2026-08-14T08:00:00Z"));
        return run;
    }

    private DailyMarketDataCoordinatorRequest request(int maxRuns) {
        DailyKlineSourceCheckRequest sourceRequest = new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT),
            List.of("BTCUSDT"),
            List.of("USDT"),
            List.of("5m", "1h", "1d"),
            6,
            18,
            3,
            Duration.ofHours(4),
            4
        );
        return new DailyMarketDataCoordinatorRequest(
            new DailyMarketDataPipelineRequest(
                sourceRequest,
                2,
                Duration.ofHours(1),
                Duration.ofHours(6),
                List.of("1h"),
                List.of(24),
                "chart-window-v1"
            ),
            maxRuns
        );
    }
}
