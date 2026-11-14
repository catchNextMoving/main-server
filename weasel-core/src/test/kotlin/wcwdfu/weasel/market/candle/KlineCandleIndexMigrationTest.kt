package wcwdfu.weasel.market.candle

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class KlineCandleIndexMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationDropsOnlyTheLookupIndexDuplicatedByThePrimaryKey() {
        val tableMigration = migration("/db/migration/V2__create_market_data_tables.sql")
        val indexCleanupMigration = migration(
            "/db/migration/V20__drop_redundant_kline_candle_lookup_index.sql"
        )

        Assertions.assertThat(tableMigration)
            .contains("primary key (market_symbol_id, interval_code, open_time)")
            .contains("create index idx_kline_candle_lookup")
            .contains("on kline_candle (market_symbol_id, interval_code, open_time)")
        Assertions.assertThat(indexCleanupMigration)
            .contains("drop index if exists idx_kline_candle_lookup")
            .doesNotContain("drop index if exists kline_candle_pkey")
    }

    @kotlin.Throws(IOException::class)
    private fun migration(path: String): String {
        javaClass.getResourceAsStream(path).use { input ->
            Assertions.assertThat(input).isNotNull()
            return String(input.readAllBytes(), StandardCharsets.UTF_8)
        }
    }
}
