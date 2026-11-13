package wcwdfu.weasel.search.infra

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition
import java.sql.Connection
import java.sql.DriverManager

@Tag("medium")
class SearchEngineRegistryRepositoryIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun joinedRegistryQueriesUseUnambiguousEngineColumnsOnPostgres() {
        DriverManager.getConnection(
            required("TEST_DB_URL"),
            required("TEST_DB_USERNAME"),
            required("TEST_DB_PASSWORD")
        ).use { connection ->
            createTemporaryRegistryTables(connection)
            val jdbc: JdbcTemplate = JdbcTemplate(SingleConnectionDataSource(connection, true))
            insertDefinitions(jdbc)
            val repository = SearchEngineRegistryRepository(jdbc)

            val enabled = repository.findEnabled("candidate")

            Assertions.assertThat<EngineDefinition?>(enabled).isNotNull()
            Assertions.assertThat(enabled!!.engineId).isEqualTo("candidate")
            Assertions.assertThat(enabled.displayName).isEqualTo("Candidate")
            Assertions.assertThat(enabled.adminSelectable).isTrue()
            Assertions.assertThat(enabled.requiredArtifactCount).isEqualTo(2)
            Assertions.assertThat(enabled.activeArtifactCount).isEqualTo(2)
            Assertions.assertThat(enabled.ready()).isTrue()
            Assertions.assertThat<EngineDefinition?>(repository.findEnabled("disabled")).isNull()
            Assertions.assertThat<EngineDefinition?>(repository.findSelectable())
                .extracting<String?, RuntimeException?>(EngineDefinition::engineId)
                .containsExactly("v1", "candidate")
        }
    }

    @kotlin.Throws(Exception::class)
    private fun createTemporaryRegistryTables(connection: Connection) {
        connection.createStatement().use { statement ->
            statement.execute(
                """create temporary table search_engine_definition (
    engine_id varchar(80) primary key,
    display_name varchar(120) not null,
    enabled boolean not null,
    admin_selectable boolean not null,
    default_engine boolean not null,
    required_artifact_count integer not null
)"""
            )
            statement.execute(
                """create temporary table search_engine_artifact_build (
    engine_id varchar(80) not null,
    artifact_key varchar(160) not null,
    status varchar(30) not null
)"""
            )
        }
    }

    private fun insertDefinitions(jdbc: JdbcTemplate) {
        jdbc.update(
            """insert into search_engine_definition (
    engine_id, display_name, enabled, admin_selectable, default_engine, required_artifact_count
) values
    ('v1', 'Search V1', true, true, true, 0),
    ('candidate', 'Candidate', true, true, false, 2),
    ('disabled', 'Disabled', false, true, false, 0)"""
        )
        jdbc.update(
            """insert into search_engine_artifact_build (engine_id, artifact_key, status) values
    ('candidate', 'price-12', 'ACTIVE'),
    ('candidate', 'price-24', 'ACTIVE'),
    ('candidate', 'price-48', 'READY')"""
        )
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required" }
        return value
    }
}
