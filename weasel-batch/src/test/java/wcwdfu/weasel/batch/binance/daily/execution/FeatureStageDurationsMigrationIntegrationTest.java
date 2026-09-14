package wcwdfu.weasel.batch.binance.daily.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("medium")
class FeatureStageDurationsMigrationIntegrationTest {
    @Test
    void migrationPreservesOldRowsAndRejectsPartialOrNegativeDurations() throws Exception {
        try (var connection = DriverManager.getConnection(System.getenv("DB_LOCAL_URL"),
            System.getenv("DB_LOCAL_USERNAME"), System.getenv("DB_LOCAL_PASSWORD"));
             var sql = connection.createStatement()) {
            // Session-local table shadows the business table; no business rows or Flyway history are touched.
            sql.execute("create temporary table daily_market_data_symbol_run (id bigint primary key)");
            sql.execute("insert into daily_market_data_symbol_run values (1)");
            try (var resource = getClass().getResourceAsStream("/db/migration/V38_1__add_daily_feature_stage_durations.sql")) {
                assertThat(resource).isNotNull();
                sql.execute(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
            }
            try (var result = sql.executeQuery("select feature_preparation_duration_ms, feature_queue_duration_ms, feature_write_duration_ms from daily_market_data_symbol_run where id=1")) {
                assertThat(result.next()).isTrue();
                for (int column = 1; column <= 3; column++) assertThat(result.getObject(column)).isNull();
            }
            sql.execute("update daily_market_data_symbol_run set feature_preparation_duration_ms=0, feature_queue_duration_ms=12, feature_write_duration_ms=34 where id=1");
            assertThatThrownBy(() -> sql.execute("update daily_market_data_symbol_run set feature_queue_duration_ms=-1 where id=1"))
                .isInstanceOf(java.sql.SQLException.class);
            assertThatThrownBy(() -> sql.execute("update daily_market_data_symbol_run set feature_queue_duration_ms=null where id=1"))
                .isInstanceOf(java.sql.SQLException.class);
            try (var result = sql.executeQuery("select feature_queue_duration_ms, feature_write_duration_ms from daily_market_data_symbol_run where id=1")) {
                result.next();
                assertThat(result.getLong(1)).isEqualTo(12);
                assertThat(result.getLong(2)).isEqualTo(34);
            }
        }
    }
}
