package wcwdfu.weasel.admin.batch.service

import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.Optional

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.SQLException
import java.time.LocalDateTime
import java.util.*

@Repository
class SpringBatchExecutionQueryRepository(private val jdbcTemplate: JdbcTemplate) {
    fun findExecutions(
        startedAt: LocalDateTime?,
        endedAt: LocalDateTime?,
        jobName: String?,
        status: String?,
        offset: Int,
        limit: Int
    ): ExecutionSlice {
        val filter = filter(startedAt, endedAt, jobName, status)
        val count = jdbcTemplate.queryForObject<Long>(
            ("select count(*) from batch_job_execution execution "
                    + "join batch_job_instance instance on instance.job_instance_id = execution.job_instance_id "
                    + filter.whereClause),
            Long::class.java,
            *filter.arguments!!.toTypedArray()
        )
        val arguments: MutableList<Any?> = ArrayList<Any?>(filter.arguments)
        arguments.add(limit)
        arguments.add(offset)
        val items = jdbcTemplate.query<ExecutionRow>(
            (EXECUTION_SELECT + filter.whereClause
                    + " order by coalesce(execution.start_time, execution.create_time) desc, execution.job_execution_id desc"
                    + " limit ? offset ?"),
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> this.executionRow(resultSet!!, rowNumber) },
            *arguments.toTypedArray()
        )
        return ExecutionSlice(items, if (count == null) 0 else count)
    }

    fun findActiveExecutions(): MutableList<ExecutionRow> {
        return jdbcTemplate.query<ExecutionRow>(
            (EXECUTION_SELECT
                    + " where execution.status in ('STARTING', 'STARTED', 'STOPPING')"
                    + " order by coalesce(execution.start_time, execution.create_time) desc, execution.job_execution_id desc"),
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> this.executionRow(resultSet!!, rowNumber) }
        )
    }

    fun findExecution(executionId: Long): Optional<ExecutionRow> {
        return jdbcTemplate.query<ExecutionRow>(
            EXECUTION_SELECT + " where execution.job_execution_id = ?",
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> this.executionRow(resultSet!!, rowNumber) },
            executionId
        ).stream().findFirst()
    }

    fun findParameters(executionIds: MutableCollection<Long>): Map<Long, Map<String, String?>> {
        if (executionIds.isEmpty()) return emptyMap()
        val placeholders = placeholders(executionIds.size)
        val result: MutableMap<Long, MutableMap<String, String?>> =
            LinkedHashMap<Long, MutableMap<String, String?>>()
        val rows: MutableList<ParameterRow> = jdbcTemplate.query<ParameterRow>(
            ("select job_execution_id, parameter_name, parameter_value "
                    + "from batch_job_execution_params where job_execution_id in (" + placeholders + ") "
                    + "order by job_execution_id, parameter_name"),
            RowMapper { resultSet: ResultSet?, rowNumber: Int ->
                ParameterRow(
                    resultSet!!.getLong("job_execution_id"),
                    resultSet.getString("parameter_name"),
                    resultSet.getString("parameter_value")
                )
            },
            *executionIds.toTypedArray()
        )
        rows.forEach({ row: ParameterRow ->
            result
                .computeIfAbsent(row.executionId) { ignored: Long -> LinkedHashMap<String, String?>() }
                .put(row.name!!, row.value)
        })
        return result
    }

    fun findSteps(executionIds: MutableCollection<Long>): MutableMap<Long, MutableList<StepRow>> {
        if (executionIds.isEmpty()) return java.util.Map.of<Long?, MutableList<StepRow>?>()
        val placeholders = placeholders(executionIds.size)
        val result: MutableMap<Long, MutableList<StepRow>> = LinkedHashMap<Long, MutableList<StepRow>>()
        jdbcTemplate.query(
            """select step.step_execution_id,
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
 where step.job_execution_id in (""" + placeholders + ") order by step.job_execution_id, step.step_execution_id",
            RowCallbackHandler { resultSet: ResultSet ->
                val row = stepRow(resultSet)
                result.computeIfAbsent(row.jobExecutionId) { ignored: Long -> java.util.ArrayList<StepRow>() }
                    .add(row)
            },
            *executionIds.toTypedArray()
        )
        return result
    }

    private fun filter(
        startedAt: LocalDateTime?,
        endedAt: LocalDateTime?,
        jobName: String?,
        status: String?
    ): QueryFilter {
        val conditions: MutableList<String> = ArrayList<String>()
        val arguments: MutableList<Any?> = ArrayList<Any?>()
        if (startedAt != null) {
            conditions.add("coalesce(execution.start_time, execution.create_time) >= ?")
            arguments.add(startedAt)
        }
        if (endedAt != null) {
            conditions.add("coalesce(execution.start_time, execution.create_time) < ?")
            arguments.add(endedAt)
        }
        if (jobName != null) {
            conditions.add("instance.job_name = ?")
            arguments.add(jobName)
        }
        if (status != null) {
            conditions.add("execution.status = ?")
            arguments.add(status)
        }
        return QueryFilter(
            if (conditions.isEmpty()) "" else " where " + java.lang.String.join(" and ", conditions),
            arguments
        )
    }

    @kotlin.Throws(SQLException::class)
    private fun executionRow(resultSet: ResultSet, rowNumber: Int): ExecutionRow {
        return ExecutionRow(
            resultSet.getLong("job_execution_id"),
            resultSet.getString("job_name"),
            resultSet.getString("status"),
            resultSet.getObject<LocalDateTime?>("create_time", LocalDateTime::class.java),
            resultSet.getObject<LocalDateTime?>("start_time", LocalDateTime::class.java),
            resultSet.getObject<LocalDateTime?>("end_time", LocalDateTime::class.java),
            resultSet.getObject<LocalDateTime?>("last_updated", LocalDateTime::class.java),
            resultSet.getString("exit_code"),
            resultSet.getString("exit_message")
        )
    }

    @kotlin.Throws(SQLException::class)
    private fun stepRow(resultSet: ResultSet): StepRow {
        return StepRow(
            resultSet.getLong("step_execution_id"),
            resultSet.getLong("job_execution_id"),
            resultSet.getString("step_name"),
            resultSet.getString("status"),
            resultSet.getObject<LocalDateTime?>("start_time", LocalDateTime::class.java),
            resultSet.getObject<LocalDateTime?>("end_time", LocalDateTime::class.java),
            resultSet.getObject<LocalDateTime?>("last_updated", LocalDateTime::class.java),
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
            if (resultSet.getString("serialized_context") == null)
                resultSet.getString("short_context")
            else
                resultSet.getString("serialized_context")
        )
    }

    private fun placeholders(count: Int): kotlin.String {
        return java.lang.String.join(",", Collections.nCopies<kotlin.String?>(count, "?"))
    }

    @kotlin.jvm.JvmRecord
    data class ExecutionSlice(val items: MutableList<ExecutionRow>?, val totalElements: Long)

    @kotlin.jvm.JvmRecord
    data class ExecutionRow(
        val executionId: Long,
        val jobName: kotlin.String?,
        val status: kotlin.String?,
        val createdAt: LocalDateTime?,
        val startedAt: LocalDateTime?,
        val completedAt: LocalDateTime?,
        val lastUpdatedAt: LocalDateTime?,
        val exitCode: kotlin.String?,
        val exitMessage: kotlin.String?
    )

    @kotlin.jvm.JvmRecord
    data class StepRow(
        val stepExecutionId: Long,
        val jobExecutionId: Long,
        val stepName: kotlin.String?,
        val status: kotlin.String?,
        val startedAt: LocalDateTime?,
        val completedAt: LocalDateTime?,
        val lastUpdatedAt: LocalDateTime?,
        val commitCount: Long,
        val rollbackCount: Long,
        val readCount: Long,
        val writeCount: Long,
        val filterCount: Long,
        val readSkipCount: Long,
        val writeSkipCount: Long,
        val processSkipCount: Long,
        val exitCode: kotlin.String?,
        val exitMessage: kotlin.String?,
        val serializedContext: kotlin.String?
    ) {
        fun skipCount(): Long { return readSkipCount + writeSkipCount + processSkipCount }
    }

    @kotlin.jvm.JvmRecord
    private data class QueryFilter(val whereClause: kotlin.String?, val arguments: MutableList<Any?>?)

    @kotlin.jvm.JvmRecord
    private data class ParameterRow(val executionId: Long, val name: kotlin.String?, val value: kotlin.String?)
    companion object {
        private val EXECUTION_SELECT: kotlin.String = """select execution.job_execution_id,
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
    on instance.job_instance_id = execution.job_instance_id"""
    }
}
