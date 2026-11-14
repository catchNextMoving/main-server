package wcwdfu.weasel.batch.binance.daily.execution

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckResult
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceReadinessService
import wcwdfu.weasel.batch.binance.daily.preparation.DailySymbolSelectionMode
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionResult
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureBatchSession
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.function.Predicate

class DailyMarketDataPipelineServiceTest {
    private val readinessService: DailyKlineSourceReadinessService =
        Mockito.mock<DailyKlineSourceReadinessService>(DailyKlineSourceReadinessService::class.java)
    private val stateService: DailyMarketDataRunStateService =
        Mockito.mock<DailyMarketDataRunStateService>(DailyMarketDataRunStateService::class.java)
    private val symbolStateService: DailyMarketDataSymbolRunStateService =
        Mockito.mock<DailyMarketDataSymbolRunStateService>(
            DailyMarketDataSymbolRunStateService::class.java
        )
    private val fileService: DailyMarketDataFileService =
        Mockito.mock<DailyMarketDataFileService>(DailyMarketDataFileService::class.java)
    private val ingestionService: BinanceKlineIngestionService =
        Mockito.mock<BinanceKlineIngestionService>(BinanceKlineIngestionService::class.java)
    private val partitionManager: KlineCandlePartitionManager? =
        Mockito.mock<KlineCandlePartitionManager>(KlineCandlePartitionManager::class.java)
    private val aggregationService: KlineCandleAggregationService =
        Mockito.mock<KlineCandleAggregationService>(KlineCandleAggregationService::class.java)
    private val featureService: ChartWindowFeatureGenerationService =
        Mockito.mock<ChartWindowFeatureGenerationService>(ChartWindowFeatureGenerationService::class.java)
    private val symbolPipelineExecutor: DailySymbolPipelineExecutor? =
        Mockito.mock<DailySymbolPipelineExecutor>(DailySymbolPipelineExecutor::class.java)
    private val service = DailyMarketDataPipelineService(
        readinessService,
        stateService,
        symbolStateService,
        fileService,
        ingestionService,
        partitionManager!!,
        aggregationService,
        featureService,
        symbolPipelineExecutor!!
    )

