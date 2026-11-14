package wcwdfu.weasel.admin.batch.service

import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.Optional

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.SQLException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.*

@Repository
class HistoricalRecoveryAdminQueryRepository(private val jdbcTemplate: JdbcTemplate) {
    fun findSnapshot(targetMonth: LocalDate?): Optional<HistoricalRecoveryRow> {
        return jdbcTemplate.query<HistoricalRecoveryRow>(
            """select count(*) as task_count,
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
 where target_month = ?""",
            RowMapper { resultSet: ResultSet?, rowNumber: Int ->
                HistoricalRecoveryRow(
                    resultSet!!.getInt("task_count"),
                    resultSet.getLong("expected_file_count"),
                    resultSet.getLong("available_file_count"),
                    resultSet.getLong("imported_file_count"),
                    resultSet.getLong("failed_file_count"),
                    resultSet.getLong("source_candle_row_count"),
                    resultSet.getLong("aggregated_row_count"),
                    resultSet.getLong("generated_feature_count"),
                    resultSet.getLong("affected_feature_count"),
                    resultSet.getLong("skipped_feature_count"),
                    resultSet.getObject<OffsetDateTime?>("last_updated_at", OffsetDateTime::class.java)
                )
            },
            targetMonth
        ).stream().filter { row: HistoricalRecoveryRow -> row.taskCount > 0 }.findFirst()
    }

    fun findStatusCounts(targetMonth: LocalDate?): MutableMap<String, Long> {
        val result: MutableMap<String, Long> = LinkedHashMap<String, Long>()
        val rows: MutableList<StatusCountRow> = jdbcTemplate.query<StatusCountRow>(
            "select status, count(*) as task_count from historical_month_recovery_task "
                    + "where target_month = ? group by status order by status",
            RowMapper { resultSet: ResultSet?, rowNumber: Int ->
                StatusCountRow(
                    resultSet!!.getString("status"),
                    resultSet.getLong("task_count")
                )
            },
            targetMonth
        )
        rows.forEach({ row: StatusCountRow -> result.put(row.status!!, row.count) })
        return result
    }

    fun findTasks(
        targetMonth: LocalDate,
        status: String?,
        marketType: String?,
        symbolQuery: String?,
        offset: Int,
        limit: Int
    ): HistoricalRecoveryTaskSlice {
        val conditions: MutableList<String> = ArrayList<String>(mutableListOf<String>("task.target_month = ?"))
        val arguments: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<LocalDate>(targetMonth))
        if (status != null) {
            conditions.add("task.status = ?")
            arguments.add(status)
        }
        if (marketType != null) {
            conditions.add("symbol.market_type = ?")
            arguments.add(marketType)
        }
        if (symbolQuery != null) {
            conditions.add("upper(symbol.symbol) like ?")
            arguments.add("%" + symbolQuery + "%")
        }
        val fromAndWhere = (" from historical_month_recovery_task task "
                + "join market_symbol symbol on symbol.id = task.market_symbol_id where "
                + java.lang.String.join(" and ", conditions))
        val count = jdbcTemplate.queryForObject<Long>(
            "select count(*)" + fromAndWhere,
            Long::class.java,
            *arguments.toTypedArray()
        )
        val pageArguments: MutableList<Any?> = ArrayList<Any?>(arguments)
        pageArguments.add(limit)
        pageArguments.add(offset)
        val items = jdbcTemplate.query<HistoricalRecoveryTaskRow>(
            taskSelect() + fromAndWhere + " order by symbol.market_type, symbol.symbol, task.id limit ? offset ?",
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> this.taskRow(resultSet!!, rowNumber) },
            *pageArguments.toTypedArray()
        )
        return HistoricalRecoveryTaskSlice(items, if (count == null) 0 else count)
    }

    fun findTask(taskId: Long): Optional<HistoricalRecoveryTaskRow> {
        return jdbcTemplate.query<HistoricalRecoveryTaskRow>(
            (taskSelect()
                    + " from historical_month_recovery_task task "
                    + "join market_symbol symbol on symbol.id = task.market_symbol_id where task.id = ?"),
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> this.taskRow(resultSet!!, rowNumber) },
            taskId
        ).stream().findFirst()
    }

    private fun taskSelect(): kotlin.String {
        return """select task.id,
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
       task.updated_at"""
    }

    @kotlin.Throws(SQLException::class)
    private fun taskRow(resultSet: ResultSet, rowNumber: Int): HistoricalRecoveryTaskRow {
        return HistoricalRecoveryTaskRow(
            resultSet.getLong("id"),
            resultSet.getObject<LocalDate?>("target_month", LocalDate::class.java),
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
            resultSet.getObject<OffsetDateTime?>("pipeline_lease_until", OffsetDateTime::class.java),
            resultSet.getObject<OffsetDateTime?>("ingestion_completed_at", OffsetDateTime::class.java),
            resultSet.getObject<OffsetDateTime?>("aggregation_completed_at", OffsetDateTime::class.java),
            resultSet.getObject<OffsetDateTime?>("feature_completed_at", OffsetDateTime::class.java),
            resultSet.getObject<OffsetDateTime?>("completed_at", OffsetDateTime::class.java),
            resultSet.getObject<OffsetDateTime?>("failed_at", OffsetDateTime::class.java),
            resultSet.getString("failure_stage"),
            resultSet.getString("error_message"),
            resultSet.getObject<OffsetDateTime?>("created_at", OffsetDateTime::class.java),
            resultSet.getObject<OffsetDateTime?>("updated_at", OffsetDateTime::class.java)
        )
    }

    @kotlin.jvm.JvmRecord
    data class HistoricalRecoveryRow(
        val taskCount: Int,
        val expectedFileCount: Long,
        val availableFileCount: Long,
        val importedFileCount: Long,
        val failedFileCount: Long,
        val sourceCandleRowCount: Long,
        val aggregatedRowCount: Long,
        val generatedFeatureCount: Long,
        val affectedFeatureCount: Long,
        val skippedFeatureCount: Long,
        val lastUpdatedAt: OffsetDateTime?
    )

    @kotlin.jvm.JvmRecord
    data class HistoricalRecoveryTaskSlice(val items: MutableList<HistoricalRecoveryTaskRow>?, val totalElements: Long)

    @kotlin.jvm.JvmRecord
    data class HistoricalRecoveryTaskRow(
        val taskId: Long,
        val targetMonth: LocalDate?,
        val marketType: kotlin.String?,
        val symbol: kotlin.String?,
        val status: kotlin.String?,
        val expectedFileCount: Int,
        val availableFileCount: Int,
        val importedFileCount: Int,
        val failedFileCount: Int,
        val sourceCandleRowCount: Long,
        val aggregatedRowCount: Int,
        val generatedFeatureCount: Long,
        val affectedFeatureCount: Long,
        val skippedFeatureCount: Long,
        val pipelineAttemptCount: Int,
        val pipelineLeaseUntil: OffsetDateTime?,
        val ingestionCompletedAt: OffsetDateTime?,
        val aggregationCompletedAt: OffsetDateTime?,
        val featureCompletedAt: OffsetDateTime?,
        val completedAt: OffsetDateTime?,
        val failedAt: OffsetDateTime?,
        val failureStage: kotlin.String?,
        val errorMessage: kotlin.String?,
        val createdAt: OffsetDateTime?,
        val updatedAt: OffsetDateTime?
    )

    @kotlin.jvm.JvmRecord
    private data class StatusCountRow(val status: kotlin.String?, val count: Long)
}
