package wcwdfu.weasel.batch.binance.daily.coordination

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*

class DailyMarketDataCoordinatorPlannerTest {
    @Test
    fun plansDueBacklogBeforeMissingCurrentTargetDay() {
        val repository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val planner = DailyMarketDataCoordinatorPlanner(repository)
        val request = request(3)
        val backlog = run(LocalDate.parse("2026-08-11"), DailyMarketDataRunStatus.WAITING_SOURCE)
        org.mockito.kotlin.whenever(
            repository.findIncompleteRuns(
                request.pipelineRequest!!.sourceCheckRequest!!.scopeKey(),
                LocalDate.parse("2026-08-13"),
                DailyMarketDataRunStatus.COMPLETED
            )
        ).thenReturn(java.util.List.of<DailyMarketDataRun>(backlog))
        org.mockito.kotlin.whenever(
            repository.findByTargetDayAndScopeKey(
                LocalDate.parse("2026-08-13"),
                request.pipelineRequest.sourceCheckRequest.scopeKey()
            )
        ).thenReturn(Optional.empty<DailyMarketDataRun>())

        val result = planner.plan(request, Instant.parse("2026-08-14T12:00:00Z"))

        Assertions.assertThat<LocalDate?>(result).containsExactly(
            LocalDate.parse("2026-08-11"),
            LocalDate.parse("2026-08-13")
        )
    }

    @Test
    fun excludesSourceStaleRunFromAutomaticRetry() {
        val repository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val planner = DailyMarketDataCoordinatorPlanner(repository)
        val request = request(3)
        val stale = run(LocalDate.parse("2026-08-10"), DailyMarketDataRunStatus.STALE)
        val current = run(LocalDate.parse("2026-08-13"), DailyMarketDataRunStatus.WAITING_SOURCE)
        org.mockito.kotlin.whenever(
            repository.findIncompleteRuns(
                request.pipelineRequest!!.sourceCheckRequest!!.scopeKey(),
                LocalDate.parse("2026-08-13"),
                DailyMarketDataRunStatus.COMPLETED
            )
        ).thenReturn(java.util.List.of<DailyMarketDataRun>(stale, current))

        val result = planner.plan(request, Instant.parse("2026-08-14T12:00:00Z"))

        Assertions.assertThat<LocalDate?>(result).containsExactly(LocalDate.parse("2026-08-13"))
    }

    @Test
    fun excludesRetryExhaustedRunFromAutomaticRetry() {
        val repository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val planner = DailyMarketDataCoordinatorPlanner(repository)
        val request = request(3)
        val exhausted = run(
            LocalDate.parse("2026-08-10"),
            DailyMarketDataRunStatus.RETRY_EXHAUSTED
        )
        val current = run(LocalDate.parse("2026-08-13"), DailyMarketDataRunStatus.WAITING_SOURCE)
        org.mockito.kotlin.whenever(
            repository.findIncompleteRuns(
                request.pipelineRequest!!.sourceCheckRequest!!.scopeKey(),
                LocalDate.parse("2026-08-13"),
                DailyMarketDataRunStatus.COMPLETED
            )
        ).thenReturn(java.util.List.of<DailyMarketDataRun>(exhausted, current))

        val result = planner.plan(request, Instant.parse("2026-08-14T12:00:00Z"))

        Assertions.assertThat<LocalDate?>(result).containsExactly(LocalDate.parse("2026-08-13"))
    }

    private fun run(targetDay: LocalDate?, status: DailyMarketDataRunStatus?): DailyMarketDataRun {
        val run: DailyMarketDataRun = Mockito.mock<DailyMarketDataRun>(DailyMarketDataRun::class.java)
        org.mockito.kotlin.whenever(run.targetDay).thenReturn(targetDay)
        org.mockito.kotlin.whenever(run.status).thenReturn(status)
        org.mockito.kotlin.whenever(run.nextSourceCheckAt).thenReturn(Instant.parse("2026-08-14T08:00:00Z"))
        return run
    }

    private fun request(maxRuns: Int): DailyMarketDataCoordinatorRequest {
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
            maxRuns
        )
    }
}
