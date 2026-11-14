package wcwdfu.weasel.batch.binance.daily.execution

import java.util.Optional

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.domain.FeatureStageDurations
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.*

class DailyFeatureMonitoringTest {
    @Test
    fun completionPersistsCountsAndDurationsTogether() {
        val repository: DailyMarketDataSymbolRunRepository =
            Mockito.mock<DailyMarketDataSymbolRunRepository>(DailyMarketDataSymbolRunRepository::class.java)
        val run: DailyMarketDataSymbolRun =
            Mockito.mock<DailyMarketDataSymbolRun>(DailyMarketDataSymbolRun::class.java)
        org.mockito.kotlin.whenever(repository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<DailyMarketDataSymbolRun>(run))
        val now = Instant.parse("2026-09-14T00:00:00Z")
        val service = DailyMarketDataSymbolRunStateService(repository, Clock.fixed(now, ZoneOffset.UTC))
        val durations = FeatureStageDurations(12, 0, 34)
        service.completeFeatures(1L, "token", ChartWindowFeatureGenerationResult(1, 5, 5, 2, durations))
        Mockito.verify<DailyMarketDataSymbolRun>(run).completeFeatures("token", 5, 5, 2, now, durations)
        Mockito.verify<DailyMarketDataSymbolRunRepository>(repository).saveAndFlush<DailyMarketDataSymbolRun>(run)
    }
}
