package wcwdfu.weasel.batch.binance.daily.execution

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.*

class DailyMarketDataRunStateServiceTest {
    @Test
    fun summarizeAndResultShouldLoadSymbolRunsOnlyOnce() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository = Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
        val run = DailyMarketDataRun(
            LocalDate.parse("2026-08-16"),
            "scope",
            3,
            6,
            3,
            3
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val symbolRun: DailyMarketDataSymbolRun =
            Mockito.mock<DailyMarketDataSymbolRun>(DailyMarketDataSymbolRun::class.java)
        org.mockito.kotlin.whenever(symbolRun.getStatus()).thenReturn(DailyMarketDataRunStatus.COMPLETED)
        org.mockito.kotlin.whenever(runRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<DailyMarketDataRun>(run))
        org.mockito.kotlin.whenever(symbolRunRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(
                java.util.List.of<DailyMarketDataSymbolRun>(symbolRun)
            )
        org.mockito.kotlin.whenever(runRepository.saveAndFlush<DailyMarketDataRun>(run)).thenReturn(run)
        val service = DailyMarketDataRunStateService(
            runRepository,
            symbolRunRepository,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        )

        val result = service.summarizeAndResult(1L)

        Assertions.assertThat<DailyMarketDataRunStatus?>(result.status).isEqualTo(DailyMarketDataRunStatus.COMPLETED)
        Assertions.assertThat(result.expectedSymbolCount).isEqualTo(1)
        Assertions.assertThat(run.completedAt).isEqualTo(Instant.parse("2026-08-17T00:00:00Z"))
        Mockito.verify<DailyMarketDataSymbolRunRepository>(symbolRunRepository, Mockito.times(1))
            .findAllByDailyRunIdOrderByIdAsc(1L)
    }
}
