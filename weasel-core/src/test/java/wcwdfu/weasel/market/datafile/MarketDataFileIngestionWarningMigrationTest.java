package wcwdfu.weasel.market.datafile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MarketDataFileIngestionWarningMigrationTest {

    @Test
    void migrationShouldAddStructuredDeduplicationWarningFields() throws IOException {
        String sql;
        try (var input = getClass().getResourceAsStream(
            "/db/migration/V24__record_market_data_file_ingestion_warnings.sql"
        )) {
            if (input == null) throw new IllegalStateException("Migration resource was not found.");
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(sql)
            .contains("deduplicated_row_count integer not null default 0")
            .contains("ingestion_warning_message text")
            .contains("ck_market_data_file_deduplicated_row_count")
            .contains("ck_market_data_file_ingestion_warning");
    }
}
