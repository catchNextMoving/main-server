package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.normalized;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.normalizedOrEmpty;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pagination;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DataFile;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ExpectedFile;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.StageTimeline;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Service
public class AdminBatchQueryService {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final DailyMarketDataBatchExecutionTargetRepository executionTargetRepository;

    public AdminBatchQueryService(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository,
        DailyMarketDataExpectedFileRepository expectedFileRepository,
        DailyMarketDataBatchExecutionTargetRepository executionTargetRepository
    ) {
        this.runRepository = runRepository;
        this.symbolRunRepository = symbolRunRepository;
        this.expectedFileRepository = expectedFileRepository;
        this.executionTargetRepository = executionTargetRepository;
    }

    @Transactional(readOnly = true)
    public DailyRunPage runs(
        java.time.LocalDate targetDay,
        DailyMarketDataRunStatus status,
        int page,
        int size
    ) {
        PageRequest pageable = pageRequest(page, size);
        Page<DailyMarketDataRun> result;
        if (targetDay != null && status != null) {
            result = runRepository.findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
                targetDay, status, pageable
            );
        } else if (targetDay != null) {
            result = runRepository.findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, pageable);
        } else if (status != null) {
            result = runRepository.findAllByStatusOrderByTargetDayDescIdDesc(status, pageable);
        } else {
            result = runRepository.findAllByOrderByTargetDayDescIdDesc(pageable);
        }
        Map<Long, Long> targetDurations = latestTargetDurations(result.getContent());
        return new DailyRunPage(
            result.getContent().stream()
                .map(run -> runSummary(run, targetDurations.get(run.getId())))
                .toList(),
            pagination(result, page, size)
        );
    }

    @Transactional(readOnly = true)
    public DailyRunDetail run(Long runId) {
        DailyMarketDataRun run = requireRun(runId);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (DailyMarketDataRunStatus status : DailyMarketDataRunStatus.values()) counts.put(status.name(), 0L);
        for (DailyMarketDataSymbolRunRepository.StatusCount count
            : symbolRunRepository.countStatusesByDailyRunId(runId)) {
            counts.put(count.getStatus().name(), count.getCount());
        }
        Long targetDurationMs = latestTargetDurations(List.of(run)).get(run.getId());
        return new DailyRunDetail(runSummary(run, targetDurationMs), Map.copyOf(counts));
    }

    @Transactional(readOnly = true)
    public DailySymbolRunPage symbolRuns(
        Long runId,
        DailyMarketDataRunStatus status,
        AdminSymbolRunStatusGroup statusGroup,
        String marketType,
        String query,
        int page,
        int size
    ) {
        requireRun(runId);
        Page<DailyMarketDataSymbolRun> result = symbolRunRepository.searchAdminRuns(
            runId,
            status,
            statusGroup == null ? null : statusGroup.name(),
            normalized(marketType),
            normalizedOrEmpty(query),
            pageRequest(page, size)
        );
        return new DailySymbolRunPage(
            runId,
            result.getContent().stream().map(this::symbolRunSummary).toList(),
            pagination(result, page, size)
        );
    }

    @Transactional(readOnly = true)
    public DailySymbolRunDetail symbolRun(Long symbolRunId) {
        DailyMarketDataSymbolRun symbolRun = symbolRunRepository.findById(symbolRunId)
            .orElseThrow(() -> notFound(
                "DAILY_SYMBOL_RUN_NOT_FOUND", "일일 심볼 작업을 찾을 수 없습니다.", symbolRunId
            ));
        List<ExpectedFile> expectedFiles = expectedFileRepository
            .findAllBySymbolRunIdOrderByIdAsc(symbolRunId)
            .stream()
            .map(this::expectedFile)
            .toList();
        return new DailySymbolRunDetail(
            symbolRunSummary(symbolRun),
            new StageTimeline(
                symbolRun.getIngestionStartedAt(),
                symbolRun.getIngestionCompletedAt(),
                symbolRun.getAggregationStartedAt(),
                symbolRun.getAggregationCompletedAt(),
                symbolRun.getFeatureStartedAt(),
                symbolRun.getFeatureCompletedAt()
            ),
            expectedFiles
        );
    }

    private DailyRunSummary runSummary(DailyMarketDataRun run, Long targetDurationMs) {
        return new DailyRunSummary(
            run.getId(),
            run.getTargetDay(),
            run.getScopeKey(),
            run.getStatus().name(),
            targetDurationMs,
            run.getSourceCheckAttemptCount(),
            run.getSourceDelayWarningAttempts(),
            run.getSourceStaleAttempts(),
            run.getPipelineFailureLimit(),
            run.getExpectedFileCount(),
            run.getReadyFileCount(),
            run.getMissingFileCount(),
            run.getCheckErrorFileCount(),
            run.getImportedFileCount(),
            run.getFailedFileCount(),
            run.getSourceCandleRowCount(),
            run.getPipelineAttemptCount(),
            run.getAggregatedRowCount(),
            run.getGeneratedFeatureCount(),
            run.getAffectedFeatureCount(),
            run.getSkippedFeatureCount(),
            run.getFeatureRowCount(),
            run.getTotalProcessedRowCount(),
            run.getFailureStage(),
            run.getErrorMessage(),
            run.getFirstSourceCheckedAt(),
            run.getLastSourceCheckedAt(),
            run.getNextSourceCheckAt(),
            run.getSourceReadyAt(),
            run.getIngestionStartedAt(),
            run.getIngestionCompletedAt(),
            run.getAggregationStartedAt(),
            run.getAggregationCompletedAt(),
            run.getFeatureStartedAt(),
            run.getFeatureCompletedAt(),
            run.getCompletedAt(),
            run.getFailedAt(),
            run.getPipelineLeaseUntil(),
            run.getCreatedAt(),
            run.getUpdatedAt()
        );
    }

    private DailySymbolRunSummary symbolRunSummary(DailyMarketDataSymbolRun symbolRun) {
        MarketSymbol symbol = symbolRun.getMarketSymbol();
        return new DailySymbolRunSummary(
            symbolRun.getId(),
            symbolRun.getDailyRun().getId(),
            symbol.getExchangeCode(),
            symbol.getMarketTypeCode(),
            symbol.getSymbol(),
            symbol.getDisplayName(),
            symbolRun.getStatus().name(),
            symbolRun.getSourceCheckAttemptCount(),
            symbolRun.getExpectedFileCount(),
            symbolRun.getReadyFileCount(),
            symbolRun.getMissingFileCount(),
            symbolRun.getCheckErrorFileCount(),
            symbolRun.getPipelineAttemptCount(),
            symbolRun.getConsecutivePipelineFailureCount(),
            symbolRun.getPipelineFailureLimit(),
            symbolRun.getImportedFileCount(),
            symbolRun.getFailedFileCount(),
            symbolRun.getSourceCandleRowCount(),
            symbolRun.getAggregatedRowCount(),
            symbolRun.getGeneratedFeatureCount(),
            symbolRun.getAffectedFeatureCount(),
            symbolRun.getSkippedFeatureCount(),
            symbolRun.getFeatureRowCount(),
            symbolRun.getTotalProcessedRowCount(),
            symbolRun.getFailureStage(),
            symbolRun.getErrorMessage(),
            symbolRun.getLastSourceCheckedAt(),
            symbolRun.getNextSourceCheckAt(),
            symbolRun.getSourceReadyAt(),
            symbolRun.getPipelineLeaseUntil(),
            symbolRun.getCompletedAt(),
            symbolRun.getFailedAt(),
            symbolRun.getRetryExhaustedAt(),
            symbolRun.getUpdatedAt()
        );
    }

    private ExpectedFile expectedFile(DailyMarketDataExpectedFile expectedFile) {
        MarketDataFile file = expectedFile.getMarketDataFile();
        return new ExpectedFile(
            expectedFile.getId(),
            expectedFile.getInterval(),
            expectedFile.getStatus().name(),
            expectedFile.getCheckedAt(),
            expectedFile.getCheckErrorMessage(),
            expectedFile.getSourceUrl(),
            expectedFile.getChecksumUrl(),
            file == null ? null : new DataFile(
                file.getId(),
                file.getStatus().name(),
                file.getAttemptCount(),
                file.getRowCount(),
                file.getImportedRowCount(),
                file.getDeduplicatedRowCount(),
                file.getIngestionWarningMessage(),
                file.getErrorMessage(),
                file.getStoragePath(),
                file.getFileSizeBytes(),
                file.getDiscoveredAt(),
                file.getDownloadedAt(),
                file.getClaimedAt(),
                file.getLeaseUntil(),
                file.getNextAttemptAt(),
                file.getImportedAt(),
                file.getUpdatedAt()
            )
        );
    }

    private DailyMarketDataRun requireRun(Long runId) {
        return runRepository.findById(runId)
            .orElseThrow(() -> notFound("DAILY_RUN_NOT_FOUND", "일일 배치 작업을 찾을 수 없습니다.", runId));
    }

    private Map<Long, Long> latestTargetDurations(List<DailyMarketDataRun> runs) {
        List<Long> runIds = runs.stream().map(DailyMarketDataRun::getId).toList();
        if (runIds.isEmpty()) return Map.of();
        Map<Long, Long> durations = new HashMap<>();
        for (DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration target
            : executionTargetRepository.findLatestRunTargetDurations(runIds)) {
            durations.put(target.getRunId(), target.getDurationMs());
        }
        return durations;
    }

    private AdminBatchApiException notFound(String code, String message, Long id) {
        return new AdminBatchApiException(HttpStatus.NOT_FOUND, code, message, Map.of("id", id));
    }

}
