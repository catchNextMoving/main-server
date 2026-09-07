package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.invalidRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.normalized;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentJobExecutions;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobStepExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination;
import wcwdfu.weasel.admin.batch.service.BatchExecutionContextMetricReader.MetricReadResult;
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionSlice;
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.StepRow;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.Descriptor;

@Service
public class AdminCommonBatchExecutionQueryService {

    private static final ZoneId EXECUTION_ZONE = ZoneId.of("Asia/Seoul");
    private static final int EXIT_MESSAGE_MAX_LENGTH = 300;
    private static final Set<String> VALID_STATUSES = Set.of(
        "COMPLETED", "STARTING", "STARTED", "STOPPING", "STOPPED", "FAILED", "ABANDONED", "UNKNOWN"
    );
    private final SpringBatchExecutionQueryRepository repository;
    private final AdminBatchExecutionQueryService dailyExecutionQueryService;
    private final AdminHistoricalRecoveryQueryService historicalRecoveryQueryService;
    private final BatchExecutionContextMetricReader metricReader;

    public AdminCommonBatchExecutionQueryService(
        SpringBatchExecutionQueryRepository repository,
        AdminBatchExecutionQueryService dailyExecutionQueryService,
        AdminHistoricalRecoveryQueryService historicalRecoveryQueryService,
        BatchExecutionContextMetricReader metricReader
    ) {
        this.repository = repository;
        this.dailyExecutionQueryService = dailyExecutionQueryService;
        this.historicalRecoveryQueryService = historicalRecoveryQueryService;
        this.metricReader = metricReader;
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
        LocalDateTime startedAt = executedOn == null ? null : utcStartOfDay(executedOn);
        LocalDateTime endedAt = executedOn == null ? null : utcStartOfDay(executedOn.plusDays(1));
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
        return new JobExecutionPage(items, new Pagination(page, size, slice.totalElements(), totalPages));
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
        List<StepRow> stepRows = repository.findSteps(List.of(executionId)).getOrDefault(executionId, List.of());
        List<ObservedStep> steps = observedSteps(stepRows);
        Map<String, String> parameters = publicParameters(parametersByExecution.getOrDefault(executionId, Map.of()));
        JobExecutionSummary summary = summary(execution, parameters, steps);
        BatchExecutionSummary dailyExecution = BinanceBatchObservationContract.isDailyPipeline(execution.jobName())
            ? dailyExecutionQueryService.findBySpringBatchExecutionId(executionId)
            : null;
        return new JobExecutionDetail(
            summary,
            steps.stream().map(this::stepSummary).toList(),
            dailyExecution,
            historicalRecoveryQueryService.snapshot(execution.jobName(), parameters)
        );
    }

    private List<JobExecutionSummary> summaries(List<ExecutionRow> executions) {
        List<Long> executionIds = executions.stream().map(ExecutionRow::executionId).toList();
        Map<Long, Map<String, String>> parameters = repository.findParameters(executionIds);
        Map<Long, List<StepRow>> steps = repository.findSteps(executionIds);
        return executions.stream()
            .map(execution -> summary(
                execution,
                publicParameters(parameters.getOrDefault(execution.executionId(), Map.of())),
                observedSteps(steps.getOrDefault(execution.executionId(), List.of()))
            ))
            .toList();
    }

    private JobExecutionSummary summary(
        ExecutionRow execution,
        Map<String, String> parameters,
        List<ObservedStep> steps
    ) {
        Descriptor descriptor = BinanceBatchObservationContract.descriptor(execution.jobName());
        String effectiveStatus = effectiveStatus(execution.status(), steps);
        boolean metricsAvailable = steps.stream().allMatch(step -> step.metrics().available());
        String metricsErrorCode = steps.stream()
            .map(step -> step.metrics().errorCode())
            .filter(value -> value != null)
            .findFirst()
            .orElse(null);
        return new JobExecutionSummary(
            execution.executionId(),
            execution.jobName(),
            descriptor.jobType(),
            descriptor.category(),
            parameters.getOrDefault(
                BinanceBatchObservationContract.TRIGGER_TYPE_PARAMETER,
                BinanceBatchObservationContract.inferredTriggerType(execution.jobName())
            ),
            execution.status(),
            effectiveStatus,
            metricsAvailable,
            metricsErrorCode,
            instant(execution.createdAt()),
            instant(execution.startedAt()),
            instant(execution.completedAt()),
            instant(execution.lastUpdatedAt()),
            duration(execution.startedAt(), execution.completedAt()),
            steps.size(),
            (int) steps.stream().filter(step -> "COMPLETED".equals(step.row().status())).count(),
            currentStepName(steps),
            steps.stream().mapToLong(step -> step.row().readCount()).sum(),
            steps.stream().mapToLong(step -> step.row().writeCount()).sum(),
            steps.stream().mapToLong(step -> step.row().filterCount()).sum(),
            steps.stream().mapToLong(step -> step.row().skipCount()).sum(),
            aggregateMetrics(steps),
            execution.exitCode(),
            conciseExitMessage(execution.exitCode(), execution.exitMessage(), effectiveStatus),
            parameters
        );
    }

