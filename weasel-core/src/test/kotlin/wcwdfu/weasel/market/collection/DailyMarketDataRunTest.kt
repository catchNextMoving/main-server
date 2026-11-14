package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class DailyMarketDataRunTest {
    @Test
    fun sourceCheckRaisesDelayWarningAndContinuesAtConfiguredThreshold() {
        val run = run(2, 6)
        val firstCheck = Instant.parse("2026-08-14T11:00:00Z")

        run.recordSourceCheck(5, true, firstCheck, Duration.ofHours(1))

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(run.sourceCheckAttemptCount).isEqualTo(1)
        Assertions.assertThat(run.missingFileCount).isEqualTo(1)
        Assertions.assertThat(run.canCheckSource(firstCheck.plusSeconds(3599))).isFalse()
        Assertions.assertThat(run.canCheckSource(firstCheck.plusSeconds(3600))).isTrue()

        run.recordSourceCheck(5, true, firstCheck.plusSeconds(3600), Duration.ofHours(1))

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status)
            .isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY)
        Assertions.assertThat(run.sourceCheckAttemptCount).isEqualTo(2)
        Assertions.assertThat(run.canCheckSource(firstCheck.plusSeconds(7199))).isFalse()
        Assertions.assertThat(run.canCheckSource(firstCheck.plusSeconds(7200))).isTrue()
        Assertions.assertThat(run.errorMessage).contains("warning threshold")
    }

    @Test
    fun sourceCheckMarksRunReadyOnlyWhenEveryExpectedFileIsReady() {
        val run = run(12, 6)
        val checkedAt = Instant.parse("2026-08-14T11:00:00Z")

        run.recordSourceCheck(6, true, checkedAt, Duration.ofHours(1))

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status).isEqualTo(DailyMarketDataRunStatus.READY)
        Assertions.assertThat(run.readyFileCount).isEqualTo(6)
        Assertions.assertThat(run.missingFileCount).isZero()
        Assertions.assertThat(run.sourceReadyAt).isEqualTo(checkedAt)
        Assertions.assertThat(run.canCheckSource(checkedAt.plusSeconds(3600))).isFalse()
    }

    @Test
    fun delayedSourceAutomaticallyBecomesReadyAfterWarningThreshold() {
        val run = run(1, 3)
        val firstCheck = Instant.parse("2026-08-14T11:00:00Z")
        run.recordSourceCheck(2, true, firstCheck, Duration.ofHours(1))

        run.recordSourceCheck(3, true, firstCheck.plusSeconds(3600), Duration.ofHours(1))

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status).isEqualTo(DailyMarketDataRunStatus.READY)
        Assertions.assertThat(run.sourceCheckAttemptCount).isEqualTo(2)
        Assertions.assertThat(run.missingFileCount).isZero()
    }

    @Test
    fun checksBeforePublicationDoNotConsumeAttemptAndRespectRetryInterval() {
        val run = run(12, 6)
        val firstCheck = Instant.parse("2026-08-14T11:00:00Z")

        run.recordSourceCheck(0, false, firstCheck, Duration.ofHours(1))

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(run.sourceCheckAttemptCount).isZero()
        Assertions.assertThat(run.sourcePublicationStartedAt).isNull()
        Assertions.assertThat(run.nextSourceCheckAt).isEqualTo(firstCheck.plusSeconds(3600))
        Assertions.assertThat(run.canCheckSource(firstCheck.plusSeconds(3599))).isFalse()
        Assertions.assertThat(run.canCheckSource(firstCheck.plusSeconds(3600))).isTrue()
    }

    @Test
    fun sourceCheckErrorDoesNotCountAsMissingOrConsumePublicationAttempt() {
        val run = run(6, 2)
        val checkedAt = Instant.parse("2026-08-14T11:00:00Z")

        run.recordSourceCheck(1, 0, 1, true, checkedAt, Duration.ofHours(1))

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(run.sourceCheckAttemptCount).isZero()
        Assertions.assertThat(run.readyFileCount).isEqualTo(1)
        Assertions.assertThat(run.missingFileCount).isZero()
        Assertions.assertThat(run.checkErrorFileCount).isEqualTo(1)
        Assertions.assertThat(run.nextSourceCheckAt).isEqualTo(checkedAt.plus(Duration.ofHours(1)))
    }

    @Test
    fun firstPublishedObjectStartsAttemptWindow() {
        val run = run(12, 6)
        val checkedAt = Instant.parse("2026-08-14T11:00:00Z")

        run.recordSourceCheck(0, true, checkedAt, Duration.ofHours(1))

        Assertions.assertThat(run.sourceCheckAttemptCount).isEqualTo(1)
        Assertions.assertThat(run.sourcePublicationStartedAt).isEqualTo(checkedAt)
        Assertions.assertThat(run.nextSourceCheckAt).isEqualTo(checkedAt.plusSeconds(3600))
    }

    @Test
    fun sourceBecomesStaleAtConfiguredAttemptThresholdAndStopsAutomaticChecks() {
        val run = run(3, 6, 6)
        val firstCheck = Instant.parse("2026-08-14T00:00:00Z")

        for (attempt in 0..5) {
            run.recordSourceCheck(
                5,
                true,
                firstCheck.plus(Duration.ofHours(4L * attempt)),
                Duration.ofHours(4)
            )
        }

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status).isEqualTo(DailyMarketDataRunStatus.STALE)
        Assertions.assertThat(run.sourceCheckAttemptCount).isEqualTo(6)
        Assertions.assertThat(run.nextSourceCheckAt).isNull()
        Assertions.assertThat(run.canCheckSource(firstCheck.plus(Duration.ofDays(10)))).isFalse()
        Assertions.assertThat(run.errorMessage).contains("stale threshold")
    }

    @Test
    fun parentRunSummarizesCompletedAndStaleSymbolsWithoutDiscardingCompletedCounts() {
        val run = run(6, 6)
        val checkedAt = Instant.parse("2026-08-14T12:00:00Z")
        run.recordSourceCheck(3, true, checkedAt, Duration.ofHours(4))

        run.summarizeSymbolRuns(
            DailyMarketDataSymbolRunSummary(2, 1, 0, 0, 0, 0, 3, 0, 30, 10, 20, 20, 0),
            checkedAt
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(run.importedFileCount).isEqualTo(3)
        Assertions.assertThat(run.sourceCandleRowCount).isEqualTo(30)
        Assertions.assertThat(run.aggregatedRowCount).isEqualTo(10)
        Assertions.assertThat(run.featureRowCount).isEqualTo(20)
        Assertions.assertThat(run.totalProcessedRowCount).isEqualTo(60)

        run.summarizeSymbolRuns(
            DailyMarketDataSymbolRunSummary(2, 1, 1, 0, 0, 0, 3, 0, 30, 10, 20, 20, 0),
            checkedAt.plusSeconds(1)
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status).isEqualTo(DailyMarketDataRunStatus.STALE)
        Assertions.assertThat(run.importedFileCount).isEqualTo(3)
        Assertions.assertThat(run.errorMessage).contains("1 symbol source group")
    }

    @Test
    fun parentRunShouldStopWhenOnlyCompletedAndRetryExhaustedSymbolsRemain() {
        val run = run(3, 6, 6)
        val summarizedAt = Instant.parse("2026-08-14T12:00:00Z")

        run.summarizeSymbolRuns(
            DailyMarketDataSymbolRunSummary(2, 1, 0, 0, 1, 0, 3, 0, 30, 10, 20, 20, 0),
            summarizedAt
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status)
            .isEqualTo(DailyMarketDataRunStatus.RETRY_EXHAUSTED)
        Assertions.assertThat(run.errorMessage).contains("1 symbol pipeline")
    }

    @Test
    fun staleSummaryClearsRecoveredPipelineFailureMetadata() {
        val run = run(3, 6, 6)
        val summarizedAt = Instant.parse("2026-08-14T12:00:00Z")
        run.summarizeSymbolRuns(
            DailyMarketDataSymbolRunSummary(2, 1, 0, 1, 0, 0, 3, 1, 30, 10, 20, 20, 0),
            summarizedAt
        )
        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status).isEqualTo(DailyMarketDataRunStatus.FAILED)

        run.summarizeSymbolRuns(
            DailyMarketDataSymbolRunSummary(2, 1, 1, 0, 0, 0, 3, 0, 30, 10, 20, 20, 0),
            summarizedAt.plusSeconds(1)
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(run.status).isEqualTo(DailyMarketDataRunStatus.STALE)
        Assertions.assertThat(run.failedAt).isNull()
        Assertions.assertThat(run.failureStage).isNull()
    }

    private fun run(warningAttempts: Int, expectedFiles: Int): DailyMarketDataRun {
        return run(warningAttempts, 18, expectedFiles)
    }

    private fun run(warningAttempts: Int, staleAttempts: Int, expectedFiles: Int): DailyMarketDataRun {
        return DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "BINANCE|SPOT|USDT|1d,1h,5m",
            warningAttempts,
            staleAttempts,
            3,
            expectedFiles
        )
    }
}
