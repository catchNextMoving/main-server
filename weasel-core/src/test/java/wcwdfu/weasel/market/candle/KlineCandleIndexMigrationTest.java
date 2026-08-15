package wcwdfu.weasel.market.candle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class KlineCandleIndexMigrationTest {

    @Test
    void migrationDropsOnlyTheLookupIndexDuplicatedByThePrimaryKey() throws IOException {
        String tableMigration = migration("/db/migration/V2__create_market_data_tables.sql");
        String indexCleanupMigration = migration(
            "/db/migration/V20__drop_redundant_kline_candle_lookup_index.sql"
        );

        assertThat(tableMigration)
            .contains("primary key (market_symbol_id, interval_code, open_time)")
            .contains("create index idx_kline_candle_lookup")
            .contains("on kline_candle (market_symbol_id, interval_code, open_time)");
        assertThat(indexCleanupMigration)
            .contains("drop index if exists idx_kline_candle_lookup")
            .doesNotContain("drop index if exists kline_candle_pkey");
    }

    private String migration(String path) throws IOException {
        try (var input = getClass().getResourceAsStream(path)) {
            assertThat(input).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
