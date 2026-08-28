package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestStatus;

class DailyMarketDataManualRequestTest {

    @Test
    void completedRequestRetainsWarningOutcome() {
        DailyMarketDataManualRequest request = request();
        Instant completedAt = Instant.parse("2026-08-28T04:00:00Z");

        request.markRunning(Instant.parse("2026-08-28T03:00:00Z"));
        request.complete(true, true, completedAt, null);

        assertThat(request.getStatus()).isEqualTo(DailyMarketDataManualRequestStatus.COMPLETED_WITH_WARNINGS);
        assertThat(request.getCompletedAt()).isEqualTo(completedAt);
        assertThat(request.getLaunchErrorMessage()).isNull();
    }

    @Test
    void warningStatusMigrationUpdatesTheDatabaseConstraint() throws IOException {
        try (var input = getClass().getResourceAsStream(
            "/db/migration/V34__add_manual_batch_completed_with_warnings.sql"
        )) {
            assertThat(input).isNotNull();
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(sql)
                .contains("drop constraint ck_daily_market_data_manual_request_status")
                .contains("'COMPLETED_WITH_WARNINGS'");
        }
    }

    private DailyMarketDataManualRequest request() {
        return new DailyMarketDataManualRequest(
            LocalDate.parse("2026-08-01"),
            List.of("SPOT"),
            List.of("BTCUSDT"),
            List.of("5m"),
            List.of("USDT"),
            1L,
            "admin@example.com",
            "manual recovery",
            Instant.parse("2026-08-28T02:00:00Z")
        );
    }
}
