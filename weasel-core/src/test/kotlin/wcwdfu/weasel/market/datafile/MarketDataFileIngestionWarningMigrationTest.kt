package wcwdfu.weasel.market.datafile

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class MarketDataFileIngestionWarningMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationShouldAddStructuredDeduplicationWarningFields() {
        val sql: String?
        javaClass.getResourceAsStream(
            "/db/migration/V23__harden_daily_market_data_observability.sql"
        ).use { input ->
            checkNotNull(input) { "Migration resource was not found." }
            sql = String(input.readAllBytes(), StandardCharsets.UTF_8)
        }
        Assertions.assertThat(sql)
            .contains("deduplicated_row_count integer not null default 0")
            .contains("ingestion_warning_message text")
            .contains("ck_market_data_file_deduplicated_row_count")
            .contains("ck_market_data_file_ingestion_warning")
    }
}
