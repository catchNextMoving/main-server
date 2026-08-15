package wcwdfu.weasel.batch.binance.job;

import java.util.List;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class BinanceJobParameterFactory {

    private static final List<Option> OPTIONAL_OPTIONS = List.of(
        new Option("marketType", "market-type"),
        new Option("marketTypes", "market-types"),
        new Option("symbol", "symbol"),
        new Option("symbols", "symbols"),
        new Option("quoteAsset", "quote-asset"),
        new Option("quoteAssets", "quote-assets"),
        new Option("interval", "interval"),
        new Option("intervals", "intervals"),
        new Option("periodType", "period-type"),
        new Option("periodStart", "period-start"),
        new Option("limit", "limit"),
        new Option("claimSize", "claim-size"),
        new Option("maxIngestionAttempts", "max-ingestion-attempts"),
        new Option("ingestionLeaseMinutes", "ingestion-lease-minutes"),
        new Option("ingestionRetryDelayMinutes", "ingestion-retry-delay-minutes"),
        new Option("dailyIngestionAttemptsPerRun", "daily-ingestion-attempts-per-run"),
        new Option("maxSymbols", "max-symbols"),
        new Option("status", "status"),
        new Option("statuses", "statuses"),
        new Option("targetMonth", "target-month"),
        new Option("startMonth", "start-month"),
        new Option("endMonth", "end-month"),
        new Option("targetDay", "target-day"),
        new Option("startDay", "start-day"),
        new Option("endDay", "end-day"),
        new Option("sourceInterval", "source-interval"),
        new Option("targetInterval", "target-interval"),
        new Option("targetIntervals", "target-intervals"),
        new Option("windowSize", "window-size"),
        new Option("windowSizes", "window-sizes"),
        new Option("featureVersion", "feature-version"),
        new Option("missingObservationThreshold", "missing-observation-threshold"),
        new Option("sourceDelayWarningAttempts", "source-delay-warning-attempts"),
        new Option("sourceStaleAttempts", "source-stale-attempts"),
        new Option("sourceCheckRetryMinutes", "source-check-retry-minutes"),
        new Option("sourceCheckWorkerCount", "source-check-worker-count"),
        new Option("dailySymbolWorkerCount", "daily-symbol-worker-count"),
        new Option("dailyPipelineLeaseMinutes", "daily-pipeline-lease-minutes"),
        new Option("featureInterval", "feature-interval"),
        new Option("featureIntervals", "feature-intervals"),
        new Option("featureWindowSize", "feature-window-size"),
        new Option("featureWindowSizes", "feature-window-sizes"),
        new Option("coordinatorMaxRuns", "coordinator-max-runs")
    );

    private final Environment environment;

    public BinanceJobParameterFactory(Environment environment) {
        this.environment = environment;
    }

    public JobParameters build(String requestedJob) {
        JobParametersBuilder builder = new JobParametersBuilder()
            .addString("requestedJob", requestedJob)
            .addLong("requestedAt", System.currentTimeMillis());

        for (Option option : OPTIONAL_OPTIONS) {
            addOptionalString(builder, option.parameterName(), BinanceJobProperties.get(environment, option.propertyName()));
        }
        return builder.toJobParameters();
    }

    private void addOptionalString(JobParametersBuilder builder, String key, String value) {
        if (value != null && !value.isBlank()) {
            builder.addString(key, value.trim());
        }
    }

    private record Option(String parameterName, String propertyName) {
    }
}
