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

    private String migration(String path) throws IOException {
        try (var input = getClass().getResourceAsStream(path)) {
            assertThat(input).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
