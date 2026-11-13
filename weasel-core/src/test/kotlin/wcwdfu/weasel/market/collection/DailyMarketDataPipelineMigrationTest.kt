package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class DailyMarketDataPipelineMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationCreatesFinalDateAndSymbolPipelineSchemaDirectly() {
        val sql = migration("/db/migration/V19__create_daily_market_data_pipeline.sql")

        Assertions.assertThat(sql)
            .contains("create table daily_market_data_run")
            .contains("source_delay_warning_attempts integer not null")
            .contains("source_stale_attempts integer not null default 18")
            .contains("source_publication_started_at timestamptz")
            .contains("next_source_check_at timestamptz")
            .contains("'SOURCE_NOT_READY'")
            .contains("'STALE'")
            .contains("create table daily_market_data_symbol_run")
            .contains("unique (daily_run_id, market_symbol_id)")
            .contains("pipeline_execution_token varchar(36)")
            .contains("pipeline_lease_until timestamptz")
            .contains("ingestion_completed_at timestamptz")
            .contains("aggregation_completed_at timestamptz")
            .contains("feature_completed_at timestamptz")
            .contains("create table daily_market_data_expected_file")
            .contains("symbol_run_id bigint not null")
            .contains("market_data_file_id bigint")
            .contains("references market_data_file(id)")
            .contains("'MISSING_CHECKSUM'")
            .contains("idx_daily_market_data_symbol_run_status")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun retryMigrationAddsTerminalPipelineFailureStateAndNewSourceThresholds() {
        val sql = migration("/db/migration/V21__add_daily_pipeline_retry_exhaustion.sql")

        Assertions.assertThat(sql)
            .contains("'RETRY_EXHAUSTED'")
            .contains("consecutive_pipeline_failure_count integer not null default 0")
            .contains("retry_exhausted_at timestamptz")
            .contains("between 0 and 3")
            .contains("source_delay_warning_attempts = 3")
            .contains("source_stale_attempts = 6")
            .contains("where status in ('PREPARING', 'WAITING_SOURCE', 'SOURCE_NOT_READY')")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun hardeningMigrationPersistsRunPolicyAndAddsAdminLifecycleIndexes() {
        val sql = migration("/db/migration/V22__harden_daily_batch_admin_and_retry_policy.sql")

        Assertions.assertThat(sql)
            .contains("pipeline_failure_limit integer not null default 3")
            .contains("check (pipeline_failure_limit > 0)")
            .contains("check (consecutive_pipeline_failure_count >= 0)")
            .contains("idx_market_symbol_admin_lifecycle_scope")
            .contains("idx_market_symbol_admin_lifecycle_current")
            .contains("idx_market_symbol_status_history_admin_lifecycle")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun observabilityMigrationAddsFinalSourceQualityAndRowCountSchema() {
        val sql = migration("/db/migration/V23__harden_daily_market_data_observability.sql")

        Assertions.assertThat(sql)
            .contains("check_error_file_count integer not null default 0")
            .contains("source_candle_row_count bigint not null default 0")
            .contains("check_error_message text")
            .contains("ready_file_count + missing_file_count + check_error_file_count = expected_file_count")
            .contains("'CHECK_ERROR'")
            .contains("deduplicated_row_count integer not null default 0")
            .contains("ingestion_warning_message text")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun sourceCandleBackfillUsesImportedFilesAndUpdatesDateTotals() {
        val sql = migration("/db/migration/V24__backfill_daily_source_candle_counts.sql")

        Assertions.assertThat(sql)
            .contains("sum(data_file.imported_row_count)::bigint")
            .contains("where data_file.status = 'IMPORTED'")
            .contains("sum(symbol_run.source_candle_row_count)::bigint")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun executionAuditMigrationCreatesFinalSnapshotModelWithoutTransientRunTiming() {
        val sql = migration("/db/migration/V25__create_daily_batch_execution_audit.sql")

        Assertions.assertThat(sql)
            .contains("create table daily_market_data_batch_execution")
            .contains("spring_batch_execution_id bigint not null")
            .contains("current_stage varchar(40)")
            .contains("current_target_day date")
            .contains("planned_target_count integer not null default 0")
            .contains("completed_target_count integer not null default 0")
            .contains("heartbeat_at timestamptz not null")
            .contains("lease_until timestamptz not null")
            .contains("targets_planned_at timestamptz")
            .contains("create table daily_market_data_batch_execution_target")
            .contains("selection_reason varchar(20) not null default 'BACKLOG'")
            .contains("status varchar(40) not null default 'PLANNED'")
            .contains("foreign key (daily_run_id, target_day)")
            .contains("references daily_market_data_run(id, target_day)")
            .contains("ck_daily_market_data_batch_execution_terminal_timing")
            .contains("ck_daily_market_data_batch_execution_target_timing")
            .contains("idx_daily_market_data_batch_execution_active_lease")
            .contains("drop column pipeline_execution_token")
            .contains("drop column feature_completed_at")
            .doesNotContain("target_started_at")
            .doesNotContain("target_completed_at")
            .doesNotContain("target_duration_ms")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun lifecycleMigrationCreatesFinalEventsAndQueryIndexesDirectly() {
        val sql = migration("/db/migration/V26__create_daily_symbol_lifecycle_observability.sql")

        Assertions.assertThat(sql)
            .contains("idx_market_symbol_admin_lifecycle_current_state")
            .contains("idx_market_symbol_status_history_current_delisted")
            .contains("where status = 'DELISTED'")
            .contains("create table daily_market_symbol_lifecycle_event")
            .contains("target_day date not null")
            .contains("foreign key (daily_run_id, target_day)")
            .contains("'NEW', 'UNSUPPORTED_COMPLETED'")
            .contains("ck_daily_market_symbol_lifecycle_event_reason")
            .contains("idx_daily_market_symbol_lifecycle_event_target_occurred")
            .contains("idx_daily_market_symbol_lifecycle_event_target_type_occurred")
            .contains("idx_daily_market_symbol_lifecycle_event_occurred")
            .contains("idx_daily_market_symbol_lifecycle_event_type_occurred")
            .contains("drop index idx_market_symbol_admin_lifecycle_scope")
            .contains("drop index idx_market_symbol_status_history_admin_lifecycle")
    }

    @kotlin.Throws(IOException::class)
    private fun migration(path: String): String {
        javaClass.getResourceAsStream(path).use { input ->
            Assertions.assertThat(input).isNotNull()
            return String(input.readAllBytes(), StandardCharsets.UTF_8)
        }
    }
}
