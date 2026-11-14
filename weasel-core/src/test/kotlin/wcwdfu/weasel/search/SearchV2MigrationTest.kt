package wcwdfu.weasel.search

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.*

class SearchV2MigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationCreatesEmptySidecarLifecycleWithoutHeavyBackfillOrHnswBuild() {
        val sql: String?
        javaClass.getResourceAsStream(
            "/db/migration/V52__create_search_v2_price_sidecar.sql"
        ).use { migration ->
            Assertions.assertThat(migration).isNotNull()
            sql = String(migration.readAllBytes(), StandardCharsets.UTF_8).lowercase(Locale.getDefault())
        }
        Assertions.assertThat(sql)
            .contains("search_engine_artifact_build")
            .contains("'v2'")
            .contains("chart_window_price_feature_v2_")
            .doesNotContain("chart_search_request")
            .doesNotContain("generated always")
            .doesNotContain("using hnsw")
            .doesNotContain("insert into chart_window_price_feature_v2_")
    }
}
