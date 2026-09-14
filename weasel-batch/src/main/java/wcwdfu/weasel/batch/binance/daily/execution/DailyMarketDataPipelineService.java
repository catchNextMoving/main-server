package wcwdfu.weasel.batch.binance.daily.execution;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckResult;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceReadinessService;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureBatchSession;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

@Service
@RequiredArgsConstructor
public class DailyMarketDataPipelineService {

    private static final Logger log = LoggerFactory.getLogger(DailyMarketDataPipelineService.class);

    private final DailyKlineSourceReadinessService sourceReadinessService;
    private final DailyMarketDataRunStateService runStateService;
    private final DailyMarketDataSymbolRunStateService symbolRunStateService;
    private final DailyMarketDataFileService dataFileService;
    private final BinanceKlineIngestionService ingestionService;
    private final KlineCandlePartitionManager partitionManager;
    private final KlineCandleAggregationService aggregationService;
    private final ChartWindowFeatureGenerationService featureGenerationService;
    private final DailySymbolPipelineExecutor symbolPipelineExecutor;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DailyMarketDataPipelineResult run(DailyMarketDataPipelineRequest request) {
        DailyKlineSourceCheckResult sourceResult = sourceReadinessService.check(request.sourceCheckRequest());
        Long runId = sourceResult.runId();
        if (sourceResult.status() == DailyMarketDataRunStatus.COMPLETED) {
            return runStateService.result(runId);
        }

        List<DailySymbolPipelineTarget> targets = symbolRunStateService.processableTargets(runId);
        if (!targets.isEmpty()) {
            ensurePartitions(request);
            var completions = new ConcurrentLinkedQueue<CompletableFuture<Void>>();
            try (var batch = featureGenerationService.openBatchSession()) {
                symbolPipelineExecutor.executeAll(targets.stream()
                    .<Runnable>map(target -> () -> processSymbol(target, request, batch, completions))
                    .toList());
                if (batch != null) batch.flush();
                CompletableFuture.allOf(completions.toArray(CompletableFuture[]::new)).join();
            }
        }
        DailyMarketDataPipelineResult result = runStateService.summarizeAndResult(runId);
        log.info(
            "Completed daily market data pipeline pass. runId={}, targetDay={}, status={}, processableSymbols={}, completedSymbols={}, staleSymbols={}, failedSymbols={}, retryExhaustedSymbols={}, pendingSymbols={}, expectedFiles={}, importedFiles={}, aggregatedRows={}, generatedFeatures={}, affectedFeatures={}, skippedFeatures={}",
            result.runId(),
            request.sourceCheckRequest().targetDay(),
            result.status(),
            targets.size(),
            result.completedSymbolCount(),
            result.staleSymbolCount(),
            result.failedSymbolCount(),
            result.retryExhaustedSymbolCount(),
            result.pendingSymbolCount(),
            result.expectedFileCount(),
            result.importedFileCount(),
            result.aggregatedRowCount(),
            result.generatedFeatureCount(),
            result.affectedFeatureCount(),
            result.skippedFeatureCount()
        );
        return result;
    }

    private void processSymbol(DailySymbolPipelineTarget target, DailyMarketDataPipelineRequest request,
        ChartWindowFeatureBatchSession batch, ConcurrentLinkedQueue<CompletableFuture<Void>> completions) {
        String executionToken = UUID.randomUUID().toString();
        try {
            DailyMarketDataRunStatus stage = symbolRunStateService.claim(
                target.symbolRunId(),
                executionToken,
                request.pipelineLeaseDuration()
            );
            if (stage == null || stage == DailyMarketDataRunStatus.COMPLETED) {
                return;
            }
            DailyPipelineFiles files = dataFileService.registerExpectedFiles(target.symbolRunId());
            if (stage == DailyMarketDataRunStatus.INGESTING) {
                ingestFiles(files.marketDataFileIds(), request);
                DailyPipelineFileSummary summary = dataFileService.summarize(files.marketDataFileIds());
                symbolRunStateService.recordIngestionProgress(target.symbolRunId(), executionToken, summary);
                if (!summary.allImported()) {
                    throw new IllegalStateException(
                        "Daily symbol ingestion did not import every expected file. expected="
                            + summary.expectedFileCount()
                            + ", imported=" + summary.importedFileCount()
                            + ", failed=" + summary.failedFileCount()
                    );
                }
                symbolRunStateService.completeIngestion(
                    target.symbolRunId(),
                    executionToken,
                    summary,
                    request.pipelineLeaseDuration()
                );
                stage = DailyMarketDataRunStatus.AGGREGATING;
            }

            if (stage == DailyMarketDataRunStatus.AGGREGATING) {
                int aggregatedRowCount = aggregate(request, target);
                symbolRunStateService.completeAggregation(
                    target.symbolRunId(),
                    executionToken,
                    aggregatedRowCount,
                    request.pipelineLeaseDuration()
                );
                stage = DailyMarketDataRunStatus.GENERATING_FEATURES;
            }

            if (stage == DailyMarketDataRunStatus.GENERATING_FEATURES) {
                if (batch != null) {
                    completions.add(featureGenerationService.generateDeferred(
                        request.featureRequest(List.of(target.marketType()), List.of(target.symbol())), batch)
                        .handle((result, failure) -> {
                            completeDeferredFeatures(target, request, executionToken, result, failure);
                            return null;
                        }));
                    return;
                }
                ChartWindowFeatureGenerationResult featureResult = featureGenerationService.generate(
                    request.featureRequest(List.of(target.marketType()), List.of(target.symbol()))
                );
                symbolRunStateService.completeFeatures(target.symbolRunId(), executionToken, featureResult);
            }
        } catch (RuntimeException failure) {
            failSymbol(target, request, executionToken, failure);
        }
    }

