package wcwdfu.weasel.batch.binance.daily.execution

import java.util.ArrayList
import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceReadinessService
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureBatchSession
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.YearMonth
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.function.BiFunction

@Service
class DailyMarketDataPipelineService(
    private val sourceReadinessService: DailyKlineSourceReadinessService,
    private val runStateService: DailyMarketDataRunStateService,
    private val symbolRunStateService: DailyMarketDataSymbolRunStateService,
    private val dataFileService: DailyMarketDataFileService,
    private val ingestionService: BinanceKlineIngestionService,
    private val partitionManager: KlineCandlePartitionManager,
    private val aggregationService: KlineCandleAggregationService,
    private val featureGenerationService: ChartWindowFeatureGenerationService,
    private val symbolPipelineExecutor: DailySymbolPipelineExecutor
) {

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun run(request: DailyMarketDataPipelineRequest): DailyMarketDataPipelineResult? {
        val sourceResult = sourceReadinessService.check(request.sourceCheckRequest!!)
        val runId = sourceResult!!.runId
        if (sourceResult.status == DailyMarketDataRunStatus.COMPLETED) return runStateService.result(runId!!)

        val targets = symbolRunStateService.processableTargets(runId)
        if (!targets.isEmpty()) {
            ensurePartitions(request)
            val completions = ConcurrentLinkedQueue<CompletableFuture<Void>>()
            featureGenerationService.openBatchSession().use { batch ->
                symbolPipelineExecutor.executeAll(
                    targets.stream()
                        .map<Runnable> { target: DailySymbolPipelineTarget ->
                            Runnable {
                                processSymbol(
                                    target,
                                    request,
                                    batch,
                                    completions
                                )
                            }
                        }
                        .toList())
                if (batch != null) batch.flush()
                CompletableFuture.allOf(*completions.toTypedArray())
                    .join()
            }
        }
        val result = runStateService.summarizeAndResult(runId)
        log.info(
            "Completed daily market data pipeline pass. runId={}, targetDay={}, status={}, processableSymbols={}, completedSymbols={}, staleSymbols={}, failedSymbols={}, retryExhaustedSymbols={}, pendingSymbols={}, expectedFiles={}, importedFiles={}, aggregatedRows={}, generatedFeatures={}, affectedFeatures={}, skippedFeatures={}",
            result.runId,
            request.sourceCheckRequest.targetDay,
            result.status,
            targets.size,
            result.completedSymbolCount,
            result.staleSymbolCount,
            result.failedSymbolCount,
            result.retryExhaustedSymbolCount,
            result.pendingSymbolCount,
            result.expectedFileCount,
            result.importedFileCount,
            result.aggregatedRowCount,
            result.generatedFeatureCount,
            result.affectedFeatureCount,
            result.skippedFeatureCount
        )
        return result
    }

    private fun processSymbol(
        target: DailySymbolPipelineTarget, request: DailyMarketDataPipelineRequest,
        batch: ChartWindowFeatureBatchSession?, completions: ConcurrentLinkedQueue<CompletableFuture<Void>>
    ) {
        val executionToken = UUID.randomUUID().toString()
        try {
            var stage = symbolRunStateService.claim(
                target.symbolRunId,
                executionToken,
                request.pipelineLeaseDuration!!
            )
            if (stage == null || stage == DailyMarketDataRunStatus.COMPLETED) return
            val files = dataFileService.registerExpectedFiles(target.symbolRunId)
            if (stage == DailyMarketDataRunStatus.INGESTING) {
                ingestFiles(files.marketDataFileIds!!, request)
                val summary = dataFileService.summarize(files.marketDataFileIds)
                symbolRunStateService.recordIngestionProgress(target.symbolRunId, executionToken, summary)
                check(summary.allImported()) {
                    ("Daily symbol ingestion did not import every expected file. expected="
                            + summary.expectedFileCount
                            + ", imported=" + summary.importedFileCount
                            + ", failed=" + summary.failedFileCount)
                }
                symbolRunStateService.completeIngestion(
                    target.symbolRunId,
                    executionToken,
                    summary,
                    request.pipelineLeaseDuration
                )
                stage = DailyMarketDataRunStatus.AGGREGATING
            }

            if (stage == DailyMarketDataRunStatus.AGGREGATING) {
                val aggregatedRowCount = aggregate(request, target)
                symbolRunStateService.completeAggregation(
                    target.symbolRunId,
                    executionToken,
                    aggregatedRowCount,
                    request.pipelineLeaseDuration
                )
                stage = DailyMarketDataRunStatus.GENERATING_FEATURES
            }

            if (stage == DailyMarketDataRunStatus.GENERATING_FEATURES) {
                if (batch != null) {
                    completions.add(
                        featureGenerationService.generateDeferred(
                            request.featureRequest(
                                java.util.List.of<MarketType>(target.marketType),
                                java.util.List.of<String>(target.symbol)
                            ), batch
                        )
                            .handle<Void?>(BiFunction { result: ChartWindowFeatureGenerationResult?, failure: Throwable? ->
                                completeDeferredFeatures(target, request, executionToken, result, failure)
                                null
                            })
                    )
                    return
                }
                val featureResult = featureGenerationService.generate(
                    request.featureRequest(java.util.List.of<MarketType>(target.marketType), java.util.List.of<String>(target.symbol))
                )
                symbolRunStateService.completeFeatures(target.symbolRunId, executionToken, featureResult!!)
            }
        } catch (failure: RuntimeException) {
            failSymbol(target, request, executionToken, failure)
        }
    }

    private fun completeDeferredFeatures(
        target: DailySymbolPipelineTarget, request: DailyMarketDataPipelineRequest,
        executionToken: String, result: ChartWindowFeatureGenerationResult?, failure: Throwable?
    ) {
        try {
            if (failure != null) throw IllegalStateException("Grouped feature write failed", failure)
            symbolRunStateService.completeFeatures(target.symbolRunId, executionToken, requireNotNull(result))
        } catch (exception: RuntimeException) {
            failSymbol(target, request, executionToken, exception)
        }
    }

    private fun failSymbol(
        target: DailySymbolPipelineTarget, request: DailyMarketDataPipelineRequest,
        executionToken: String, failure: RuntimeException
    ) {
        symbolRunStateService.failIfOwned(target.symbolRunId, executionToken, failure)
        log.warn(
            "Failed an isolated daily symbol pipeline. targetDay={}, marketType={}, symbol={}, error={}",
            request.sourceCheckRequest!!.targetDay, target.marketType, target.symbol, failure.message, failure
        )
    }

    private fun ensurePartitions(request: DailyMarketDataPipelineRequest) {
        val day = request.sourceCheckRequest!!.targetDay
        if (request.sourceCheckRequest.intervals!!.contains("1d")) {
            partitionManager.ensureDailyDerivedPartitions(day, day!!.plusDays(1))
        } else {
            partitionManager.ensureMonthlyPartitions(YearMonth.from(day), YearMonth.from(day!!.plusDays(1)))
        }
    }

    private fun ingestFiles(dataFileIds: MutableList<Long>, request: DailyMarketDataPipelineRequest) {
        for (dataFileId in dataFileIds) {
            for (attempt in 1..request.ingestionAttemptsPerRun) {
                val dataFile = dataFileService.claimForIngestion(dataFileId, request)
                if (dataFile == null) break
                try {
                    ingestionService.ingest(dataFile)
                    break
                } catch (failure: RuntimeException) {
                    log.warn(
                        "Failed a daily pipeline file ingestion attempt. runTargetDay={}, marketDataFileId={}, attemptInRun={}, attemptsPerRun={}, error={}",
                        request.sourceCheckRequest!!.targetDay,
                        dataFileId,
                        attempt,
                        request.ingestionAttemptsPerRun,
                        failure.message,
                        failure
                    )
                }
            }
        }
    }

    private fun aggregate(request: DailyMarketDataPipelineRequest, target: DailySymbolPipelineTarget): Int {
        val periodFilter = BinancePeriodFilter(
            MarketDataPeriodType.DAILY,
            null,
            null,
            request.sourceCheckRequest!!.targetDay!!,
            request.sourceCheckRequest.targetDay
        )
        return aggregationRequests(request, target, periodFilter)!!.stream()
            .mapToInt { aggregationRequest: KlineCandleAggregationRequest ->
                aggregationService.aggregate(
                    aggregationRequest
                ).affectedRowCount
            }
            .sum()
    }

    private fun aggregationRequests(
        request: DailyMarketDataPipelineRequest,
        target: DailySymbolPipelineTarget,
        periodFilter: BinancePeriodFilter?
    ): MutableList<KlineCandleAggregationRequest>? {
        val requests: MutableList<KlineCandleAggregationRequest> = ArrayList<KlineCandleAggregationRequest>()
        if (request.sourceCheckRequest!!.intervals!!.contains("5m")) {
            requests.add(aggregationRequest(request, target, "5m", mutableListOf<String>("15m", "30m"), periodFilter))
        }
        if (request.sourceCheckRequest.intervals.contains("1h")) {
            requests.add(
                aggregationRequest(
                    request,
                    target,
                    "1h",
                    mutableListOf<String>("2h", "4h", "6h", "8h", "12h"),
                    periodFilter
                )
            )
        }
        if (request.sourceCheckRequest.intervals.contains("1d")) {
            requests.add(
                aggregationRequest(
                    request,
                    target,
                    "1d",
                    mutableListOf<String>("3d", "1w", "1M", "1y"),
                    periodFilter
                )
            )
        }
        return java.util.List.copyOf<KlineCandleAggregationRequest>(requests)
    }

    private fun aggregationRequest(
        request: DailyMarketDataPipelineRequest,
        target: DailySymbolPipelineTarget,
        sourceInterval: String?,
        targetIntervals: MutableList<String>?,
        periodFilter: BinancePeriodFilter?
    ): KlineCandleAggregationRequest {
        return KlineCandleAggregationRequest(
            java.util.List.of<MarketType>(target.marketType),
            java.util.List.of<String>(target.symbol),
            request.sourceCheckRequest!!.quoteAssets,
            sourceInterval,
            targetIntervals,
            periodFilter
        )
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(DailyMarketDataPipelineService::class.java) }
}
