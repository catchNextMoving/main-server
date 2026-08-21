package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.invalidRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.normalized;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentJobExecutions;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoverySnapshot;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobStepExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination;
import wcwdfu.weasel.admin.batch.service.AdminBatchJobCatalog.Descriptor;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.ExecutionRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.ExecutionSlice;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.HistoricalRecoveryRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.HistoricalRecoveryTaskRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.HistoricalRecoveryTaskSlice;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.StepRow;

@Service
public class AdminCommonBatchExecutionQueryService {

    private static final ZoneId BATCH_ZONE = ZoneId.of("Asia/Seoul");
    private static final Set<String> VALID_STATUSES = Set.of(
        "COMPLETED", "STARTING", "STARTED", "STOPPING", "STOPPED", "FAILED", "ABANDONED", "UNKNOWN"
    );
    private static final Set<String> VALID_RECOVERY_STATUSES = Set.of(
        "PENDING", "SOURCE_INCOMPLETE", "INGESTING", "AGGREGATING", "GENERATING_FEATURES", "COMPLETED", "FAILED"
    );
    private static final Set<String> VALID_MARKET_TYPES = Set.of("SPOT", "USD_M_FUTURES", "COIN_M_FUTURES");
    private static final Set<String> PUBLIC_PARAMETERS = Set.of(
        "requestedJob", "requestedAt", "triggerType", "marketType", "marketTypes", "symbol", "symbols",
        "quoteAsset", "quoteAssets", "interval", "intervals", "periodType", "periodStart", "limit",
        "claimSize", "maxIngestionAttempts", "ingestionLeaseMinutes", "ingestionRetryDelayMinutes",
        "dailyIngestionAttemptsPerRun", "maxSymbols", "status", "statuses", "targetMonth", "startMonth",
        "endMonth", "targetDay", "startDay", "endDay", "sourceInterval", "targetInterval",
        "targetIntervals", "windowSize", "windowSizes", "workerCount", "featureVersion",
        "missingObservationThreshold", "sourceDelayWarningAttempts", "sourceStaleAttempts",
        "pipelineFailureLimit", "sourceCheckRetryMinutes", "sourceCheckWorkerCount", "dailySymbolWorkerCount",
        "dailyPipelineLeaseMinutes", "featureInterval", "featureIntervals", "featureWindowSize",
        "featureWindowSizes", "coordinatorMaxRuns", "manualRequestId"
    );
    private static final Set<String> PUBLIC_METRICS = Set.of(
        "scannedFileCount", "createdFileCount", "existingFileCount", "selectedFileCount", "importedFileCount",
        "failedFileCount", "parsedRowCount", "sourceCandleRowCount", "ensuredMonthCount", "affectedRowCount",
        "selectedSymbolCount", "generatedWindowCount", "skippedWindowCount", "plannedRunCount",
        "completedRunCount", "waitingRunCount", "staleRunCount", "failedRunCount", "retryExhaustedRunCount",
        "observedSymbolCount", "createdSymbolCount", "updatedSymbolCount", "statusChangedSymbolCount",
        "delistedByAbsenceCount", "archiveCatalogSymbolCount",
        "archiveAvailableSymbolCount", "databasePresentSymbolCount", "missingSymbolCount", "catalogSymbolCount",
        "monthSourceSymbolCount", "taskCount", "completedTaskCount", "failedTaskCount",
        "sourceIncompleteTaskCount", "aggregatedRowCount", "generatedFeatureCount", "affectedFeatureCount",
        "skippedFeatureCount"
    );
    private final SpringBatchMetadataQueryRepository repository;
    private final AdminBatchExecutionQueryService dailyExecutionQueryService;
    private final DefaultExecutionContextSerializer contextSerializer = new DefaultExecutionContextSerializer();

    public AdminCommonBatchExecutionQueryService(
        SpringBatchMetadataQueryRepository repository,
        AdminBatchExecutionQueryService dailyExecutionQueryService
    ) {
        this.repository = repository;
        this.dailyExecutionQueryService = dailyExecutionQueryService;
    }

