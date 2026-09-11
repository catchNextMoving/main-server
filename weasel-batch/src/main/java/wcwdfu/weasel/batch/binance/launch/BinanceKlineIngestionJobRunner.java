package wcwdfu.weasel.batch.binance.launch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks;
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.batch.binance.recovery.job.ManualMonthlyRecoveryRequestFactory;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;
import wcwdfu.weasel.market.collection.observability.BinanceBatchOption;

@Component
public class BinanceKlineIngestionJobRunner implements ApplicationRunner, ExitCodeGenerator {

    private static final Logger log = LoggerFactory.getLogger(BinanceKlineIngestionJobRunner.class);
    static final int TEMPORARY_LOCK_CONTENTION_EXIT_CODE = 75;

    private final JobOperator jobOperator;
    private final Job discoverMonthlyKlineJob;
    private final Job ingestPendingKlineJob;
    private final Job ingestSingleKlineFileJob;
    private final Job discoverAndIngestKlineJob;
    private final Job ensureCandlePartitionsJob;
    private final Job aggregateKlineCandlesJob;
    private final Job generateChartWindowFeaturesJob;
    private final Job runDailyMarketDataPipelineJob;
    private final Job runManualDailyMarketDataPipelineJob;
    private final Job auditHistoricalBinanceDayJob;
    private final Job runHistoricalMonthRecoveryJob;
    private final Environment environment;
    private final BinanceJobParameterFactory parameterFactory;
    private final PostgresSessionAdvisoryLockManager advisoryLockManager;
    private final ManualBatchRequestService manualRequestService;
    private final ManualMonthlyRecoveryRequestFactory monthlyRequestFactory;
    private int exitCode;

    public BinanceKlineIngestionJobRunner(
        JobOperator jobOperator,
        @Qualifier(BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB) Job discoverMonthlyKlineJob,
        @Qualifier(BinanceBatchObservationContract.INGEST_PENDING_JOB) Job ingestPendingKlineJob,
        @Qualifier(BinanceBatchObservationContract.INGEST_SINGLE_JOB) Job ingestSingleKlineFileJob,
        @Qualifier(BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB) Job discoverAndIngestKlineJob,
        @Qualifier(BinanceBatchObservationContract.ENSURE_CANDLE_PARTITIONS_JOB) Job ensureCandlePartitionsJob,
        @Qualifier(BinanceBatchObservationContract.AGGREGATE_CANDLES_JOB) Job aggregateKlineCandlesJob,
        @Qualifier(BinanceBatchObservationContract.GENERATE_CHART_WINDOW_FEATURES_JOB) Job generateChartWindowFeaturesJob,
        @Qualifier(BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB) Job runDailyMarketDataPipelineJob,
        @Qualifier(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB) Job runManualDailyMarketDataPipelineJob,
        @Qualifier(BinanceBatchObservationContract.AUDIT_HISTORICAL_DAY_JOB) Job auditHistoricalBinanceDayJob,
        @Qualifier(BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB) Job runHistoricalMonthRecoveryJob,
        Environment environment,
        BinanceJobParameterFactory parameterFactory,
        PostgresSessionAdvisoryLockManager advisoryLockManager,
        ManualBatchRequestService manualRequestService,
        ManualMonthlyRecoveryRequestFactory monthlyRequestFactory
    ) {
        this.jobOperator = jobOperator;
        this.discoverMonthlyKlineJob = discoverMonthlyKlineJob;
        this.ingestPendingKlineJob = ingestPendingKlineJob;
        this.ingestSingleKlineFileJob = ingestSingleKlineFileJob;
        this.discoverAndIngestKlineJob = discoverAndIngestKlineJob;
        this.ensureCandlePartitionsJob = ensureCandlePartitionsJob;
        this.aggregateKlineCandlesJob = aggregateKlineCandlesJob;
        this.generateChartWindowFeaturesJob = generateChartWindowFeaturesJob;
        this.runDailyMarketDataPipelineJob = runDailyMarketDataPipelineJob;
        this.runManualDailyMarketDataPipelineJob = runManualDailyMarketDataPipelineJob;
        this.auditHistoricalBinanceDayJob = auditHistoricalBinanceDayJob;
        this.runHistoricalMonthRecoveryJob = runHistoricalMonthRecoveryJob;
        this.environment = environment;
        this.parameterFactory = parameterFactory;
        this.advisoryLockManager = advisoryLockManager;
        this.manualRequestService = manualRequestService;
        this.monthlyRequestFactory = monthlyRequestFactory;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!shouldRun()) {
            return;
        }

