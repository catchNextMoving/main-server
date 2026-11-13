package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestStatus
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate

class DailyMarketDataManualRequestTest {
    @Test
    fun completedRequestRetainsWarningOutcome() {
        val request = request()
        val completedAt = Instant.parse("2026-08-28T04:00:00Z")

        request.markRunning(Instant.parse("2026-08-28T03:00:00Z"))
        request.complete(true, true, completedAt, null)

        Assertions.assertThat<DailyMarketDataManualRequestStatus?>(request.status).isEqualTo(
            DailyMarketDataManualRequestStatus.COMPLETED_WITH_WARNINGS
        )
        Assertions.assertThat(request.completedAt).isEqualTo(completedAt)
        Assertions.assertThat(request.launchErrorMessage).isNull()
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun warningStatusMigrationUpdatesTheDatabaseConstraint() {
        javaClass.getResourceAsStream(
            "/db/migration/V34__add_manual_batch_completed_with_warnings.sql"
        ).use { input ->
            Assertions.assertThat(input).isNotNull()
            val sql = String(input.readAllBytes(), StandardCharsets.UTF_8)
            Assertions.assertThat(sql)
                .contains("drop constraint ck_daily_market_data_manual_request_status")
                .contains("'COMPLETED_WITH_WARNINGS'")
        }
    }

    private fun request(): DailyMarketDataManualRequest {
        return DailyMarketDataManualRequest(
            LocalDate.parse("2026-08-01"),
            mutableListOf<String>("SPOT"),
            mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("5m"),
            mutableListOf<String>("USDT"),
            1L,
            "admin@example.com",
            "manual recovery",
            Instant.parse("2026-08-28T02:00:00Z")
        )
    }
}
