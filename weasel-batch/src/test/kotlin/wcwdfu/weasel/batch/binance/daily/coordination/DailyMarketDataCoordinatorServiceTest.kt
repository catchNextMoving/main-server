package wcwdfu.weasel.batch.binance.daily.coordination

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult
import wcwdfu.weasel.batch.binance.daily.execution.DailyMarketDataPipelineService
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.*

class DailyMarketDataCoordinatorServiceTest {
    @Test
    fun oneTargetFailureDoesNotBlockRemainingTargets() {
        val planner: DailyMarketDataCoordinatorPlanner? =
            Mockito.mock<DailyMarketDataCoordinatorPlanner>(DailyMarketDataCoordinatorPlanner::class.java)
        val pipelineService: DailyMarketDataPipelineService =
            Mockito.mock<DailyMarketDataPipelineService>(DailyMarketDataPipelineService::class.java)
        val auditService: DailyBatchExecutionAuditService? =
            Mockito.mock<DailyBatchExecutionAuditService>(DailyBatchExecutionAuditService::class.java)
        val service = DailyMarketDataCoordinatorService(
            planner!!,
            pipelineService,
            auditService!!,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        )
        val request = request()
        val failedDay = LocalDate.parse("2026-08-12")
        val waitingDay = LocalDate.parse("2026-08-13")
        org.mockito.kotlin.whenever(
            pipelineService.run(
                request.pipelineRequest!!.withTargetDay(
                    failedDay
                )
            )
        )
            .thenThrow(IllegalStateException("temporary failure"))
        org.mockito.kotlin.whenever(
            pipelineService.run(
                request.pipelineRequest.withTargetDay(
                    waitingDay
                )
            )
        )
            .thenReturn(
                DailyMarketDataPipelineResult(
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
                )
            )

        val result = service.coordinate(
            request,
            java.util.List.of<LocalDate>(failedDay, waitingDay),
            101L
        )

        Assertions.assertThat(result.plannedRunCount).isEqualTo(2)
        Assertions.assertThat(result.failedRunCount).isEqualTo(1)
        Assertions.assertThat(result.waitingRunCount).isEqualTo(1)
        Assertions.assertThat(result.staleRunCount).isZero()
        Assertions.assertThat(result.retryExhaustedRunCount).isZero()
        Assertions.assertThat(result.expectedSymbolCount).isEqualTo(1)
        Assertions.assertThat(result.pendingSymbolCount).isEqualTo(1)
        Assertions.assertThat(result.expectedFileCount).isEqualTo(3)
        Assertions.assertThat(result.missingFileCount).isEqualTo(3)
        Assertions.assertThat<String?, Number?>(result.metrics()).containsEntry("pendingSymbolCount", 1)
            .containsEntry("expectedFileCount", 3)
            .containsEntry("missingFileCount", 3)
        Mockito.verify<DailyBatchExecutionAuditService>(auditService).startTarget(
            org.mockito.kotlin.eq(101L),
            org.mockito.kotlin.eq(failedDay),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<DailyBatchExecutionAuditService>(auditService).completeTarget(
            org.mockito.kotlin.eq(101L),
            org.mockito.kotlin.eq(failedDay),
            ArgumentMatchers.isNull<Long?>(),
            org.mockito.kotlin.eq(DailyMarketDataRunStatus.FAILED),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<DailyBatchExecutionAuditService>(auditService).completeTarget(
            org.mockito.kotlin.eq(101L),
            org.mockito.kotlin.eq(waitingDay),
            org.mockito.kotlin.eq(2L),
            org.mockito.kotlin.eq(DailyMarketDataRunStatus.WAITING_SOURCE),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
    }

    private fun request(): DailyMarketDataCoordinatorRequest {
        val sourceRequest = DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("5m", "1h", "1d"),
            6,
            18,
            3,
            Duration.ofHours(4),
            4
        )
        return DailyMarketDataCoordinatorRequest(
            DailyMarketDataPipelineRequest(
                sourceRequest,
                2,
                Duration.ofHours(1),
                Duration.ofHours(6),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(24),
                "chart-window-v1"
            ),
            3
        )
    }
}