        String requestedJob = requestedJob();
        // Existing host launchers pass only an ID using the original daily command.
        if (isManualDailyPipelineJob(requestedJob)
            && manualRequestService.require(manualRequestId()).getPeriodType()
                == DailyMarketDataManualRequestPeriodType.MONTHLY) {
            requestedJob = "run-historical-month-recovery";
        }
        JobParameters parameters = parameterFactory.build(requestedJob);
        if (isHistoricalMonthRecoveryJob(requestedJob)
            && BinanceJobProperties.get(environment, "manual-request-id") != null) {
            var request = monthlyRequestFactory.monthlyRequest(manualRequestId());
            parameters = new JobParametersBuilder(parameters)
                .addString(BinanceBatchObservationContract.MANUAL_REQUEST_ID, manualRequestId().toString())
                .addString(BinanceBatchObservationContract.TRIGGER_TYPE_PARAMETER,
                    BinanceBatchObservationContract.MANUAL_TRIGGER_TYPE)
                .addString(BinanceBatchObservationContract.TARGET_MONTH_PARAMETER, request.targetMonth().toString())
                .addString(BinanceBatchOption.MARKET_TYPES.parameterName(),
                    String.join(",", request.marketTypes().stream().map(Enum::name).toList()))
                .addString(BinanceBatchOption.SYMBOLS.parameterName(),
                    request.symbols().isEmpty() ? "ALL" : String.join(",", request.symbols()))
                .addString(BinanceBatchOption.QUOTE_ASSETS.parameterName(), String.join(",", request.quoteAssets()))
                .toJobParameters();
        }
        if (isHistoricalMonthRecoveryJob(requestedJob)) {
            runHistoricalMonthRecoveryWithLock(requestedJob, parameters);
            return;
        }
        if (isDailyPipelineJob(requestedJob)) {
            runDailyPipelineWithLock(requestedJob, parameters);
            return;
        }
        runSelectedJob(requestedJob, parameters);
    }

    @Override
    public int getExitCode() {
        return exitCode;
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

    private void runDailyPipelineWithLock(String requestedJob, JobParameters parameters) throws Exception {
        var lockHandle = advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR);
        if (lockHandle.isEmpty()) {
            log.warn("Daily Binance coordinator skipped: ALREADY_RUNNING");
            if (isManualDailyPipelineJob(requestedJob)) {
                manualRequestService.markWaitingForLock(manualRequestId());
                exitCode = TEMPORARY_LOCK_CONTENTION_EXIT_CODE;
            } else {
                exitCode = 0;
            }
            return;
        }
        try (var ignored = lockHandle.orElseThrow()) {
            runSelectedJob(requestedJob, parameters);
        }
    }

    private void runHistoricalMonthRecoveryWithLock(String requestedJob, JobParameters parameters) throws Exception {
        var lockHandle = advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY);
        if (lockHandle.isEmpty()) {
            log.warn("Historical Binance month recovery skipped: ALREADY_RUNNING");
            if (BinanceJobProperties.get(environment, "manual-request-id") != null) {
                manualRequestService.markWaitingForLock(manualRequestId());
            }
            exitCode = TEMPORARY_LOCK_CONTENTION_EXIT_CODE;
            return;
        }
        try (var ignored = lockHandle.orElseThrow()) {
            runSelectedJob(requestedJob, parameters);
        }
    }

    private void runSelectedJob(String requestedJob, JobParameters parameters) throws Exception {
        JobExecution execution = jobOperator.start(selectJob(requestedJob), parameters);
        exitCode = execution.getStatus() == BatchStatus.COMPLETED ? 0 : 1;
    }

    private boolean isDailyPipelineJob(String requestedJob) {
        return "run-daily-pipeline".equals(requestedJob)
            || BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB.equals(requestedJob)
            || isManualDailyPipelineJob(requestedJob);
    }

    private boolean isManualDailyPipelineJob(String requestedJob) {
        return "run-manual-daily-pipeline".equals(requestedJob)
            || BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB.equals(requestedJob);
    }

    private boolean isHistoricalMonthRecoveryJob(String requestedJob) {
        return "run-historical-month-recovery".equals(requestedJob)
            || BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB.equals(requestedJob);
    }

    private Long manualRequestId() {
        String value = BinanceJobProperties.get(environment, "manual-request-id");
        if (value == null || value.isBlank()) throw new IllegalArgumentException("manual-request-id is required.");
        return Long.valueOf(value);
    }

    private Job selectJob(String requestedJob) {
        return switch (requestedJob) {
            case "discover-monthly", BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB -> discoverMonthlyKlineJob;
            case "ingest-pending", BinanceBatchObservationContract.INGEST_PENDING_JOB -> ingestPendingKlineJob;
            case "ingest-one", "ingest-single", BinanceBatchObservationContract.INGEST_SINGLE_JOB ->
                ingestSingleKlineFileJob;
            case "discover-and-ingest", BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB ->
                discoverAndIngestKlineJob;
            case "ensure-candle-partitions", BinanceBatchObservationContract.ENSURE_CANDLE_PARTITIONS_JOB ->
                ensureCandlePartitionsJob;
            case "aggregate-candles", BinanceBatchObservationContract.AGGREGATE_CANDLES_JOB ->
                aggregateKlineCandlesJob;
            case "generate-chart-window-features", BinanceBatchObservationContract.GENERATE_CHART_WINDOW_FEATURES_JOB ->
                generateChartWindowFeaturesJob;
            case "run-daily-pipeline", BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB ->
                runDailyMarketDataPipelineJob;
            case "run-manual-daily-pipeline", BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB ->
                runManualDailyMarketDataPipelineJob;
            case "audit-historical-day", BinanceBatchObservationContract.AUDIT_HISTORICAL_DAY_JOB ->
                auditHistoricalBinanceDayJob;
            case "run-historical-month-recovery",
                BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB ->
                runHistoricalMonthRecoveryJob;
            default -> throw new IllegalArgumentException("Unsupported Binance ingestion job: " + requestedJob);
        };
    }

}
