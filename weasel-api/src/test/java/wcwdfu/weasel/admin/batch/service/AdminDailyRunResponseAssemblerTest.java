package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;

class AdminDailyRunResponseAssemblerTest {
    @Test
    void timelinePreservesUnknownDurationsAndMeasuredZero() {
        var run = mock(DailyMarketDataSymbolRun.class);
        when(run.getFeaturePreparationDurationMs()).thenReturn(null);
        when(run.getFeatureQueueDurationMs()).thenReturn(null);
        when(run.getFeatureWriteDurationMs()).thenReturn(null);
        var assembler = new AdminDailyRunResponseAssembler();
        assertThat(assembler.stageTimeline(run).featureQueueDurationMs()).isNull();
        when(run.getFeaturePreparationDurationMs()).thenReturn(12L);
        when(run.getFeatureQueueDurationMs()).thenReturn(0L);
        when(run.getFeatureWriteDurationMs()).thenReturn(34L);
        var timeline = assembler.stageTimeline(run);
        assertThat(timeline.featurePreparationDurationMs()).isEqualTo(12);
        assertThat(timeline.featureQueueDurationMs()).isZero();
        assertThat(timeline.featureWriteDurationMs()).isEqualTo(34);
    }
}
