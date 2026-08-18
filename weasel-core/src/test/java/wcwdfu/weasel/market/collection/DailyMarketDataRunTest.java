package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary;

class DailyMarketDataRunTest {

    @Test
    void sourceCheckRaisesDelayWarningAndContinuesAtConfiguredThreshold() {
        DailyMarketDataRun run = run(2, 6);
        Instant firstCheck = Instant.parse("2026-08-14T11:00:00Z");

        run.recordSourceCheck(5, true, firstCheck, Duration.ofHours(1));

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(run.getSourceCheckAttemptCount()).isEqualTo(1);
        assertThat(run.getMissingFileCount()).isEqualTo(1);
        assertThat(run.canCheckSource(firstCheck.plusSeconds(3599))).isFalse();
        assertThat(run.canCheckSource(firstCheck.plusSeconds(3600))).isTrue();

        run.recordSourceCheck(5, true, firstCheck.plusSeconds(3600), Duration.ofHours(1));

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY);
        assertThat(run.getSourceCheckAttemptCount()).isEqualTo(2);
        assertThat(run.canCheckSource(firstCheck.plusSeconds(7199))).isFalse();
        assertThat(run.canCheckSource(firstCheck.plusSeconds(7200))).isTrue();
        assertThat(run.getErrorMessage()).contains("warning threshold");
    }

    @Test
    void sourceCheckMarksRunReadyOnlyWhenEveryExpectedFileIsReady() {
        DailyMarketDataRun run = run(12, 6);
        Instant checkedAt = Instant.parse("2026-08-14T11:00:00Z");

        run.recordSourceCheck(6, true, checkedAt, Duration.ofHours(1));

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY);
        assertThat(run.getReadyFileCount()).isEqualTo(6);
        assertThat(run.getMissingFileCount()).isZero();
        assertThat(run.getSourceReadyAt()).isEqualTo(checkedAt);
        assertThat(run.canCheckSource(checkedAt.plusSeconds(3600))).isFalse();
    }

    @Test
    void delayedSourceAutomaticallyBecomesReadyAfterWarningThreshold() {
        DailyMarketDataRun run = run(1, 3);
        Instant firstCheck = Instant.parse("2026-08-14T11:00:00Z");
        run.recordSourceCheck(2, true, firstCheck, Duration.ofHours(1));

        run.recordSourceCheck(3, true, firstCheck.plusSeconds(3600), Duration.ofHours(1));

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY);
        assertThat(run.getSourceCheckAttemptCount()).isEqualTo(2);
        assertThat(run.getMissingFileCount()).isZero();
    }

    @Test
    void checksBeforePublicationDoNotConsumeAttemptAndRespectRetryInterval() {
        DailyMarketDataRun run = run(12, 6);
        Instant firstCheck = Instant.parse("2026-08-14T11:00:00Z");

        run.recordSourceCheck(0, false, firstCheck, Duration.ofHours(1));

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(run.getSourceCheckAttemptCount()).isZero();
        assertThat(run.getSourcePublicationStartedAt()).isNull();
        assertThat(run.getNextSourceCheckAt()).isEqualTo(firstCheck.plusSeconds(3600));
        assertThat(run.canCheckSource(firstCheck.plusSeconds(3599))).isFalse();
        assertThat(run.canCheckSource(firstCheck.plusSeconds(3600))).isTrue();
    }

    @Test
    void sourceCheckErrorDoesNotCountAsMissingOrConsumePublicationAttempt() {
        DailyMarketDataRun run = run(6, 2);
        Instant checkedAt = Instant.parse("2026-08-14T11:00:00Z");

        run.recordSourceCheck(1, 0, 1, true, checkedAt, Duration.ofHours(1));

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(run.getSourceCheckAttemptCount()).isZero();
        assertThat(run.getReadyFileCount()).isEqualTo(1);
        assertThat(run.getMissingFileCount()).isZero();
        assertThat(run.getCheckErrorFileCount()).isEqualTo(1);
        assertThat(run.getNextSourceCheckAt()).isEqualTo(checkedAt.plus(Duration.ofHours(1)));
    }

    @Test
    void firstPublishedObjectStartsAttemptWindow() {
        DailyMarketDataRun run = run(12, 6);
        Instant checkedAt = Instant.parse("2026-08-14T11:00:00Z");

        run.recordSourceCheck(0, true, checkedAt, Duration.ofHours(1));

        assertThat(run.getSourceCheckAttemptCount()).isEqualTo(1);
        assertThat(run.getSourcePublicationStartedAt()).isEqualTo(checkedAt);
        assertThat(run.getNextSourceCheckAt()).isEqualTo(checkedAt.plusSeconds(3600));
    }

    @Test
    void sourceBecomesStaleAtConfiguredAttemptThresholdAndStopsAutomaticChecks() {
        DailyMarketDataRun run = run(3, 6, 6);
        Instant firstCheck = Instant.parse("2026-08-14T00:00:00Z");

        for (int attempt = 0; attempt < 6; attempt++) {
            run.recordSourceCheck(
                5,
                true,
                firstCheck.plus(Duration.ofHours(4L * attempt)),
                Duration.ofHours(4)
            );
        }

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.STALE);
        assertThat(run.getSourceCheckAttemptCount()).isEqualTo(6);
        assertThat(run.getNextSourceCheckAt()).isNull();
        assertThat(run.canCheckSource(firstCheck.plus(Duration.ofDays(10)))).isFalse();
        assertThat(run.getErrorMessage()).contains("stale threshold");
    }

    @Test
    void pipelineShouldAdvanceOnlyAfterEachStageCompletes() {
        DailyMarketDataRun run = readyRun();
        Instant startedAt = Instant.parse("2026-08-14T12:00:00Z");
        String token = "pipeline-token";

        assertThat(run.claimPipeline(token, startedAt, startedAt.plusSeconds(3600))).isTrue();
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.INGESTING);

        run.recordIngestionProgress(token, 6, 0);
        run.completeIngestion(token, 6, 0, startedAt.plusSeconds(10), startedAt.plusSeconds(3610));
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.AGGREGATING);

        run.completeAggregation(token, 12, startedAt.plusSeconds(20), startedAt.plusSeconds(3620));
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.GENERATING_FEATURES);

        run.completeFeatures(token, 30, 20, 10, startedAt.plusSeconds(30));
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.COMPLETED);
        assertThat(run.getPipelineExecutionToken()).isNull();
        assertThat(run.getImportedFileCount()).isEqualTo(6);
        assertThat(run.getAggregatedRowCount()).isEqualTo(12);
        assertThat(run.getGeneratedFeatureCount()).isEqualTo(30);
    }

    @Test
    void failedPipelineShouldResumeFromFirstIncompleteStage() {
        DailyMarketDataRun run = readyRun();
        Instant firstStart = Instant.parse("2026-08-14T12:00:00Z");
        run.claimPipeline("first-token", firstStart, firstStart.plusSeconds(3600));
        run.completeIngestion("first-token", 6, 0, firstStart.plusSeconds(10), firstStart.plusSeconds(3610));
        run.failPipeline("first-token", "aggregation failed", firstStart.plusSeconds(20));

        boolean claimed = run.claimPipeline(
            "second-token",
            firstStart.plusSeconds(30),
            firstStart.plusSeconds(3630)
        );

        assertThat(claimed).isTrue();
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.AGGREGATING);
        assertThat(run.getPipelineAttemptCount()).isEqualTo(2);
        assertThat(run.getFailureStage()).isNull();
    }

    @Test
    void activePipelineLeaseShouldRejectConcurrentExecution() {
        DailyMarketDataRun run = readyRun();
        Instant firstStart = Instant.parse("2026-08-14T12:00:00Z");
        run.claimPipeline("first-token", firstStart, firstStart.plusSeconds(3600));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> run.claimPipeline(
            "second-token",
            firstStart.plusSeconds(60),
            firstStart.plusSeconds(3660)
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("active lease");
    }

    @Test
    void parentRunSummarizesCompletedAndStaleSymbolsWithoutDiscardingCompletedCounts() {
        DailyMarketDataRun run = run(6, 6);
        Instant checkedAt = Instant.parse("2026-08-14T12:00:00Z");
        run.recordSourceCheck(3, true, checkedAt, Duration.ofHours(4));

        run.summarizeSymbolRuns(
            new DailyMarketDataSymbolRunSummary(2, 1, 0, 0, 0, 0, 3, 0, 30, 10, 20, 20, 0),
            checkedAt
        );

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(run.getImportedFileCount()).isEqualTo(3);
        assertThat(run.getSourceCandleRowCount()).isEqualTo(30);
        assertThat(run.getAggregatedRowCount()).isEqualTo(10);
        assertThat(run.getFeatureRowCount()).isEqualTo(20);
        assertThat(run.getTotalProcessedRowCount()).isEqualTo(60);

        run.summarizeSymbolRuns(
            new DailyMarketDataSymbolRunSummary(2, 1, 1, 0, 0, 0, 3, 0, 30, 10, 20, 20, 0),
            checkedAt.plusSeconds(1)
        );

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.STALE);
        assertThat(run.getImportedFileCount()).isEqualTo(3);
        assertThat(run.getErrorMessage()).contains("1 symbol source group");
    }

    @Test
    void parentRunShouldStopWhenOnlyCompletedAndRetryExhaustedSymbolsRemain() {
        DailyMarketDataRun run = run(3, 6, 6);
        Instant summarizedAt = Instant.parse("2026-08-14T12:00:00Z");

        run.summarizeSymbolRuns(
            new DailyMarketDataSymbolRunSummary(2, 1, 0, 0, 1, 0, 3, 0, 30, 10, 20, 20, 0),
            summarizedAt
        );

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.RETRY_EXHAUSTED);
        assertThat(run.getErrorMessage()).contains("1 symbol pipeline");
    }

    @Test
    void staleSummaryClearsRecoveredPipelineFailureMetadata() {
        DailyMarketDataRun run = run(3, 6, 6);
        Instant summarizedAt = Instant.parse("2026-08-14T12:00:00Z");
        run.summarizeSymbolRuns(
            new DailyMarketDataSymbolRunSummary(2, 1, 0, 1, 0, 0, 3, 1, 30, 10, 20, 20, 0),
            summarizedAt
        );
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.FAILED);

        run.summarizeSymbolRuns(
            new DailyMarketDataSymbolRunSummary(2, 1, 1, 0, 0, 0, 3, 0, 30, 10, 20, 20, 0),
            summarizedAt.plusSeconds(1)
        );

        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.STALE);
        assertThat(run.getFailedAt()).isNull();
        assertThat(run.getFailureStage()).isNull();
    }

    private DailyMarketDataRun readyRun() {
        DailyMarketDataRun run = run(12, 6);
        run.recordSourceCheck(6, true, Instant.parse("2026-08-14T11:00:00Z"), Duration.ofHours(1));
        return run;
    }

    private DailyMarketDataRun run(int warningAttempts, int expectedFiles) {
        return run(warningAttempts, 18, expectedFiles);
    }

    private DailyMarketDataRun run(int warningAttempts, int staleAttempts, int expectedFiles) {
        return new DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "BINANCE|SPOT|USDT|1d,1h,5m",
            warningAttempts,
            staleAttempts,
            3,
            expectedFiles
        );
    }
}
