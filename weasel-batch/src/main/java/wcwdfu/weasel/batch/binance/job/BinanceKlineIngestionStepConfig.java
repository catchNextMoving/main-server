package wcwdfu.weasel.batch.binance.job;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.discovery.BinanceMonthlyDiscoveryService;
import wcwdfu.weasel.batch.binance.discovery.DailyKlineSourceReadinessService;
import wcwdfu.weasel.batch.binance.discovery.DailySymbolCatalogSynchronizationService;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionResult;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckResult;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureResult;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.BinancePendingIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.binance.pipeline.DailyMarketDataCoordinatorService;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationService;

@Configuration
public class BinanceKlineIngestionStepConfig {

    @Bean
    Step discoverMonthlyKlineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinanceMonthlyDiscoveryService monthlyDiscoveryService
    ) {
        return new StepBuilder("discoverMonthlyKlineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinanceMonthlyDiscoveryRequest request = BinanceMonthlyDiscoveryRequest.from(environment);
                BinanceMonthlyDiscoveryResult result = monthlyDiscoveryService.discover(request);
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("scannedFileCount", result.scannedFileCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("createdFileCount", result.createdFileCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("existingFileCount", result.existingFileCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step ingestPendingKlineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinancePendingIngestionService pendingIngestionService
    ) {
        return new StepBuilder("ingestPendingKlineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinancePendingIngestionRequest request = BinancePendingIngestionRequest.from(environment);
                BinancePendingIngestionResult result = pendingIngestionService.ingest(request);
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("selectedFileCount", result.selectedFileCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("importedFileCount", result.importedFileCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("failedFileCount", result.failedFileCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("parsedRowCount", result.parsedRowCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("affectedRowCount", result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step ingestSingleKlineFileStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinanceKlineIngestionService ingestionService
    ) {
        return new StepBuilder("ingestSingleKlineFileStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinanceKlineIngestionRequest request = BinanceKlineIngestionRequest.from(environment);
                BinanceKlineIngestionResult result = ingestionService.ingest(request);
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putString("sourceUrl", result.sourceUrl());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("parsedRowCount", result.parsedRowCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("affectedRowCount", result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step ensureCandlePartitionsStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        KlineCandlePartitionManager partitionManager
    ) {
        return new StepBuilder("ensureCandlePartitionsStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                KlineCandlePartitionEnsureRequest request = KlineCandlePartitionEnsureRequest.from(environment);
                KlineCandlePartitionEnsureResult result = new KlineCandlePartitionEnsureResult(
                    partitionManager.ensureMonthlyPartitions(request.startMonth(), request.endMonth())
                );
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("ensuredMonthCount", result.ensuredMonthCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step aggregateKlineCandlesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        KlineCandleAggregationService aggregationService
    ) {
        return new StepBuilder("aggregateKlineCandlesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                KlineCandleAggregationRequest request = KlineCandleAggregationRequest.from(environment);
                KlineCandleAggregationResult result = aggregationService.aggregate(request);
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("affectedRowCount", result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step generateChartWindowFeaturesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        ChartWindowFeatureGenerationService featureGenerationService
    ) {
        return new StepBuilder("generateChartWindowFeaturesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                ChartWindowFeatureGenerationRequest request = ChartWindowFeatureGenerationRequest.from(environment);
                ChartWindowFeatureGenerationResult result = featureGenerationService.generate(request);
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("selectedSymbolCount", result.selectedSymbolCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putLong("generatedWindowCount", result.generatedWindowCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putLong("affectedRowCount", result.affectedRowCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putLong("skippedWindowCount", result.skippedWindowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step syncBinanceSymbolCatalogStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        DailySymbolCatalogSynchronizationService dailyCatalogSyncService
    ) {
        return new StepBuilder("syncBinanceSymbolCatalogStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinanceSymbolCatalogSyncRequest request = BinanceSymbolCatalogSyncRequest.from(environment);
                BinanceSymbolCatalogSyncResult result = dailyCatalogSyncService.synchronize(
                    request,
                    DailyKlineSourceCheckRequest.from(environment)
                );
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("observedSymbolCount", result.observedSymbolCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("createdSymbolCount", result.createdSymbolCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("updatedSymbolCount", result.updatedSymbolCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("statusChangedSymbolCount", result.statusChangedSymbolCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("missingSymbolCount", result.missingSymbolCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("delistedByAbsenceCount", result.delistedByAbsenceCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step prepareDailyMarketDataPipelineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        DailyMarketDataCoordinatorService coordinatorService,
        DailySymbolCatalogSynchronizationService dailyCatalogSyncService,
        DailyBatchExecutionAuditService executionAuditService
    ) {
        return new StepBuilder("prepareDailyMarketDataPipelineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                DailyMarketDataCoordinatorRequest coordinatorRequest = DailyMarketDataCoordinatorRequest.from(
                    environment
                );
                List<LocalDate> targetDays = executionAuditService.recordTargets(
                    contribution.getStepExecution().getJobExecution().getId(),
                    coordinatorService.plan(coordinatorRequest),
                    coordinatorRequest.pipelineRequest().sourceCheckRequest().targetDay(),
                    Instant.now()
                );
                contribution.getStepExecution().getJobExecution().getExecutionContext()
                    .putString("dailyCoordinatorTargetDays", targetDays.stream()
                        .map(LocalDate::toString)
                        .reduce((left, right) -> left + "," + right)
                        .orElse(""));
                DailyKlineSourceCheckRequest sourceRequest =
                    coordinatorRequest.pipelineRequest().sourceCheckRequest();
                BinanceSymbolCatalogSyncResult result = dailyCatalogSyncService.synchronize(
                    BinanceSymbolCatalogSyncRequest.from(environment),
                    sourceRequest
                );
                contribution.getStepExecution().getExecutionContext()
                    .putInt("observedSymbolCount", result.observedSymbolCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("createdSymbolCount", result.createdSymbolCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("updatedSymbolCount", result.updatedSymbolCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("statusChangedSymbolCount", result.statusChangedSymbolCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("missingSymbolCount", result.missingSymbolCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("delistedByAbsenceCount", result.delistedByAbsenceCount());
                if (targetDays.isEmpty()) {
                    contribution.getStepExecution().getExecutionContext()
                        .put("dailyPipelineAlreadyCompleted", true);
                }
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step checkDailyKlineSourceStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        DailyKlineSourceReadinessService readinessService
    ) {
        return new StepBuilder("checkDailyKlineSourceStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                DailyKlineSourceCheckRequest request = DailyKlineSourceCheckRequest.from(environment);
                DailyKlineSourceCheckResult result = readinessService.check(request);
                contribution.getStepExecution().getExecutionContext().putLong("dailyRunId", result.runId());
                contribution.getStepExecution().getExecutionContext().putString("dailyRunStatus", result.status().name());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("sourceCheckAttemptCount", result.sourceCheckAttemptCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("sourceDelayWarningAttempts", result.sourceDelayWarningAttempts());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("sourceStaleAttempts", result.sourceStaleAttempts());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("expectedFileCount", result.expectedFileCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("readyFileCount", result.readyFileCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("missingFileCount", result.missingFileCount());
                contribution.getStepExecution().getExecutionContext()
                    .putString("missingFiles", String.join(",", result.missingFiles()));
                contribution.getStepExecution().getExecutionContext()
                    .putInt("checkErrorFileCount", result.checkErrorFileCount());
                contribution.getStepExecution().getExecutionContext()
                    .putString("checkErrorFiles", String.join(",", result.checkErrorFiles()));
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step coordinateDailyMarketDataPipelinesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        DailyMarketDataCoordinatorService coordinatorService
    ) {
        return new StepBuilder("coordinateDailyMarketDataPipelinesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                String targetDayValue = contribution.getStepExecution().getJobExecution().getExecutionContext()
                    .getString("dailyCoordinatorTargetDays", "");
                List<LocalDate> targetDays = targetDayValue.isBlank()
                    ? List.of()
                    : Arrays.stream(targetDayValue.split(",")).map(LocalDate::parse).toList();
                DailyMarketDataCoordinatorResult result = coordinatorService.coordinate(
                    DailyMarketDataCoordinatorRequest.from(environment),
                    targetDays,
                    contribution.getStepExecution().getJobExecution().getId()
                );
                contribution.getStepExecution().getExecutionContext()
                    .putInt("plannedRunCount", result.plannedRunCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("completedRunCount", result.completedRunCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("waitingRunCount", result.waitingRunCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("staleRunCount", result.staleRunCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("failedRunCount", result.failedRunCount());
                contribution.getStepExecution().getExecutionContext()
                    .putInt("retryExhaustedRunCount", result.retryExhaustedRunCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
