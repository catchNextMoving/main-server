package wcwdfu.weasel.batch.binance.daily.execution

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import java.sql.DriverManager
import java.sql.SQLException

@Tag("medium")
class FeatureStageDurationsMigrationIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun migrationPreservesOldRowsAndRejectsPartialOrNegativeDurations() {
        DriverManager.getConnection(
            System.getenv("DB_LOCAL_URL"),
            System.getenv("DB_LOCAL_USERNAME"), System.getenv("DB_LOCAL_PASSWORD")
        ).use { connection ->
            connection.createStatement().use { sql ->
                // Session-local table shadows the business table; no business rows or Flyway history are touched.
                sql.execute("create temporary table daily_market_data_symbol_run (id bigint primary key)")
                sql.execute("insert into daily_market_data_symbol_run values (1)")
                javaClass.getResourceAsStream("/db/migration/V38_1__add_daily_feature_stage_durations.sql")
                    .use { resource ->
                        Assertions.assertThat(resource).isNotNull()
                        sql.execute(String(resource.readAllBytes(), StandardCharsets.UTF_8))
                    }
                sql.executeQuery("select feature_preparation_duration_ms, feature_queue_duration_ms, feature_write_duration_ms from daily_market_data_symbol_run where id=1")
                    .use { result ->
                        Assertions.assertThat(result.next()).isTrue()
                        for (column in 1..3) Assertions.assertThat<Any?>(result.getObject(column)).isNull()
                    }
                sql.execute("update daily_market_data_symbol_run set feature_preparation_duration_ms=0, feature_queue_duration_ms=12, feature_write_duration_ms=34 where id=1")
                Assertions.assertThatThrownBy(ThrowingCallable { sql.execute("update daily_market_data_symbol_run set feature_queue_duration_ms=-1 where id=1") })
                    .isInstanceOf(SQLException::class.java)
                Assertions.assertThatThrownBy(ThrowingCallable { sql.execute("update daily_market_data_symbol_run set feature_queue_duration_ms=null where id=1") })
                    .isInstanceOf(SQLException::class.java)
                sql.executeQuery("select feature_queue_duration_ms, feature_write_duration_ms from daily_market_data_symbol_run where id=1")
                    .use { result ->
                        result.next()
                        Assertions.assertThat(result.getLong(1)).isEqualTo(12)
                        Assertions.assertThat(result.getLong(2)).isEqualTo(34)
                    }
            }
        }
    }
}
