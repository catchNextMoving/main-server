package wcwdfu.weasel.admin.batch.service

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun

class AdminDailyRunResponseAssemblerTest {
    @Test
    fun timelinePreservesUnknownDurationsAndMeasuredZero() {
        val run: DailyMarketDataSymbolRun =
            Mockito.mock<DailyMarketDataSymbolRun>(DailyMarketDataSymbolRun::class.java)
        org.mockito.kotlin.whenever(run.featurePreparationDurationMs).thenReturn(null)
        org.mockito.kotlin.whenever(run.featureQueueDurationMs).thenReturn(null)
        org.mockito.kotlin.whenever(run.featureWriteDurationMs).thenReturn(null)
        val assembler = AdminDailyRunResponseAssembler()
        Assertions.assertThat(assembler.stageTimeline(run).featureQueueDurationMs).isNull()
        org.mockito.kotlin.whenever(run.featurePreparationDurationMs).thenReturn(12L)
        org.mockito.kotlin.whenever(run.featureQueueDurationMs).thenReturn(0L)
        org.mockito.kotlin.whenever(run.featureWriteDurationMs).thenReturn(34L)
        val timeline = assembler.stageTimeline(run)
        Assertions.assertThat(timeline.featurePreparationDurationMs).isEqualTo(12)
        Assertions.assertThat(timeline.featureQueueDurationMs).isZero()
        Assertions.assertThat(timeline.featureWriteDurationMs).isEqualTo(34)
    }
}
