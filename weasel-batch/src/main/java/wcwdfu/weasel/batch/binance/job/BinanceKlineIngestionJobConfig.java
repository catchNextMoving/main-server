package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BinanceKlineIngestionJobConfig {

    public static final String DISCOVER_MONTHLY_JOB_NAME = "discoverMonthlyKlineJob";
    public static final String INGEST_PENDING_JOB_NAME = "ingestPendingKlineJob";
    public static final String INGEST_SINGLE_JOB_NAME = "ingestSingleKlineFileJob";
    public static final String DISCOVER_AND_INGEST_JOB_NAME = "discoverAndIngestKlineJob";
    public static final String ENSURE_CANDLE_PARTITIONS_JOB_NAME = "ensureCandlePartitionsJob";
    public static final String AGGREGATE_CANDLES_JOB_NAME = "aggregateKlineCandlesJob";
    public static final String GENERATE_CHART_WINDOW_FEATURES_JOB_NAME = "generateChartWindowFeaturesJob";
    public static final String SYNC_SYMBOL_CATALOG_JOB_NAME = "syncBinanceSymbolCatalogJob";
    public static final String CHECK_DAILY_SOURCE_JOB_NAME = "checkDailyKlineSourceJob";
    public static final String RUN_DAILY_PIPELINE_JOB_NAME = "runDailyMarketDataPipelineJob";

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
    Job generateChartWindowFeaturesJob(
        JobRepository jobRepository,
        @Qualifier("generateChartWindowFeaturesStep") Step generateChartWindowFeaturesStep
    ) {
        return new JobBuilder(GENERATE_CHART_WINDOW_FEATURES_JOB_NAME, jobRepository)
            .start(generateChartWindowFeaturesStep)
            .build();
    }

    @Bean
    Job syncBinanceSymbolCatalogJob(
        JobRepository jobRepository,
        @Qualifier("syncBinanceSymbolCatalogStep") Step syncBinanceSymbolCatalogStep
    ) {
        return new JobBuilder(SYNC_SYMBOL_CATALOG_JOB_NAME, jobRepository)
            .start(syncBinanceSymbolCatalogStep)
            .build();
    }

    @Bean
    Job checkDailyKlineSourceJob(
        JobRepository jobRepository,
        @Qualifier("syncBinanceSymbolCatalogStep") Step syncBinanceSymbolCatalogStep,
        @Qualifier("checkDailyKlineSourceStep") Step checkDailyKlineSourceStep
    ) {
        return new JobBuilder(CHECK_DAILY_SOURCE_JOB_NAME, jobRepository)
            .start(syncBinanceSymbolCatalogStep)
            .next(checkDailyKlineSourceStep)
            .build();
    }

    @Bean
    Job runDailyMarketDataPipelineJob(
        JobRepository jobRepository,
        @Qualifier("prepareDailyMarketDataPipelineStep") Step prepareDailyMarketDataPipelineStep,
        @Qualifier("coordinateDailyMarketDataPipelinesStep") Step coordinateDailyMarketDataPipelinesStep,
        DailyBatchExecutionListener executionListener
    ) {
        return new JobBuilder(RUN_DAILY_PIPELINE_JOB_NAME, jobRepository)
            .listener(executionListener)
            .start(prepareDailyMarketDataPipelineStep)
            .next(coordinateDailyMarketDataPipelinesStep)
            .build();
    }
}
