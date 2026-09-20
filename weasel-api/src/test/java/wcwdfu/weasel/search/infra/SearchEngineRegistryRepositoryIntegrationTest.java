package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("medium")
class SearchEngineRegistryRepositoryIntegrationTest {

    @Test
    void joinedRegistryQueriesUseUnambiguousEngineColumnsOnPostgres() throws Exception {
        try (Connection connection = DriverManager.getConnection(
            required("TEST_DB_URL"),
            required("TEST_DB_USERNAME"),
            required("TEST_DB_PASSWORD")
        )) {
            createTemporaryRegistryTables(connection);
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            insertDefinitions(jdbc);
            SearchEngineRegistryRepository repository = new SearchEngineRegistryRepository(jdbc);

            var enabled = repository.findEnabled("candidate");

            assertThat(enabled).isNotNull();
            assertThat(enabled.engineId()).isEqualTo("candidate");
            assertThat(enabled.displayName()).isEqualTo("Candidate");
            assertThat(enabled.adminSelectable()).isTrue();
            assertThat(enabled.requiredArtifactCount()).isEqualTo(2);
            assertThat(enabled.activeArtifactCount()).isEqualTo(2);
            assertThat(enabled.ready()).isTrue();
            assertThat(repository.findEnabled("disabled")).isNull();

            assertThat(repository.findSelectable())
                .extracting(SearchEngineRegistryRepository.EngineDefinition::engineId)
                .containsExactly("v1", "candidate");
        }
    }

    private void createTemporaryRegistryTables(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                create temporary table search_engine_definition (
                    engine_id varchar(80) primary key,
                    display_name varchar(120) not null,
                    enabled boolean not null,
                    admin_selectable boolean not null,
                    default_engine boolean not null,
                    required_artifact_count integer not null
                )
                """);
            statement.execute("""
                create temporary table search_engine_artifact_build (
                    engine_id varchar(80) not null,
                    artifact_key varchar(160) not null,
                    status varchar(30) not null
                )
                """);
        }
    }

    private void insertDefinitions(JdbcTemplate jdbc) {
        jdbc.update("""
            insert into search_engine_definition (
                engine_id, display_name, enabled, admin_selectable, default_engine, required_artifact_count
            ) values
                ('v1', 'Search V1', true, true, true, 0),
                ('candidate', 'Candidate', true, true, false, 2),
                ('disabled', 'Disabled', false, true, false, 0)
            """);
        jdbc.update("""
            insert into search_engine_artifact_build (engine_id, artifact_key, status) values
                ('candidate', 'price-12', 'ACTIVE'),
                ('candidate', 'price-24', 'ACTIVE'),
                ('candidate', 'price-48', 'READY')
            """);
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required");
        return value;
    }
}
