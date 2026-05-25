package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.discovery.BinanceMonthlyDiscoveryService;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureResult;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.BinancePendingIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.KlineCandlePartitionManager;

@Configuration
public class BinanceKlineIngestionJobConfig {

    public static final String DISCOVER_MONTHLY_JOB_NAME = "discoverMonthlyKlineJob";
    public static final String INGEST_PENDING_JOB_NAME = "ingestPendingKlineJob";
    public static final String INGEST_SINGLE_JOB_NAME = "ingestSingleKlineFileJob";
    public static final String DISCOVER_AND_INGEST_JOB_NAME = "discoverAndIngestKlineJob";
    public static final String ENSURE_CANDLE_PARTITIONS_JOB_NAME = "ensureCandlePartitionsJob";
    public static final String AGGREGATE_CANDLES_JOB_NAME = "aggregateKlineCandlesJob";

    @Bean
    Job discoverMonthlyKlineJob(
        JobRepository jobRepository,
        @Qualifier("discoverMonthlyKlineStep") Step discoverMonthlyKlineStep
    ) {
        return new JobBuilder(DISCOVER_MONTHLY_JOB_NAME, jobRepository)
            .start(discoverMonthlyKlineStep)
            .build();
    }

    @Bean
    Job ingestPendingKlineJob(
        JobRepository jobRepository,
        @Qualifier("ingestPendingKlineStep") Step ingestPendingKlineStep
    ) {
        return new JobBuilder(INGEST_PENDING_JOB_NAME, jobRepository)
            .start(ingestPendingKlineStep)
            .build();
    }

    @Bean
    Job ingestSingleKlineFileJob(
        JobRepository jobRepository,
        @Qualifier("ingestSingleKlineFileStep") Step ingestSingleKlineFileStep
    ) {
        return new JobBuilder(INGEST_SINGLE_JOB_NAME, jobRepository)
            .start(ingestSingleKlineFileStep)
            .build();
    }

    @Bean
    Job discoverAndIngestKlineJob(
        JobRepository jobRepository,
        @Qualifier("discoverMonthlyKlineStep") Step discoverMonthlyKlineStep,
        @Qualifier("ingestPendingKlineStep") Step ingestPendingKlineStep
    ) {
        return new JobBuilder(DISCOVER_AND_INGEST_JOB_NAME, jobRepository)
            .start(discoverMonthlyKlineStep)
            .next(ingestPendingKlineStep)
            .build();
    }

    @Bean
    Job ensureCandlePartitionsJob(
        JobRepository jobRepository,
        @Qualifier("ensureCandlePartitionsStep") Step ensureCandlePartitionsStep
    ) {
        return new JobBuilder(ENSURE_CANDLE_PARTITIONS_JOB_NAME, jobRepository)
            .start(ensureCandlePartitionsStep)
            .build();
    }

    @Bean
    Job aggregateKlineCandlesJob(
        JobRepository jobRepository,
        @Qualifier("aggregateKlineCandlesStep") Step aggregateKlineCandlesStep
    ) {
        return new JobBuilder(AGGREGATE_CANDLES_JOB_NAME, jobRepository)
            .start(aggregateKlineCandlesStep)
            .build();
    }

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
}
