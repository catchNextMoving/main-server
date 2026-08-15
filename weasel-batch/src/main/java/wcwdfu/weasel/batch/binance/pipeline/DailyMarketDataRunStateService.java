package wcwdfu.weasel.batch.binance.pipeline;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataPipelineResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

@Service
public class DailyMarketDataRunStateService {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;

    public DailyMarketDataRunStateService(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository
    ) {
        this.runRepository = runRepository;
        this.symbolRunRepository = symbolRunRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void summarizeSymbols(Long runId) {
        DailyMarketDataRun run = lockedRun(runId);
        List<DailyMarketDataSymbolRun> symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        int completedCount = count(symbolRuns, DailyMarketDataRunStatus.COMPLETED);
        int staleCount = count(symbolRuns, DailyMarketDataRunStatus.STALE);
        int failedCount = count(symbolRuns, DailyMarketDataRunStatus.FAILED);
        int activeCount = (int) symbolRuns.stream()
            .filter(symbolRun -> symbolRun.getStatus() == DailyMarketDataRunStatus.READY
                || symbolRun.getStatus() == DailyMarketDataRunStatus.INGESTING
                || symbolRun.getStatus() == DailyMarketDataRunStatus.AGGREGATING
                || symbolRun.getStatus() == DailyMarketDataRunStatus.GENERATING_FEATURES)
            .count();
        run.summarizeSymbolRuns(
            symbolRuns.size(),
            completedCount,
            staleCount,
            failedCount,
            activeCount,
            symbolRuns.stream().mapToInt(DailyMarketDataSymbolRun::getImportedFileCount).sum(),
            symbolRuns.stream().mapToInt(DailyMarketDataSymbolRun::getFailedFileCount).sum(),
            symbolRuns.stream().mapToInt(DailyMarketDataSymbolRun::getAggregatedRowCount).sum(),
            symbolRuns.stream().mapToLong(DailyMarketDataSymbolRun::getGeneratedFeatureCount).sum(),
            symbolRuns.stream().mapToLong(DailyMarketDataSymbolRun::getAffectedFeatureCount).sum(),
            symbolRuns.stream().mapToLong(DailyMarketDataSymbolRun::getSkippedFeatureCount).sum(),
            Instant.now()
        );
        runRepository.saveAndFlush(run);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public DailyMarketDataPipelineResult result(Long runId) {
        DailyMarketDataRun run = runRepository.findById(runId)
            .orElseThrow(() -> new IllegalArgumentException("Daily market data run not found: " + runId));
        List<DailyMarketDataSymbolRun> symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        int completedCount = count(symbolRuns, DailyMarketDataRunStatus.COMPLETED);
        int staleCount = count(symbolRuns, DailyMarketDataRunStatus.STALE);
        int failedCount = count(symbolRuns, DailyMarketDataRunStatus.FAILED);
        return new DailyMarketDataPipelineResult(
            run.getId(),
            run.getStatus(),
            symbolRuns.size(),
            completedCount,
            staleCount,
            failedCount,
            symbolRuns.size() - completedCount - staleCount - failedCount,
            run.getExpectedFileCount(),
            run.getImportedFileCount(),
            run.getFailedFileCount(),
            run.getAggregatedRowCount(),
            run.getGeneratedFeatureCount(),
            run.getAffectedFeatureCount(),
            run.getSkippedFeatureCount()
        );
    }

    private DailyMarketDataRun lockedRun(Long runId) {
        return runRepository.findByIdForUpdate(runId)
            .orElseThrow(() -> new IllegalArgumentException("Daily market data run not found: " + runId));
    }

    private int count(List<DailyMarketDataSymbolRun> symbolRuns, DailyMarketDataRunStatus status) {
        return (int) symbolRuns.stream().filter(symbolRun -> symbolRun.getStatus() == status).count();
    }
}
