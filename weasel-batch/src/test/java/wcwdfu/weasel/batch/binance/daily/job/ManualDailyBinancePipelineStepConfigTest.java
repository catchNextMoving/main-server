package wcwdfu.weasel.batch.binance.daily.job;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult;

class ManualDailyBinancePipelineStepConfigTest {

    @Test
    void partialSymbolCompletionIsACompletedExecutionWithWarnings() {
        DailyMarketDataCoordinatorResult result = result(0, 1_089, 17);

        assertThat(ManualDailyBinancePipelineStepConfig.hasCompletedWork(result)).isTrue();
    }

    @Test
    void executionWithNoCompletedRunOrSymbolFails() {
        DailyMarketDataCoordinatorResult result = result(0, 0, 17);

        assertThat(ManualDailyBinancePipelineStepConfig.hasCompletedWork(result)).isFalse();
    }

    private DailyMarketDataCoordinatorResult result(
        int completedRunCount,
        int completedSymbolCount,
        int pendingSymbolCount
    ) {
        return new DailyMarketDataCoordinatorResult(
            1, completedRunCount, 1, 0, 0, 0,
            completedSymbolCount + pendingSymbolCount,
            completedSymbolCount, 0, 0, 0, pendingSymbolCount,
            3_318, 3_267, 51, 0, 3_267, 0, 340_857L, 186_545,
            25_477L, 43_500L, 29_564L,
            List.of(LocalDate.parse("2026-08-01"))
        );
    }
}
