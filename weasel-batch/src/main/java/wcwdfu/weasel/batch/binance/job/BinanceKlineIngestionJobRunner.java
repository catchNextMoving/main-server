package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class BinanceKlineIngestionJobRunner implements ApplicationRunner {

    private final JobOperator jobOperator;
    private final Job discoverMonthlyKlineJob;
    private final Job ingestPendingKlineJob;
    private final Job ingestSingleKlineFileJob;
    private final Job discoverAndIngestKlineJob;
    private final Job ensureCandlePartitionsJob;
    private final Job aggregateKlineCandlesJob;
    private final Environment environment;

    public BinanceKlineIngestionJobRunner(
        JobOperator jobOperator,
        @Qualifier("discoverMonthlyKlineJob") Job discoverMonthlyKlineJob,
        @Qualifier("ingestPendingKlineJob") Job ingestPendingKlineJob,
        @Qualifier("ingestSingleKlineFileJob") Job ingestSingleKlineFileJob,
        @Qualifier("discoverAndIngestKlineJob") Job discoverAndIngestKlineJob,
        @Qualifier("ensureCandlePartitionsJob") Job ensureCandlePartitionsJob,
        @Qualifier("aggregateKlineCandlesJob") Job aggregateKlineCandlesJob,
        Environment environment
    ) {
        this.jobOperator = jobOperator;
        this.discoverMonthlyKlineJob = discoverMonthlyKlineJob;
        this.ingestPendingKlineJob = ingestPendingKlineJob;
        this.ingestSingleKlineFileJob = ingestSingleKlineFileJob;
        this.discoverAndIngestKlineJob = discoverAndIngestKlineJob;
        this.ensureCandlePartitionsJob = ensureCandlePartitionsJob;
        this.aggregateKlineCandlesJob = aggregateKlineCandlesJob;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!shouldRun()) {
            return;
        }

        String requestedJob = requestedJob();
        JobParameters parameters = addOptionalParameters(new JobParametersBuilder()
            .addString("requestedJob", requestedJob)
            .addLong("requestedAt", System.currentTimeMillis())
        ).toJobParameters();
        jobOperator.start(selectJob(requestedJob), parameters);
    }

    private boolean shouldRun() {
        if (environment.containsProperty("job") || environment.containsProperty("binance.ingestion.job")) {
            return true;
        }
        return environment.getProperty("binance.ingestion.enabled", Boolean.class, false);
    }

    private String requestedJob() {
        return BinanceJobProperties.get(environment, "job", "ingest-one");
    }

    private Job selectJob(String requestedJob) {
        return switch (requestedJob) {
            case "discover-monthly", BinanceKlineIngestionJobConfig.DISCOVER_MONTHLY_JOB_NAME -> discoverMonthlyKlineJob;
            case "ingest-pending", BinanceKlineIngestionJobConfig.INGEST_PENDING_JOB_NAME -> ingestPendingKlineJob;
            case "ingest-one", "ingest-single", BinanceKlineIngestionJobConfig.INGEST_SINGLE_JOB_NAME ->
                ingestSingleKlineFileJob;
            case "discover-and-ingest", BinanceKlineIngestionJobConfig.DISCOVER_AND_INGEST_JOB_NAME ->
                discoverAndIngestKlineJob;
            case "ensure-candle-partitions", BinanceKlineIngestionJobConfig.ENSURE_CANDLE_PARTITIONS_JOB_NAME ->
                ensureCandlePartitionsJob;
            case "aggregate-candles", BinanceKlineIngestionJobConfig.AGGREGATE_CANDLES_JOB_NAME ->
                aggregateKlineCandlesJob;
            default -> throw new IllegalArgumentException("Unsupported Binance ingestion job: " + requestedJob);
        };
    }

    private JobParametersBuilder addOptionalParameters(JobParametersBuilder builder) {
        addOptionalString(builder, "marketType", BinanceJobProperties.get(environment, "market-type"));
        addOptionalString(builder, "marketTypes", BinanceJobProperties.get(environment, "market-types"));
        addOptionalString(builder, "symbol", BinanceJobProperties.get(environment, "symbol"));
        addOptionalString(builder, "symbols", BinanceJobProperties.get(environment, "symbols"));
        addOptionalString(builder, "quoteAsset", BinanceJobProperties.get(environment, "quote-asset"));
        addOptionalString(builder, "quoteAssets", BinanceJobProperties.get(environment, "quote-assets"));
        addOptionalString(builder, "interval", BinanceJobProperties.get(environment, "interval"));
        addOptionalString(builder, "intervals", BinanceJobProperties.get(environment, "intervals"));
        addOptionalString(builder, "periodType", BinanceJobProperties.get(environment, "period-type"));
        addOptionalString(builder, "periodStart", BinanceJobProperties.get(environment, "period-start"));
        addOptionalString(builder, "limit", BinanceJobProperties.get(environment, "limit"));
        addOptionalString(builder, "claimSize", BinanceJobProperties.get(environment, "claim-size"));
        addOptionalString(builder, "maxSymbols", BinanceJobProperties.get(environment, "max-symbols"));
        addOptionalString(builder, "status", BinanceJobProperties.get(environment, "status"));
        addOptionalString(builder, "statuses", BinanceJobProperties.get(environment, "statuses"));
        addOptionalString(builder, "startMonth", BinanceJobProperties.get(environment, "start-month"));
        addOptionalString(builder, "endMonth", BinanceJobProperties.get(environment, "end-month"));
        addOptionalString(builder, "sourceInterval", BinanceJobProperties.get(environment, "source-interval"));
        addOptionalString(builder, "targetInterval", BinanceJobProperties.get(environment, "target-interval"));
        addOptionalString(builder, "targetIntervals", BinanceJobProperties.get(environment, "target-intervals"));
        return builder;
    }

    private void addOptionalString(JobParametersBuilder builder, String key, String value) {
        if (value != null && !value.isBlank()) {
            builder.addString(key, value.trim());
        }
    }
}
