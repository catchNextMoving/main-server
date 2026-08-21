package wcwdfu.weasel.admin.batch.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SpringBatchMetadataQueryRepository {

    private static final String EXECUTION_SELECT = """
        select execution.job_execution_id,
               instance.job_name,
               execution.status,
               execution.create_time,
               execution.start_time,
               execution.end_time,
               execution.last_updated,
               execution.exit_code,
               execution.exit_message
          from batch_job_execution execution
          join batch_job_instance instance
            on instance.job_instance_id = execution.job_instance_id
        """;
    private final JdbcTemplate jdbcTemplate;

    public SpringBatchMetadataQueryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public ExecutionSlice findExecutions(
        LocalDateTime startedAt,
        LocalDateTime endedAt,
        String jobName,
        String status,
        int offset,
        int limit
    ) {
        QueryFilter filter = filter(startedAt, endedAt, jobName, status);
        Long count = jdbcTemplate.queryForObject(
            "select count(*) from batch_job_execution execution "
                + "join batch_job_instance instance on instance.job_instance_id = execution.job_instance_id "
                + filter.whereClause(),
            Long.class,
            filter.arguments().toArray()
        );
        List<Object> arguments = new ArrayList<>(filter.arguments());
        arguments.add(limit);
        arguments.add(offset);
        List<ExecutionRow> items = jdbcTemplate.query(
            EXECUTION_SELECT + filter.whereClause()
                + " order by coalesce(execution.start_time, execution.create_time) desc, execution.job_execution_id desc"
                + " limit ? offset ?",
            this::executionRow,
            arguments.toArray()
        );
        return new ExecutionSlice(items, count == null ? 0 : count);
    }

    public List<ExecutionRow> findActiveExecutions() {
        return jdbcTemplate.query(
            EXECUTION_SELECT
                + " where execution.status in ('STARTING', 'STARTED', 'STOPPING')"
                + " order by coalesce(execution.start_time, execution.create_time) desc, execution.job_execution_id desc",
            this::executionRow
        );
    }

    public Optional<ExecutionRow> findExecution(long executionId) {
        return jdbcTemplate.query(
            EXECUTION_SELECT + " where execution.job_execution_id = ?",
            this::executionRow,
            executionId
        ).stream().findFirst();
    }

    public Map<Long, Map<String, String>> findParameters(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) return Map.of();
        String placeholders = placeholders(executionIds.size());
        Map<Long, Map<String, String>> result = new LinkedHashMap<>();
        List<ParameterRow> rows = jdbcTemplate.query(
            "select job_execution_id, parameter_name, parameter_value "
                + "from batch_job_execution_params where job_execution_id in (" + placeholders + ") "
                + "order by job_execution_id, parameter_name",
            (resultSet, rowNumber) -> new ParameterRow(
                resultSet.getLong("job_execution_id"),
                resultSet.getString("parameter_name"),
                resultSet.getString("parameter_value")
            ),
            executionIds.toArray()
        );
        rows.forEach(row -> result
            .computeIfAbsent(row.executionId(), ignored -> new LinkedHashMap<>())
            .put(row.name(), row.value()));
        return result;
    }

    public Map<Long, List<StepRow>> findSteps(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) return Map.of();
        String placeholders = placeholders(executionIds.size());
        Map<Long, List<StepRow>> result = new LinkedHashMap<>();
        jdbcTemplate.query(
            """
                select step.step_execution_id,
                       step.job_execution_id,
                       step.step_name,
                       step.status,
                       step.start_time,
                       step.end_time,
                       step.last_updated,
                       step.commit_count,
                       step.rollback_count,
                       step.read_count,
                       step.write_count,
                       step.filter_count,
                       step.read_skip_count,
                       step.write_skip_count,
                       step.process_skip_count,
                       step.exit_code,
                       step.exit_message,
                       context.short_context,
                       context.serialized_context
                  from batch_step_execution step
                  left join batch_step_execution_context context
                    on context.step_execution_id = step.step_execution_id
                 where step.job_execution_id in (
                """ + placeholders + ") order by step.job_execution_id, step.step_execution_id",
            resultSet -> {
                StepRow row = stepRow(resultSet);
                result.computeIfAbsent(row.jobExecutionId(), ignored -> new ArrayList<>()).add(row);
            },
            executionIds.toArray()
        );
        return result;
    }

    public Optional<HistoricalRecoveryRow> findHistoricalRecoverySnapshot(LocalDate targetMonth) {
        return jdbcTemplate.query(
            """
                select count(*) as task_count,
                       coalesce(sum(expected_file_count), 0) as expected_file_count,
                       coalesce(sum(available_file_count), 0) as available_file_count,
                       coalesce(sum(imported_file_count), 0) as imported_file_count,
                       coalesce(sum(failed_file_count), 0) as failed_file_count,
                       coalesce(sum(source_candle_row_count), 0) as source_candle_row_count,
                       coalesce(sum(aggregated_row_count), 0) as aggregated_row_count,
                       coalesce(sum(generated_feature_count), 0) as generated_feature_count,
                       coalesce(sum(affected_feature_count), 0) as affected_feature_count,
                       coalesce(sum(skipped_feature_count), 0) as skipped_feature_count,
                       max(updated_at) as last_updated_at
                  from historical_month_recovery_task
                 where target_month = ?
                """,
            (resultSet, rowNumber) -> new HistoricalRecoveryRow(
                resultSet.getInt("task_count"),
                resultSet.getLong("expected_file_count"),
                resultSet.getLong("available_file_count"),
                resultSet.getLong("imported_file_count"),
                resultSet.getLong("failed_file_count"),
                resultSet.getLong("source_candle_row_count"),
                resultSet.getLong("aggregated_row_count"),
                resultSet.getLong("generated_feature_count"),
                resultSet.getLong("affected_feature_count"),
                resultSet.getLong("skipped_feature_count"),
                resultSet.getObject("last_updated_at", java.time.OffsetDateTime.class)
            ),
            targetMonth
        ).stream().filter(row -> row.taskCount() > 0).findFirst();
    }

    public Map<String, Long> findHistoricalRecoveryStatusCounts(LocalDate targetMonth) {
        Map<String, Long> result = new LinkedHashMap<>();
        List<StatusCountRow> rows = jdbcTemplate.query(
            "select status, count(*) as task_count from historical_month_recovery_task "
                + "where target_month = ? group by status order by status",
            (resultSet, rowNumber) -> new StatusCountRow(
                resultSet.getString("status"),
                resultSet.getLong("task_count")
            ),
            targetMonth
        );
        rows.forEach(row -> result.put(row.status(), row.count()));
        return result;
    }

    public HistoricalRecoveryTaskSlice findHistoricalRecoveryTasks(
        LocalDate targetMonth,
        String status,
        String marketType,
        String symbolQuery,
        int offset,
        int limit
    ) {
        List<String> conditions = new ArrayList<>(List.of("task.target_month = ?"));
        List<Object> arguments = new ArrayList<>(List.of(targetMonth));
        if (status != null) {
            conditions.add("task.status = ?");
            arguments.add(status);
        }
        if (marketType != null) {
            conditions.add("symbol.market_type = ?");
            arguments.add(marketType);
        }
        if (symbolQuery != null) {
            conditions.add("upper(symbol.symbol) like ?");
            arguments.add("%" + symbolQuery + "%");
        }
        String fromAndWhere = " from historical_month_recovery_task task "
            + "join market_symbol symbol on symbol.id = task.market_symbol_id where "
            + String.join(" and ", conditions);
        Long count = jdbcTemplate.queryForObject(
            "select count(*)" + fromAndWhere,
            Long.class,
            arguments.toArray()
        );
        List<Object> pageArguments = new ArrayList<>(arguments);
        pageArguments.add(limit);
        pageArguments.add(offset);
        List<HistoricalRecoveryTaskRow> items = jdbcTemplate.query(
            historicalRecoveryTaskSelect() + fromAndWhere + " order by symbol.market_type, symbol.symbol, task.id"
                + " limit ? offset ?",
            this::historicalRecoveryTaskRow,
            pageArguments.toArray()
        );
        return new HistoricalRecoveryTaskSlice(items, count == null ? 0 : count);
    }

    public Optional<HistoricalRecoveryTaskRow> findHistoricalRecoveryTask(long taskId) {
        return jdbcTemplate.query(
            historicalRecoveryTaskSelect()
                + " from historical_month_recovery_task task "
                + "join market_symbol symbol on symbol.id = task.market_symbol_id where task.id = ?",
            this::historicalRecoveryTaskRow,
            taskId
        ).stream().findFirst();
    }

    private QueryFilter filter(LocalDateTime startedAt, LocalDateTime endedAt, String jobName, String status) {
        List<String> conditions = new ArrayList<>();
        List<Object> arguments = new ArrayList<>();
        if (startedAt != null) {
            conditions.add("coalesce(execution.start_time, execution.create_time) >= ?");
            arguments.add(startedAt);
        }
        if (endedAt != null) {
            conditions.add("coalesce(execution.start_time, execution.create_time) < ?");
            arguments.add(endedAt);
        }
        if (jobName != null) {
            conditions.add("instance.job_name = ?");
            arguments.add(jobName);
        }
        if (status != null) {
            conditions.add("execution.status = ?");
            arguments.add(status);
        }
        return new QueryFilter(
            conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions),
            arguments
        );
    }

    private ExecutionRow executionRow(ResultSet resultSet, int rowNumber) throws SQLException {
        return new ExecutionRow(
            resultSet.getLong("job_execution_id"),
            resultSet.getString("job_name"),
            resultSet.getString("status"),
            resultSet.getObject("create_time", LocalDateTime.class),
            resultSet.getObject("start_time", LocalDateTime.class),
            resultSet.getObject("end_time", LocalDateTime.class),
            resultSet.getObject("last_updated", LocalDateTime.class),
            resultSet.getString("exit_code"),
            resultSet.getString("exit_message")
        );
    }

    private StepRow stepRow(ResultSet resultSet) throws SQLException {
        return new StepRow(
            resultSet.getLong("step_execution_id"),
            resultSet.getLong("job_execution_id"),
            resultSet.getString("step_name"),
            resultSet.getString("status"),
            resultSet.getObject("start_time", LocalDateTime.class),
            resultSet.getObject("end_time", LocalDateTime.class),
            resultSet.getObject("last_updated", LocalDateTime.class),
            resultSet.getLong("commit_count"),
            resultSet.getLong("rollback_count"),
            resultSet.getLong("read_count"),
            resultSet.getLong("write_count"),
            resultSet.getLong("filter_count"),
            resultSet.getLong("read_skip_count"),
            resultSet.getLong("write_skip_count"),
            resultSet.getLong("process_skip_count"),
            resultSet.getString("exit_code"),
            resultSet.getString("exit_message"),
            resultSet.getString("serialized_context") == null
                ? resultSet.getString("short_context")
                : resultSet.getString("serialized_context")
        );
    }

    private String historicalRecoveryTaskSelect() {
        return """
            select task.id,
                   task.target_month,
                   symbol.market_type,
                   symbol.symbol,
                   task.status,
                   task.expected_file_count,
                   task.available_file_count,
                   task.imported_file_count,
                   task.failed_file_count,
                   task.source_candle_row_count,
                   task.aggregated_row_count,
                   task.generated_feature_count,
                   task.affected_feature_count,
                   task.skipped_feature_count,
                   task.pipeline_attempt_count,
                   task.pipeline_lease_until,
                   task.ingestion_completed_at,
                   task.aggregation_completed_at,
                   task.feature_completed_at,
                   task.completed_at,
                   task.failed_at,
                   task.failure_stage,
                   task.error_message,
                   task.created_at,
                   task.updated_at
            """;
    }

    private HistoricalRecoveryTaskRow historicalRecoveryTaskRow(ResultSet resultSet, int rowNumber)
        throws SQLException {
        return new HistoricalRecoveryTaskRow(
            resultSet.getLong("id"),
            resultSet.getObject("target_month", LocalDate.class),
            resultSet.getString("market_type"),
            resultSet.getString("symbol"),
            resultSet.getString("status"),
            resultSet.getInt("expected_file_count"),
            resultSet.getInt("available_file_count"),
            resultSet.getInt("imported_file_count"),
            resultSet.getInt("failed_file_count"),
            resultSet.getLong("source_candle_row_count"),
            resultSet.getInt("aggregated_row_count"),
            resultSet.getLong("generated_feature_count"),
            resultSet.getLong("affected_feature_count"),
            resultSet.getLong("skipped_feature_count"),
            resultSet.getInt("pipeline_attempt_count"),
            resultSet.getObject("pipeline_lease_until", java.time.OffsetDateTime.class),
            resultSet.getObject("ingestion_completed_at", java.time.OffsetDateTime.class),
            resultSet.getObject("aggregation_completed_at", java.time.OffsetDateTime.class),
            resultSet.getObject("feature_completed_at", java.time.OffsetDateTime.class),
            resultSet.getObject("completed_at", java.time.OffsetDateTime.class),
            resultSet.getObject("failed_at", java.time.OffsetDateTime.class),
            resultSet.getString("failure_stage"),
            resultSet.getString("error_message"),
            resultSet.getObject("created_at", java.time.OffsetDateTime.class),
            resultSet.getObject("updated_at", java.time.OffsetDateTime.class)
        );
    }

    private String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    public record ExecutionSlice(List<ExecutionRow> items, long totalElements) {
    }

    public record ExecutionRow(
        long executionId,
        String jobName,
        String status,
        LocalDateTime createdAt,
        LocalDateTime startedAt,
        LocalDateTime completedAt,
        LocalDateTime lastUpdatedAt,
        String exitCode,
        String exitMessage
    ) {
    }

    public record StepRow(
        long stepExecutionId,
        long jobExecutionId,
        String stepName,
        String status,
        LocalDateTime startedAt,
        LocalDateTime completedAt,
        LocalDateTime lastUpdatedAt,
        long commitCount,
        long rollbackCount,
        long readCount,
        long writeCount,
        long filterCount,
        long readSkipCount,
        long writeSkipCount,
        long processSkipCount,
        String exitCode,
        String exitMessage,
        String serializedContext
    ) {
        long skipCount() {
            return readSkipCount + writeSkipCount + processSkipCount;
        }
    }

    public record HistoricalRecoveryRow(
        int taskCount,
        long expectedFileCount,
        long availableFileCount,
        long importedFileCount,
        long failedFileCount,
        long sourceCandleRowCount,
        long aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        java.time.OffsetDateTime lastUpdatedAt
    ) {
    }

    public record HistoricalRecoveryTaskSlice(List<HistoricalRecoveryTaskRow> items, long totalElements) {
    }

    public record HistoricalRecoveryTaskRow(
        long taskId,
        LocalDate targetMonth,
        String marketType,
        String symbol,
        String status,
        int expectedFileCount,
        int availableFileCount,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount,
        int aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        int pipelineAttemptCount,
        java.time.OffsetDateTime pipelineLeaseUntil,
        java.time.OffsetDateTime ingestionCompletedAt,
        java.time.OffsetDateTime aggregationCompletedAt,
        java.time.OffsetDateTime featureCompletedAt,
        java.time.OffsetDateTime completedAt,
        java.time.OffsetDateTime failedAt,
        String failureStage,
        String errorMessage,
        java.time.OffsetDateTime createdAt,
        java.time.OffsetDateTime updatedAt
    ) {
    }

    private record QueryFilter(String whereClause, List<Object> arguments) {
    }

    private record ParameterRow(long executionId, String name, String value) {
    }

    private record StatusCountRow(String status, long count) {
    }
}
