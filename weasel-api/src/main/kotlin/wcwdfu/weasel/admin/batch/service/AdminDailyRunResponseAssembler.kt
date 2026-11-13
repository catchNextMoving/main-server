package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DataFile
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ExpectedFile
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.StageTimeline

import org.springframework.stereotype.Component
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.datafile.domain.MarketDataFile

@Component
class AdminDailyRunResponseAssembler {
    fun runSummary(run: DailyMarketDataRun, targetDurationMs: Long?): DailyRunSummary {
        return DailyRunSummary(
            run.id,
            run.targetDay,
            run.scopeKey,
            run.status!!.name,
            targetDurationMs,
            run.sourceCheckAttemptCount,
            run.sourceDelayWarningAttempts,
            run.sourceStaleAttempts,
            run.pipelineFailureLimit,
            run.expectedFileCount,
            run.readyFileCount,
            run.missingFileCount,
            run.checkErrorFileCount,
            run.importedFileCount,
            run.failedFileCount,
            run.sourceCandleRowCount,
            run.aggregatedRowCount,
            run.generatedFeatureCount,
            run.affectedFeatureCount,
            run.skippedFeatureCount,
            run.featureRowCount,
            run.totalProcessedRowCount,
            run.failureStage,
            run.errorMessage,
            run.firstSourceCheckedAt,
            run.lastSourceCheckedAt,
            run.nextSourceCheckAt,
            run.sourceReadyAt,
            run.completedAt,
            run.failedAt,
            run.createdAt,
            run.updatedAt
        )
    }

    fun symbolRunSummary(symbolRun: DailyMarketDataSymbolRun): DailySymbolRunSummary {
        val symbol = symbolRun.marketSymbol
        return DailySymbolRunSummary(
            symbolRun.id,
            symbolRun.getDailyRun().id,
            symbol!!.exchangeCode,
            symbol.marketTypeCode,
            symbol.symbol,
            symbol.displayName,
            symbolRun.getStatus().name,
            symbolRun.sourceCheckAttemptCount,
            symbolRun.expectedFileCount,
            symbolRun.readyFileCount,
            symbolRun.missingFileCount,
            symbolRun.checkErrorFileCount,
            symbolRun.pipelineAttemptCount,
            symbolRun.consecutivePipelineFailureCount,
            symbolRun.pipelineFailureLimit,
            symbolRun.importedFileCount,
            symbolRun.failedFileCount,
            symbolRun.sourceCandleRowCount,
            symbolRun.aggregatedRowCount,
            symbolRun.generatedFeatureCount,
            symbolRun.affectedFeatureCount,
            symbolRun.skippedFeatureCount,
            symbolRun.featureRowCount,
            symbolRun.totalProcessedRowCount,
            symbolRun.failureStage,
            symbolRun.errorMessage,
            symbolRun.lastSourceCheckedAt,
            symbolRun.nextSourceCheckAt,
            symbolRun.sourceReadyAt,
            symbolRun.pipelineLeaseUntil,
            symbolRun.completedAt,
            symbolRun.failedAt,
            symbolRun.retryExhaustedAt,
            symbolRun.updatedAt
        )
    }

    fun stageTimeline(symbolRun: DailyMarketDataSymbolRun): StageTimeline {
        return StageTimeline(
            symbolRun.ingestionStartedAt,
            symbolRun.ingestionCompletedAt,
            symbolRun.aggregationStartedAt,
            symbolRun.aggregationCompletedAt,
            symbolRun.featureStartedAt,
            symbolRun.featureCompletedAt,
            symbolRun.featurePreparationDurationMs,
            symbolRun.featureQueueDurationMs,
            symbolRun.featureWriteDurationMs
        )
    }

    fun expectedFile(expectedFile: DailyMarketDataExpectedFile): ExpectedFile {
        val file = expectedFile.marketDataFile
        return ExpectedFile(
            expectedFile.id,
            expectedFile.interval,
            expectedFile.status!!.name,
            expectedFile.checkedAt,
            expectedFile.checkErrorMessage,
            expectedFile.sourceUrl,
            expectedFile.checksumUrl,
            if (file == null) null else dataFile(file)
        )
    }

    private fun dataFile(file: MarketDataFile): DataFile {
        return DataFile(
            file.id,
            file.status!!.name,
            file.attemptCount,
            file.rowCount,
            file.importedRowCount,
            file.deduplicatedRowCount,
            file.ingestionWarningMessage,
            file.errorMessage,
            file.fileSizeBytes,
            file.discoveredAt,
            file.downloadedAt,
            file.claimedAt,
            file.leaseUntil,
            file.nextAttemptAt,
            file.importedAt,
            file.updatedAt
        )
    }
}