    private JobStepExecutionSummary stepSummary(ObservedStep observedStep) {
        StepRow step = observedStep.row();
        MetricReadResult metrics = observedStep.metrics();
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
            conciseExitMessage(step.exitCode(), step.exitMessage(), effectiveStatus(step.status(), List.of(observedStep))),
            metrics.available(),
            metrics.errorCode(),
            metrics.metrics()
        );
    }

    private List<ObservedStep> observedSteps(List<StepRow> steps) {
        return steps.stream()
            .map(step -> new ObservedStep(step, metricReader.read(step.stepExecutionId(), step.serializedContext())))
            .toList();
    }

    private Map<String, String> publicParameters(Map<String, String> parameters) {
        Map<String, String> result = new LinkedHashMap<>();
        parameters.forEach((key, value) -> {
            if (BinanceBatchObservationContract.publicParameters().contains(key) && value != null) {
                result.put(key, value);
            }
        });
        return Map.copyOf(result);
    }

    private String normalizeStatus(String status) {
        String normalized = normalized(status);
        if (normalized == null) return null;
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!VALID_STATUSES.contains(normalized)) throw invalidRequest("지원하지 않는 배치 실행 상태입니다.");
        return normalized;
    }

    private String effectiveStatus(String status, List<ObservedStep> steps) {
        if (!"COMPLETED".equals(status)) return status;
        boolean warning = steps.stream()
            .map(step -> step.metrics().metrics())
            .anyMatch(metrics -> BinanceBatchObservationContract.warningMetrics().stream()
                .anyMatch(key -> positive(metrics, key)));
        return warning ? "COMPLETED_WITH_WARNINGS" : status;
    }

    private boolean positive(Map<String, Object> metrics, String key) {
        Object value = metrics.get(key);
        return value instanceof Number number && number.longValue() > 0;
    }

    private Map<String, Number> aggregateMetrics(List<ObservedStep> steps) {
        Map<String, Number> totals = new LinkedHashMap<>();
        steps.stream()
            .flatMap(step -> step.metrics().metrics().entrySet().stream())
            .filter(entry -> entry.getValue() instanceof Number)
            .forEach(entry -> totals.merge(
                entry.getKey(),
                ((Number) entry.getValue()).longValue(),
                (left, right) -> left.longValue() + right.longValue()
            ));
        return Map.copyOf(totals);
    }

    private String currentStepName(List<ObservedStep> steps) {
        return steps.stream()
            .map(ObservedStep::row)
            .filter(step -> "STARTING".equals(step.status()) || "STARTED".equals(step.status()))
            .reduce((first, second) -> second)
            .map(StepRow::stepName)
            .orElse(null);
    }

    private String conciseExitMessage(String exitCode, String exitMessage, String effectiveStatus) {
        String value = normalized(exitMessage);
        if (value == null) {
            if ("COMPLETED_WITH_WARNINGS".equals(effectiveStatus)) return "실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.";
            return "COMPLETED".equals(exitCode) ? "성공하였습니다." : null;
        }
        String summary = value.lines()
            .map(String::trim)
            .filter(line -> line.startsWith("Caused by:"))
            .reduce((first, second) -> second)
            .map(line -> line.substring("Caused by:".length()).trim())
            .orElseGet(() -> firstMessageLine(value));
        summary = simplifyExceptionClass(summary.replaceAll("\\s+", " ").trim());
        if (summary.length() <= EXIT_MESSAGE_MAX_LENGTH) return summary;
        return summary.substring(0, EXIT_MESSAGE_MAX_LENGTH - 3) + "...";
    }

    private String firstMessageLine(String exitMessage) {
        return exitMessage.lines()
            .map(String::trim)
            .filter(line -> !line.isBlank() && !line.startsWith("at ") && !line.startsWith("... "))
            .findFirst()
            .orElse(exitMessage);
    }

    private String simplifyExceptionClass(String message) {
        int separator = message.indexOf(':');
        String type = separator < 0 ? message : message.substring(0, separator);
        int packageSeparator = type.lastIndexOf('.');
        if (packageSeparator < 0 || (!type.endsWith("Exception") && !type.endsWith("Error"))) return message;
        return type.substring(packageSeparator + 1) + (separator < 0 ? "" : message.substring(separator));
    }

    private LocalDateTime utcStartOfDay(LocalDate executedOn) {
        return executedOn.atStartOfDay(EXECUTION_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private Long duration(LocalDateTime startedAt, LocalDateTime completedAt) {
        return startedAt == null || completedAt == null
            ? null
            : Duration.between(startedAt, completedAt).toMillis();
    }

    private record ObservedStep(StepRow row, MetricReadResult metrics) {
    }
}
