package wcwdfu.weasel.batch.binance.recovery.execution

import kotlin.math.min
import java.util.ArrayList
import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifestService
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

@Service
class HistoricalMonthRecoveryPipelineService(
    private val manifestService: HistoricalMonthRecoveryManifestService,
    private val fileService: HistoricalMonthRecoveryFileService,
    private val stateService: HistoricalMonthRecoveryStateService,
    private val ingestionService: BinanceKlineIngestionService,
    private val partitionManager: KlineCandlePartitionManager,
    private val aggregationService: KlineCandleAggregationService,
    private val featureGenerationService: ChartWindowFeatureGenerationService
) {

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun run(request: HistoricalMonthRecoveryRequest): HistoricalMonthRecoveryResult {
        val manifest = manifestService.prepare(request)
        if (!manifest.taskIds!!.isEmpty()) {
            partitionManager.ensureDailyDerivedPartitions(
                request.targetMonth!!.atDay(1),
                request.targetMonth.plusMonths(1).atDay(1)
            )
            executeTasks(manifest.taskIds, request)
        }

        val result = stateService.result(request, manifest)
        log.info(
            "Completed Binance historical month recovery. targetMonth={}, catalogSymbolCount={}, monthSourceSymbolCount={}, taskCount={}, completedTaskCount={}, failedTaskCount={}, sourceIncompleteTaskCount={}, importedFileCount={}, sourceCandleRowCount={}, aggregatedRowCount={}, generatedFeatureCount={}, affectedFeatureCount={}, skippedFeatureCount={}",
            result.targetMonth,
            result.catalogSymbolCount,
            result.monthSourceSymbolCount,
            result.taskCount,
            result.completedTaskCount,
            result.failedTaskCount,
            result.sourceIncompleteTaskCount,
            result.importedFileCount,
            result.sourceCandleRowCount,
            result.aggregatedRowCount,
            result.generatedFeatureCount,
            result.affectedFeatureCount,
            result.skippedFeatureCount
        )
        return result
    }

    private fun executeTasks(taskIds: MutableList<Long>, request: HistoricalMonthRecoveryRequest) {
        val workerCount: Int = min(request.symbolWorkerCount, taskIds.size)
        val nextIndex = AtomicInteger()
        try {
            Executors.newFixedThreadPool(workerCount).use { executor ->
                val workers: MutableList<Future<*>> = ArrayList<Future<*>>(workerCount)
                for (workerIndex in 0..<workerCount) {
                    workers.add(executor.submit(Runnable {
                        while (true) {
                            val index = nextIndex.getAndIncrement()
                            if (index >= taskIds.size) return@Runnable
                            processTask(taskIds.get(index), request)
                        }
                    }))
                }
                for (worker in workers) worker.get()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while processing historical month recovery.", e)
        } catch (e: ExecutionException) {
            throw IllegalStateException("Historical month recovery worker failed.", e.cause)
        }
    }

    private fun processTask(taskId: Long?, request: HistoricalMonthRecoveryRequest) {
        val executionToken: String? = UUID.randomUUID().toString()
        val target = stateService.claim(taskId, executionToken, request)
        if (target == null) return

        try {
            var stage = target.stage
            if (stage == HistoricalMonthRecoveryStatus.INGESTING) {
                ingest(target, request)
                val summary = fileService.summarize(target)
                check(summary.allImported()) {
                    ("Monthly recovery did not import every expected file. expected=" + summary.expectedFileCount
                            + ", imported=" + summary.importedFileCount
                            + ", failed=" + summary.failedFileCount)
                }
                stateService.completeIngestion(taskId, executionToken, summary, request)
                stage = HistoricalMonthRecoveryStatus.AGGREGATING
            }

            if (stage == HistoricalMonthRecoveryStatus.AGGREGATING) {
                val aggregatedRowCount = aggregate(target, request)
                stateService.completeAggregation(taskId, executionToken, aggregatedRowCount, request)
                stage = HistoricalMonthRecoveryStatus.GENERATING_FEATURES
            }

            if (stage == HistoricalMonthRecoveryStatus.GENERATING_FEATURES) {
                val featureResult = featureGenerationService.generate(
                    featureRequest(target, request)
                )
                stateService.completeFeatures(taskId, executionToken, featureResult!!)
            }
        } catch (failure: RuntimeException) {
            try { stateService.fail(taskId, executionToken, failure) } catch (stateFailure: RuntimeException) {
                failure.addSuppressed(stateFailure)
            }
            log.warn(
                "Failed an isolated historical month recovery task. targetMonth={}, marketType={}, symbol={}, error={}",
                target.targetMonth,
                target.marketType,
                target.symbol,
                failure.message,
                failure
            )
        }
    }

    private fun ingest(target: HistoricalMonthRecoveryTarget, request: HistoricalMonthRecoveryRequest) {
        for (fileId in fileService.fileIds(target)) {
            for (attempt in 1..request.ingestionAttemptsPerRun) {
                val dataFile = fileService.claim(fileId, request)
                if (dataFile == null) break
                try {
                    ingestionService.ingest(dataFile, null, request.maxIngestionAttempts)
                    break
                } catch (failure: RuntimeException) {
                    log.warn(
                        "Failed historical monthly file ingestion attempt. taskId={}, marketDataFileId={}, attemptInRun={}, attemptsPerRun={}, error={}",
                        target.taskId,
                        fileId,
                        attempt,
                        request.ingestionAttemptsPerRun,
                        failure.message
                    )
                }
            }
        }
    }

    private fun aggregate(target: HistoricalMonthRecoveryTarget, request: HistoricalMonthRecoveryRequest): Int {
        val periodFilter = BinancePeriodFilter(
            MarketDataPeriodType.MONTHLY,
            request.targetMonth,
            request.targetMonth,
            null,
            null
        )
        return aggregationRequests(target, request, periodFilter).stream()
            .mapToInt { aggregationRequest: KlineCandleAggregationRequest ->
                aggregationService.aggregate(
                    aggregationRequest
                ).affectedRowCount
            }
            .sum()
    }

    private fun aggregationRequests(
        target: HistoricalMonthRecoveryTarget,
        request: HistoricalMonthRecoveryRequest,
        periodFilter: BinancePeriodFilter?
    ): MutableList<KlineCandleAggregationRequest> {
        return java.util.List.of<KlineCandleAggregationRequest>(
            aggregationRequest(target, request, "5m", mutableListOf<String>("15m", "30m"), periodFilter),
            aggregationRequest(
                target,
                request,
                "1h",
                mutableListOf<String>("2h", "4h", "6h", "8h", "12h"),
                periodFilter
            ),
            aggregationRequest(target, request, "1d", mutableListOf<String>("3d", "1w", "1M", "1y"), periodFilter)
        )
    }

    private fun aggregationRequest(
        target: HistoricalMonthRecoveryTarget,
        request: HistoricalMonthRecoveryRequest,
        sourceInterval: String?,
        targetIntervals: MutableList<String>?,
        periodFilter: BinancePeriodFilter?
    ): KlineCandleAggregationRequest {
        return KlineCandleAggregationRequest(
            java.util.List.of<MarketType>(target.marketType),
            java.util.List.of<String>(target.symbol),
            request.quoteAssets,
            sourceInterval,
            targetIntervals,
            periodFilter
        )
    }

    private fun featureRequest(
        target: HistoricalMonthRecoveryTarget,
        request: HistoricalMonthRecoveryRequest
    ): ChartWindowFeatureGenerationRequest {
        val startTime = request.targetMonth!!.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        val endTime = request.targetMonth.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        val featureRequest = ChartWindowFeatureGenerationRequest(
            java.util.List.of<MarketType>(target.marketType),
            java.util.List.of<String>(target.symbol),
            request.quoteAssets,
            request.featureIntervals,
            request.featureWindowSizes,
            1,
            request.featureVersion,
            startTime,
            endTime
        )
        ChartWindowFeatureGenerationRequest.validate(featureRequest)
        return featureRequest
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(HistoricalMonthRecoveryPipelineService::class.java)
    }
}
