package wcwdfu.weasel.admin.batch.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.StageTimeline;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleItem;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecyclePage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository;

@Service
public class AdminBatchQueryService {

    static final ZoneId OBSERVATION_ZONE = ZoneId.of("Asia/Seoul");

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final AdminMarketSymbolLifecycleRepository lifecycleRepository;

    public AdminBatchQueryService(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository,
        DailyMarketDataExpectedFileRepository expectedFileRepository,
        AdminMarketSymbolLifecycleRepository lifecycleRepository
    ) {
        this.runRepository = runRepository;
        this.symbolRunRepository = symbolRunRepository;
        this.expectedFileRepository = expectedFileRepository;
        this.lifecycleRepository = lifecycleRepository;
    }

    @Transactional(readOnly = true)
    public DailyRunPage runs(
        LocalDate targetDay,
        DailyMarketDataRunStatus status,
        int page,
        int size
    ) {
        PageRequest pageable = pageRequest(page, size);
        Page<DailyMarketDataRun> result;
        if (targetDay != null && status != null) {
            result = runRepository.findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
                targetDay,
                status,
                pageable
            );
        } else if (targetDay != null) {
            result = runRepository.findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, pageable);
        } else if (status != null) {
            result = runRepository.findAllByStatusOrderByTargetDayDescIdDesc(status, pageable);
        } else {
            result = runRepository.findAllByOrderByTargetDayDescIdDesc(pageable);
        }
        return new DailyRunPage(
            result.getContent().stream().map(this::runSummary).toList(),
            pagination(result, page, size)
        );
    }

    @Transactional(readOnly = true)
    public DailyRunDetail run(Long runId) {
        DailyMarketDataRun run = requireRun(runId);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (DailyMarketDataRunStatus status : DailyMarketDataRunStatus.values()) {
            counts.put(status.name(), 0L);
        }
        for (DailyMarketDataSymbolRunRepository.StatusCount count
            : symbolRunRepository.countStatusesByDailyRunId(runId)) {
            counts.put(count.getStatus().name(), count.getCount());
        }
        return new DailyRunDetail(runSummary(run), Map.copyOf(counts));
    }

    @Transactional(readOnly = true)
    public DailySymbolRunPage symbolRuns(
        Long runId,
        DailyMarketDataRunStatus status,
        String marketType,
        String query,
        int page,
        int size
    ) {
        requireRun(runId);
        Page<DailyMarketDataSymbolRun> result = symbolRunRepository.searchAdminRuns(
            runId,
            status,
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
            .orElseThrow(() -> notFound("DAILY_SYMBOL_RUN_NOT_FOUND", "일일 심볼 작업을 찾을 수 없습니다.", symbolRunId));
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

    @Transactional(readOnly = true)
    public SymbolLifecycleSummary lifecycleSummary(
        String assetClass,
        String exchange,
        LocalDate observedOn
    ) {
        String normalizedAssetClass = requiredAssetClass(assetClass);
        String normalizedExchange = requiredExchange(exchange);
        ObservationWindow window = observationWindow(observedOn);
        AdminMarketSymbolLifecycleRepository.LifecycleCounts counts = lifecycleRepository.countByCategory(
            normalizedAssetClass,
            normalizedExchange,
            window.start(),
            window.end()
        );
        return new SymbolLifecycleSummary(
            window.observedOn(),
            OBSERVATION_ZONE.getId(),
            counts.newSymbolCount(),
            counts.activeSymbolCount(),
            counts.unsupportedCandidateCount(),
            counts.unsupportedCompletedCount()
        );
    }

    @Transactional(readOnly = true)
    public SymbolLifecyclePage lifecycle(
        String assetClass,
        String exchange,
        AdminSymbolLifecycleCategory category,
        LocalDate observedOn,
        int page,
        int size
    ) {
        String normalizedAssetClass = requiredAssetClass(assetClass);
        String normalizedExchange = requiredExchange(exchange);
        ObservationWindow window = observationWindow(observedOn);
        PageRequest pageable = pageRequest(page, size);
        Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> result = lifecycleRepository.findAll(
            normalizedAssetClass,
            normalizedExchange,
            category.name(),
            window.start(),
            window.end(),
            pageable
        );
        return new SymbolLifecyclePage(
            category.name(),
            window.observedOn(),
            OBSERVATION_ZONE.getId(),
            result.getContent().stream().map(this::lifecycleItem).toList(),
            pagination(result, page, size)
        );
    }

    private DailyMarketDataRun requireRun(Long runId) {
        return runRepository.findById(runId)
            .orElseThrow(() -> notFound("DAILY_RUN_NOT_FOUND", "일일 배치 작업을 찾을 수 없습니다.", runId));
    }

    private AdminBatchApiException notFound(String code, String message, Long id) {
        return new AdminBatchApiException(HttpStatus.NOT_FOUND, code, message, Map.of("id", id));
    }

    private PageRequest pageRequest(int page, int size) {
        if (page < 1) {
            throw invalidRequest("page는 1 이상이어야 합니다.");
        }
        if (size < 1 || size > 100) {
            throw invalidRequest("size는 1 이상 100 이하여야 합니다.");
        }
        return PageRequest.of(page - 1, size);
    }

    private AdminBatchApiException invalidRequest(String message) {
        return new AdminBatchApiException(HttpStatus.BAD_REQUEST, "ADMIN_BATCH_INVALID_REQUEST", message);
    }

    private String normalized(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private String normalizedOrEmpty(String value) {
        String normalized = normalized(value);
        return normalized == null ? "" : normalized;
    }

    private String requiredAssetClass(String assetClass) {
        String normalized = normalized(assetClass);
        if (normalized == null) {
            throw invalidRequest("assetClass는 비어 있을 수 없습니다.");
        }
        return normalized.toLowerCase(Locale.ROOT);
    }

    private String requiredExchange(String exchange) {
        String normalized = normalized(exchange);
        if (normalized == null) {
            throw invalidRequest("exchange는 비어 있을 수 없습니다.");
        }
        return normalized.toUpperCase(Locale.ROOT);
    }

    private ObservationWindow observationWindow(LocalDate observedOn) {
        LocalDate effectiveDate = observedOn == null ? LocalDate.now(OBSERVATION_ZONE) : observedOn;
        return new ObservationWindow(
            effectiveDate,
            effectiveDate.atStartOfDay(OBSERVATION_ZONE).toInstant(),
            effectiveDate.plusDays(1).atStartOfDay(OBSERVATION_ZONE).toInstant()
        );
    }

    private Pagination pagination(Page<?> page, int requestedPage, int requestedSize) {
        return new Pagination(requestedPage, requestedSize, page.getTotalElements(), page.getTotalPages());
    }

    private DailyRunSummary runSummary(DailyMarketDataRun run) {
        return new DailyRunSummary(
            run.getId(),
            run.getTargetDay(),
            run.getScopeKey(),
            run.getStatus().name(),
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
            run.getPipelineAttemptCount(),
            run.getAggregatedRowCount(),
            run.getGeneratedFeatureCount(),
            run.getAffectedFeatureCount(),
            run.getSkippedFeatureCount(),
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
            symbolRun.getAggregatedRowCount(),
            symbolRun.getGeneratedFeatureCount(),
            symbolRun.getAffectedFeatureCount(),
            symbolRun.getSkippedFeatureCount(),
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

    private SymbolLifecycleItem lifecycleItem(AdminMarketSymbolLifecycleRepository.LifecycleItem item) {
        AdminSymbolLifecycleCategory lifecycleCategory = AdminSymbolLifecycleCategory.valueOf(
            item.lifecycleCategory()
        );
        return new SymbolLifecycleItem(
            item.symbolId(),
            lifecycleCategory.name(),
            item.exchange(),
            item.marketType(),
            item.symbol(),
            item.displayName(),
            item.status(),
            item.providerStatus(),
            item.missingObservationCount(),
            item.lastMissingObservationDate(),
            item.firstSeenAt(),
            item.lastSeenAt(),
            item.statusObservedAt(),
            switch (lifecycleCategory) {
                case NEW -> "NEWLY_OBSERVED";
                case ACTIVE -> "ACTIVE";
                case UNSUPPORTED_CANDIDATE -> "MISSING_FROM_EXCHANGE_INFO_CANDIDATE";
                case UNSUPPORTED_COMPLETED ->
                    "MISSING_FROM_EXCHANGE_INFO".equals(item.providerStatus())
                        ? "MISSING_FROM_EXCHANGE_INFO_CONFIRMED"
                        : "PROVIDER_STATUS_DELISTED";
                case ALL -> throw new IllegalStateException(
                    "ALL query returned a non-concrete lifecycle category."
                );
            }
        );
    }

    private record ObservationWindow(LocalDate observedOn, Instant start, Instant end) {
    }
}
