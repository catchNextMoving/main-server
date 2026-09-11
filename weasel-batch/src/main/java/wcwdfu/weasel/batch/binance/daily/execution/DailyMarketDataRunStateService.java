package wcwdfu.weasel.batch.binance.daily.execution;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

@Service
@RequiredArgsConstructor
public class DailyMarketDataRunStateService {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final Clock clock;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DailyMarketDataPipelineResult summarizeAndResult(Long runId) {
        DailyMarketDataRun run = lockedRun(runId);
        List<DailyMarketDataSymbolRun> symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        DailyMarketDataSymbolRunSummary summary = DailyMarketDataSymbolRunSummary.from(symbolRuns);
        run.summarizeSymbolRuns(summary, Instant.now(clock));
        runRepository.saveAndFlush(run);
        return result(run, summary);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public DailyMarketDataPipelineResult result(Long runId) {
        DailyMarketDataRun run = runRepository.findById(runId)
            .orElseThrow(() -> new IllegalArgumentException("Daily market data run not found: " + runId));
        List<DailyMarketDataSymbolRun> symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        DailyMarketDataSymbolRunSummary summary = DailyMarketDataSymbolRunSummary.from(symbolRuns);
        return result(run, summary);
    }

    private DailyMarketDataPipelineResult result(
        DailyMarketDataRun run,
        DailyMarketDataSymbolRunSummary summary
    ) {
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
            run.getReadyFileCount(),
            run.getMissingFileCount(),
            run.getCheckErrorFileCount(),
            run.getImportedFileCount(),
            run.getFailedFileCount(),
            run.getSourceCandleRowCount(),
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
