package wcwdfu.weasel.admin.batch.service;

import org.springframework.stereotype.Component;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DataFile;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ExpectedFile;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.StageTimeline;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Component
public class AdminDailyRunResponseAssembler {

    public DailyRunSummary runSummary(DailyMarketDataRun run, Long targetDurationMs) {
        return new DailyRunSummary(
            run.getId(),
            run.getTargetDay(),
            run.getScopeKey(),
            run.getStatus().name(),
            targetDurationMs,
            run.getSourceCheckAttemptCount(),
            run.getSourceDelayWarningAttempts(),
            run.getSourceStaleAttempts(),
            run.getPipelineFailureLimit(),
            run.getExpectedFileCount(),
            run.getReadyFileCount(),
            run.getMissingFileCount(),
            run.getCheckErrorFileCount(),
            run.getImportedFileCount(),
            run.getFailedFileCount(),
            run.getSourceCandleRowCount(),
            run.getAggregatedRowCount(),
            run.getGeneratedFeatureCount(),
            run.getAffectedFeatureCount(),
            run.getSkippedFeatureCount(),
            run.getFeatureRowCount(),
            run.getTotalProcessedRowCount(),
            run.getFailureStage(),
            run.getErrorMessage(),
            run.getFirstSourceCheckedAt(),
            run.getLastSourceCheckedAt(),
            run.getNextSourceCheckAt(),
            run.getSourceReadyAt(),
            run.getCompletedAt(),
            run.getFailedAt(),
            run.getCreatedAt(),
            run.getUpdatedAt()
        );
    }

    public DailySymbolRunSummary symbolRunSummary(DailyMarketDataSymbolRun symbolRun) {
        MarketSymbol symbol = symbolRun.getMarketSymbol();
        return new DailySymbolRunSummary(
            symbolRun.getId(),
            symbolRun.getDailyRun().getId(),
            symbol.getExchangeCode(),
            symbol.getMarketTypeCode(),
            symbol.getSymbol(),
            symbol.getDisplayName(),
            symbolRun.getStatus().name(),
            symbolRun.getSourceCheckAttemptCount(),
            symbolRun.getExpectedFileCount(),
            symbolRun.getReadyFileCount(),
            symbolRun.getMissingFileCount(),
            symbolRun.getCheckErrorFileCount(),
            symbolRun.getPipelineAttemptCount(),
            symbolRun.getConsecutivePipelineFailureCount(),
            symbolRun.getPipelineFailureLimit(),
            symbolRun.getImportedFileCount(),
            symbolRun.getFailedFileCount(),
            symbolRun.getSourceCandleRowCount(),
            symbolRun.getAggregatedRowCount(),
            symbolRun.getGeneratedFeatureCount(),
            symbolRun.getAffectedFeatureCount(),
            symbolRun.getSkippedFeatureCount(),
            symbolRun.getFeatureRowCount(),
            symbolRun.getTotalProcessedRowCount(),
            symbolRun.getFailureStage(),
            symbolRun.getErrorMessage(),
            symbolRun.getLastSourceCheckedAt(),
            symbolRun.getNextSourceCheckAt(),
            symbolRun.getSourceReadyAt(),
            symbolRun.getPipelineLeaseUntil(),
            symbolRun.getCompletedAt(),
            symbolRun.getFailedAt(),
            symbolRun.getRetryExhaustedAt(),
            symbolRun.getUpdatedAt()
        );
    }

    public StageTimeline stageTimeline(DailyMarketDataSymbolRun symbolRun) {
        return new StageTimeline(
            symbolRun.getIngestionStartedAt(),
            symbolRun.getIngestionCompletedAt(),
            symbolRun.getAggregationStartedAt(),
            symbolRun.getAggregationCompletedAt(),
            symbolRun.getFeatureStartedAt(),
            symbolRun.getFeatureCompletedAt(),
            symbolRun.getFeaturePreparationDurationMs(),
            symbolRun.getFeatureQueueDurationMs(),
            symbolRun.getFeatureWriteDurationMs()
        );
    }

    public ExpectedFile expectedFile(DailyMarketDataExpectedFile expectedFile) {
        MarketDataFile file = expectedFile.getMarketDataFile();
        return new ExpectedFile(
            expectedFile.getId(),
            expectedFile.getInterval(),
            expectedFile.getStatus().name(),
            expectedFile.getCheckedAt(),
            expectedFile.getCheckErrorMessage(),
            expectedFile.getSourceUrl(),
            expectedFile.getChecksumUrl(),
            file == null ? null : dataFile(file)
        );
    }

    private DataFile dataFile(MarketDataFile file) {
        return new DataFile(
            file.getId(),
            file.getStatus().name(),
            file.getAttemptCount(),
            file.getRowCount(),
            file.getImportedRowCount(),
            file.getDeduplicatedRowCount(),
            file.getIngestionWarningMessage(),
            file.getErrorMessage(),
            file.getFileSizeBytes(),
            file.getDiscoveredAt(),
            file.getDownloadedAt(),
            file.getClaimedAt(),
            file.getLeaseUntil(),
            file.getNextAttemptAt(),
            file.getImportedAt(),
            file.getUpdatedAt()
        );
    }
}