    @Transactional(readOnly = true)
    public JobExecutionPage executions(
        LocalDate executedOn,
        String jobName,
        String status,
        int page,
        int size
    ) {
        var pageable = pageRequest(page, size);
        String normalizedJobName = normalized(jobName);
        String normalizedStatus = normalizeStatus(status);
        LocalDateTime startedAt = executedOn == null ? null : executedOn.atStartOfDay();
        LocalDateTime endedAt = executedOn == null ? null : executedOn.plusDays(1).atStartOfDay();
        ExecutionSlice slice = repository.findExecutions(
            startedAt,
            endedAt,
            normalizedJobName,
            normalizedStatus,
            pageable.getOffset() > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pageable.getOffset(),
            size
        );
        List<JobExecutionSummary> items = summaries(slice.items());
        int totalPages = slice.totalElements() == 0 ? 0 : (int) Math.ceil((double) slice.totalElements() / size);
        return new JobExecutionPage(
            items,
            new Pagination(page, size, slice.totalElements(), totalPages)
        );
    }

    @Transactional(readOnly = true)
    public CurrentJobExecutions currentExecutions() {
        return new CurrentJobExecutions(summaries(repository.findActiveExecutions()));
    }

    @Transactional(readOnly = true)
    public JobExecutionDetail execution(long executionId) {
        ExecutionRow execution = repository.findExecution(executionId).orElseThrow(() ->
            new AdminBatchApiException(
                HttpStatus.NOT_FOUND,
                "ADMIN_BATCH_EXECUTION_NOT_FOUND",
                "배치 실행을 찾을 수 없습니다.",
                Map.of("executionId", executionId)
            )
        );
        Map<Long, Map<String, String>> parametersByExecution = repository.findParameters(List.of(executionId));
        List<StepRow> steps = repository.findSteps(List.of(executionId)).getOrDefault(executionId, List.of());
        Map<String, String> parameters = publicParameters(parametersByExecution.getOrDefault(executionId, Map.of()));
        JobExecutionSummary summary = summary(execution, parameters, steps);
        BatchExecutionSummary dailyExecution = dailyExecutionQueryService.findBySpringBatchExecutionId(executionId);
        return new JobExecutionDetail(
            summary,
            steps.stream().map(this::stepSummary).toList(),
            dailyExecution,
            historicalRecovery(execution.jobName(), parameters)
        );
    }

    @Transactional(readOnly = true)
    public HistoricalRecoveryTaskPage historicalRecoveryTasks(
        String targetMonth,
        String status,
        String marketType,
        String query,
        int page,
        int size
    ) {
        var pageable = pageRequest(page, size);
        YearMonth month = parseTargetMonth(targetMonth);
        String normalizedStatus = normalizeOptional(status, VALID_RECOVERY_STATUSES, "복구 task 상태");
        String normalizedMarketType = normalizeOptional(marketType, VALID_MARKET_TYPES, "시장 유형");
        String normalizedQuery = normalized(query);
        if (normalizedQuery != null) normalizedQuery = normalizedQuery.toUpperCase(Locale.ROOT);
        HistoricalRecoveryTaskSlice slice = repository.findHistoricalRecoveryTasks(
            month.atDay(1),
            normalizedStatus,
            normalizedMarketType,
            normalizedQuery,
            pageable.getOffset() > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pageable.getOffset(),
            size
        );
        int totalPages = slice.totalElements() == 0 ? 0 : (int) Math.ceil((double) slice.totalElements() / size);
        return new HistoricalRecoveryTaskPage(
            month.toString(),
            slice.items().stream().map(this::historicalRecoveryTaskSummary).toList(),
            new Pagination(page, size, slice.totalElements(), totalPages)
        );
    }

    @Transactional(readOnly = true)
    public HistoricalRecoveryTaskSummary historicalRecoveryTask(long taskId) {
        return repository.findHistoricalRecoveryTask(taskId)
            .map(this::historicalRecoveryTaskSummary)
            .orElseThrow(() -> new AdminBatchApiException(
                HttpStatus.NOT_FOUND,
                "ADMIN_HISTORICAL_RECOVERY_TASK_NOT_FOUND",
                "과거 월별 복구 task를 찾을 수 없습니다.",
                Map.of("taskId", taskId)
            ));
    }

