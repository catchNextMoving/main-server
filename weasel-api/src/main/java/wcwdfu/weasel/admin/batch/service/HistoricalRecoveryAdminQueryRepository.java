package wcwdfu.weasel.admin.batch.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class HistoricalRecoveryAdminQueryRepository {

    private final JdbcTemplate jdbcTemplate;

    public HistoricalRecoveryAdminQueryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<HistoricalRecoveryRow> findSnapshot(LocalDate targetMonth) {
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
                resultSet.getObject("last_updated_at", OffsetDateTime.class)
            ),
            targetMonth
        ).stream().filter(row -> row.taskCount() > 0).findFirst();
    }

    public Map<String, Long> findStatusCounts(LocalDate targetMonth) {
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

    public HistoricalRecoveryTaskSlice findTasks(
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
            taskSelect() + fromAndWhere + " order by symbol.market_type, symbol.symbol, task.id limit ? offset ?",
            this::taskRow,
            pageArguments.toArray()
        );
        return new HistoricalRecoveryTaskSlice(items, count == null ? 0 : count);
    }

    public Optional<HistoricalRecoveryTaskRow> findTask(long taskId) {
        return jdbcTemplate.query(
            taskSelect()
                + " from historical_month_recovery_task task "
                + "join market_symbol symbol on symbol.id = task.market_symbol_id where task.id = ?",
            this::taskRow,
            taskId
        ).stream().findFirst();
    }

    private String taskSelect() {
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

    private HistoricalRecoveryTaskRow taskRow(ResultSet resultSet, int rowNumber) throws SQLException {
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
            resultSet.getObject("pipeline_lease_until", OffsetDateTime.class),
            resultSet.getObject("ingestion_completed_at", OffsetDateTime.class),
            resultSet.getObject("aggregation_completed_at", OffsetDateTime.class),
            resultSet.getObject("feature_completed_at", OffsetDateTime.class),
            resultSet.getObject("completed_at", OffsetDateTime.class),
            resultSet.getObject("failed_at", OffsetDateTime.class),
            resultSet.getString("failure_stage"),
            resultSet.getString("error_message"),
            resultSet.getObject("created_at", OffsetDateTime.class),
            resultSet.getObject("updated_at", OffsetDateTime.class)
        );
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
        OffsetDateTime lastUpdatedAt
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
        OffsetDateTime pipelineLeaseUntil,
        OffsetDateTime ingestionCompletedAt,
        OffsetDateTime aggregationCompletedAt,
        OffsetDateTime featureCompletedAt,
        OffsetDateTime completedAt,
        OffsetDateTime failedAt,
        String failureStage,
        String errorMessage,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {
    }

    private record StatusCountRow(String status, long count) {
    }
}
