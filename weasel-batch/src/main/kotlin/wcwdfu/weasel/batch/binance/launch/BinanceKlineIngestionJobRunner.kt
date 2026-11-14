package wcwdfu.weasel.batch.binance.launch

import wcwdfu.weasel.common.text.isJavaBlank

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.batch.core.BatchStatus
import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.parameters.JobParameters
import org.springframework.batch.core.job.parameters.JobParametersBuilder
import org.springframework.batch.core.launch.JobOperator
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.ExitCodeGenerator
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.batch.binance.recovery.job.ManualMonthlyRecoveryRequestFactory
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import wcwdfu.weasel.market.collection.observability.BinanceBatchOption
import wcwdfu.weasel.market.symbol.domain.MarketType

@Component
class BinanceKlineIngestionJobRunner(
    private val jobOperator: JobOperator,
    @param:Qualifier(BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB) private val discoverMonthlyKlineJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.INGEST_PENDING_JOB) private val ingestPendingKlineJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.INGEST_SINGLE_JOB) private val ingestSingleKlineFileJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB) private val discoverAndIngestKlineJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.ENSURE_CANDLE_PARTITIONS_JOB) private val ensureCandlePartitionsJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.AGGREGATE_CANDLES_JOB) private val aggregateKlineCandlesJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.GENERATE_CHART_WINDOW_FEATURES_JOB) private val generateChartWindowFeaturesJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB) private val runDailyMarketDataPipelineJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB) private val runManualDailyMarketDataPipelineJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.AUDIT_HISTORICAL_DAY_JOB) private val auditHistoricalBinanceDayJob: Job?,
    @param:Qualifier(BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB) private val runHistoricalMonthRecoveryJob: Job?,
    private val environment: Environment,
    private val parameterFactory: BinanceJobParameterFactory,
    private val advisoryLockManager: PostgresSessionAdvisoryLockManager,
    private val manualRequestService: ManualBatchRequestService,
    private val monthlyRequestFactory: ManualMonthlyRecoveryRequestFactory
) : ApplicationRunner, ExitCodeGenerator {
    private var exitCode = 0

    @kotlin.Throws(Exception::class)
    override fun run(args: ApplicationArguments) {
        if (!shouldRun()) return

        var requestedJob = requestedJob()
        // Existing host launchers pass only an ID using the original daily command.
        if (isManualDailyPipelineJob(requestedJob)
            && (manualRequestService.require(manualRequestId()!!).periodType
                    == DailyMarketDataManualRequestPeriodType.MONTHLY)
        ) { requestedJob = "run-historical-month-recovery" }
        var parameters = parameterFactory.build(requestedJob)
        if (isHistoricalMonthRecoveryJob(requestedJob)
            && BinanceJobProperties.get(environment, "manual-request-id") != null
        ) {
            val request = monthlyRequestFactory.monthlyRequest(manualRequestId())
            parameters = JobParametersBuilder(parameters)
                .addString(BinanceBatchObservationContract.MANUAL_REQUEST_ID, manualRequestId().toString())
                .addString(
                    BinanceBatchObservationContract.TRIGGER_TYPE_PARAMETER,
                    BinanceBatchObservationContract.MANUAL_TRIGGER_TYPE
                )
                .addString(BinanceBatchObservationContract.TARGET_MONTH_PARAMETER, request.targetMonth.toString())
                .addString(
                    BinanceBatchOption.MARKET_TYPES.parameterName(),
                    java.lang.String.join(
                        ",",
                        request.marketTypes!!.stream().map<kotlin.String> { obj: MarketType -> obj.name }.toList()
                    )
                )
                .addString(
                    BinanceBatchOption.SYMBOLS.parameterName(),
                    if (request.symbols!!.isEmpty()) "ALL" else java.lang.String.join(",", request.symbols)
                )
                .addString(BinanceBatchOption.QUOTE_ASSETS.parameterName(), java.lang.String.join(",", request.quoteAssets))
                .toJobParameters()
        }
        if (isHistoricalMonthRecoveryJob(requestedJob)) {
            runHistoricalMonthRecoveryWithLock(requestedJob, parameters!!)
            return
        }
        if (isDailyPipelineJob(requestedJob)) {
            runDailyPipelineWithLock(requestedJob, parameters!!)
            return
        }
        runSelectedJob(requestedJob, parameters!!)
    }

    override fun getExitCode(): Int { return exitCode }

    private fun shouldRun(): Boolean {
        if (environment.containsProperty("job") || environment.containsProperty("binance.ingestion.job")) {
            return true
        }
        return environment.getProperty<Boolean>("binance.ingestion.enabled", Boolean::class.java, false)
    }

    private fun requestedJob(): kotlin.String { return BinanceJobProperties.get(environment, "job", "ingest-one") }

    @kotlin.Throws(Exception::class)
    private fun runDailyPipelineWithLock(requestedJob: kotlin.String, parameters: JobParameters) {
        val lockHandle = advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR)
        if (lockHandle.isEmpty()) {
            log.warn("Daily Binance coordinator skipped: ALREADY_RUNNING")
            if (isManualDailyPipelineJob(requestedJob)) {
                manualRequestService.markWaitingForLock(manualRequestId()!!)
                exitCode = TEMPORARY_LOCK_CONTENTION_EXIT_CODE
            } else {
                exitCode = 0
            }
            return
        }
        lockHandle.orElseThrow().use { ignored ->
            runSelectedJob(requestedJob, parameters)
        }
    }

    @kotlin.Throws(Exception::class)
    private fun runHistoricalMonthRecoveryWithLock(requestedJob: kotlin.String, parameters: JobParameters) {
        val lockHandle = advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY)
        if (lockHandle.isEmpty()) {
            log.warn("Historical Binance month recovery skipped: ALREADY_RUNNING")
            if (BinanceJobProperties.get(environment, "manual-request-id") != null) {
                manualRequestService.markWaitingForLock(manualRequestId()!!)
            }
            exitCode = TEMPORARY_LOCK_CONTENTION_EXIT_CODE
            return
        }
        lockHandle.orElseThrow().use { ignored ->
            runSelectedJob(requestedJob, parameters)
        }
    }

    @kotlin.Throws(Exception::class)
    private fun runSelectedJob(requestedJob: kotlin.String, parameters: JobParameters) {
        val execution = jobOperator.start(selectJob(requestedJob)!!, parameters)
        exitCode = if (execution.getStatus() == BatchStatus.COMPLETED) 0 else 1
    }

    private fun isDailyPipelineJob(requestedJob: kotlin.String?): Boolean {
        return "run-daily-pipeline" == requestedJob
                || BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB == requestedJob
                || isManualDailyPipelineJob(requestedJob)
    }

    private fun isManualDailyPipelineJob(requestedJob: kotlin.String?): Boolean {
        return "run-manual-daily-pipeline" == requestedJob
                || BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB == requestedJob
    }

    private fun isHistoricalMonthRecoveryJob(requestedJob: kotlin.String?): Boolean {
        return "run-historical-month-recovery" == requestedJob
                || BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB == requestedJob
    }

    private fun manualRequestId(): Long? {
        val value = BinanceJobProperties.get(environment, "manual-request-id")
        require(!(value == null || value.isJavaBlank())) { "manual-request-id is required." }
        return value.toLong()
    }

    private fun selectJob(requestedJob: kotlin.String): Job? {
        return when (requestedJob) {
            "discover-monthly", BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB -> discoverMonthlyKlineJob
            "ingest-pending", BinanceBatchObservationContract.INGEST_PENDING_JOB -> ingestPendingKlineJob
            "ingest-one", "ingest-single", BinanceBatchObservationContract.INGEST_SINGLE_JOB -> ingestSingleKlineFileJob
            "discover-and-ingest", BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB -> discoverAndIngestKlineJob
            "ensure-candle-partitions", BinanceBatchObservationContract.ENSURE_CANDLE_PARTITIONS_JOB -> ensureCandlePartitionsJob
            "aggregate-candles", BinanceBatchObservationContract.AGGREGATE_CANDLES_JOB -> aggregateKlineCandlesJob
            "generate-chart-window-features", BinanceBatchObservationContract.GENERATE_CHART_WINDOW_FEATURES_JOB -> generateChartWindowFeaturesJob
            "run-daily-pipeline", BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB -> runDailyMarketDataPipelineJob
            "run-manual-daily-pipeline", BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB -> runManualDailyMarketDataPipelineJob
            "audit-historical-day", BinanceBatchObservationContract.AUDIT_HISTORICAL_DAY_JOB -> auditHistoricalBinanceDayJob
            "run-historical-month-recovery", BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB -> runHistoricalMonthRecoveryJob
            else -> throw IllegalArgumentException("Unsupported Binance ingestion job: " + requestedJob)
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(BinanceKlineIngestionJobRunner::class.java)
        const val TEMPORARY_LOCK_CONTENTION_EXIT_CODE: Int = 75
    }
}
