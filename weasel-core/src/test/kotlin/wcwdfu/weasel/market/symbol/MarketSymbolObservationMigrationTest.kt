package wcwdfu.weasel.market.symbol

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class MarketSymbolObservationMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationAddsObservationMetadataAndStatusHistory() {
        val sql: String?
        javaClass.getResourceAsStream(
            "/db/migration/V17__create_market_symbol_observation_catalog.sql"
        ).use { input ->
            Assertions.assertThat(input).isNotNull()
            sql = String(input.readAllBytes(), StandardCharsets.UTF_8)
        }
        Assertions.assertThat(sql)
            .contains("add column provider_status varchar(40)")
            .contains("add column first_seen_at timestamptz")
            .contains("add column last_seen_at timestamptz")
            .contains("add column missing_observation_count integer not null default 0")
            .contains("add column last_missing_observation_date date")
            .contains("create table market_symbol_status_history")
            .contains("market_symbol_id bigint not null")
            .contains("observed_at timestamptz not null")
    }
}
