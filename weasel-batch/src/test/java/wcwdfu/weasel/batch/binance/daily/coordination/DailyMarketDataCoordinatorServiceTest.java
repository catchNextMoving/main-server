package wcwdfu.weasel.batch.binance.daily.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult;
import wcwdfu.weasel.batch.binance.daily.execution.DailyMarketDataPipelineService;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataCoordinatorServiceTest {

    @Test
    void oneTargetFailureDoesNotBlockRemainingTargets() {
        DailyMarketDataCoordinatorPlanner planner = mock(DailyMarketDataCoordinatorPlanner.class);
        DailyMarketDataPipelineService pipelineService = mock(DailyMarketDataPipelineService.class);
        DailyBatchExecutionAuditService auditService = mock(DailyBatchExecutionAuditService.class);
        DailyMarketDataCoordinatorService service = new DailyMarketDataCoordinatorService(
            planner,
            pipelineService,
            auditService,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        );
        DailyMarketDataCoordinatorRequest request = request();
        LocalDate failedDay = LocalDate.parse("2026-08-12");
        LocalDate waitingDay = LocalDate.parse("2026-08-13");
        when(pipelineService.run(request.pipelineRequest().withTargetDay(failedDay)))
            .thenThrow(new IllegalStateException("temporary failure"));
        when(pipelineService.run(request.pipelineRequest().withTargetDay(waitingDay)))
            .thenReturn(new DailyMarketDataPipelineResult(
                2L,
                DailyMarketDataRunStatus.WAITING_SOURCE,
                1,
                0,
                0,
                0,
                0,
                1,
                3,
                0,
                3,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0
            ));

        DailyMarketDataCoordinatorResult result = service.coordinate(
            request,
            List.of(failedDay, waitingDay),
            101L
        );

        assertThat(result.plannedRunCount()).isEqualTo(2);
        assertThat(result.failedRunCount()).isEqualTo(1);
        assertThat(result.waitingRunCount()).isEqualTo(1);
        assertThat(result.staleRunCount()).isZero();
        assertThat(result.retryExhaustedRunCount()).isZero();
        assertThat(result.expectedSymbolCount()).isEqualTo(1);
        assertThat(result.pendingSymbolCount()).isEqualTo(1);
        assertThat(result.expectedFileCount()).isEqualTo(3);
        assertThat(result.missingFileCount()).isEqualTo(3);
        assertThat(result.metrics()).containsEntry("pendingSymbolCount", 1)
            .containsEntry("expectedFileCount", 3)
            .containsEntry("missingFileCount", 3);
        verify(auditService).startTarget(
            eq(101L),
            eq(failedDay),
            any()
        );
        verify(auditService).completeTarget(
            eq(101L),
            eq(failedDay),
            isNull(),
            eq(DailyMarketDataRunStatus.FAILED),
            any()
        );
        verify(auditService).completeTarget(
            eq(101L),
            eq(waitingDay),
            eq(2L),
            eq(DailyMarketDataRunStatus.WAITING_SOURCE),
            any()
        );
    }

    private DailyMarketDataCoordinatorRequest request() {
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
            3
        );
    }
}
