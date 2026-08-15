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

    private String migration(String path) throws IOException {
        try (var input = getClass().getResourceAsStream(path)) {
            assertThat(input).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
