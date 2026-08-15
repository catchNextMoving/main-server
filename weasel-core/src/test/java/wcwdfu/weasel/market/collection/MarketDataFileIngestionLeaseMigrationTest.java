package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MarketDataFileIngestionLeaseMigrationTest {

    @Test
    void migrationAddsResumableIngestionLeaseState() throws IOException {
        String sql = migration("/db/migration/V18__add_market_data_file_ingestion_lease.sql");

        assertThat(sql)
            .contains("add column claimed_at timestamptz")
            .contains("add column lease_until timestamptz")
            .contains("add column next_attempt_at timestamptz")
            .contains("add column attempt_count integer not null default 0")
            .contains("add column version bigint not null default 0")
            .contains("create index idx_market_data_file_ingestion_queue");
    }

    private String migration(String path) throws IOException {
        try (var input = getClass().getResourceAsStream(path)) {
            assertThat(input).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