    private void completeDeferredFeatures(DailySymbolPipelineTarget target, DailyMarketDataPipelineRequest request,
        String executionToken, ChartWindowFeatureGenerationResult result, Throwable failure) {
        try {
            if (failure != null) throw new IllegalStateException("Grouped feature write failed", failure);
            symbolRunStateService.completeFeatures(target.symbolRunId(), executionToken, result);
        } catch (RuntimeException exception) {
            failSymbol(target, request, executionToken, exception);
        }
    }

    private void failSymbol(DailySymbolPipelineTarget target, DailyMarketDataPipelineRequest request,
        String executionToken, RuntimeException failure) {
        symbolRunStateService.failIfOwned(target.symbolRunId(), executionToken, failure);
        log.warn("Failed an isolated daily symbol pipeline. targetDay={}, marketType={}, symbol={}, error={}",
            request.sourceCheckRequest().targetDay(), target.marketType(), target.symbol(), failure.getMessage(), failure);
    }

    private void ensurePartitions(DailyMarketDataPipelineRequest request) {
        var day = request.sourceCheckRequest().targetDay();
        if (request.sourceCheckRequest().intervals().contains("1d")) {
            partitionManager.ensureDailyDerivedPartitions(day, day.plusDays(1));
        } else {
            partitionManager.ensureMonthlyPartitions(YearMonth.from(day), YearMonth.from(day.plusDays(1)));
        }
    }

    private void ingestFiles(List<Long> dataFileIds, DailyMarketDataPipelineRequest request) {
        for (Long dataFileId : dataFileIds) {
            for (int attempt = 1; attempt <= request.ingestionAttemptsPerRun(); attempt++) {
                MarketDataFile dataFile = dataFileService.claimForIngestion(dataFileId, request);
                if (dataFile == null) {
                    break;
                }
                try {
                    ingestionService.ingest(dataFile);
                    break;
                } catch (RuntimeException failure) {
                    log.warn(
                        "Failed a daily pipeline file ingestion attempt. runTargetDay={}, marketDataFileId={}, attemptInRun={}, attemptsPerRun={}, error={}",
                        request.sourceCheckRequest().targetDay(),
                        dataFileId,
                        attempt,
                        request.ingestionAttemptsPerRun(),
                        failure.getMessage(),
                        failure
                    );
                }
            }
        }
    }

    private int aggregate(DailyMarketDataPipelineRequest request, DailySymbolPipelineTarget target) {
        BinancePeriodFilter periodFilter = new BinancePeriodFilter(
            MarketDataPeriodType.DAILY,
            null,
            null,
            request.sourceCheckRequest().targetDay(),
            request.sourceCheckRequest().targetDay()
        );
        return aggregationRequests(request, target, periodFilter).stream()
            .mapToInt(aggregationRequest -> aggregationService.aggregate(aggregationRequest).affectedRowCount())
            .sum();
    }

    private List<KlineCandleAggregationRequest> aggregationRequests(
        DailyMarketDataPipelineRequest request,
        DailySymbolPipelineTarget target,
        BinancePeriodFilter periodFilter
    ) {
        List<KlineCandleAggregationRequest> requests = new ArrayList<>();
        if (request.sourceCheckRequest().intervals().contains("5m")) {
            requests.add(aggregationRequest(request, target, "5m", List.of("15m", "30m"), periodFilter));
        }
        if (request.sourceCheckRequest().intervals().contains("1h")) {
            requests.add(aggregationRequest(
                request,
                target,
                "1h",
                List.of("2h", "4h", "6h", "8h", "12h"),
                periodFilter
            ));
        }
        if (request.sourceCheckRequest().intervals().contains("1d")) {
            requests.add(aggregationRequest(request, target, "1d", List.of("3d", "1w", "1M", "1y"), periodFilter));
        }
        return List.copyOf(requests);
    }

    private KlineCandleAggregationRequest aggregationRequest(
        DailyMarketDataPipelineRequest request,
        DailySymbolPipelineTarget target,
        String sourceInterval,
        List<String> targetIntervals,
        BinancePeriodFilter periodFilter
    ) {
        return new KlineCandleAggregationRequest(
            List.of(target.marketType()),
            List.of(target.symbol()),
            request.sourceCheckRequest().quoteAssets(),
            sourceInterval,
            targetIntervals,
            periodFilter
        );
    }
}
