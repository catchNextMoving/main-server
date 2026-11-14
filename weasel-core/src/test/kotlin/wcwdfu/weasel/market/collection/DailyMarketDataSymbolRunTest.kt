package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.domain.FeatureStageDurations
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class DailyMarketDataSymbolRunTest {
    @Test
    fun featureDurationsRemainUnknownUntilSuccessfulCompletion() {
        val run = symbolRun(dailyRun(), "BTCUSDT")
        val start = Instant.parse("2026-09-14T00:00:00Z")
        Assertions.assertThat(run.featurePreparationDurationMs).isNull()
        run.recordSourceCheck(3, 1, true, 6, 18, start, null)
        run.claimPipeline("token", start, start.plusSeconds(600))
        run.completeIngestion("token", 3, 0, 100, start.plusSeconds(1), start.plusSeconds(600))
        run.completeAggregation("token", 10, start.plusSeconds(2), start.plusSeconds(600))
        Assertions.assertThat(run.featureQueueDurationMs).isNull()
        run.completeFeatures(
            "token", 5, 5, 0, start.plusSeconds(5),
            FeatureStageDurations(100, 500, 2000)
        )
        Assertions.assertThat(run.featurePreparationDurationMs).isEqualTo(100)
        Assertions.assertThat(run.featureQueueDurationMs).isEqualTo(500)
        Assertions.assertThat(run.featureWriteDurationMs).isEqualTo(2000)
        Assertions.assertThat<DailyMarketDataRunStatus?>(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.COMPLETED)
        Assertions.assertThatThrownBy(ThrowingCallable { FeatureStageDurations(-1, 0, 0) })
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun readySymbolAndMissingSymbolAdvanceIndependently() {
        val dailyRun = dailyRun()
        val ready = symbolRun(dailyRun, "BTCUSDT")
        val missing = symbolRun(dailyRun, "ETHUSDT")
        val firstCheck = Instant.parse("2026-08-14T00:00:00Z")

        ready.recordSourceCheck(3, 1, true, 3, 6, firstCheck, firstCheck.plus(Duration.ofHours(4)))
        missing.recordSourceCheck(2, 1, true, 3, 6, firstCheck, firstCheck.plus(Duration.ofHours(4)))

        Assertions.assertThat<DailyMarketDataRunStatus?>(ready.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY)
        Assertions.assertThat<DailyMarketDataRunStatus?>(missing.getStatus())
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)

        for (attempt in 2..6) {
            val checkedAt = firstCheck.plus(Duration.ofHours(4L * (attempt - 1)))
            missing.recordSourceCheck(
                2,
                attempt,
                true,
                3,
                6,
                checkedAt,
                checkedAt.plus(Duration.ofHours(4))
            )
            if (attempt == 3) {
                Assertions.assertThat<DailyMarketDataRunStatus?>(missing.getStatus())
                    .isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY)
            }
        }

        Assertions.assertThat<DailyMarketDataRunStatus?>(ready.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY)
        Assertions.assertThat<DailyMarketDataRunStatus?>(missing.getStatus()).isEqualTo(DailyMarketDataRunStatus.STALE)
        Assertions.assertThat(missing.sourceCheckAttemptCount).isEqualTo(6)
        Assertions.assertThat(missing.nextSourceCheckAt).isNull()
    }

    @Test
    fun sourceCheckErrorWaitsForNextPassWithoutConsumingMissingAttempt() {
        val symbolRun = symbolRun(dailyRun(), "BTCUSDT")
        val checkedAt = Instant.parse("2026-08-14T00:00:00Z")

        symbolRun.recordSourceCheck(
            2,
            0,
            1,
            4,
            true,
            3,
            6,
            checkedAt,
            checkedAt.plus(Duration.ofHours(4))
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(symbolRun.getStatus())
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(symbolRun.sourceCheckAttemptCount).isZero()
        Assertions.assertThat(symbolRun.missingFileCount).isZero()
        Assertions.assertThat(symbolRun.checkErrorFileCount).isEqualTo(1)
        Assertions.assertThat(symbolRun.nextSourceCheckAt).isEqualTo(checkedAt.plus(Duration.ofHours(4)))
    }

    @Test
    fun featureCompletionShouldRejectNegativeResultCounts() {
        val symbolRun = symbolRun(dailyRun(), "BTCUSDT")
        val checkedAt = Instant.parse("2026-08-14T00:00:00Z")
        val executionToken = "pipeline-token"

        symbolRun.recordSourceCheck(3, 1, true, 6, 18, checkedAt, null)
        symbolRun.claimPipeline(executionToken, checkedAt, checkedAt.plus(Duration.ofHours(6)))
        symbolRun.completeIngestion(
            executionToken,
            3,
            0,
            313,
            checkedAt.plusSeconds(1),
            checkedAt.plus(Duration.ofHours(6))
        )
        symbolRun.completeAggregation(
            executionToken,
            10,
            checkedAt.plusSeconds(2),
            checkedAt.plus(Duration.ofHours(6))
        )

        Assertions.assertThatThrownBy(ThrowingCallable {
            symbolRun.completeFeatures(
                executionToken,
                -1,
                0,
                0,
                checkedAt.plusSeconds(3)
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("must not be negative")
    }

    @Test
    fun samePipelineStageShouldStopAfterThreeFailedPasses() {
        val symbolRun = symbolRun(dailyRun(), "BTCUSDT")
        val startedAt = Instant.parse("2026-08-14T00:00:00Z")
        symbolRun.recordSourceCheck(3, 1, true, 3, 6, startedAt, null)

        for (failureCount in 1..3) {
            val token = "pipeline-token-" + failureCount
            val attemptedAt = startedAt.plusSeconds(failureCount.toLong())
            Assertions.assertThat(symbolRun.claimPipeline(token, attemptedAt, attemptedAt.plus(Duration.ofHours(6))))
                .isTrue()
            symbolRun.failPipeline(token, "ingestion failed", attemptedAt)

            Assertions.assertThat(symbolRun.consecutivePipelineFailureCount).isEqualTo(failureCount)
            Assertions.assertThat(symbolRun.failureStage).isEqualTo("INGESTING")
            Assertions.assertThat<DailyMarketDataRunStatus?>(symbolRun.getStatus()).isEqualTo(
                if (failureCount < 3)
                    DailyMarketDataRunStatus.FAILED
                else
                    DailyMarketDataRunStatus.RETRY_EXHAUSTED
            )
        }

        Assertions.assertThat(symbolRun.retryExhaustedAt).isNotNull()
        Assertions.assertThat(
            symbolRun.claimPipeline(
                "fourth-token",
                startedAt.plusSeconds(4),
                startedAt.plus(Duration.ofHours(6))
            )
        ).isFalse()
    }

    @Test
    fun pipelineFailureLimitComesFromTheParentRunPolicy() {
        val symbolRun = symbolRun(dailyRun(2), "BTCUSDT")
        val startedAt = Instant.parse("2026-08-14T00:00:00Z")
        symbolRun.recordSourceCheck(3, 1, true, 3, 6, startedAt, null)

        for (failureCount in 1..2) {
            val token = "configured-token-" + failureCount
            val attemptedAt = startedAt.plusSeconds(failureCount.toLong())
            symbolRun.claimPipeline(token, attemptedAt, attemptedAt.plus(Duration.ofHours(6)))
            symbolRun.failPipeline(token, "ingestion failed", attemptedAt)
        }

        Assertions.assertThat(symbolRun.pipelineFailureLimit).isEqualTo(2)
        Assertions.assertThat<DailyMarketDataRunStatus?>(symbolRun.getStatus())
            .isEqualTo(DailyMarketDataRunStatus.RETRY_EXHAUSTED)
    }

    @Test
    fun successfulStageShouldResetConsecutiveFailureCount() {
        val symbolRun = symbolRun(dailyRun(), "BTCUSDT")
        val startedAt = Instant.parse("2026-08-14T00:00:00Z")
        symbolRun.recordSourceCheck(3, 1, true, 3, 6, startedAt, null)
        symbolRun.claimPipeline("first-token", startedAt, startedAt.plus(Duration.ofHours(6)))
        symbolRun.failPipeline("first-token", "ingestion failed", startedAt.plusSeconds(1))

        symbolRun.claimPipeline("second-token", startedAt.plusSeconds(2), startedAt.plus(Duration.ofHours(6)))
        symbolRun.completeIngestion(
            "second-token",
            3,
            0,
            313,
            startedAt.plusSeconds(3),
            startedAt.plus(Duration.ofHours(6))
        )

        Assertions.assertThat(symbolRun.consecutivePipelineFailureCount).isZero()
        Assertions.assertThat(symbolRun.failureStage).isNull()
        Assertions.assertThat(symbolRun.sourceCandleRowCount).isEqualTo(313)

        symbolRun.failPipeline("second-token", "aggregation failed", startedAt.plusSeconds(4))

        Assertions.assertThat(symbolRun.consecutivePipelineFailureCount).isEqualTo(1)
        Assertions.assertThat(symbolRun.failureStage).isEqualTo("AGGREGATING")
    }

    private fun dailyRun(pipelineFailureLimit: Int = 3): DailyMarketDataRun {
        return DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            6,
            18,
            pipelineFailureLimit,
            6
        )
    }

    private fun symbolRun(dailyRun: DailyMarketDataRun?, symbol: String): DailyMarketDataSymbolRun {
        return DailyMarketDataSymbolRun(
            dailyRun!!,
            MarketSymbol(
                Exchange.BINANCE,
                MarketType.SPOT,
                symbol,
                symbol.replace("USDT", ""),
                "USDT",
                MarketSymbolStatus.TRADING
            ),
            3
        )
    }
}
