package wcwdfu.weasel.admin.batch.service;

import java.sql.ResultSet;
import java.sql.SQLException;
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
public class SpringBatchExecutionQueryRepository {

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

    public SpringBatchExecutionQueryRepository(JdbcTemplate jdbcTemplate) {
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

    private record QueryFilter(String whereClause, List<Object> arguments) {
    }

    private record ParameterRow(long executionId, String name, String value) {
    }
}
