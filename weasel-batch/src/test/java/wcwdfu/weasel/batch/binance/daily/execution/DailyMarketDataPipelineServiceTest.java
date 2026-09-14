package wcwdfu.weasel.batch.binance.daily.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckResult;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceReadinessService;
import wcwdfu.weasel.batch.binance.daily.preparation.DailySymbolSelectionMode;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataPipelineServiceTest {

    private final DailyKlineSourceReadinessService readinessService = mock(DailyKlineSourceReadinessService.class);
    private final DailyMarketDataRunStateService stateService = mock(DailyMarketDataRunStateService.class);
    private final DailyMarketDataSymbolRunStateService symbolStateService = mock(
        DailyMarketDataSymbolRunStateService.class
    );
    private final DailyMarketDataFileService fileService = mock(DailyMarketDataFileService.class);
    private final BinanceKlineIngestionService ingestionService = mock(BinanceKlineIngestionService.class);
    private final KlineCandlePartitionManager partitionManager = mock(KlineCandlePartitionManager.class);
    private final KlineCandleAggregationService aggregationService = mock(KlineCandleAggregationService.class);
    private final ChartWindowFeatureGenerationService featureService = mock(ChartWindowFeatureGenerationService.class);
    private final DailySymbolPipelineExecutor symbolPipelineExecutor = mock(DailySymbolPipelineExecutor.class);
    private final DailyMarketDataPipelineService service = new DailyMarketDataPipelineService(
        readinessService,
        stateService,
        symbolStateService,
        fileService,
        ingestionService,
        partitionManager,
        aggregationService,
        featureService,
        symbolPipelineExecutor
    );

    DailyMarketDataPipelineServiceTest() {
        doAnswer(invocation -> {
            List<? extends Runnable> tasks = invocation.getArgument(0);
            tasks.forEach(Runnable::run);
            return null;
        }).when(symbolPipelineExecutor).executeAll(any());
    }

    @Test
    void deferredSymbolIsCompletedOnlyAfterItsWriteFutureCommits() {
        assertDeferredCompletion(false);
    }

    @Test
    void rolledBackGroupMarksItsSymbolFailedInsteadOfCompleted() {
        assertDeferredCompletion(true);
    }

    private void assertDeferredCompletion(boolean fail) {
        assertDeferredCompletion(fail, false);
    }

    @Test
    void committedWriteWithFailedCompletionStateIsRecordedAsFailedAndStillSummarized() {
        assertDeferredCompletion(false, true);
    }

    private void assertDeferredCompletion(boolean fail, boolean stateFailure) {
        var request = request();
        var batch = mock(wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureBatchSession.class);
        var pending = new java.util.concurrent.CompletableFuture<ChartWindowFeatureGenerationResult>();
        var feature = new ChartWindowFeatureGenerationResult(1, 12, 12, 0);
        when(readinessService.check(request.sourceCheckRequest())).thenReturn(new DailyKlineSourceCheckResult(
            1L, DailyMarketDataRunStatus.READY, 1, 6, 1, 1, 1, 0, 0, List.of(), List.of()));
        when(symbolStateService.processableTargets(1L)).thenReturn(List.of(new DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT")));
        when(symbolStateService.claim(eq(100L), any(), any())).thenReturn(DailyMarketDataRunStatus.GENERATING_FEATURES);
        when(fileService.registerExpectedFiles(100L)).thenReturn(new DailyPipelineFiles(List.of(), List.of("BTCUSDT")));
        when(featureService.openBatchSession()).thenReturn(batch);
        when(featureService.generateDeferred(any(), eq(batch))).thenReturn(pending);
        if (stateFailure) {
            org.mockito.Mockito.doThrow(new IllegalStateException("State update failed"))
                .when(symbolStateService).completeFeatures(eq(100L), any(), eq(feature));
        }
        when(stateService.summarizeAndResult(1L)).thenReturn(mock(DailyMarketDataPipelineResult.class));
        doAnswer(call -> {
            verify(symbolStateService, never()).completeFeatures(anyLong(), any(), any());
            if (fail) pending.completeExceptionally(new IllegalStateException("rollback"));
            else pending.complete(feature);
            return null;
        }).when(batch).flush();
        service.run(request);
        var order = inOrder(batch, symbolStateService, stateService);
        order.verify(batch).flush();
        if (fail) {
            order.verify(symbolStateService).failIfOwned(eq(100L), any(), any());
            verify(symbolStateService, never()).completeFeatures(anyLong(), any(), any());
        } else {
            order.verify(symbolStateService).completeFeatures(eq(100L), any(), eq(feature));
            if (stateFailure) order.verify(symbolStateService).failIfOwned(eq(100L), any(), any());
        }
        order.verify(stateService).summarizeAndResult(1L);
        verify(batch).close();
    }

    @Test
    void readySymbolShouldCompleteWhileAnotherSymbolIsStillWaiting() {
        DailyMarketDataPipelineRequest request = request();
        DailyPipelineFiles files = new DailyPipelineFiles(List.of(10L, 11L), List.of("BTCUSDT"));
        MarketDataFile first = mock(MarketDataFile.class);
        MarketDataFile second = mock(MarketDataFile.class);
        when(readinessService.check(request.sourceCheckRequest())).thenReturn(new DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.WAITING_SOURCE,
            1,
            6,
            18,
            4,
            2,
            2,
            0,
            List.of("SPOT:ETHUSDT:5m:MISSING_ZIP", "SPOT:ETHUSDT:1h:MISSING_ZIP"),
            List.of()
        ));
        DailySymbolPipelineTarget target = new DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT");
        when(symbolStateService.processableTargets(1L)).thenReturn(List.of(target));
        when(symbolStateService.claim(eq(100L), any(), eq(Duration.ofHours(6))))
            .thenReturn(DailyMarketDataRunStatus.INGESTING);
        when(fileService.registerExpectedFiles(100L)).thenReturn(files);
        when(fileService.claimForIngestion(10L, request)).thenReturn(first);
        when(fileService.claimForIngestion(11L, request)).thenReturn(second);
        when(ingestionService.ingest(any(MarketDataFile.class)))
            .thenReturn(new BinanceKlineIngestionResult("source", 1, 1));
        DailyPipelineFileSummary fileSummary = new DailyPipelineFileSummary(2, 2, 0, 312);
        when(fileService.summarize(files.marketDataFileIds())).thenReturn(fileSummary);
        when(aggregationService.aggregate(any())).thenReturn(new KlineCandleAggregationResult(4));
        ChartWindowFeatureGenerationResult featureResult = new ChartWindowFeatureGenerationResult(1, 12, 12, 0);
        when(featureService.generate(any())).thenReturn(featureResult);
        DailyMarketDataPipelineResult partiallyCompleted = new DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.WAITING_SOURCE, 2, 1, 0, 0, 0, 1, 4, 2, 2, 0, 2, 0, 0, 12, 12, 12, 0
        );
        when(stateService.summarizeAndResult(1L)).thenReturn(partiallyCompleted);

        DailyMarketDataPipelineResult result = service.run(request);

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        verify(ingestionService).ingest(first);
        verify(ingestionService).ingest(second);
        var aggregationCaptor = org.mockito.ArgumentCaptor.forClass(
            wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest.class);
        verify(aggregationService, org.mockito.Mockito.times(3)).aggregate(aggregationCaptor.capture());
        assertThat(aggregationCaptor.getAllValues()).filteredOn(value -> value.sourceInterval().equals("1d"))
            .singleElement().satisfies(value ->
                assertThat(value.targetIntervals()).containsExactly("3d", "1w", "1M", "1y"));
        InOrder stages = inOrder(symbolStateService, featureService);
        stages.verify(symbolStateService).recordIngestionProgress(eq(100L), any(), eq(fileSummary));
        stages.verify(symbolStateService)
            .completeIngestion(eq(100L), any(), eq(fileSummary), eq(Duration.ofHours(6)));
        stages.verify(symbolStateService).completeAggregation(eq(100L), any(), eq(12), eq(Duration.ofHours(6)));
        stages.verify(featureService).generate(any());
        stages.verify(symbolStateService).completeFeatures(eq(100L), any(), eq(featureResult));
        verify(stateService).summarizeAndResult(1L);
    }

    @Test
    void sourceNotReadyShouldStopBeforeClaimingPipeline() {
        DailyMarketDataPipelineRequest request = request();
        when(readinessService.check(request.sourceCheckRequest()))
            .thenReturn(new DailyKlineSourceCheckResult(
                1L,
                DailyMarketDataRunStatus.WAITING_SOURCE,
                1,
                6,
                18,
                2,
                1,
                1,
                0,
                List.of("SPOT:BTCUSDT:1d:MISSING_ZIP"),
                List.of()
            ));
        DailyMarketDataPipelineResult waiting = new DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.WAITING_SOURCE, 2, 0, 0, 0, 0, 2, 2, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0
        );
        when(stateService.summarizeAndResult(1L)).thenReturn(waiting);
        when(symbolStateService.processableTargets(1L)).thenReturn(List.of());

        DailyMarketDataPipelineResult result = service.run(request);

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        verify(symbolStateService, never()).claim(anyLong(), any(), any());
        verify(fileService, never()).registerExpectedFiles(anyLong());
        verify(stateService).summarizeAndResult(1L);
    }

    @Test
    void failedSymbolShouldNotPreventNextSymbolFromBeingConsidered() {
        DailyMarketDataPipelineRequest request = request();
        DailySymbolPipelineTarget failed = new DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT");
        DailySymbolPipelineTarget next = new DailySymbolPipelineTarget(101L, MarketType.SPOT, "ETHUSDT");
        when(readinessService.check(request.sourceCheckRequest()))
            .thenReturn(new DailyKlineSourceCheckResult(
                1L,
                DailyMarketDataRunStatus.READY,
                1,
                6,
                18,
                6,
                6,
                0,
                0,
                List.of(),
                List.of()
            ));
        when(symbolStateService.processableTargets(1L)).thenReturn(List.of(failed, next));
        when(symbolStateService.claim(eq(100L), any(), eq(Duration.ofHours(6))))
            .thenReturn(DailyMarketDataRunStatus.INGESTING);
        when(fileService.registerExpectedFiles(100L)).thenThrow(new IllegalStateException("broken symbol"));
        when(symbolStateService.claim(eq(101L), any(), eq(Duration.ofHours(6)))).thenReturn(null);
        when(stateService.summarizeAndResult(1L)).thenReturn(new DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.FAILED, 2, 0, 0, 1, 0, 1, 6, 0, 6, 0, 0, 0, 0, 0, 0, 0, 0
        ));

        DailyMarketDataPipelineResult result = service.run(request);

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.FAILED);
        verify(symbolStateService).failIfOwned(eq(100L), any(), any(RuntimeException.class));
        verify(symbolStateService).claim(eq(101L), any(), eq(Duration.ofHours(6)));
        verify(stateService).summarizeAndResult(1L);
    }

    @Test
    void failedFileShouldReceiveTwoAttemptsOnEveryPipelinePass() {
        DailyMarketDataPipelineRequest request = request();
        DailyPipelineFiles files = new DailyPipelineFiles(List.of(10L), List.of("BTCUSDT"));
        MarketDataFile firstPassAttemptOne = mock(MarketDataFile.class);
        MarketDataFile firstPassAttemptTwo = mock(MarketDataFile.class);
        MarketDataFile secondPassAttemptOne = mock(MarketDataFile.class);
        MarketDataFile secondPassAttemptTwo = mock(MarketDataFile.class);
        when(readinessService.check(request.sourceCheckRequest())).thenReturn(new DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.READY,
            1,
            6,
            18,
            3,
            3,
            0,
            0,
            List.of(),
            List.of()
        ));
        DailySymbolPipelineTarget target = new DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT");
        when(symbolStateService.processableTargets(1L)).thenReturn(List.of(target));
        when(symbolStateService.claim(eq(100L), any(), eq(Duration.ofHours(6))))
            .thenReturn(DailyMarketDataRunStatus.INGESTING);
        when(fileService.registerExpectedFiles(100L)).thenReturn(files);
        when(fileService.claimForIngestion(10L, request)).thenReturn(
            firstPassAttemptOne,
            firstPassAttemptTwo,
            secondPassAttemptOne,
            secondPassAttemptTwo
        );
        when(ingestionService.ingest(any(MarketDataFile.class)))
            .thenThrow(new IllegalStateException("temporary failure"));
        when(fileService.summarize(files.marketDataFileIds())).thenReturn(new DailyPipelineFileSummary(1, 0, 1, 0));
        when(stateService.summarizeAndResult(1L)).thenReturn(new DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.FAILED, 1, 0, 0, 1, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0
        ));

        service.run(request);
        service.run(request);

        verify(ingestionService).ingest(firstPassAttemptOne);
        verify(ingestionService).ingest(firstPassAttemptTwo);
        verify(ingestionService).ingest(secondPassAttemptOne);
        verify(ingestionService).ingest(secondPassAttemptTwo);
        verify(ingestionService, org.mockito.Mockito.times(4)).ingest(any(MarketDataFile.class));
    }

    @Test
    void manualOneHourSourceShouldAggregateOnlyTheOneHourDerivedFamily() {
        DailyMarketDataPipelineRequest request = new DailyMarketDataPipelineRequest(
            new DailyKlineSourceCheckRequest(
                LocalDate.parse("2026-08-13"),
                List.of(MarketType.SPOT),
                List.of("BTCUSDT"),
                List.of("USDT"),
                List.of("1h"),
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
            List.of("1h", "4h"),
            List.of(24, 48),
            "chart-window-v1"
        );
        when(readinessService.check(request.sourceCheckRequest())).thenReturn(new DailyKlineSourceCheckResult(
            1L, DailyMarketDataRunStatus.READY, 1, 6, 1, 1, 1, 0, 0, List.of(), List.of()
        ));
        when(symbolStateService.processableTargets(1L)).thenReturn(List.of(
            new DailySymbolPipelineTarget(100L, MarketType.SPOT, "BTCUSDT")
        ));
        when(symbolStateService.claim(eq(100L), any(), eq(Duration.ofHours(6))))
            .thenReturn(DailyMarketDataRunStatus.AGGREGATING);
        when(aggregationService.aggregate(any())).thenReturn(new KlineCandleAggregationResult(6));
        when(featureService.generate(any())).thenReturn(new ChartWindowFeatureGenerationResult(1, 1, 1, 0));
        when(stateService.summarizeAndResult(1L)).thenReturn(new DailyMarketDataPipelineResult(
            1L, DailyMarketDataRunStatus.COMPLETED, 1, 1, 0, 0, 0, 0, 1, 1, 0, 0, 1, 0, 0, 6, 1, 1, 0
        ));
        org.mockito.ArgumentCaptor<wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest> captor =
            org.mockito.ArgumentCaptor.forClass(wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest.class);

        service.run(request);

        verify(aggregationService).aggregate(captor.capture());
        assertThat(captor.getValue().sourceInterval()).isEqualTo("1h");
        assertThat(captor.getValue().targetIntervals()).containsExactly("2h", "4h", "6h", "8h", "12h");
        verify(symbolStateService).completeAggregation(eq(100L), any(), eq(6), eq(Duration.ofHours(6)));
    }

    private DailyMarketDataPipelineRequest request() {
        return new DailyMarketDataPipelineRequest(
            new DailyKlineSourceCheckRequest(
                LocalDate.parse("2026-08-13"),
                List.of(MarketType.SPOT),
                List.of(),
                List.of("USDT"),
                List.of("5m", "1h", "1d"),
                12,
                18,
                3,
                Duration.ofHours(1),
                4
            ),
            2,
            Duration.ofHours(1),
            Duration.ofHours(6),
            List.of("1h", "4h", "1d"),
            List.of(24, 48),
            "chart-window-v1"
        );
    }

}
