package wcwdfu.weasel.batch.binance.daily.execution;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.FeatureStageDurations;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

class DailyFeatureMonitoringTest {
    @Test
    void completionPersistsCountsAndDurationsTogether() {
        var repository = mock(DailyMarketDataSymbolRunRepository.class);
        var run = mock(DailyMarketDataSymbolRun.class);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        var now = Instant.parse("2026-09-14T00:00:00Z");
        var service = new DailyMarketDataSymbolRunStateService(repository, Clock.fixed(now, ZoneOffset.UTC));
        var durations = new FeatureStageDurations(12, 0, 34);
        service.completeFeatures(1L, "token", new ChartWindowFeatureGenerationResult(1, 5, 5, 2, durations));
        verify(run).completeFeatures("token", 5, 5, 2, now, durations);
        verify(repository).saveAndFlush(run);
    }
}
