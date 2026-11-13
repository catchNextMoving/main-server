package wcwdfu.weasel.market.recovery

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant
import java.time.YearMonth

class HistoricalMonthRecoveryTaskTest {
    @Test
    fun shouldResumeFromFirstIncompleteStageAfterFailure() {
        val task = task()
        task.refreshSourceManifest(3)
        val startedAt = Instant.parse("2026-08-20T00:00:00Z")
        Assertions.assertThat(task.claim("token-1", startedAt, startedAt.plusSeconds(600))).isTrue()
        Assertions.assertThat<HistoricalMonthRecoveryStatus?>(task.getStatus())
            .isEqualTo(HistoricalMonthRecoveryStatus.INGESTING)

        task.completeIngestion("token-1", 3, 0, 100L, startedAt.plusSeconds(10), startedAt.plusSeconds(610))
        task.fail("token-1", "aggregation failed", startedAt.plusSeconds(20))

        Assertions.assertThat(task.claim("token-2", startedAt.plusSeconds(30), startedAt.plusSeconds(630))).isTrue()
        Assertions.assertThat<HistoricalMonthRecoveryStatus?>(task.getStatus())
            .isEqualTo(HistoricalMonthRecoveryStatus.AGGREGATING)
        Assertions.assertThat(task.ingestionCompletedAt).isNotNull()
    }

    @Test
    fun shouldNotClaimTaskUntilAllThreeMonthlyFilesExist() {
        val task = task()
        val now = Instant.parse("2026-08-20T00:00:00Z")

        task.refreshSourceManifest(2)

        Assertions.assertThat<HistoricalMonthRecoveryStatus?>(task.getStatus())
            .isEqualTo(HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE)
        Assertions.assertThat(task.claim("token", now, now.plusSeconds(600))).isFalse()
    }

    private fun task(): HistoricalMonthRecoveryTask {
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "OLDUSDT",
            "OLD",
            "USDT",
            MarketSymbolStatus.UNKNOWN
        )
        return HistoricalMonthRecoveryTask(symbol, YearMonth.parse("2023-07"), 3)
    }
}
