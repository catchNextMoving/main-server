package wcwdfu.weasel.market.recovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class HistoricalMonthRecoveryMigrationTest {

    @Test
    void shouldCreateResumableMonthlySymbolRecoveryTask() throws IOException {
        String migration = new String(
            Objects.requireNonNull(
                getClass().getResourceAsStream("/db/migration/V29__create_historical_month_recovery_task.sql")
            )
                .readAllBytes(),
            StandardCharsets.UTF_8
        ).toLowerCase();

        assertThat(migration)
            .contains("create table historical_month_recovery_task")
            .contains("unique (market_symbol_id, target_month)")
            .contains("'generating_features'")
            .contains("pipeline_lease_until");
    }
}