    private List<JobExecutionSummary> summaries(List<ExecutionRow> executions) {
        List<Long> executionIds = executions.stream().map(ExecutionRow::executionId).toList();
        Map<Long, Map<String, String>> parameters = repository.findParameters(executionIds);
        Map<Long, List<StepRow>> steps = repository.findSteps(executionIds);
        return executions.stream()
            .map(execution -> summary(
                execution,
                publicParameters(parameters.getOrDefault(execution.executionId(), Map.of())),
                steps.getOrDefault(execution.executionId(), List.of())
            ))
            .toList();
    }

    private JobExecutionSummary summary(
        ExecutionRow execution,
        Map<String, String> parameters,
        List<StepRow> steps
    ) {
        Descriptor descriptor = AdminBatchJobCatalog.descriptor(execution.jobName());
        long skipCount = steps.stream().mapToLong(StepRow::skipCount).sum();
        String effectiveStatus = effectiveStatus(execution.status(), steps);
        return new JobExecutionSummary(
            execution.executionId(),
            execution.jobName(),
            descriptor.jobType(),
            descriptor.category(),
            parameters.getOrDefault("triggerType", inferTriggerType(execution.jobName())),
            execution.status(),
            effectiveStatus,
            instant(execution.createdAt()),
            instant(execution.startedAt()),
            instant(execution.completedAt()),
            instant(execution.lastUpdatedAt()),
            duration(execution.startedAt(), execution.completedAt()),
            steps.size(),
            (int) steps.stream().filter(step -> "COMPLETED".equals(step.status())).count(),
            currentStepName(steps),
            steps.stream().mapToLong(StepRow::readCount).sum(),
            steps.stream().mapToLong(StepRow::writeCount).sum(),
            steps.stream().mapToLong(StepRow::filterCount).sum(),
            skipCount,
            execution.exitCode(),
            normalized(execution.exitMessage()),
            parameters
        );
    }

    private JobStepExecutionSummary stepSummary(StepRow step) {
        return new JobStepExecutionSummary(
            step.stepExecutionId(),
            step.stepName(),
            step.status(),
            instant(step.startedAt()),
            instant(step.completedAt()),
            instant(step.lastUpdatedAt()),
            duration(step.startedAt(), step.completedAt()),
            step.commitCount(),
            step.rollbackCount(),
            step.readCount(),
            step.writeCount(),
            step.filterCount(),
            step.skipCount(),
            step.exitCode(),
            normalized(step.exitMessage()),
            metrics(step.serializedContext())
        );
    }

    private HistoricalRecoverySnapshot historicalRecovery(String jobName, Map<String, String> parameters) {
        if (!"runHistoricalMonthRecoveryJob".equals(jobName)) return null;
        String targetMonthValue = parameters.get("targetMonth");
        if (targetMonthValue == null) return null;
        YearMonth targetMonth = YearMonth.parse(targetMonthValue);
        LocalDate targetMonthStart = targetMonth.atDay(1);
        HistoricalRecoveryRow row = repository.findHistoricalRecoverySnapshot(targetMonthStart).orElse(null);
        if (row == null) return null;
        return new HistoricalRecoverySnapshot(
            "CURRENT_TARGET_MONTH_STATE",
            targetMonth.toString(),
            row.taskCount(),
            repository.findHistoricalRecoveryStatusCounts(targetMonthStart),
            row.expectedFileCount(),
            row.availableFileCount(),
            row.importedFileCount(),
            row.failedFileCount(),
            row.sourceCandleRowCount(),
            row.aggregatedRowCount(),
            row.generatedFeatureCount(),
            row.affectedFeatureCount(),
            row.skippedFeatureCount(),
            row.lastUpdatedAt() == null ? null : row.lastUpdatedAt().toInstant()
        );
    }

