package wcwdfu.weasel.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("medium")
class FlywayMigrationIntegrationTest {

    @Test
    void appliesAllMigrationsToFreshSchema() throws Exception {
        String schema = "flyway_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = flyway(schema);

        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                assertThat(relationExists(statement, schema, "community_post_bookmark")).isTrue();
                assertThat(relationExists(statement, schema, "uk_user_account_nickname_ci")).isTrue();
            }
        } finally {
            assertThat(schema).startsWith("flyway_it_");
            flyway.clean();
        }
    }

    @Test
    void sourceGapWarningUpgradeAllowsPersistenceAndPreservesDeduplicationConstraints() throws Exception {
        String schema = "flyway_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = flyway(schema);
        String gapWarning = "Accepted 1 Binance source gap containing 2 missing intervals.";
        String duplicateWarning = "Collapsed 1 exact duplicate Binance kline row.";

        try {
            Flyway.configure().configuration(flyway.getConfiguration()).target("36").load().migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.executeUpdate("""
                    insert into market_symbol (
                        id, exchange, market_type, symbol, quote_asset, status, listing_id, display_name,
                        asset_class, instrument_type, product_form, created_at, updated_at, first_seen_at, last_seen_at
                    ) values (
                        1, 'BINANCE', 'SPOT', 'BCCUSDT', 'USDT', 'TRADING', 'binance-spot-bccusdt', 'BCCUSDT',
                        'crypto', 'spot_pair', 'cash', now(), now(), now(), now()
                    )
                    """);
                statement.executeUpdate("""
                    insert into market_data_file (
                        id, market_symbol_id, data_type, interval_code, period_type, period_start, source_url,
                        status, row_count, imported_row_count, discovered_at, created_at, updated_at
                    ) values (
                        1, 1, 'KLINES', '1h', 'MONTHLY', '2018-01-01', 'https://example.com/BCCUSDT-2018-01.zip',
                        'IMPORTED', 10, 10, now(), now(), now()
                    )
                    """);
                assertThatThrownBy(() -> updateWarning(connection, 0, gapWarning))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_market_data_file_ingestion_warning");
                updateWarning(connection, 1, duplicateWarning);

                flyway.migrate();

                assertWarning(statement, 1, duplicateWarning);
                updateWarning(connection, 0, gapWarning);
                assertWarning(statement, 0, gapWarning);
                updateWarning(connection, 1, duplicateWarning + " " + gapWarning);
                assertWarning(statement, 1, duplicateWarning + " " + gapWarning);
                updateWarning(connection, 0, null);
                assertWarning(statement, 0, null);
                assertThatThrownBy(() -> updateWarning(connection, 1, null))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_market_data_file_ingestion_warning");
                for (int deduplicatedRowCount : new int[] {0, 1}) {
                    for (String blank : new String[] {"", " ", "\t\n"}) {
                        assertThatThrownBy(() -> updateWarning(connection, deduplicatedRowCount, blank))
                            .isInstanceOf(SQLException.class)
                            .hasMessageContaining("ck_market_data_file_ingestion_warning");
                    }
                }
                for (int invalidCount : new int[] {-1, 11}) {
                    assertThatThrownBy(() -> updateWarning(connection, invalidCount, duplicateWarning))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("ck_market_data_file_deduplicated_row_count");
                }
            }
        } finally {
            assertThat(schema).startsWith("flyway_it_");
            flyway.clean();
        }
    }

    private void updateWarning(Connection connection, int deduplicatedRowCount, String warning) throws Exception {
        try (var statement = connection.prepareStatement("""
            update market_data_file
            set deduplicated_row_count = ?, imported_row_count = row_count - ?, ingestion_warning_message = ?
            where id = 1
            """)) {
            statement.setInt(1, deduplicatedRowCount);
            statement.setInt(2, deduplicatedRowCount);
            statement.setString(3, warning);
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
    }

    private void assertWarning(Statement statement, int deduplicatedRowCount, String warning) throws Exception {
        try (ResultSet rows = statement.executeQuery("""
            select deduplicated_row_count, ingestion_warning_message, row_count, imported_row_count
            from market_data_file where id = 1
            """)) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getInt("deduplicated_row_count")).isEqualTo(deduplicatedRowCount);
            assertThat(rows.getString("ingestion_warning_message")).isEqualTo(warning);
            assertThat(rows.getInt("row_count"))
                .isEqualTo(rows.getInt("imported_row_count") + deduplicatedRowCount);
        }
    }

    private Flyway flyway(String schema) {
        return Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
    }

    @Test
    void accountTierMigrationBackfillsLegacyRowsAndRejectsUnsupportedTiers() throws Exception {
        String schema = "flyway_tier_it_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("create schema " + schema);
            try {
                statement.execute("set search_path to " + schema);
                statement.execute("create table chart_search_request (id bigint primary key)");
                statement.execute("insert into chart_search_request (id) values (1)");
                try (var migration = getClass().getResourceAsStream("/db/migration/V38__add_chart_search_account_tier.sql")) {
                    assertThat(migration).isNotNull();
                    statement.execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
                }
                statement.execute("insert into chart_search_request (id) values (2)");
                statement.execute("insert into chart_search_request (id, account_tier) values (3, 'PAID')");
                try (ResultSet rows = statement.executeQuery("select account_tier from chart_search_request order by id")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("FREE");
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("FREE");
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("PAID");
                }
                assertThatThrownBy(() -> statement.execute(
                    "insert into chart_search_request (id, account_tier) values (4, 'ADMIN')"
                )).isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
                assertThatThrownBy(() -> statement.execute(
                    "insert into chart_search_request (id, account_tier) values (4, null)"
                )).isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23502"));
            } finally {
                assertThat(schema).startsWith("flyway_tier_it_");
                statement.execute("drop schema " + schema + " cascade");
            }
        }
    }

    private boolean relationExists(Statement statement, String schema, String relation) throws Exception {
        try (ResultSet rows = statement.executeQuery(
            "select to_regclass('" + schema + "." + relation + "') is not null"
        )) {
            assertThat(rows.next()).isTrue();
            return rows.getBoolean(1);
        }
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        );
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
