package wcwdfu.weasel.search

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class SearchEngineRegistryMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationContainsOnlyGenericEngineLifecycleStructures() {
        val sql: String?
        javaClass.getResourceAsStream(
            "/db/migration/V40__create_search_engine_registry.sql"
        ).use { stream ->
            Assertions.assertThat(stream).isNotNull()
            sql = String(stream.readAllBytes(), StandardCharsets.UTF_8)
        }
        Assertions.assertThat(sql)
            .contains("search_engine_definition")
            .contains("search_engine_artifact_build")
            .contains("search_engine_id")
            .contains("'v1'")
            .doesNotContain("v2")
            .doesNotContain("chart_window_price_feature")
            .doesNotContain("hnsw")
    }
}
