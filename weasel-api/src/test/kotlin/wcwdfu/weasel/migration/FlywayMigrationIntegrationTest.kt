package wcwdfu.weasel.migration

import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Statement
import java.util.*
import java.util.function.Consumer

@Tag("medium")
class FlywayMigrationIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun appliesAllMigrationsToFreshSchema() {
        val schema = "flyway_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = flyway(schema)

        try {
            flyway.migrate()
            connection().use { connection ->
                connection.createStatement().use { statement ->
                    Assertions.assertThat(relationExists(statement, schema, "community_post_bookmark")).isTrue()
                    Assertions.assertThat(relationExists(statement, schema, "uk_user_account_nickname_ci")).isTrue()
                }
            }
        } finally {
            Assertions.assertThat(schema).startsWith("flyway_it_")
            flyway.clean()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun sourceGapWarningUpgradeAllowsPersistenceAndPreservesDeduplicationConstraints() {
        val schema = "flyway_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = flyway(schema)
        val gapWarning = "Accepted 1 Binance source gap containing 2 missing intervals."
        val duplicateWarning = "Collapsed 1 exact duplicate Binance kline row."

        try {
            Flyway.configure().configuration(flyway.getConfiguration()).target("36").load().migrate()
            connection().use { connection ->
                connection.createStatement().use { statement ->
                    connection.setSchema(schema)
                    statement.executeUpdate(
                        """insert into market_symbol (
    id, exchange, market_type, symbol, quote_asset, status, listing_id, display_name,
    asset_class, instrument_type, product_form, created_at, updated_at, first_seen_at, last_seen_at
) values (
    1, 'BINANCE', 'SPOT', 'BCCUSDT', 'USDT', 'TRADING', 'binance-spot-bccusdt', 'BCCUSDT',
    'crypto', 'spot_pair', 'cash', now(), now(), now(), now()
)"""
                    )
                    statement.executeUpdate(
                        """insert into market_data_file (
    id, market_symbol_id, data_type, interval_code, period_type, period_start, source_url,
    status, row_count, imported_row_count, discovered_at, created_at, updated_at
) values (
    1, 1, 'KLINES', '1h', 'MONTHLY', '2018-01-01', 'https://example.com/BCCUSDT-2018-01.zip',
    'IMPORTED', 10, 10, now(), now(), now()
)"""
                    )
                    Assertions.assertThatThrownBy(ThrowingCallable { updateWarning(connection, 0, gapWarning) })
                        .isInstanceOf(SQLException::class.java)
                        .hasMessageContaining("ck_market_data_file_ingestion_warning")
                    updateWarning(connection, 1, duplicateWarning)

                    flyway.migrate()

                    assertWarning(statement, 1, duplicateWarning)
                    updateWarning(connection, 0, gapWarning)
                    assertWarning(statement, 0, gapWarning)
                    updateWarning(connection, 1, duplicateWarning + " " + gapWarning)
                    assertWarning(statement, 1, duplicateWarning + " " + gapWarning)
                    updateWarning(connection, 0, null)
                    assertWarning(statement, 0, null)
                    Assertions.assertThatThrownBy(ThrowingCallable { updateWarning(connection, 1, null) })
                        .isInstanceOf(SQLException::class.java)
                        .hasMessageContaining("ck_market_data_file_ingestion_warning")
                    for (deduplicatedRowCount in intArrayOf(0, 1)) {
                        for (blank in arrayOf<String>("", " ", "\t\n")) {
                            Assertions.assertThatThrownBy(ThrowingCallable {
                                updateWarning(
                                    connection,
                                    deduplicatedRowCount,
                                    blank
                                )
                            })
                                .isInstanceOf(SQLException::class.java)
                                .hasMessageContaining("ck_market_data_file_ingestion_warning")
                        }
                    }
                    for (invalidCount in intArrayOf(-1, 11)) {
                        Assertions.assertThatThrownBy(ThrowingCallable {
                            updateWarning(
                                connection,
                                invalidCount,
                                duplicateWarning
                            )
                        })
                            .isInstanceOf(SQLException::class.java)
                            .hasMessageContaining("ck_market_data_file_deduplicated_row_count")
                    }
                }
            }
        } finally {
            Assertions.assertThat(schema).startsWith("flyway_it_")
            flyway.clean()
        }
    }

    @kotlin.Throws(Exception::class)
    private fun updateWarning(connection: Connection, deduplicatedRowCount: Int, warning: String?) {
        connection.prepareStatement(
            """update market_data_file
set deduplicated_row_count = ?, imported_row_count = row_count - ?, ingestion_warning_message = ?
where id = 1"""
        ).use { statement ->
            statement.setInt(1, deduplicatedRowCount)
            statement.setInt(2, deduplicatedRowCount)
            statement.setString(3, warning)
            Assertions.assertThat(statement.executeUpdate()).isEqualTo(1)
        }
    }

    @kotlin.Throws(Exception::class)
    private fun assertWarning(statement: Statement, deduplicatedRowCount: Int, warning: String?) {
        statement.executeQuery(
            """select deduplicated_row_count, ingestion_warning_message, row_count, imported_row_count
from market_data_file where id = 1"""
        ).use { rows ->
            Assertions.assertThat(rows.next()).isTrue()
            Assertions.assertThat(rows.getInt("deduplicated_row_count")).isEqualTo(deduplicatedRowCount)
            Assertions.assertThat(rows.getString("ingestion_warning_message")).isEqualTo(warning)
            Assertions.assertThat(rows.getInt("row_count"))
                .isEqualTo(rows.getInt("imported_row_count") + deduplicatedRowCount)
        }
    }

    private fun flyway(schema: String?): Flyway {
        return Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun accountTierMigrationBackfillsLegacyRowsAndRejectsUnsupportedTiers() {
        val schema = "flyway_tier_it_" + UUID.randomUUID().toString().replace("-", "")
        connection().use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("create schema " + schema)
                try {
                    statement.execute("set search_path to " + schema)
                    statement.execute("create table chart_search_request (id bigint primary key)")
                    statement.execute("insert into chart_search_request (id) values (1)")
                    javaClass.getResourceAsStream("/db/migration/V38__add_chart_search_account_tier.sql")
                        .use { migration ->
                            Assertions.assertThat(migration).isNotNull()
                            statement.execute(String(migration.readAllBytes(), StandardCharsets.UTF_8))
                        }
                    statement.execute("insert into chart_search_request (id) values (2)")
                    statement.execute("insert into chart_search_request (id, account_tier) values (3, 'PAID')")
                    statement.executeQuery("select account_tier from chart_search_request order by id").use { rows ->
                        Assertions.assertThat(rows.next()).isTrue()
                        Assertions.assertThat(rows.getString(1)).isEqualTo("FREE")
                        Assertions.assertThat(rows.next()).isTrue()
                        Assertions.assertThat(rows.getString(1)).isEqualTo("FREE")
                        Assertions.assertThat(rows.next()).isTrue()
                        Assertions.assertThat(rows.getString(1)).isEqualTo("PAID")
                    }
                    Assertions.assertThatThrownBy(ThrowingCallable {
                        statement.execute(
                            "insert into chart_search_request (id, account_tier) values (4, 'ADMIN')"
                        )
                    }).isInstanceOfSatisfying<SQLException?>(
                        SQLException::class.java,
                        Consumer { error: SQLException ->
                            Assertions.assertThat(error.getSQLState()).isEqualTo("23514")
                        })
                    Assertions.assertThatThrownBy(ThrowingCallable {
                        statement.execute(
                            "insert into chart_search_request (id, account_tier) values (4, null)"
                        )
                    }).isInstanceOfSatisfying<SQLException?>(
                        SQLException::class.java,
                        Consumer { error: SQLException ->
                            Assertions.assertThat(error.getSQLState()).isEqualTo("23502")
                        })
                } finally {
                    Assertions.assertThat(schema).startsWith("flyway_tier_it_")
                    statement.execute("drop schema " + schema + " cascade")
                }
            }
        }
    }

    @kotlin.Throws(Exception::class)
    private fun relationExists(statement: Statement, schema: String?, relation: String?): Boolean {
        statement.executeQuery(
            "select to_regclass('" + schema + "." + relation + "') is not null"
        ).use { rows ->
            Assertions.assertThat(rows.next()).isTrue()
            return rows.getBoolean(1)
        }
    }

    @kotlin.Throws(Exception::class)
    private fun connection(): Connection {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        )
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required." }
        return value
    }
}
