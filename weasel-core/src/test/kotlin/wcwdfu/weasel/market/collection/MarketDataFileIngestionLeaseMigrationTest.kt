package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class MarketDataFileIngestionLeaseMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationAddsResumableIngestionLeaseState() {
        val sql = migration("/db/migration/V18__add_market_data_file_ingestion_lease.sql")

        Assertions.assertThat(sql)
            .contains("add column claimed_at timestamptz")
            .contains("add column lease_until timestamptz")
            .contains("add column next_attempt_at timestamptz")
            .contains("add column attempt_count integer not null default 0")
            .contains("add column version bigint not null default 0")
            .contains("create index idx_market_data_file_ingestion_queue")
    }

    @kotlin.Throws(IOException::class)
    private fun migration(path: String): String {
        javaClass.getResourceAsStream(path).use { input ->
            Assertions.assertThat(input).isNotNull()
            return String(input.readAllBytes(), StandardCharsets.UTF_8)
        }
    }
}
