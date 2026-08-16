package wcwdfu.weasel.batch.binance.pipeline;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataPipelineResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary;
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
        DailyMarketDataSymbolRunSummary summary = DailyMarketDataSymbolRunSummary.from(symbolRuns);
        run.summarizeSymbolRuns(summary, Instant.now());
        runRepository.saveAndFlush(run);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public DailyMarketDataPipelineResult result(Long runId) {
        DailyMarketDataRun run = runRepository.findById(runId)
            .orElseThrow(() -> new IllegalArgumentException("Daily market data run not found: " + runId));
        List<DailyMarketDataSymbolRun> symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        DailyMarketDataSymbolRunSummary summary = DailyMarketDataSymbolRunSummary.from(symbolRuns);
        return new DailyMarketDataPipelineResult(
            run.getId(),
            run.getStatus(),
            summary.symbolRunCount(),
            summary.completedSymbolCount(),
            summary.staleSymbolCount(),
            summary.failedSymbolCount(),
            summary.retryExhaustedSymbolCount(),
            summary.pendingSymbolCount(),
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

}
