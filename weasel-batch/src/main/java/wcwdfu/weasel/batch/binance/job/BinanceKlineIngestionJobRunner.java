package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.JobParameters;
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
    private final Job generateChartWindowFeaturesJob;
    private final Job generateMultiScaleChartWindowFeaturesJob;
    private final Environment environment;
    private final BinanceJobParameterFactory parameterFactory;

    public BinanceKlineIngestionJobRunner(
        JobOperator jobOperator,
        @Qualifier("discoverMonthlyKlineJob") Job discoverMonthlyKlineJob,
        @Qualifier("ingestPendingKlineJob") Job ingestPendingKlineJob,
        @Qualifier("ingestSingleKlineFileJob") Job ingestSingleKlineFileJob,
        @Qualifier("discoverAndIngestKlineJob") Job discoverAndIngestKlineJob,
        @Qualifier("ensureCandlePartitionsJob") Job ensureCandlePartitionsJob,
        @Qualifier("aggregateKlineCandlesJob") Job aggregateKlineCandlesJob,
        @Qualifier("generateChartWindowFeaturesJob") Job generateChartWindowFeaturesJob,
        @Qualifier("generateMultiScaleChartWindowFeaturesJob") Job generateMultiScaleChartWindowFeaturesJob,
        Environment environment,
        BinanceJobParameterFactory parameterFactory
    ) {
        this.jobOperator = jobOperator;
        this.discoverMonthlyKlineJob = discoverMonthlyKlineJob;
        this.ingestPendingKlineJob = ingestPendingKlineJob;
        this.ingestSingleKlineFileJob = ingestSingleKlineFileJob;
        this.discoverAndIngestKlineJob = discoverAndIngestKlineJob;
        this.ensureCandlePartitionsJob = ensureCandlePartitionsJob;
        this.aggregateKlineCandlesJob = aggregateKlineCandlesJob;
        this.generateChartWindowFeaturesJob = generateChartWindowFeaturesJob;
        this.generateMultiScaleChartWindowFeaturesJob = generateMultiScaleChartWindowFeaturesJob;
        this.environment = environment;
        this.parameterFactory = parameterFactory;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!shouldRun()) {
            return;
        }

        String requestedJob = requestedJob();
        JobParameters parameters = parameterFactory.build(requestedJob);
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
            case "generate-chart-window-features", BinanceKlineIngestionJobConfig.GENERATE_CHART_WINDOW_FEATURES_JOB_NAME ->
                generateChartWindowFeaturesJob;
            case "generate-multi-scale-chart-window-features",
                BinanceKlineIngestionJobConfig.GENERATE_MULTI_SCALE_CHART_WINDOW_FEATURES_JOB_NAME ->
                generateMultiScaleChartWindowFeaturesJob;
            default -> throw new IllegalArgumentException("Unsupported Binance ingestion job: " + requestedJob);
        };
    }

}