    init {
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            val tasks = invocation.getArgument<MutableList<out Runnable>?>(0)
            tasks.forEach { obj: Runnable -> obj.run() }
            null
        }).`when`<DailySymbolPipelineExecutor?>(symbolPipelineExecutor)
            .executeAll(org.mockito.kotlin.anyOrNull<MutableList<out Runnable>>())
    }

    @Test
    fun deferredSymbolIsCompletedOnlyAfterItsWriteFutureCommits() { assertDeferredCompletion(false) }

    @Test
    fun rolledBackGroupMarksItsSymbolFailedInsteadOfCompleted() { assertDeferredCompletion(true) }

    @Test
    fun committedWriteWithFailedCompletionStateIsRecordedAsFailedAndStillSummarized() {
        assertDeferredCompletion(false, true)
    }

    private fun assertDeferredCompletion(fail: Boolean, stateFailure: Boolean = false) {
        val request = request()
        val batch: ChartWindowFeatureBatchSession? =
            Mockito.mock<ChartWindowFeatureBatchSession>(ChartWindowFeatureBatchSession::class.java)
        val pending = CompletableFuture<ChartWindowFeatureGenerationResult>()
        val feature = ChartWindowFeatureGenerationResult(1, 12, 12, 0)
        org.mockito.kotlin.whenever(readinessService.check(request.sourceCheckRequest!!)).thenReturn(
            DailyKlineSourceCheckResult(
                1L,
                DailyMarketDataRunStatus.READY,
                1,
                6,
                1,
                1,
                1,
                0,
                0,
                mutableListOf<String>(),
                mutableListOf<String>()
            )
        )
        org.mockito.kotlin.whenever(symbolStateService.processableTargets(1L)).thenReturn(
            java.util.List.of<DailySymbolPipelineTarget>(DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT"))
        )
        org.mockito.kotlin.whenever(
            symbolStateService.claim(
                org.mockito.kotlin.eq(100L),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(
            DailyMarketDataRunStatus.GENERATING_FEATURES
        )
        org.mockito.kotlin.whenever(fileService.registerExpectedFiles(100L))
            .thenReturn(DailyPipelineFiles(mutableListOf<Long>(), mutableListOf<String>("BTCUSDT")))
        org.mockito.kotlin.whenever(featureService.openBatchSession()).thenReturn(batch)
        org.mockito.kotlin.whenever(
            featureService.generateDeferred(
                org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationRequest>(),
                org.mockito.kotlin.eq(batch)
            )
        ).thenReturn(pending)
        if (stateFailure) {
            Mockito.doThrow(IllegalStateException("State update failed"))
                .`when`<DailyMarketDataSymbolRunStateService?>(symbolStateService).completeFeatures(
                    org.mockito.kotlin.eq(100L),
                    org.mockito.kotlin.anyOrNull<String>(),
                    org.mockito.kotlin.eq(feature)
                )
        }
        org.mockito.kotlin.whenever(stateService.summarizeAndResult(1L))
            .thenReturn(Mockito.mock<DailyMarketDataPipelineResult>(DailyMarketDataPipelineResult::class.java))
        Mockito.doAnswer(Answer { call: InvocationOnMock ->
            Mockito.verify<DailyMarketDataSymbolRunStateService>(symbolStateService, Mockito.never()).completeFeatures(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationResult>()
            )
            if (fail) pending.completeExceptionally(IllegalStateException("rollback"))
            else pending.complete(feature)
            null
        }).`when`<ChartWindowFeatureBatchSession?>(batch).flush()
        service.run(request)
        val order = Mockito.inOrder(batch, symbolStateService, stateService)
        order.verify<ChartWindowFeatureBatchSession?>(batch).flush()
        if (fail) {
            order.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService).failIfOwned(
                org.mockito.kotlin.eq(100L),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<RuntimeException>()
            )
            Mockito.verify<DailyMarketDataSymbolRunStateService>(symbolStateService, Mockito.never()).completeFeatures(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationResult>()
            )
        } else {
            order.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService).completeFeatures(
                org.mockito.kotlin.eq(100L),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.eq(feature)
            )
            if (stateFailure) order.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService).failIfOwned(
                org.mockito.kotlin.eq(100L),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<RuntimeException>()
            )
        }
        order.verify<DailyMarketDataRunStateService?>(stateService).summarizeAndResult(1L)
        Mockito.verify<ChartWindowFeatureBatchSession>(batch).close()
    }

    @Test
    fun readySymbolShouldCompleteWhileAnotherSymbolIsStillWaiting() {
        val request = request()
        val files = DailyPipelineFiles(mutableListOf<Long>(10L, 11L), mutableListOf<String>("BTCUSDT"))
        val first: MarketDataFile? = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
        val second: MarketDataFile? = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
        org.mockito.kotlin.whenever(readinessService.check(request.sourceCheckRequest!!)).thenReturn(
            DailyKlineSourceCheckResult(
                1L,
                DailyMarketDataRunStatus.WAITING_SOURCE,
                1,
                6,
                18,
                4,
                2,
                2,
                0,
                mutableListOf<String>("SPOT:ETHUSDT:5m:MISSING_ZIP", "SPOT:ETHUSDT:1h:MISSING_ZIP"),
                mutableListOf<String>()
            )
        )
        val target = DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT")
        org.mockito.kotlin.whenever(symbolStateService.processableTargets(1L)).thenReturn(
            java.util.List.of<DailySymbolPipelineTarget>(target)
        )
        org.mockito.kotlin.whenever(
            symbolStateService.claim(
                org.mockito.kotlin.eq(100L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.eq(
                    Duration.ofHours(6)
                )
            )
        )
            .thenReturn(DailyMarketDataRunStatus.INGESTING)
        org.mockito.kotlin.whenever(fileService.registerExpectedFiles(100L)).thenReturn(files)
        org.mockito.kotlin.whenever(fileService.claimForIngestion(10L, request)).thenReturn(first)
        org.mockito.kotlin.whenever(fileService.claimForIngestion(11L, request)).thenReturn(second)
        org.mockito.kotlin.whenever(
            ingestionService.ingest(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        )
            .thenReturn(BinanceKlineIngestionResult("source", 1, 1))
        val fileSummary = DailyPipelineFileSummary(2, 2, 0, 312)
        org.mockito.kotlin.whenever(fileService.summarize(files.marketDataFileIds!!))
            .thenReturn(fileSummary)
        org.mockito.kotlin.whenever(aggregationService.aggregate(org.mockito.kotlin.anyOrNull<KlineCandleAggregationRequest>()))
            .thenReturn(KlineCandleAggregationResult(4))
        val featureResult = ChartWindowFeatureGenerationResult(1, 12, 12, 0)
        org.mockito.kotlin.whenever(featureService.generate(org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationRequest>()))
            .thenReturn(featureResult)
        val partiallyCompleted = DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.WAITING_SOURCE, 2, 1, 0, 0, 0, 1, 4, 2, 2, 0, 2, 0, 0, 12, 12, 12, 0
        )
        org.mockito.kotlin.whenever(stateService.summarizeAndResult(1L))
            .thenReturn(partiallyCompleted)

        val result = service.run(request)

        Assertions.assertThat<DailyMarketDataRunStatus?>(result!!.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Mockito.verify<BinanceKlineIngestionService>(ingestionService).ingest(first!!)
        Mockito.verify<BinanceKlineIngestionService>(ingestionService).ingest(second!!)
        val aggregationCaptor = org.mockito.kotlin.argumentCaptor<KlineCandleAggregationRequest>()
        Mockito.verify<KlineCandleAggregationService>(aggregationService, Mockito.times(3))
            .aggregate(aggregationCaptor.capture())
        Assertions.assertThat<KlineCandleAggregationRequest?>(aggregationCaptor.allValues)
            .filteredOn(Predicate { value: KlineCandleAggregationRequest -> value.sourceInterval == "1d" })
            .singleElement().satisfies(ThrowingConsumer { value: KlineCandleAggregationRequest ->
                Assertions.assertThat<String?>(value.targetIntervals).containsExactly("3d", "1w", "1M", "1y")
            })
        val stages = Mockito.inOrder(symbolStateService, featureService)
        stages.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService).recordIngestionProgress(
            org.mockito.kotlin.eq(100L),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.eq(fileSummary)
        )
        stages.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService)
            .completeIngestion(
                org.mockito.kotlin.eq(100L),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.eq(fileSummary),
                org.mockito.kotlin.eq(
                    Duration.ofHours(6)
                )
            )
        stages.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService).completeAggregation(
            org.mockito.kotlin.eq(100L),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.eq(12),
            org.mockito.kotlin.eq(
                Duration.ofHours(6)
            )
        )
        stages.verify<ChartWindowFeatureGenerationService?>(featureService)
            .generate(org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationRequest>())
        stages.verify<DailyMarketDataSymbolRunStateService?>(symbolStateService).completeFeatures(
            org.mockito.kotlin.eq(100L),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.eq(featureResult)
        )
        Mockito.verify<DailyMarketDataRunStateService>(stateService).summarizeAndResult(1L)
    }

    @Test
    fun sourceNotReadyShouldStopBeforeClaimingPipeline() {
        val request = request()
        org.mockito.kotlin.whenever(readinessService.check(request.sourceCheckRequest!!))
            .thenReturn(
                DailyKlineSourceCheckResult(
                    1L,
                    DailyMarketDataRunStatus.WAITING_SOURCE,
                    1,
                    6,
                    18,
                    2,
                    1,
                    1,
                    0,
                    mutableListOf<String>("SPOT:BTCUSDT:1d:MISSING_ZIP"),
                    mutableListOf<String>()
                )
            )
        val waiting = DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.WAITING_SOURCE, 2, 0, 0, 0, 0, 2, 2, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0
        )
        org.mockito.kotlin.whenever(stateService.summarizeAndResult(1L)).thenReturn(waiting)
        org.mockito.kotlin.whenever(symbolStateService.processableTargets(1L))
            .thenReturn(mutableListOf<DailySymbolPipelineTarget>())

        val result = service.run(request)

        Assertions.assertThat<DailyMarketDataRunStatus?>(result!!.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Mockito.verify<DailyMarketDataSymbolRunStateService>(symbolStateService, Mockito.never())
            .claim(ArgumentMatchers.anyLong(), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<Duration>())
        Mockito.verify<DailyMarketDataFileService>(fileService, Mockito.never())
            .registerExpectedFiles(ArgumentMatchers.anyLong())
        Mockito.verify<DailyMarketDataRunStateService>(stateService).summarizeAndResult(1L)
    }

    @Test
    fun failedSymbolShouldNotPreventNextSymbolFromBeingConsidered() {
        val request = request()
        val failed = DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT")
        val next = DailySymbolPipelineTarget(101L, MarketType.SPOT, "ETHUSDT")
        org.mockito.kotlin.whenever(readinessService.check(request.sourceCheckRequest!!))
            .thenReturn(
                DailyKlineSourceCheckResult(
                    1L,
                    DailyMarketDataRunStatus.READY,
                    1,
                    6,
                    18,
                    6,
                    6,
                    0,
                    0,
                    mutableListOf<String>(),
                    mutableListOf<String>()
                )
            )
        org.mockito.kotlin.whenever(symbolStateService.processableTargets(1L)).thenReturn(
            java.util.List.of<DailySymbolPipelineTarget>(failed, next)
        )
        org.mockito.kotlin.whenever(
            symbolStateService.claim(
                org.mockito.kotlin.eq(100L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.eq(
                    Duration.ofHours(6)
                )
            )
        )
            .thenReturn(DailyMarketDataRunStatus.INGESTING)
        org.mockito.kotlin.whenever(fileService.registerExpectedFiles(100L))
            .thenThrow(IllegalStateException("broken symbol"))
        org.mockito.kotlin.whenever(
            symbolStateService.claim(
                org.mockito.kotlin.eq(101L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.eq(
                    Duration.ofHours(6)
                )
            )
        ).thenReturn(null)
        org.mockito.kotlin.whenever(stateService.summarizeAndResult(1L)).thenReturn(
            DailyMarketDataPipelineResult(
                1L, DailyMarketDataRunStatus.FAILED, 2, 0, 0, 1, 0, 1, 6, 0, 6, 0, 0, 0, 0, 0, 0, 0, 0
            )
        )

        val result = service.run(request)

        Assertions.assertThat<DailyMarketDataRunStatus?>(result!!.status).isEqualTo(DailyMarketDataRunStatus.FAILED)
        Mockito.verify<DailyMarketDataSymbolRunStateService>(symbolStateService).failIfOwned(
            org.mockito.kotlin.eq(100L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.any<RuntimeException>()
        )
        Mockito.verify<DailyMarketDataSymbolRunStateService>(symbolStateService).claim(
            org.mockito.kotlin.eq(101L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.eq(
                Duration.ofHours(6)
            )
        )
        Mockito.verify<DailyMarketDataRunStateService>(stateService).summarizeAndResult(1L)
    }

    @Test
    fun failedFileShouldReceiveTwoAttemptsOnEveryPipelinePass() {
        val request = request()
        val files = DailyPipelineFiles(mutableListOf<Long>(10L), mutableListOf<String>("BTCUSDT"))
        val firstPassAttemptOne: MarketDataFile? = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
        val firstPassAttemptTwo: MarketDataFile? = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
        val secondPassAttemptOne: MarketDataFile? = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
        val secondPassAttemptTwo: MarketDataFile? = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
        org.mockito.kotlin.whenever(readinessService.check(request.sourceCheckRequest!!)).thenReturn(
            DailyKlineSourceCheckResult(
                1L,
                DailyMarketDataRunStatus.READY,
                1,
                6,
                18,
                3,
                3,
                0,
                0,
                mutableListOf<String>(),
                mutableListOf<String>()
            )
        )
        val target = DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT")
        org.mockito.kotlin.whenever(symbolStateService.processableTargets(1L)).thenReturn(
            java.util.List.of<DailySymbolPipelineTarget>(target)
        )
        org.mockito.kotlin.whenever(
            symbolStateService.claim(
                org.mockito.kotlin.eq(100L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.eq(
                    Duration.ofHours(6)
                )
            )
        )
            .thenReturn(DailyMarketDataRunStatus.INGESTING)
        org.mockito.kotlin.whenever(fileService.registerExpectedFiles(100L)).thenReturn(files)
        org.mockito.kotlin.whenever(fileService.claimForIngestion(10L, request)).thenReturn(
            firstPassAttemptOne,
            firstPassAttemptTwo,
            secondPassAttemptOne,
            secondPassAttemptTwo
        )
        org.mockito.kotlin.whenever(
            ingestionService.ingest(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        )
            .thenThrow(IllegalStateException("temporary failure"))
        org.mockito.kotlin.whenever(fileService.summarize(files.marketDataFileIds!!))
            .thenReturn(DailyPipelineFileSummary(1, 0, 1, 0))
        org.mockito.kotlin.whenever(stateService.summarizeAndResult(1L)).thenReturn(
            DailyMarketDataPipelineResult(
                1L, DailyMarketDataRunStatus.FAILED, 1, 0, 0, 1, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0
            )
        )

        service.run(request)
        service.run(request)

        Mockito.verify<BinanceKlineIngestionService>(ingestionService).ingest(firstPassAttemptOne!!)
        Mockito.verify<BinanceKlineIngestionService>(ingestionService).ingest(firstPassAttemptTwo!!)
        Mockito.verify<BinanceKlineIngestionService>(ingestionService).ingest(secondPassAttemptOne!!)
        Mockito.verify<BinanceKlineIngestionService>(ingestionService).ingest(secondPassAttemptTwo!!)
        Mockito.verify<BinanceKlineIngestionService>(ingestionService, Mockito.times(4)).ingest(
            org.mockito.kotlin.any<MarketDataFile>()
        )
    }

    @Test
    fun manualOneHourSourceShouldAggregateOnlyTheOneHourDerivedFamily() {
        val request = DailyMarketDataPipelineRequest(
            DailyKlineSourceCheckRequest(
                LocalDate.parse("2026-08-13"),
                java.util.List.of<MarketType>(MarketType.SPOT),
                mutableListOf<String>("BTCUSDT"),
                mutableListOf<String>("USDT"),
                mutableListOf<String>("1h"),
                12,
                18,
                3,
                Duration.ofHours(1),
                4,
                DailySymbolSelectionMode.MANUAL_EXPLICIT
            ),
            2,
            Duration.ofHours(1),
            Duration.ofHours(6),
            mutableListOf<String>("1h", "4h"),
            mutableListOf<Int>(24, 48),
            "chart-window-v1"
        )
        org.mockito.kotlin.whenever(readinessService.check(request.sourceCheckRequest!!)).thenReturn(
            DailyKlineSourceCheckResult(
                1L,
                DailyMarketDataRunStatus.READY,
                1,
                6,
                1,
                1,
                1,
                0,
                0,
                mutableListOf<String>(),
                mutableListOf<String>()
            )
        )
        org.mockito.kotlin.whenever(symbolStateService.processableTargets(1L)).thenReturn(
            java.util.List.of<DailySymbolPipelineTarget>(
                DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT")
            )
        )
        org.mockito.kotlin.whenever(
            symbolStateService.claim(
                org.mockito.kotlin.eq(100L), org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.eq(
                    Duration.ofHours(6)
                )
            )
        )
            .thenReturn(DailyMarketDataRunStatus.AGGREGATING)
        org.mockito.kotlin.whenever(aggregationService.aggregate(org.mockito.kotlin.anyOrNull<KlineCandleAggregationRequest>()))
            .thenReturn(KlineCandleAggregationResult(6))
        org.mockito.kotlin.whenever(featureService.generate(org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationRequest>()))
            .thenReturn(ChartWindowFeatureGenerationResult(1, 1, 1, 0))
        org.mockito.kotlin.whenever(stateService.summarizeAndResult(1L)).thenReturn(
            DailyMarketDataPipelineResult(
                1L, DailyMarketDataRunStatus.COMPLETED, 1, 1, 0, 0, 0, 0, 1, 1, 0, 0, 1, 0, 0, 6, 1, 1, 0
            )
        )
        val captor =
            org.mockito.kotlin.argumentCaptor<KlineCandleAggregationRequest>()

        service.run(request)

        Mockito.verify<KlineCandleAggregationService>(aggregationService).aggregate(captor.capture())
        Assertions.assertThat(captor.lastValue.sourceInterval).isEqualTo("1h")
        Assertions.assertThat<String?>(captor.lastValue.targetIntervals)
            .containsExactly("2h", "4h", "6h", "8h", "12h")
        Mockito.verify<DailyMarketDataSymbolRunStateService>(symbolStateService).completeAggregation(
            org.mockito.kotlin.eq(100L),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.eq(6),
            org.mockito.kotlin.eq(
                Duration.ofHours(6)
            )
        )
    }

    private fun request(): DailyMarketDataPipelineRequest {
        return DailyMarketDataPipelineRequest(
            DailyKlineSourceCheckRequest(
                LocalDate.parse("2026-08-13"),
                java.util.List.of<MarketType>(MarketType.SPOT),
                mutableListOf<String>(),
                mutableListOf<String>("USDT"),
                mutableListOf<String>("5m", "1h", "1d"),
                12,
                18,
                3,
                Duration.ofHours(1),
                4
            ),
            2,
            Duration.ofHours(1),
            Duration.ofHours(6),
            mutableListOf<String>("1h", "4h", "1d"),
            mutableListOf<Int>(24, 48),
            "chart-window-v1"
        )
    }
}
