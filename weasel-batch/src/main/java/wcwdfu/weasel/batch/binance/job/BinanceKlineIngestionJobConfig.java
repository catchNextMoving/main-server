package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Configuration
public class BinanceKlineIngestionJobConfig {

    @Bean
    Job discoverMonthlyKlineJob(
        JobRepository jobRepository,
        @Qualifier("discoverMonthlyKlineStep") Step discoverMonthlyKlineStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB, jobRepository)
            .start(discoverMonthlyKlineStep)
            .build();
    }

    @Bean
    Job ingestPendingKlineJob(
        JobRepository jobRepository,
        @Qualifier("ingestPendingKlineStep") Step ingestPendingKlineStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.INGEST_PENDING_JOB, jobRepository)
            .start(ingestPendingKlineStep)
            .build();
    }

    @Bean
    Job ingestSingleKlineFileJob(
        JobRepository jobRepository,
        @Qualifier("ingestSingleKlineFileStep") Step ingestSingleKlineFileStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.INGEST_SINGLE_JOB, jobRepository)
            .start(ingestSingleKlineFileStep)
            .build();
    }

    @Bean
    Job discoverAndIngestKlineJob(
        JobRepository jobRepository,
        @Qualifier("discoverMonthlyKlineStep") Step discoverMonthlyKlineStep,
        @Qualifier("ingestPendingKlineStep") Step ingestPendingKlineStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB, jobRepository)
            .start(discoverMonthlyKlineStep)
            .next(ingestPendingKlineStep)
            .build();
    }

    @Bean
    Job ensureCandlePartitionsJob(
        JobRepository jobRepository,
        @Qualifier("ensureCandlePartitionsStep") Step ensureCandlePartitionsStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.ENSURE_CANDLE_PARTITIONS_JOB, jobRepository)
            .start(ensureCandlePartitionsStep)
            .build();
    }

    @Bean
    Job aggregateKlineCandlesJob(
        JobRepository jobRepository,
        @Qualifier("aggregateKlineCandlesStep") Step aggregateKlineCandlesStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.AGGREGATE_CANDLES_JOB, jobRepository)
            .start(aggregateKlineCandlesStep)
            .build();
    }

    @Bean
    Job generateChartWindowFeaturesJob(
        JobRepository jobRepository,
        @Qualifier("generateChartWindowFeaturesStep") Step generateChartWindowFeaturesStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.GENERATE_CHART_WINDOW_FEATURES_JOB, jobRepository)
            .start(generateChartWindowFeaturesStep)
            .build();
    }

    @Bean
    Job runDailyMarketDataPipelineJob(
        JobRepository jobRepository,
        @Qualifier("prepareDailyMarketDataPipelineStep") Step prepareDailyMarketDataPipelineStep,
        @Qualifier("coordinateDailyMarketDataPipelinesStep") Step coordinateDailyMarketDataPipelinesStep,
        DailyBatchExecutionListener executionListener
    ) {
        return new JobBuilder(BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB, jobRepository)
            .listener(executionListener)
            .start(prepareDailyMarketDataPipelineStep)
            .next(coordinateDailyMarketDataPipelinesStep)
            .build();
    }

    @Bean
    Job runManualDailyMarketDataPipelineJob(
        JobRepository jobRepository,
        @Qualifier("runManualDailyMarketDataPipelineStep") Step runManualDailyMarketDataPipelineStep,
        ManualDailyBatchExecutionListener executionListener
    ) {
        return new JobBuilder(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB, jobRepository)
            .listener(executionListener)
            .start(runManualDailyMarketDataPipelineStep)
            .build();
    }

    @Bean
    Job auditHistoricalBinanceDayJob(
        JobRepository jobRepository,
        @Qualifier("auditHistoricalBinanceDayStep") Step auditHistoricalBinanceDayStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.AUDIT_HISTORICAL_DAY_JOB, jobRepository)
            .start(auditHistoricalBinanceDayStep)
            .build();
    }

    @Bean
    Job runHistoricalMonthRecoveryJob(
        JobRepository jobRepository,
        @Qualifier("runHistoricalMonthRecoveryStep") Step runHistoricalMonthRecoveryStep,
        ManualMonthlyRecoveryExecutionListener executionListener
    ) {
        return new JobBuilder(BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB, jobRepository)
            .listener(executionListener)
            .start(runHistoricalMonthRecoveryStep)
            .build();
    }
}
