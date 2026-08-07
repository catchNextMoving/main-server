package wcwdfu.weasel.batch.binance.job;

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
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureResult;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.BinancePendingIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.dto.MultiScaleChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationService;
import wcwdfu.weasel.batch.search.feature.MultiScaleChartWindowFeatureGenerationService;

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
    Step generateMultiScaleChartWindowFeaturesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        MultiScaleChartWindowFeatureGenerationService featureGenerationService
    ) {
        return new StepBuilder("generateMultiScaleChartWindowFeaturesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                MultiScaleChartWindowFeatureGenerationRequest request =
                    MultiScaleChartWindowFeatureGenerationRequest.from(environment);
                ChartWindowFeatureGenerationResult result = featureGenerationService.generate(request);
                contribution.getStepExecution().getExecutionContext()
                    .putInt("selectedSymbolCount", result.selectedSymbolCount());
                contribution.getStepExecution().getExecutionContext()
                    .putLong("generatedWindowCount", result.generatedWindowCount());
                contribution.getStepExecution().getExecutionContext()
                    .putLong("affectedRowCount", result.affectedRowCount());
                contribution.getStepExecution().getExecutionContext()
                    .putLong("skippedWindowCount", result.skippedWindowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
