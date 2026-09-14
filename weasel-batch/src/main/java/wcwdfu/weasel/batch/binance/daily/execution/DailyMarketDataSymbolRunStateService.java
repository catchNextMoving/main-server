package wcwdfu.weasel.batch.binance.daily.execution;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

@Service
@RequiredArgsConstructor
public class DailyMarketDataSymbolRunStateService {

    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final Clock clock;

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public List<DailySymbolPipelineTarget> processableTargets(Long runId) {
        return symbolRunRepository.findAllByDailyRunIdOrderByIdAsc(runId).stream()
            .filter(symbolRun -> isPipelineStatus(symbolRun.getStatus()))
            .map(symbolRun -> new DailySymbolPipelineTarget(
                symbolRun.getId(),
                symbolRun.getMarketSymbol().getMarketType(),
                symbolRun.getMarketSymbol().getSymbol()
            ))
            .toList();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DailyMarketDataRunStatus claim(Long symbolRunId, String executionToken, Duration leaseDuration) {
        DailyMarketDataSymbolRun symbolRun = locked(symbolRunId);
        Instant now = Instant.now(clock);
        if (!symbolRun.claimPipeline(executionToken, now, now.plus(leaseDuration))) {
            return null;
        }
        return symbolRunRepository.saveAndFlush(symbolRun).getStatus();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIngestionProgress(
        Long symbolRunId,
        String executionToken,
        DailyPipelineFileSummary summary
    ) {
        DailyMarketDataSymbolRun symbolRun = locked(symbolRunId);
        symbolRun.recordIngestionProgress(
            executionToken,
            summary.importedFileCount(),
            summary.failedFileCount(),
            summary.sourceCandleRowCount()
        );
        symbolRunRepository.saveAndFlush(symbolRun);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeIngestion(
        Long symbolRunId,
        String executionToken,
        DailyPipelineFileSummary summary,
        Duration leaseDuration
    ) {
        DailyMarketDataSymbolRun symbolRun = locked(symbolRunId);
        Instant now = Instant.now(clock);
        symbolRun.completeIngestion(
            executionToken,
            summary.importedFileCount(),
            summary.failedFileCount(),
            summary.sourceCandleRowCount(),
            now,
            now.plus(leaseDuration)
        );
        symbolRunRepository.saveAndFlush(symbolRun);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeAggregation(
        Long symbolRunId,
        String executionToken,
        int aggregatedRowCount,
        Duration leaseDuration
    ) {
        DailyMarketDataSymbolRun symbolRun = locked(symbolRunId);
        Instant now = Instant.now(clock);
        symbolRun.completeAggregation(executionToken, aggregatedRowCount, now, now.plus(leaseDuration));
        symbolRunRepository.saveAndFlush(symbolRun);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeFeatures(
        Long symbolRunId,
        String executionToken,
        ChartWindowFeatureGenerationResult result
    ) {
        DailyMarketDataSymbolRun symbolRun = locked(symbolRunId);
        symbolRun.completeFeatures(
            executionToken,
            result.generatedWindowCount(),
            result.affectedRowCount(),
            result.skippedWindowCount(),
            Instant.now(clock),
            result.durations()
        );
        symbolRunRepository.saveAndFlush(symbolRun);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failIfOwned(Long symbolRunId, String executionToken, RuntimeException failure) {
        DailyMarketDataSymbolRun symbolRun = locked(symbolRunId);
        if (!executionToken.equals(symbolRun.getPipelineExecutionToken())) {
            return;
        }
        String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
        symbolRun.failPipeline(executionToken, message, Instant.now(clock));
        symbolRunRepository.saveAndFlush(symbolRun);
    }

    private DailyMarketDataSymbolRun locked(Long symbolRunId) {
        return symbolRunRepository.findByIdForUpdate(symbolRunId)
            .orElseThrow(() -> new IllegalArgumentException("Daily symbol run not found: " + symbolRunId));
    }

    private boolean isPipelineStatus(DailyMarketDataRunStatus status) {
        return status == DailyMarketDataRunStatus.READY
            || status == DailyMarketDataRunStatus.INGESTING
            || status == DailyMarketDataRunStatus.AGGREGATING
            || status == DailyMarketDataRunStatus.GENERATING_FEATURES
            || status == DailyMarketDataRunStatus.FAILED;
    }
}
