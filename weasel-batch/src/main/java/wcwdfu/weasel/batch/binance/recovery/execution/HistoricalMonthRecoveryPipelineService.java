package wcwdfu.weasel.batch.binance.recovery.execution;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult;
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifest;
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifestService;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus;

@Service
@RequiredArgsConstructor
public class HistoricalMonthRecoveryPipelineService {

    private static final Logger log = LoggerFactory.getLogger(HistoricalMonthRecoveryPipelineService.class);

    private final HistoricalMonthRecoveryManifestService manifestService;
    private final HistoricalMonthRecoveryFileService fileService;
    private final HistoricalMonthRecoveryStateService stateService;
    private final BinanceKlineIngestionService ingestionService;
    private final KlineCandlePartitionManager partitionManager;
    private final KlineCandleAggregationService aggregationService;
    private final ChartWindowFeatureGenerationService featureGenerationService;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public HistoricalMonthRecoveryResult run(HistoricalMonthRecoveryRequest request) {
        HistoricalMonthRecoveryManifest manifest = manifestService.prepare(request);
        if (!manifest.taskIds().isEmpty()) {
            partitionManager.ensureDailyDerivedPartitions(request.targetMonth().atDay(1),
                request.targetMonth().plusMonths(1).atDay(1));
            executeTasks(manifest.taskIds(), request);
        }

        HistoricalMonthRecoveryResult result = stateService.result(request, manifest);
        log.info(
            "Completed Binance historical month recovery. targetMonth={}, catalogSymbolCount={}, monthSourceSymbolCount={}, taskCount={}, completedTaskCount={}, failedTaskCount={}, sourceIncompleteTaskCount={}, importedFileCount={}, sourceCandleRowCount={}, aggregatedRowCount={}, generatedFeatureCount={}, affectedFeatureCount={}, skippedFeatureCount={}",
            result.targetMonth(),
            result.catalogSymbolCount(),
            result.monthSourceSymbolCount(),
            result.taskCount(),
            result.completedTaskCount(),
            result.failedTaskCount(),
            result.sourceIncompleteTaskCount(),
            result.importedFileCount(),
            result.sourceCandleRowCount(),
            result.aggregatedRowCount(),
            result.generatedFeatureCount(),
            result.affectedFeatureCount(),
            result.skippedFeatureCount()
        );
        return result;
    }