    private HistoricalRecoveryTaskSummary historicalRecoveryTaskSummary(HistoricalRecoveryTaskRow task) {
        return new HistoricalRecoveryTaskSummary(
            task.taskId(),
            YearMonth.from(task.targetMonth()).toString(),
            task.marketType(),
            task.symbol(),
            task.status(),
            task.expectedFileCount(),
            task.availableFileCount(),
            task.importedFileCount(),
            task.failedFileCount(),
            task.sourceCandleRowCount(),
            task.aggregatedRowCount(),
            task.generatedFeatureCount(),
            task.affectedFeatureCount(),
            task.skippedFeatureCount(),
            task.pipelineAttemptCount(),
            instant(task.pipelineLeaseUntil()),
            instant(task.ingestionCompletedAt()),
            instant(task.aggregationCompletedAt()),
            instant(task.featureCompletedAt()),
            instant(task.completedAt()),
            instant(task.failedAt()),
            task.failureStage(),
            task.errorMessage(),
            instant(task.createdAt()),
            instant(task.updatedAt())
        );
    }

    private Map<String, Object> metrics(String serializedContext) {
        if (serializedContext == null || serializedContext.isBlank()) return Map.of();
        try {
            Map<String, Object> context = contextSerializer.deserialize(
                new ByteArrayInputStream(serializedContext.getBytes(StandardCharsets.UTF_8))
            );
            Map<String, Object> metrics = new LinkedHashMap<>();
            context.forEach((key, value) -> {
                if (PUBLIC_METRICS.contains(key) && isPublicMetricValue(value)) metrics.put(key, value);
            });
            return Map.copyOf(metrics);
        } catch (RuntimeException | java.io.IOException ignored) {
            return Map.of();
        }
    }

    private Map<String, String> publicParameters(Map<String, String> parameters) {
        Map<String, String> result = new LinkedHashMap<>();
        parameters.forEach((key, value) -> {
            if (PUBLIC_PARAMETERS.contains(key) && value != null) result.put(key, value);
        });
        return Map.copyOf(result);
    }

    private boolean isPublicMetricValue(Object value) {
        return value instanceof Number || value instanceof String || value instanceof Boolean;
    }

    private String normalizeStatus(String status) {
        String normalized = normalized(status);
        if (normalized == null) return null;
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!VALID_STATUSES.contains(normalized)) throw invalidRequest("지원하지 않는 배치 실행 상태입니다.");
        return normalized;
    }

    private String normalizeOptional(String value, Set<String> allowed, String name) {
        String normalized = normalized(value);
        if (normalized == null) return null;
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) throw invalidRequest("지원하지 않는 " + name + "입니다.");
        return normalized;
    }

    private YearMonth parseTargetMonth(String value) {
        try {
            return YearMonth.parse(value);
        } catch (RuntimeException exception) {
            throw invalidRequest("targetMonth는 yyyy-MM 형식이어야 합니다.");
        }
    }

    private String effectiveStatus(String status, List<StepRow> steps) {
        if (!"COMPLETED".equals(status)) return status;
        boolean warning = steps.stream()
            .map(step -> metrics(step.serializedContext()))
            .anyMatch(metrics -> positive(metrics, "failedRunCount")
                || positive(metrics, "retryExhaustedRunCount")
                || positive(metrics, "failedFileCount")
                || positive(metrics, "failedTaskCount")
                || positive(metrics, "sourceIncompleteTaskCount"));
        return warning ? "COMPLETED_WITH_WARNINGS" : status;
    }

    private boolean positive(Map<String, Object> metrics, String key) {
        Object value = metrics.get(key);
        return value instanceof Number number && number.longValue() > 0;
    }

    private String currentStepName(List<StepRow> steps) {
        return steps.stream()
            .filter(step -> "STARTING".equals(step.status()) || "STARTED".equals(step.status()))
            .reduce((first, second) -> second)
            .map(StepRow::stepName)
            .orElse(null);
    }

    private String inferTriggerType(String jobName) {
        return "runDailyMarketDataPipelineJob".equals(jobName) ? "AUTOMATIC" : "MANUAL";
    }

    private Instant instant(LocalDateTime value) {
        return value == null ? null : value.atZone(BATCH_ZONE).toInstant();
    }

    private Instant instant(java.time.OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private Long duration(LocalDateTime startedAt, LocalDateTime completedAt) {
        return startedAt == null || completedAt == null
            ? null
            : Duration.between(startedAt, completedAt).toMillis();
    }
}
