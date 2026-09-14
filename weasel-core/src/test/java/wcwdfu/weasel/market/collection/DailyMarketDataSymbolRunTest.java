package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataSymbolRunTest {

    @Test
    void featureDurationsRemainUnknownUntilSuccessfulCompletion() {
        var run = symbolRun(dailyRun(), "BTCUSDT");
        var start = Instant.parse("2026-09-14T00:00:00Z");
        assertThat(run.getFeaturePreparationDurationMs()).isNull();
        run.recordSourceCheck(3, 1, true, 6, 18, start, null);
        run.claimPipeline("token", start, start.plusSeconds(600));
        run.completeIngestion("token", 3, 0, 100, start.plusSeconds(1), start.plusSeconds(600));
        run.completeAggregation("token", 10, start.plusSeconds(2), start.plusSeconds(600));
        assertThat(run.getFeatureQueueDurationMs()).isNull();
        run.completeFeatures("token", 5, 5, 0, start.plusSeconds(5),
            new wcwdfu.weasel.market.collection.domain.FeatureStageDurations(100, 500, 2000));
        assertThat(run.getFeaturePreparationDurationMs()).isEqualTo(100);
        assertThat(run.getFeatureQueueDurationMs()).isEqualTo(500);
        assertThat(run.getFeatureWriteDurationMs()).isEqualTo(2000);
        assertThat(run.getStatus()).isEqualTo(DailyMarketDataRunStatus.COMPLETED);
        assertThatThrownBy(() -> new wcwdfu.weasel.market.collection.domain.FeatureStageDurations(-1, 0, 0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readySymbolAndMissingSymbolAdvanceIndependently() {
        DailyMarketDataRun dailyRun = dailyRun();
        DailyMarketDataSymbolRun ready = symbolRun(dailyRun, "BTCUSDT");
        DailyMarketDataSymbolRun missing = symbolRun(dailyRun, "ETHUSDT");
        Instant firstCheck = Instant.parse("2026-08-14T00:00:00Z");

        ready.recordSourceCheck(3, 1, true, 3, 6, firstCheck, firstCheck.plus(Duration.ofHours(4)));
        missing.recordSourceCheck(2, 1, true, 3, 6, firstCheck, firstCheck.plus(Duration.ofHours(4)));

        assertThat(ready.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY);
        assertThat(missing.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);

        for (int attempt = 2; attempt <= 6; attempt++) {
            Instant checkedAt = firstCheck.plus(Duration.ofHours(4L * (attempt - 1)));
            missing.recordSourceCheck(
                2,
                attempt,
                true,
                3,
                6,
                checkedAt,
                checkedAt.plus(Duration.ofHours(4))
            );
            if (attempt == 3) {
                assertThat(missing.getStatus()).isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY);
            }
        }

        assertThat(ready.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY);
        assertThat(missing.getStatus()).isEqualTo(DailyMarketDataRunStatus.STALE);
        assertThat(missing.getSourceCheckAttemptCount()).isEqualTo(6);
        assertThat(missing.getNextSourceCheckAt()).isNull();
    }

    @Test
    void sourceCheckErrorWaitsForNextPassWithoutConsumingMissingAttempt() {
        DailyMarketDataSymbolRun symbolRun = symbolRun(dailyRun(), "BTCUSDT");
        Instant checkedAt = Instant.parse("2026-08-14T00:00:00Z");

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
        );

        assertThat(symbolRun.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(symbolRun.getSourceCheckAttemptCount()).isZero();
        assertThat(symbolRun.getMissingFileCount()).isZero();
        assertThat(symbolRun.getCheckErrorFileCount()).isEqualTo(1);
        assertThat(symbolRun.getNextSourceCheckAt()).isEqualTo(checkedAt.plus(Duration.ofHours(4)));
    }

    @Test
    void featureCompletionShouldRejectNegativeResultCounts() {
        DailyMarketDataSymbolRun symbolRun = symbolRun(dailyRun(), "BTCUSDT");
        Instant checkedAt = Instant.parse("2026-08-14T00:00:00Z");
        String executionToken = "pipeline-token";

        symbolRun.recordSourceCheck(3, 1, true, 6, 18, checkedAt, null);
        symbolRun.claimPipeline(executionToken, checkedAt, checkedAt.plus(Duration.ofHours(6)));
        symbolRun.completeIngestion(
            executionToken,
            3,
            0,
            313,
            checkedAt.plusSeconds(1),
            checkedAt.plus(Duration.ofHours(6))
        );
        symbolRun.completeAggregation(
            executionToken,
            10,
            checkedAt.plusSeconds(2),
            checkedAt.plus(Duration.ofHours(6))
        );

        assertThatThrownBy(() -> symbolRun.completeFeatures(
            executionToken,
            -1,
            0,
            0,
            checkedAt.plusSeconds(3)
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("must not be negative");
    }

    @Test
    void samePipelineStageShouldStopAfterThreeFailedPasses() {
        DailyMarketDataSymbolRun symbolRun = symbolRun(dailyRun(), "BTCUSDT");
        Instant startedAt = Instant.parse("2026-08-14T00:00:00Z");
        symbolRun.recordSourceCheck(3, 1, true, 3, 6, startedAt, null);

        for (int failureCount = 1; failureCount <= 3; failureCount++) {
            String token = "pipeline-token-" + failureCount;
            Instant attemptedAt = startedAt.plusSeconds(failureCount);
            assertThat(symbolRun.claimPipeline(token, attemptedAt, attemptedAt.plus(Duration.ofHours(6))))
                .isTrue();
            symbolRun.failPipeline(token, "ingestion failed", attemptedAt);

            assertThat(symbolRun.getConsecutivePipelineFailureCount()).isEqualTo(failureCount);
            assertThat(symbolRun.getFailureStage()).isEqualTo("INGESTING");
            assertThat(symbolRun.getStatus()).isEqualTo(
                failureCount < 3
                    ? DailyMarketDataRunStatus.FAILED
                    : DailyMarketDataRunStatus.RETRY_EXHAUSTED
            );
        }

        assertThat(symbolRun.getRetryExhaustedAt()).isNotNull();
        assertThat(symbolRun.claimPipeline(
            "fourth-token",
            startedAt.plusSeconds(4),
            startedAt.plus(Duration.ofHours(6))
        )).isFalse();
    }

    @Test
    void pipelineFailureLimitComesFromTheParentRunPolicy() {
        DailyMarketDataSymbolRun symbolRun = symbolRun(dailyRun(2), "BTCUSDT");
        Instant startedAt = Instant.parse("2026-08-14T00:00:00Z");
        symbolRun.recordSourceCheck(3, 1, true, 3, 6, startedAt, null);

        for (int failureCount = 1; failureCount <= 2; failureCount++) {
            String token = "configured-token-" + failureCount;
            Instant attemptedAt = startedAt.plusSeconds(failureCount);
            symbolRun.claimPipeline(token, attemptedAt, attemptedAt.plus(Duration.ofHours(6)));
            symbolRun.failPipeline(token, "ingestion failed", attemptedAt);
        }

        assertThat(symbolRun.getPipelineFailureLimit()).isEqualTo(2);
        assertThat(symbolRun.getStatus()).isEqualTo(DailyMarketDataRunStatus.RETRY_EXHAUSTED);
    }

    @Test
    void successfulStageShouldResetConsecutiveFailureCount() {
        DailyMarketDataSymbolRun symbolRun = symbolRun(dailyRun(), "BTCUSDT");
        Instant startedAt = Instant.parse("2026-08-14T00:00:00Z");
        symbolRun.recordSourceCheck(3, 1, true, 3, 6, startedAt, null);
        symbolRun.claimPipeline("first-token", startedAt, startedAt.plus(Duration.ofHours(6)));
        symbolRun.failPipeline("first-token", "ingestion failed", startedAt.plusSeconds(1));

        symbolRun.claimPipeline("second-token", startedAt.plusSeconds(2), startedAt.plus(Duration.ofHours(6)));
        symbolRun.completeIngestion(
            "second-token",
            3,
            0,
            313,
            startedAt.plusSeconds(3),
            startedAt.plus(Duration.ofHours(6))
        );

        assertThat(symbolRun.getConsecutivePipelineFailureCount()).isZero();
        assertThat(symbolRun.getFailureStage()).isNull();
        assertThat(symbolRun.getSourceCandleRowCount()).isEqualTo(313);

        symbolRun.failPipeline("second-token", "aggregation failed", startedAt.plusSeconds(4));

        assertThat(symbolRun.getConsecutivePipelineFailureCount()).isEqualTo(1);
        assertThat(symbolRun.getFailureStage()).isEqualTo("AGGREGATING");
    }

    private DailyMarketDataRun dailyRun() {
        return dailyRun(3);
    }

    private DailyMarketDataRun dailyRun(int pipelineFailureLimit) {
        return new DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            6,
            18,
            pipelineFailureLimit,
            6
        );
    }

    private DailyMarketDataSymbolRun symbolRun(DailyMarketDataRun dailyRun, String symbol) {
        return new DailyMarketDataSymbolRun(
            dailyRun,
            new MarketSymbol(
                Exchange.BINANCE,
                MarketType.SPOT,
                symbol,
                symbol.replace("USDT", ""),
                "USDT",
                MarketSymbolStatus.TRADING
            ),
            3
        );
    }
}
