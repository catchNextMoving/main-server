package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DailyMarketDataPipelineMigrationTest {

    @Test
    void migrationCreatesFinalDateAndSymbolPipelineSchemaDirectly() throws IOException {
        String sql = migration("/db/migration/V19__create_daily_market_data_pipeline.sql");

        assertThat(sql)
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
            .contains("idx_daily_market_data_symbol_run_status");
    }

    @Test
    void retryMigrationAddsTerminalPipelineFailureStateAndNewSourceThresholds() throws IOException {
        String sql = migration("/db/migration/V21__add_daily_pipeline_retry_exhaustion.sql");

        assertThat(sql)
            .contains("'RETRY_EXHAUSTED'")
            .contains("consecutive_pipeline_failure_count integer not null default 0")
            .contains("retry_exhausted_at timestamptz")
            .contains("between 0 and 3")
            .contains("source_delay_warning_attempts = 3")
            .contains("source_stale_attempts = 6")
            .contains("where status in ('PREPARING', 'WAITING_SOURCE', 'SOURCE_NOT_READY')");
    }

    @Test
    void hardeningMigrationPersistsRunPolicyAndAddsAdminLifecycleIndexes() throws IOException {
        String sql = migration("/db/migration/V22__harden_daily_batch_admin_and_retry_policy.sql");

        assertThat(sql)
            .contains("pipeline_failure_limit integer not null default 3")
            .contains("check (pipeline_failure_limit > 0)")
            .contains("check (consecutive_pipeline_failure_count >= 0)")
            .contains("idx_market_symbol_admin_lifecycle_scope")
            .contains("idx_market_symbol_admin_lifecycle_current")
            .contains("idx_market_symbol_status_history_admin_lifecycle");
    }

    @Test
    void sourceCheckErrorMigrationSeparatesTransportErrorsFromConfirmedMissingFiles() throws IOException {
        String sql = migration("/db/migration/V23__separate_daily_source_check_errors.sql");

        assertThat(sql)
            .contains("check_error_file_count integer not null default 0")
            .contains("check_error_message text")
            .contains("ready_file_count + missing_file_count + check_error_file_count = expected_file_count")
            .contains("'CHECK_ERROR'");
    }

    @Test
    void batchExecutionMigrationStoresWholeJobTimingAndTargetRuns() throws IOException {
        String sql = migration("/db/migration/V25__add_daily_batch_execution_history.sql");

        assertThat(sql)
            .contains("create table daily_market_data_batch_execution")
            .contains("spring_batch_execution_id bigint not null")
            .contains("started_at timestamptz not null")
            .contains("completed_at timestamptz")
            .contains("duration_ms bigint")
            .contains("create table daily_market_data_batch_execution_target")
            .contains("daily_run_id bigint");
    }

    @Test
    void sourceCandleCountMigrationAddsDateAndSymbolTotals() throws IOException {
        String sql = migration("/db/migration/V26__add_daily_source_candle_row_counts.sql");

        assertThat(sql)
            .contains("alter table daily_market_data_run")
            .contains("alter table daily_market_data_symbol_run")
            .contains("source_candle_row_count bigint not null default 0")
            .contains("check (source_candle_row_count >= 0)");
    }

    @Test
    void sourceCandleCountBackfillUsesImportedFilesAndUpdatesDateTotals() throws IOException {
        String sql = migration("/db/migration/V27__backfill_daily_source_candle_row_counts.sql");

        assertThat(sql)
            .contains("sum(data_file.imported_row_count)::bigint")
            .contains("where data_file.status = 'IMPORTED'")
            .contains("sum(symbol_run.source_candle_row_count)::bigint");
    }

    @Test
    void targetTimingMigrationKeepsPastRowsNullable() throws IOException {
        String sql = migration("/db/migration/V28__add_daily_target_execution_timing.sql");

        assertThat(sql)
            .contains("target_started_at timestamptz")
            .contains("target_completed_at timestamptz")
            .contains("target_duration_ms bigint")
            .contains("target_started_at is null and target_completed_at is null and target_duration_ms is null")
            .doesNotContain("add column target_started_at timestamptz not null")
            .doesNotContain("add column target_completed_at timestamptz not null")
            .doesNotContain("add column target_duration_ms bigint not null");
    }

    @Test
    void executionContractMigrationStoresPlanSnapshotProgressAndTargetTiming() throws IOException {
        String sql = migration("/db/migration/V29__expand_daily_batch_execution_contract.sql");

        assertThat(sql)
            .contains("current_stage varchar(40)")
            .contains("current_target_day date")
            .contains("planned_target_count integer not null default 0")
            .contains("completed_target_count integer not null default 0")
            .contains("selection_reason varchar(20) not null default 'BACKLOG'")
            .contains("status varchar(40) not null default 'PLANNED'")
            .contains("started_at timestamptz")
            .contains("completed_at timestamptz")
            .contains("duration_ms bigint")
            .contains("'REQUESTED', 'BACKLOG'");
    }

    @Test
    void currentLifecycleMigrationIndexesCurrentStateAndLatestDelistedObservation() throws IOException {
        String sql = migration("/db/migration/V30__index_current_symbol_lifecycle.sql");

        assertThat(sql)
            .contains("idx_market_symbol_admin_lifecycle_current_state")
            .contains("asset_class")
            .contains("status")
            .contains("missing_observation_count")
            .contains("idx_market_symbol_status_history_current_delisted")
            .contains("where status = 'DELISTED'");
    }

    @Test
    void lifecycleEventMigrationStoresRunAndTargetDayExplicitly() throws IOException {
        String sql = migration("/db/migration/V31__add_daily_symbol_lifecycle_events.sql");

        assertThat(sql)
            .contains("create table daily_market_symbol_lifecycle_event")
            .contains("target_day date not null")
            .contains("daily_run_id bigint not null")
            .contains("market_symbol_id bigint not null")
            .contains("occurred_at timestamptz not null")
            .contains("foreign key (daily_run_id) references daily_market_data_run(id)")
            .contains("'NEW', 'UNSUPPORTED_COMPLETED'")
            .contains("idx_daily_market_symbol_lifecycle_event_target");
    }

    @Test
    void adminHardeningMigrationUsesExecutionSnapshotAsTheTimingSourceOfTruth() throws IOException {
        String sql = migration("/db/migration/V32__harden_daily_batch_admin_model.sql");

        assertThat(sql)
            .contains("heartbeat_at timestamptz")
            .contains("lease_until timestamptz")
            .contains("current_stage = 'PROCESSING_TARGET'")
            .contains("drop column target_started_at")
            .contains("drop column target_completed_at")
            .contains("drop column target_duration_ms")
            .contains("ck_daily_market_symbol_lifecycle_event_reason")
            .contains("idx_daily_market_symbol_lifecycle_event_target_occurred")
            .contains("idx_daily_market_symbol_lifecycle_event_target_type_occurred")
            .contains("idx_daily_market_data_batch_execution_active_lease")
            .contains("drop index idx_market_symbol_admin_lifecycle_scope")
            .contains("drop index idx_market_symbol_status_history_admin_lifecycle");
    }

    @Test
    void executionSnapshotIntegrityMigrationLinksRunsByIdAndTargetDay() throws IOException {
        String sql = migration(
            "/db/migration/V33__enforce_daily_batch_execution_snapshot_integrity.sql"
        );

        assertThat(sql)
            .contains("ck_daily_market_data_batch_execution_terminal_timing")
            .contains("drop constraint fk_daily_market_data_batch_execution_target_run")
            .contains("foreign key (daily_run_id, target_day)")
            .contains("references daily_market_data_run(id, target_day)")
            .contains("ck_daily_market_data_batch_execution_target_timing");
    }

    @Test
    void executionPlanMigrationDistinguishesUnplannedFromAnEmptyPlan() throws IOException {
        String sql = migration("/db/migration/V34__persist_daily_batch_target_plan_completion.sql");

        assertThat(sql)
            .contains("targets_planned_at timestamptz")
            .contains("set targets_planned_at = started_at")
            .contains("targets_planned_at is null or targets_planned_at >= started_at");
    }

    @Test
    void globalLifecycleEventMigrationIndexesLatestAndTypedLists() throws IOException {
        String sql = migration(
            "/db/migration/V35__index_global_daily_symbol_lifecycle_events.sql"
        );

        assertThat(sql)
            .contains("idx_daily_market_symbol_lifecycle_event_occurred")
            .contains("on daily_market_symbol_lifecycle_event (occurred_at desc, id desc)")
            .contains("idx_daily_market_symbol_lifecycle_event_type_occurred")
            .contains("event_type, occurred_at desc, id desc");
    }

    @Test
    void legacyDateRunPipelineMigrationKeepsStageOwnershipOnSymbolRunsOnly() throws IOException {
        String sql = migration("/db/migration/V36__remove_legacy_daily_run_pipeline_state.sql");

        assertThat(sql)
            .contains("alter table daily_market_data_run")
            .contains("drop column pipeline_execution_token")
            .contains("drop column pipeline_lease_until")
            .contains("drop column pipeline_attempt_count")
            .contains("drop column ingestion_started_at")
            .contains("drop column aggregation_started_at")
            .contains("drop column feature_started_at")
            .doesNotContain("alter table daily_market_data_symbol_run");
    }

    private String migration(String path) throws IOException {
        try (var input = getClass().getResourceAsStream(path)) {
            assertThat(input).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
