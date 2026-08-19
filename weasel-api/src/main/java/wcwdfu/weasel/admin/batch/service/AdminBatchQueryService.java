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
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

@Service
public class AdminBatchQueryService {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final DailyMarketDataBatchExecutionTargetRepository executionTargetRepository;
    private final AdminDailyRunResponseAssembler responseAssembler;

    public AdminBatchQueryService(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository,
        DailyMarketDataExpectedFileRepository expectedFileRepository,
        DailyMarketDataBatchExecutionTargetRepository executionTargetRepository,
        AdminDailyRunResponseAssembler responseAssembler
    ) {
        this.runRepository = runRepository;
        this.symbolRunRepository = symbolRunRepository;
        this.expectedFileRepository = expectedFileRepository;
        this.executionTargetRepository = executionTargetRepository;
        this.responseAssembler = responseAssembler;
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
                .map(run -> responseAssembler.runSummary(run, targetDurations.get(run.getId())))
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
        return new DailyRunDetail(responseAssembler.runSummary(run, targetDurationMs), Map.copyOf(counts));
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
            result.getContent().stream().map(responseAssembler::symbolRunSummary).toList(),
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
            .map(responseAssembler::expectedFile)
            .toList();
        return new DailySymbolRunDetail(
            responseAssembler.symbolRunSummary(symbolRun),
            responseAssembler.stageTimeline(symbolRun),
            expectedFiles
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
