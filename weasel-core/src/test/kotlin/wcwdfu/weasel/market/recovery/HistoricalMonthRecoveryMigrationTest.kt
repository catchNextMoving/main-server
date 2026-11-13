package wcwdfu.weasel.market.recovery

import java.util.Objects

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.*

class HistoricalMonthRecoveryMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun shouldCreateResumableMonthlySymbolRecoveryTask() {
        val migration: String? = String(
            Objects.requireNonNull<InputStream?>(
                javaClass.getResourceAsStream("/db/migration/V29__create_historical_month_recovery_task.sql")
            )
                .readAllBytes(),
            StandardCharsets.UTF_8
        ).lowercase(Locale.getDefault())

        Assertions.assertThat(migration)
            .contains("create table historical_month_recovery_task")
            .contains("unique (market_symbol_id, target_month)")
            .contains("'generating_features'")
            .contains("pipeline_lease_until")
    }
}