    private void executeTasks(List<Long> taskIds, HistoricalMonthRecoveryRequest request) {
        int workerCount = Math.min(request.symbolWorkerCount(), taskIds.size());
        AtomicInteger nextIndex = new AtomicInteger();
        try (ExecutorService executor = Executors.newFixedThreadPool(workerCount)) {
            List<Future<?>> workers = new ArrayList<>(workerCount);
            for (int workerIndex = 0; workerIndex < workerCount; workerIndex++) {
                workers.add(executor.submit(() -> {
                    while (true) {
                        int index = nextIndex.getAndIncrement();
                        if (index >= taskIds.size()) return;
                        processTask(taskIds.get(index), request);
                    }
                }));
            }
            for (Future<?> worker : workers) worker.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while processing historical month recovery.", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Historical month recovery worker failed.", e.getCause());
        }
    }

    private void processTask(Long taskId, HistoricalMonthRecoveryRequest request) {
        String executionToken = UUID.randomUUID().toString();
        HistoricalMonthRecoveryTarget target = stateService.claim(taskId, executionToken, request);
        if (target == null) return;

        try {
            HistoricalMonthRecoveryStatus stage = target.stage();
            if (stage == HistoricalMonthRecoveryStatus.INGESTING) {
                ingest(target, request);
                HistoricalMonthRecoveryFileSummary summary = fileService.summarize(target);
                if (!summary.allImported()) {
                    throw new IllegalStateException(
                        "Monthly recovery did not import every expected file. expected=" + summary.expectedFileCount()
                            + ", imported=" + summary.importedFileCount()
                            + ", failed=" + summary.failedFileCount()
                    );
                }
                stateService.completeIngestion(taskId, executionToken, summary, request);
                stage = HistoricalMonthRecoveryStatus.AGGREGATING;
            }

            if (stage == HistoricalMonthRecoveryStatus.AGGREGATING) {
                int aggregatedRowCount = aggregate(target, request);
                stateService.completeAggregation(taskId, executionToken, aggregatedRowCount, request);
                stage = HistoricalMonthRecoveryStatus.GENERATING_FEATURES;
            }

            if (stage == HistoricalMonthRecoveryStatus.GENERATING_FEATURES) {
                ChartWindowFeatureGenerationResult featureResult = featureGenerationService.generate(
                    featureRequest(target, request)
                );
                stateService.completeFeatures(taskId, executionToken, featureResult);
            }
        } catch (RuntimeException failure) {
            try {
                stateService.fail(taskId, executionToken, failure);
            } catch (RuntimeException stateFailure) {
                failure.addSuppressed(stateFailure);
            }
            log.warn(
                "Failed an isolated historical month recovery task. targetMonth={}, marketType={}, symbol={}, error={}",
                target.targetMonth(),
                target.marketType(),
                target.symbol(),
                failure.getMessage(),
                failure
            );
        }
    }

    private void ingest(HistoricalMonthRecoveryTarget target, HistoricalMonthRecoveryRequest request) {
        for (Long fileId : fileService.fileIds(target)) {
            for (int attempt = 1; attempt <= request.ingestionAttemptsPerRun(); attempt++) {
                MarketDataFile dataFile = fileService.claim(fileId, request);
                if (dataFile == null) break;
                try {
                    ingestionService.ingest(dataFile, null, request.maxIngestionAttempts());
                    break;
                } catch (RuntimeException failure) {
                    log.warn(
                        "Failed historical monthly file ingestion attempt. taskId={}, marketDataFileId={}, attemptInRun={}, attemptsPerRun={}, error={}",
                        target.taskId(),
                        fileId,
                        attempt,
                        request.ingestionAttemptsPerRun(),
                        failure.getMessage()
                    );
                }
            }
        }
    }

    private int aggregate(HistoricalMonthRecoveryTarget target, HistoricalMonthRecoveryRequest request) {
        BinancePeriodFilter periodFilter = new BinancePeriodFilter(
            MarketDataPeriodType.MONTHLY,
            request.targetMonth(),
            request.targetMonth(),
            null,
            null
        );
        return aggregationRequests(target, request, periodFilter).stream()
            .mapToInt(aggregationRequest -> aggregationService.aggregate(aggregationRequest).affectedRowCount())
            .sum();
    }

    private List<KlineCandleAggregationRequest> aggregationRequests(
        HistoricalMonthRecoveryTarget target,
        HistoricalMonthRecoveryRequest request,
        BinancePeriodFilter periodFilter
    ) {
        return List.of(
            aggregationRequest(target, request, "5m", List.of("15m", "30m"), periodFilter),
            aggregationRequest(target, request, "1h", List.of("2h", "4h", "6h", "8h", "12h"), periodFilter),
            aggregationRequest(target, request, "1d", List.of("3d", "1w", "1M", "1y"), periodFilter)
        );
    }

    private KlineCandleAggregationRequest aggregationRequest(
        HistoricalMonthRecoveryTarget target,
        HistoricalMonthRecoveryRequest request,
        String sourceInterval,
        List<String> targetIntervals,
        BinancePeriodFilter periodFilter
    ) {
        return new KlineCandleAggregationRequest(
            List.of(target.marketType()),
            List.of(target.symbol()),
            request.quoteAssets(),
            sourceInterval,
            targetIntervals,
            periodFilter
        );
    }

    private ChartWindowFeatureGenerationRequest featureRequest(
        HistoricalMonthRecoveryTarget target,
        HistoricalMonthRecoveryRequest request
    ) {
        Instant startTime = request.targetMonth().atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant endTime = request.targetMonth().plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        ChartWindowFeatureGenerationRequest featureRequest = new ChartWindowFeatureGenerationRequest(
            List.of(target.marketType()),
            List.of(target.symbol()),
            request.quoteAssets(),
            request.featureIntervals(),
            request.featureWindowSizes(),
            1,
            request.featureVersion(),
            startTime,
            endTime
        );
        ChartWindowFeatureGenerationRequest.validate(featureRequest);
        return featureRequest;
    }
}
