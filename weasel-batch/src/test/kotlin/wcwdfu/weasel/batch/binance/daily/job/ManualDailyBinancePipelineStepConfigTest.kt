package wcwdfu.weasel.batch.binance.daily.job

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult
import java.time.LocalDate

class ManualDailyBinancePipelineStepConfigTest {
    @Test
    fun partialSymbolCompletionIsACompletedExecutionWithWarnings() {
        val result = result(0, 1089, 17)

        Assertions.assertThat(ManualDailyBinancePipelineStepConfig.hasCompletedWork(result)).isTrue()
    }

    @Test
    fun executionWithNoCompletedRunOrSymbolFails() {
        val result = result(0, 0, 17)

        Assertions.assertThat(ManualDailyBinancePipelineStepConfig.hasCompletedWork(result)).isFalse()
    }

    private fun result(
        completedRunCount: Int,
        completedSymbolCount: Int,
        pendingSymbolCount: Int
    ): DailyMarketDataCoordinatorResult {
        return DailyMarketDataCoordinatorResult(
            1, completedRunCount, 1, 0, 0, 0,
            completedSymbolCount + pendingSymbolCount,
            completedSymbolCount, 0, 0, 0, pendingSymbolCount,
            3318, 3267, 51, 0, 3267, 0, 340857L, 186545,
            25477L, 43500L, 29564L,
            java.util.List.of<LocalDate>(LocalDate.parse("2026-08-01"))
        )
    }
}
