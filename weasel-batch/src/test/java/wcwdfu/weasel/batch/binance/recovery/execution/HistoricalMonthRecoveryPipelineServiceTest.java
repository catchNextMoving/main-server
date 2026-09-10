package wcwdfu.weasel.batch.binance.recovery.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult;
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifest;
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifestService;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalMonthRecoveryPipelineServiceTest {

    private final HistoricalMonthRecoveryManifestService manifestService =
        mock(HistoricalMonthRecoveryManifestService.class);
    private final HistoricalMonthRecoveryFileService fileService = mock(HistoricalMonthRecoveryFileService.class);
    private final HistoricalMonthRecoveryStateService stateService = mock(HistoricalMonthRecoveryStateService.class);
    private final BinanceKlineIngestionService ingestionService = mock(BinanceKlineIngestionService.class);
    private final KlineCandlePartitionManager partitionManager = mock(KlineCandlePartitionManager.class);
    private final KlineCandleAggregationService aggregationService = mock(KlineCandleAggregationService.class);
    private final ChartWindowFeatureGenerationService featureService =
        mock(ChartWindowFeatureGenerationService.class);
    private final HistoricalMonthRecoveryPipelineService service = new HistoricalMonthRecoveryPipelineService(
        manifestService,
        fileService,
        stateService,
        ingestionService,
        partitionManager,
        aggregationService,
        featureService
    );

    @Test
    void shouldRunAllStagesForOneMonthlySymbolTask() {
        HistoricalMonthRecoveryRequest request = request();
        HistoricalMonthRecoveryManifest manifest = new HistoricalMonthRecoveryManifest(
            List.of(41L),
            100,
            20,
            1,
            0,
            0
        );
        HistoricalMonthRecoveryTarget target = new HistoricalMonthRecoveryTarget(
            41L,
            7L,
            MarketType.SPOT,
            "OLDUSDT",
            request.targetMonth(),
            HistoricalMonthRecoveryStatus.INGESTING
        );
        HistoricalMonthRecoveryResult expected = new HistoricalMonthRecoveryResult(
            request.targetMonth(), 100, 20, 1, 1, 0, 0, 3, 1000, 30, 40, 40, 0
        );
        when(manifestService.prepare(request)).thenReturn(manifest);
        when(stateService.claim(
            org.mockito.ArgumentMatchers.eq(41L),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(request)
        )).thenReturn(target);
        when(fileService.fileIds(target)).thenReturn(List.of());
        when(fileService.summarize(target)).thenReturn(new HistoricalMonthRecoveryFileSummary(3, 3, 0, 1000));
        when(aggregationService.aggregate(any())).thenReturn(new KlineCandleAggregationResult(10));
        when(featureService.generate(any())).thenReturn(new ChartWindowFeatureGenerationResult(1, 40, 40, 0));
        when(stateService.result(request, manifest)).thenReturn(expected);

        HistoricalMonthRecoveryResult result = service.run(request);

        assertThat(result).isEqualTo(expected);
        verify(partitionManager).ensureDailyDerivedPartitions(request.targetMonth().atDay(1),
            request.targetMonth().plusMonths(1).atDay(1));
        var aggregationCaptor = ArgumentCaptor.forClass(
            wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest.class);
        verify(aggregationService, times(3)).aggregate(aggregationCaptor.capture());
        assertThat(aggregationCaptor.getAllValues()).filteredOn(value -> value.sourceInterval().equals("1d"))
            .singleElement().satisfies(value ->
                assertThat(value.targetIntervals()).containsExactly("3d", "1w", "1M", "1y"));
        verify(stateService).completeIngestion(
            org.mockito.ArgumentMatchers.eq(41L),
            org.mockito.ArgumentMatchers.anyString(),
            any(),
            org.mockito.ArgumentMatchers.eq(request)
        );
        verify(stateService).completeAggregation(
            org.mockito.ArgumentMatchers.eq(41L),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(30),
            org.mockito.ArgumentMatchers.eq(request)
        );
        verify(stateService).completeFeatures(
            org.mockito.ArgumentMatchers.eq(41L),
            org.mockito.ArgumentMatchers.anyString(),
            any()
        );

        ArgumentCaptor<ChartWindowFeatureGenerationRequest> featureCaptor =
            ArgumentCaptor.forClass(ChartWindowFeatureGenerationRequest.class);
        verify(featureService).generate(featureCaptor.capture());
        assertThat(featureCaptor.getValue().startTime()).isEqualTo(Instant.parse("2023-07-01T00:00:00Z"));
        assertThat(featureCaptor.getValue().endTime()).isEqualTo(Instant.parse("2023-08-01T00:00:00Z"));
        assertThat(featureCaptor.getValue().symbols()).containsExactly("OLDUSDT");
    }

    private HistoricalMonthRecoveryRequest request() {
        return new HistoricalMonthRecoveryRequest(
            YearMonth.parse("2023-07"),
            List.of(MarketType.SPOT),
            List.of("OLDUSDT"),
            List.of("USDT"),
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
        );
    }
}
