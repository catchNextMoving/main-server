package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.invalidRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.normalized;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoverySnapshot;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination;
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryRow;
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskRow;
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskSlice;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Service
public class AdminHistoricalRecoveryQueryService {

    private static final Set<String> VALID_STATUSES = Set.of(
        "PENDING", "SOURCE_INCOMPLETE", "INGESTING", "AGGREGATING", "GENERATING_FEATURES", "COMPLETED", "FAILED"
    );
    private static final Set<String> VALID_MARKET_TYPES = Set.of("SPOT", "USD_M_FUTURES", "COIN_M_FUTURES");
    private final HistoricalRecoveryAdminQueryRepository repository;

    public AdminHistoricalRecoveryQueryService(HistoricalRecoveryAdminQueryRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public HistoricalRecoveryTaskPage tasks(
        String targetMonth,
        String status,
        String marketType,
        String query,
        int page,
        int size
    ) {
        var pageable = pageRequest(page, size);
        YearMonth month = parseTargetMonth(targetMonth);
        String normalizedStatus = normalizeOptional(status, VALID_STATUSES, "복구 task 상태");
        String normalizedMarketType = normalizeOptional(marketType, VALID_MARKET_TYPES, "시장 유형");
        String normalizedQuery = normalized(query);
        if (normalizedQuery != null) normalizedQuery = normalizedQuery.toUpperCase(Locale.ROOT);
        HistoricalRecoveryTaskSlice slice = repository.findTasks(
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
            slice.items().stream().map(this::taskSummary).toList(),
            new Pagination(page, size, slice.totalElements(), totalPages)
        );
    }

    @Transactional(readOnly = true)
    public HistoricalRecoveryTaskSummary task(long taskId) {
        return repository.findTask(taskId)
            .map(this::taskSummary)
            .orElseThrow(() -> new AdminBatchApiException(
                HttpStatus.NOT_FOUND,
                "ADMIN_HISTORICAL_RECOVERY_TASK_NOT_FOUND",
                "과거 월별 복구 task를 찾을 수 없습니다.",
                Map.of("taskId", taskId)
            ));
    }

    public HistoricalRecoverySnapshot snapshot(String jobName, Map<String, String> parameters) {
        if (!BinanceBatchObservationContract.isHistoricalRecovery(jobName)) return null;
        String targetMonthValue = parameters.get(BinanceBatchObservationContract.TARGET_MONTH_PARAMETER);
        if (targetMonthValue == null) return null;
        YearMonth targetMonth = YearMonth.parse(targetMonthValue);
        LocalDate targetMonthStart = targetMonth.atDay(1);
        HistoricalRecoveryRow row = repository.findSnapshot(targetMonthStart).orElse(null);
        if (row == null) return null;
        return new HistoricalRecoverySnapshot(
            "CURRENT_TARGET_MONTH_STATE",
            targetMonth.toString(),
            row.taskCount(),
            repository.findStatusCounts(targetMonthStart),
            row.expectedFileCount(),
            row.availableFileCount(),
            row.importedFileCount(),
            row.failedFileCount(),
            row.sourceCandleRowCount(),
            row.aggregatedRowCount(),
            row.generatedFeatureCount(),
            row.affectedFeatureCount(),
            row.skippedFeatureCount(),
            instant(row.lastUpdatedAt())
        );
    }

    private HistoricalRecoveryTaskSummary taskSummary(HistoricalRecoveryTaskRow task) {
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

    private java.time.Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
