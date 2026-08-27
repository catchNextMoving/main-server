package wcwdfu.weasel.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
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
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();

        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                assertThat(relationExists(statement, schema, "community_post_bookmark")).isTrue();
                assertThat(relationExists(statement, schema, "uk_user_account_nickname_ci")).isTrue();
                assertThat(latestVersion(statement, schema)).isEqualTo("33");
            }
        } finally {
            assertThat(schema).startsWith("flyway_it_");
            flyway.clean();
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

    private String latestVersion(Statement statement, String schema) throws Exception {
        try (ResultSet rows = statement.executeQuery(
            "select version from " + schema + ".flyway_schema_history "
                + "where success and version is not null order by installed_rank desc limit 1"
        )) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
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
