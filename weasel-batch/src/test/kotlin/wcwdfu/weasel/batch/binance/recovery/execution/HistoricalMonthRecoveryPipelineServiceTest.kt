package wcwdfu.weasel.batch.binance.recovery.execution

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifest
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifestService
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.util.function.Predicate

class HistoricalMonthRecoveryPipelineServiceTest {
    private val manifestService: HistoricalMonthRecoveryManifestService =
        Mockito.mock<HistoricalMonthRecoveryManifestService>(HistoricalMonthRecoveryManifestService::class.java)
    private val fileService: HistoricalMonthRecoveryFileService =
        Mockito.mock<HistoricalMonthRecoveryFileService>(HistoricalMonthRecoveryFileService::class.java)
    private val stateService: HistoricalMonthRecoveryStateService =
        Mockito.mock<HistoricalMonthRecoveryStateService>(HistoricalMonthRecoveryStateService::class.java)
    private val ingestionService: BinanceKlineIngestionService? =
        Mockito.mock<BinanceKlineIngestionService>(BinanceKlineIngestionService::class.java)
    private val partitionManager: KlineCandlePartitionManager? =
        Mockito.mock<KlineCandlePartitionManager>(KlineCandlePartitionManager::class.java)
    private val aggregationService: KlineCandleAggregationService =
        Mockito.mock<KlineCandleAggregationService>(KlineCandleAggregationService::class.java)
    private val featureService: ChartWindowFeatureGenerationService =
        Mockito.mock<ChartWindowFeatureGenerationService>(ChartWindowFeatureGenerationService::class.java)
    private val service = HistoricalMonthRecoveryPipelineService(
        manifestService,
        fileService,
        stateService,
        ingestionService!!,
        partitionManager!!,
        aggregationService,
        featureService
    )

    @Test
    fun shouldRunAllStagesForOneMonthlySymbolTask() {
        val request = request()
        val manifest = HistoricalMonthRecoveryManifest(
            mutableListOf<Long>(41L),
            100,
            20,
            1,
            0,
            0
        )
        val target = HistoricalMonthRecoveryTarget(
            41L,
            7L,
            MarketType.SPOT,
            "OLDUSDT",
            request.targetMonth,
            HistoricalMonthRecoveryStatus.INGESTING
        )
        val expected = HistoricalMonthRecoveryResult(
            request.targetMonth, 100, 20, 1, 1, 0, 0, 3, 1000, 30, 40, 40, 0
        )
        org.mockito.kotlin.whenever(manifestService.prepare(request)).thenReturn(manifest)
        org.mockito.kotlin.whenever(
            stateService.claim(
                org.mockito.kotlin.eq(41L),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.eq(request)
            )
        ).thenReturn(target)
        org.mockito.kotlin.whenever(fileService.fileIds(target)).thenReturn(mutableListOf<Long>())
        org.mockito.kotlin.whenever(fileService.summarize(target))
            .thenReturn(HistoricalMonthRecoveryFileSummary(3, 3, 0, 1000))
        org.mockito.kotlin.whenever(aggregationService.aggregate(org.mockito.kotlin.anyOrNull<KlineCandleAggregationRequest>()))
            .thenReturn(KlineCandleAggregationResult(10))
        org.mockito.kotlin.whenever(featureService.generate(org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationRequest>()))
            .thenReturn(ChartWindowFeatureGenerationResult(1, 40, 40, 0))
        org.mockito.kotlin.whenever(stateService.result(request, manifest)).thenReturn(expected)

        val result = service.run(request)

        Assertions.assertThat<HistoricalMonthRecoveryResult?>(result).isEqualTo(expected)
        Mockito.verify<KlineCandlePartitionManager>(partitionManager).ensureDailyDerivedPartitions(
            request.targetMonth!!.atDay(1),
            request.targetMonth.plusMonths(1).atDay(1)
        )
        val aggregationCaptor = org.mockito.kotlin.argumentCaptor<KlineCandleAggregationRequest>()
        Mockito.verify<KlineCandleAggregationService>(aggregationService, Mockito.times(3))
            .aggregate(aggregationCaptor.capture())
        Assertions.assertThat<KlineCandleAggregationRequest?>(aggregationCaptor.allValues)
            .filteredOn(Predicate { value: KlineCandleAggregationRequest -> value.sourceInterval == "1d" })
            .singleElement().satisfies(ThrowingConsumer { value: KlineCandleAggregationRequest ->
                Assertions.assertThat<String?>(value.targetIntervals).containsExactly("3d", "1w", "1M", "1y")
            })
        Mockito.verify<HistoricalMonthRecoveryStateService>(stateService).completeIngestion(
            org.mockito.kotlin.eq(41L),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<HistoricalMonthRecoveryFileSummary>(),
            org.mockito.kotlin.eq(request)
        )
        Mockito.verify<HistoricalMonthRecoveryStateService>(stateService).completeAggregation(
            org.mockito.kotlin.eq(41L),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.eq(30),
            org.mockito.kotlin.eq(request)
        )
        Mockito.verify<HistoricalMonthRecoveryStateService>(stateService).completeFeatures(
            org.mockito.kotlin.eq(41L),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<ChartWindowFeatureGenerationResult>()
        )

        val featureCaptor =
            org.mockito.kotlin.argumentCaptor<ChartWindowFeatureGenerationRequest>()
        Mockito.verify<ChartWindowFeatureGenerationService>(featureService).generate(featureCaptor.capture())
        Assertions.assertThat(featureCaptor.lastValue.startTime).isEqualTo(Instant.parse("2023-07-01T00:00:00Z"))
        Assertions.assertThat(featureCaptor.lastValue.endTime).isEqualTo(Instant.parse("2023-08-01T00:00:00Z"))
        Assertions.assertThat<String?>(featureCaptor.lastValue.symbols).containsExactly("OLDUSDT")
    }

    private fun request(): HistoricalMonthRecoveryRequest {
        return HistoricalMonthRecoveryRequest(
            YearMonth.parse("2023-07"),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("OLDUSDT"),
            mutableListOf<String>("USDT"),
            null,
            2,
            1,
            2,
            3,
            Duration.ofMinutes(10),
            Duration.ofMinutes(30),
            ChartWindowFeaturePolicy.SUPPORTED_INTERVALS,
            ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES,
            "chart-window-v1"
        )
    }
}
