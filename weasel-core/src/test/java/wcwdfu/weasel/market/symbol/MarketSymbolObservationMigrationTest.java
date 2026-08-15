package wcwdfu.weasel.market.symbol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MarketSymbolObservationMigrationTest {

    @Test
    void migrationAddsObservationMetadataAndStatusHistory() throws IOException {
        String sql;
        try (var input = getClass().getResourceAsStream(
            "/db/migration/V17__create_market_symbol_observation_catalog.sql"
        )) {
            assertThat(input).isNotNull();
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(sql)
            .contains("add column provider_status varchar(40)")
            .contains("add column first_seen_at timestamptz")
            .contains("add column last_seen_at timestamptz")
            .contains("add column missing_observation_count integer not null default 0")
            .contains("add column last_missing_observation_date date")
            .contains("create table market_symbol_status_history")
            .contains("market_symbol_id bigint not null")
            .contains("observed_at timestamptz not null");
    }
}
